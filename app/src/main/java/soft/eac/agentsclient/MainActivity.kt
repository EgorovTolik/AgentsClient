package soft.eac.agentsclient

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.settings.AppSettingsRepository
import soft.eac.agentsclient.ui.AppRoot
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

    var showConnect by remember { mutableStateOf(!settings!!.isConfigured) }
    val scope = rememberCoroutineScope()

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        when {
            showConnect -> ConnectScreen(
                defaultUrl = AppSettingsRepository.DEFAULT_SERVER_URL,
                initialUrl = settings!!.serverUrl,
                initialToken = settings!!.token,
                onSaved = { url, token ->
                    scope.launch { settingsRepo.save(url, token) }
                    showConnect = false
                },
            )

            else -> AppRoot(
                viewModelStoreOwner = viewModelStoreOwner,
                settingsRepo = settingsRepo,
                modifier = Modifier.padding(innerPadding),
            )
        }
    }
}