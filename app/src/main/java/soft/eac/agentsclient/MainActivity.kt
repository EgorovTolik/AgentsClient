package soft.eac.agentsclient

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.settings.AppSettingsRepository
import soft.eac.agentsclient.ui.AppRoot
import soft.eac.agentsclient.ui.TOKEN_REJECTED_MESSAGE
import soft.eac.agentsclient.ui.connect.ConnectScreen
import soft.eac.agentsclient.ui.theme.AgentsClientTheme

class MainActivity : ComponentActivity() {

    private val settingsRepo by lazy { AppSettingsRepository(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AgentsClientTheme {
                RootApp(viewModelStoreOwner = this, settingsRepo = settingsRepo)
            }
        }
    }
}

/**
 * Корневой экран: пока подключение не настроено — ConnectScreen; после сохранения —
 * AppRoot (чат + NavHost, WP-2б). Повторный вход в «Подключение» — экран настроек (волна 3).
 */
@Composable
fun RootApp(
    viewModelStoreOwner: ViewModelStoreOwner,
    settingsRepo: AppSettingsRepository,
) {
    val settings by settingsRepo.settings.collectAsStateWithLifecycle(
        initialValue = null,
    )
    // Пока DataStore не прогрет — пустой экран (избегаем мигания ConnectScreen).
    if (settings == null) return

    // «Токен мёртв» (reauth-bootstrap 401) — показываем ConnectScreen с ошибкой.
    var authRejected by remember { mutableStateOf(false) }

    var showConnect by remember { mutableStateOf(!settings!!.isConfigured || authRejected) }
    val scope = rememberCoroutineScope()

    // После успешного повторного сохранения из connect-экрана authRejected сброшен —
    // если настройки настроены, вернуться в приложение.
    LaunchedEffect(authRejected, settings?.isConfigured) {
        if (!authRejected && showConnect && settings?.isConfigured == true) showConnect = false
    }

    // Insets-дубль убран: здесь НЕ было внешнего Scaffold — раньше его systemBars-padding
    // дублировал padding внутри AppRoot и status-bar-паддинг TopAppBar'а чата («большой
    // отступ сверху»). Теперь edge-to-edge-инсеты принадлежат каждому экрану: ConnectScreen
    // получает safeDrawingPadding сам, а AppRoot/ChatScreen (Scaffold + TopAppBar у каждого
    // экрана) обрабатывают их штатным образом.
    Box(modifier = Modifier.fillMaxSize()) {
        when {
            // Фон из colorScheme активной темы: защита от рассинхрона uiMode и окна
            // (эмуляторные тосты uimode рендерили dark-токены на белом фоне окна —
            // «бледный текст» 18 дек). Схема всегда самосогласована с фоном.
            showConnect -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .safeDrawingPadding(),
            ) {
                ConnectScreen(
                    defaultUrl = AppSettingsRepository.DEFAULT_SERVER_URL,
                    initialUrl = settings!!.serverUrl,
                    initialToken = settings!!.token.ifBlank {
                        // Дефолтный токен из local.properties (BuildConfig) — только на машине
                        // разработчика; в репозиторий секрет не попадает.
                        BuildConfig.DEFAULT_SERVER_TOKEN
                    },
                    errorText = if (authRejected) TOKEN_REJECTED_MESSAGE else null,
                    onSaved = { url, token ->
                        authRejected = false
                        scope.launch { settingsRepo.save(url, token) }
                        showConnect = false
                    },
                )
            }

            else -> AppRoot(
                viewModelStoreOwner = viewModelStoreOwner,
                settingsRepo = settingsRepo,
            )
        }
    }
}