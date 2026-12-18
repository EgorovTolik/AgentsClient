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
import okhttp3.OkHttpClient
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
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
        installCoilWithAuth()
        setContent {
            AgentsClientTheme {
                RootApp(viewModelStoreOwner = this, settingsRepo = settingsRepo)
            }
        }
    }

    /**
     * Coil-синглтон с OkHttp-интерцептором X-Token: картинки `/api/files?…` в markdown
     * идут через REST под auth (mobile-api-guide §3), без заголовка сервер отвечает 401
     * и на месте изображения оставалась пустота.
     */
    private fun installCoilWithAuth() {
        val ok = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val t = soft.eac.agentsclient.data.net.AuthTokenHolder.token
                val req = if (t.isNotBlank() && chain.request().header("X-Token") == null) {
                    chain.request().newBuilder().header("X-Token", t).build()
                } else {
                    chain.request()
                }
                chain.proceed(req)
            }
            .build()
        coil3.SingletonImageLoader.setUnsafe(
            coil3.ImageLoader.Builder(this)
                .components {
                    add(OkHttpNetworkFetcherFactory(ok))
                }
                .build(),
        )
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
    // Токен для Coil-интерцептора (картинки /api/files под auth): обновляем на каждый
    // срез настроек, включая bootstrap-ротацию.
    LaunchedEffect(settings?.token) {
        soft.eac.agentsclient.data.net.AuthTokenHolder.token = settings?.token.orEmpty()
    }
    // Пока DataStore не прогрет — пустой экран (избегаем мигания ConnectScreen).
    if (settings == null) return

    // «Токен мёртв» (reauth-bootstrap 401) — показываем ConnectScreen с ошибкой.
    var authRejected by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Экран подключения ПРОИЗВОДЕН от настроек (фидбек владельца 19 дек — logout):
    // креды пропали (выход из подключения / внешняя очистка DataStore) → isConfigured=false
    // → ConnectScreen сразу. Раньше showConnect был однократно инициализируемым состоянием,
    // и после потери кредов приложение оставалось в «неверном состоянии» (AppRoot с пустым
    // URL, куда не попасть обратно на авторизацию). После пересохранения из connect-экрана
    // showConnect переключится сам, когда запись в DataStore завершится.
    val showConnect = authRejected || !settings!!.isConfigured

    /** Выход: сначала рвём сетевой граф VM (onCleared — WS/REST-сокеты), затем стираем креды. */
    fun onLogout() {
        scope.launch {
            viewModelStoreOwner.viewModelStore.clear()
            settingsRepo.clearConnection()
        }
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
                    defaultUrl = BuildConfig.DEFAULT_SERVER_URL.ifBlank {
                        // Фоллбэк без local.properties — общий LAN-дефолт.
                        AppSettingsRepository.DEFAULT_SERVER_URL
                    },
                    initialUrl = settings!!.serverUrl,
                    initialToken = settings!!.token.ifBlank {
                        // Дефолтный токен из local.properties (BuildConfig) — только на машине
                        // разработчика; в репозиторий секрет не попадает.
                        BuildConfig.DEFAULT_SERVER_TOKEN
                    },
                    errorText = if (authRejected) TOKEN_REJECTED_MESSAGE else null,
                    onSaved = { url, token ->
                        authRejected = false
                        // showConnect flipится автоматически после записи в DataStore.
                        scope.launch { settingsRepo.save(url, token) }
                    },
                )
            }

            else -> androidx.compose.runtime.CompositionLocalProvider(
                // Базовый URL сервера для резолва относительных картинок в markdown
                // (soft.eac.agentsclient.ui.chat.MarkdownText).
                soft.eac.agentsclient.ui.chat.LocalServerBaseUrl provides settings!!.serverUrl,
            ) {
                AppRoot(
                    viewModelStoreOwner = viewModelStoreOwner,
                    settingsRepo = settingsRepo,
                    onLogout = ::onLogout,
                )
            }
        }
    }
}