package soft.eac.agentsclient.data.model

import kotlinx.serialization.json.Json

/**
 * Общий конфиг JSON для всего приложения (WS и REST).
 * ignoreUnknownKeys = true: сервер может добавлять поля — старые клиенты не падают.
 */
val ServerJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}
