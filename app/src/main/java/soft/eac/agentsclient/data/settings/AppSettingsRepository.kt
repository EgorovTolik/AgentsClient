package soft.eac.agentsclient.data.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Настройки подключения к серверу multiagents (DataStore Preferences). */
data class AppSettings(
    /** Базовый URL сервера, например http://192.168.1.10:3000 (без хвостового слэша). */
    val serverUrl: String = "",
    /** Shared-token сервера (пустой = auth выключен). X-Token для REST, ?token=*** для WS. */
    val token: String = "",
) {
    /** Пользователь хоть раз сохранил валидный адрес сервера. */
    val isConfigured: Boolean get() = serverUrl.isNotBlank()
}

private val Context.settingsDataStore by preferencesDataStore(name = "agents_client_settings")

/** Репозиторий настроек подключения. Singleton на Context application. */
class AppSettingsRepository(private val context: Context) {

    companion object {
        private val KEY_SERVER_URL = stringPreferencesKey("server_url")
        private val KEY_AUTH_TOKEN = stringPreferencesKey("auth_token")

        /** Адрес сервера по умолчанию — LAN-сервер владельца multiagents. */
        const val DEFAULT_SERVER_URL = "http://192.168.0.11:3000"
    }

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            serverUrl = prefs[KEY_SERVER_URL].orEmpty().trimEnd('/'),
            token = prefs[KEY_AUTH_TOKEN].orEmpty(),
        )
    }

    /** Сохранить адрес и токен (нормализуя URL: без хвостового слэша). */
    suspend fun save(serverUrl: String, token: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_SERVER_URL] = serverUrl.trim().trimEnd('/')
            prefs[KEY_AUTH_TOKEN] = token.trim()
        }
    }

    /**
     * Выход из подключения: удалить сохранённые адрес и токен (фидбек владельца 19 дек).
     * После записи [settings] эмитит пустой срез → isConfigured=false → RootApp показывает
     * экран подключения. История чатов на сервере не затрагивается.
     */
    suspend fun clearConnection() {
        context.settingsDataStore.edit { prefs ->
            prefs.remove(KEY_SERVER_URL)
            prefs.remove(KEY_AUTH_TOKEN)
        }
    }
}
