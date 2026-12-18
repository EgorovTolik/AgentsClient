package soft.eac.agentsclient.ui.theme

import androidx.compose.ui.graphics.Color

// Палитра Tailwind slate/indigo (flow-ai/results-web-ui.md §7): dark-only тема веб-версии.

// Slate — фон, поверхности, рамки, текст
val Slate950 = Color(0xFF020617) // background app
val Slate900 = Color(0xFF0F172A) // surfaces/cards
val Slate800 = Color(0xFF1E293B) // cards/hover, outline strong
val Slate700 = Color(0xFF334155) // borders / outline
val Slate500 = Color(0xFF64748B) // text muted / время сообщения
val Slate400 = Color(0xFF94A3B8) // text secondary
val Slate300 = Color(0xFFCBD5E1)
val Slate200 = Color(0xFFE2E8F0) // text primary

// Indigo — accent (кнопки, пузырь пользователя)
val Indigo600 = Color(0xFF4F46E5)
val Indigo500 = Color(0xFF6366F1) // hover
val Indigo400 = Color(0xFF818CF8) // links/accent на тёмном
val Indigo200 = Color(0xFFC7D2FE)

// Семантические акценты
val Emerald400 = Color(0xFF34D399) // success / run-pulse
val Emerald500 = Color(0xFF10B981)
val Amber300 = Color(0xFFFCD34D) // warning / handoff
val Amber500 = Color(0xFFF59E0B)
val AmberContainer = Color(0x1AF59E0B) // amber-500/10 bg
val Rose300 = Color(0xFFFDA4AF) // error (lighter)
val Red400 = Color(0xFFF87171) // error
val RedContainer = Color(0x1AF87171) // red-500/10 bg
val Sky300 = Color(0xFF7DD3FC) // info / chain_waiting
val SkyContainer = Color(0x1A0EA5E9) // sky-500/10 bg
val Violet400 = Color(0xFFA78BFA) // thinking-блок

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

/** Значения по умолчанию (совпадают с палитрой выше; провайдер — AgentsClientTheme). */
val DefaultSemanticColors = SemanticColors(
    run = Emerald400,
    warn = Amber300,
    warnContainer = AmberContainer,
    error = Red400,
    errorContainer = RedContainer,
    info = Sky300,
    infoContainer = SkyContainer,
    thinking = Violet400,
)