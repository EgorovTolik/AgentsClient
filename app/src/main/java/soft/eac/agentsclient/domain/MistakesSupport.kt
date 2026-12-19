package soft.eac.agentsclient.domain

/**
 * Чистые хелперы «Работы над ошибками» (WP-6.2), доступные и домену, и UI-слою
 * (domain — нижний слой, ui/mistakes может импортировать без нарушения направлений).
 */

/**
 * Ключ in-flight дедупа создания сессии по анализируемому контексту
 * (зеркало useFlowManagerApi.ts sessionPromiseRef + серверный inFlight-кэш
 * server/src/api/mistakes.ts findOrCreateCached): два параллельных входа на тот же
 * analyzedCtxId делят ОДИН POST /api/mistakes/sessions. Пробелы по краям срезаются —
 * « ctx-1 » и «ctx-1 » это один ключ.
 */
fun mistakesDedupKey(analyzedCtxId: String): String = "mistakes:${analyzedCtxId.trim()}"
