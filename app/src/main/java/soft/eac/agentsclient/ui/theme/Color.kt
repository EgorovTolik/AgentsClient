package soft.eac.agentsclient.ui.theme

import androidx.compose.ui.graphics.Color

// Палитра Tailwind slate/indigo (flow-ai/results-web-ui.md §7): базис web-темы +
// light-пары токенов для нативной темы приложения (R1-редизайн: light+dark через
// isSystemInDarkTheme(); dynamic color отложен — см. Theme.kt).

// Slate — фон, поверхности, рамки, текст
val Slate50 = Color(0xFFF8FAFC) // light background app
val Slate100 = Color(0xFFF1F5F9) // light surfaces/hover
val Slate600 = Color(0xFF475569) // light text secondary
val Slate950 = Color(0xFF020617) // background app
val Slate900 = Color(0xFF0F172A) // surfaces/cards
val Slate800 = Color(0xFF1E293B) // cards/hover, outline strong
val Slate700 = Color(0xFF334155) // borders / outline
val Slate500 = Color(0xFF64748B) // text muted / время сообщения
val Slate400 = Color(0xFF94A3B8) // text secondary
val Slate300 = Color(0xFFCBD5E1)
val Slate200 = Color(0xFFE2E8F0) // text primary

// Indigo — accent (кнопки, пузырь пользователя)
val Indigo700 = Color(0xFF4338CA) // light container text / strong accent
val Indigo600 = Color(0xFF4F46E5)
val Indigo500 = Color(0xFF6366F1) // hover
val Indigo400 = Color(0xFF818CF8) // links/accent на тёмном
val Indigo200 = Color(0xFFC7D2FE)

// Семантические акценты
val Emerald400 = Color(0xFF34D399) // success / run-pulse (dark)
val Emerald500 = Color(0xFF10B981) // success (light)
val Amber300 = Color(0xFFFCD34D) // warning / handoff (dark)
val Amber500 = Color(0xFFF59E0B) // warning (light)
val AmberContainer = Color(0x1AF59E0B) // amber-500/10 bg
val Rose300 = Color(0xFFFDA4AF) // error (lighter)
val Red400 = Color(0xFFF87171) // error (dark)
val Red600 = Color(0xFFDC2626) // error (light)
val RedContainer = Color(0x1AF87171) // red-500/10 bg (dark)
val RedContainerLight = Color(0x1ADE2626) // red-600/10 bg (light)
val Rose100 = Color(0xFFFFE4E6) // rose-100 — errorContainer light-схемы
val Sky300 = Color(0xFF7DD3FC) // info / chain_waiting (dark)
val Sky600 = Color(0xFF0284C7) // info (light)
val SkyContainer = Color(0x1A0EA5E9) // sky-500/10 bg
val Violet400 = Color(0xFFA78BFA) // thinking-блок (dark)
val Violet600 = Color(0xFF7C3AED) // thinking (light)

/**
 * Семантические цвета приложения, доступные через [LocalSemanticColors].
 * Зеркало токенов Tailwind из §7 results-web-ui.md.
 */
data class SemanticColors(
    /** Emerald — индикатор активного запуска («pulse dot»). */
    val run: Color,
    /** Amber — handoff pending / предупреждения. */
    val warn: Color,
    /** amber-500/10 — фон warn-баннеров. */
    val warnContainer: Color,
    /** ПЛОТНЫЙ фон warn-баннеров поверх контента (handoff): без прозрачности —
     *  полупрозрачный оверлей давал наложение букв (фидбек владельца 19 дек). */
    val warnSolidContainer: Color,
    /** Цвет текста кнопок на [warnSolidContainer]. */
    val warnOnSolidContainer: Color,
    /** Rose/red — ошибки. */
    val error: Color,
    /** red-500/10 — фон error-баннеров. */
    val errorContainer: Color,
    /** Sky — info-баннеры (chain_waiting). */
    val info: Color,
    /** sky-500/10 — фон info-баннеров. */
    val infoContainer: Color,
    /** Violet — thinking-блоки. */
    val thinking: Color,
)

/** Тёмная схема семантики (совпадает с dark-палитрой; baseline веб-версии). */
val DefaultSemanticColors = SemanticColors(
    run = Emerald400,
    warn = Amber300,
    warnContainer = AmberContainer,
    // Dark: тёмный янтарный (amber-900) — текст Amber300 читается уверенно.
    warnSolidContainer = Color(0xFF713F12),
    warnOnSolidContainer = Amber300,
    error = Red400,
    errorContainer = RedContainer,
    info = Sky300,
    infoContainer = SkyContainer,
    thinking = Violet400,
)

/** Светлая схема семантики (R1: пары токенов light+dark; провайдер — AgentsClientTheme). */
val LightSemanticColors = SemanticColors(
    run = Emerald500,
    warn = Amber500,
    warnContainer = Color(0x1AF59E0B),
    // Light: плотный жёлтый фон + затемнённый коричневый текст (контраст вместо
    // пастельного 10%-агли, на котором перенос «мыльного» фона превращался в мусор).
    warnSolidContainer = Color(0xFFFDE68A),
    warnOnSolidContainer = Color(0xFF92400E),
    error = Red600,
    errorContainer = RedContainerLight,
    info = Sky600,
    infoContainer = SkyContainer,
    thinking = Violet600,
)
