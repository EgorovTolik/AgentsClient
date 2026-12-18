package soft.eac.agentsclient

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.settings.AppSettingsRepository
import soft.eac.agentsclient.ui.connect.ConnectScreen
import soft.eac.agentsclient.ui.theme.AgentsClientTheme

class MainActivity : ComponentActivity() {

    private val settingsRepo by lazy { AppSettingsRepository(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AgentsClientTheme {
                RootApp(settingsRepo)
            }
        }
    }
}

/**
 * Корневой экран: пока подключение не настроено — ConnectScreen; после — заглушка
 * главного экрана (чат — фаза 2). Ручной повторный вход в «Подключение» — кнопка ниже.
 */
@Composable
fun RootApp(settingsRepo: AppSettingsRepository) {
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

            else -> MainPlaceholder(
                serverUrl = settings!!.serverUrl,
                onChangeConnection = { showConnect = true },
                modifier = Modifier.padding(innerPadding),
            )
        }
    }
}

/** Заглушка главного экрана до реализации чата (WP-2.x). */
@Composable
fun MainPlaceholder(
    serverUrl: String,
    onChangeConnection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = "🤖", style = androidx.compose.material3.MaterialTheme.typography.displayMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.main_placeholder_title),
            style = androidx.compose.material3.MaterialTheme.typography.headlineSmall,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = serverUrl,
            style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
            color = androidx.compose.material3.MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.main_placeholder_body),
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onChangeConnection) {
            Text(stringResource(R.string.main_change_connection))
        }
    }
}