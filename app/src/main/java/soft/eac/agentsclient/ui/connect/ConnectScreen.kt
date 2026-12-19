package soft.eac.agentsclient.ui.connect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SmartToy
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import soft.eac.agentsclient.R
import soft.eac.agentsclient.data.net.ServerCheck
import soft.eac.agentsclient.data.settings.AppSettingsRepository

/**
 * Экран «Подключение к серверу» (WP-0.3): адрес + токен, проверка GET /api/config,
 * сохранение в DataStore. QR/deep-link подключение — позже (отдельная серверная работа).
 *
 * @param errorText готовая ошибка поверх формы (например «токен отклонён сервером» после
 *   reauth-bootstrap 401); гасится правкой URL или успешным сохранением.
 */
@Composable
fun ConnectScreen(
    defaultUrl: String,
    initialUrl: String = "",
    initialToken: String = "",
    errorText: String? = null,
    onSaved: (url: String, token: String) -> Unit,
) {
    var url by remember { mutableStateOf(initialUrl.ifBlank { defaultUrl }) }
    val tokenState = rememberTextFieldState(initialToken)
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(errorText) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        // Brand-блок (R2 §17): SmartToy в круглом primaryContainer-бейдже вместо 🤖-глифа.
        Surface(
            modifier = Modifier.size(72.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.SmartToy,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(40.dp),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.connect_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.connect_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))

        OutlinedTextField(
            value = url,
            onValueChange = { url = it; error = null },
            label = { Text(stringResource(R.string.connect_url_label)) },
            placeholder = { Text(defaultUrl) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
            isError = error != null,
        )
        Spacer(Modifier.height(12.dp))
        // Новый secure-API (Material3 1.4): TextFieldState вместо устаревшего
        // PasswordVisualTransformation — сам управляет маскированием ввода.
        OutlinedSecureTextField(
            state = tokenState,
            label = { Text(stringResource(R.string.connect_token_label)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))

        if (error != null) {
            Text(
                text = error!!,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(8.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = {
                    checking = true
                    error = null
                    scope.launch {
                        val result = ServerCheck.check(url, tokenState.text.toString())
                        checking = false
                        if (result.ok) {
                            onSaved(url.trim().trimEnd('/'), tokenState.text.toString().trim())
                        } else {
                            error = result.message
                        }
                    }
                },
                enabled = !checking && url.isNotBlank(),
                modifier = Modifier.weight(1f),
            ) {
                if (checking) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(stringResource(R.string.connect_check))
            }
            OutlinedButton(
                onClick = {
                    // Тот же парсинг, что в ServerCheck: невалидный URL не сохраняем,
                    // иначе упём при построении WS-клиента.
                    if (url.trim().trimEnd('/').toHttpUrlOrNull() == null) {
                        error = "Некорректный адрес — ожидается формат http://host[:port]"
                    } else {
                        onSaved(url.trim().trimEnd('/'), tokenState.text.toString().trim())
                    }
                },
                enabled = !checking && url.isNotBlank(),
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.connect_save_anyway))
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.connect_hint, defaultUrl),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
