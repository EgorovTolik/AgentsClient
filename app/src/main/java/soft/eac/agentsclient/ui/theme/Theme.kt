package soft.eac.agentsclient.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Тёмная схема (web baseline: bg-slate-950, results-web-ui.md §7) — токены перенесены как есть.
 *
 * TODO(R1-резюмер/dynamic-color): dynamicColorScheme(context) (Material You, Android 12+)
 * намеренно НЕ включён — отложенное решение владельца; здесь фиксированные палитры бренда.
 */
private val AgentsClientDarkColors = darkColorScheme(
    primary = Indigo400,
    onPrimary = Slate950,
    primaryContainer = Indigo600,
    onPrimaryContainer = Slate200,
    secondary = Slate400,
    onSecondary = Slate950,
    secondaryContainer = Slate800,
    onSecondaryContainer = Slate200,
    tertiary = Violet400,
    onTertiary = Slate950,
    background = Slate950,
    onBackground = Slate200,
    surface = Slate900,
    onSurface = Slate200,
    surfaceVariant = Slate800,
    onSurfaceVariant = Slate400,
    surfaceTint = Indigo400,
    inverseSurface = Slate200,
    inverseOnSurface = Slate950,
    error = Red400,
    onError = Slate950,
    errorContainer = RedContainer,
    onErrorContainer = Slate200,
    outline = Slate700,
    outlineVariant = Slate800,
    scrim = Slate950,
)

/**
 * Светлая схема — полноценная пара к dark для всех кастомных ролей (R1): slate-50 фон,
 * indigo-акцент, те же семантические роли, читаемые на светлом. Зеркало структуры dark-схемы:
 * все токены заданы явно (без дефолтов M3), чтобы light не «протекать» пурпуром по умолчанию.
 */
private val AgentsClientLightColors = lightColorScheme(
    primary = Indigo600,
    onPrimary = Slate50,
    primaryContainer = Indigo200,
    onPrimaryContainer = Indigo700,
    secondary = Slate600,
    onSecondary = Slate50,
    secondaryContainer = Slate200,
    onSecondaryContainer = Slate900,
    tertiary = Violet600,
    onTertiary = Slate50,
    background = Slate50,
    onBackground = Slate900,
    surface = Slate50,
    onSurface = Slate900,
    surfaceVariant = Slate100,
    onSurfaceVariant = Slate600,
    surfaceTint = Indigo600,
    inverseSurface = Slate800,
    inverseOnSurface = Slate100,
    error = Red600,
    onError = Slate50,
    errorContainer = Rose100,
    onErrorContainer = Slate900,
    outline = Slate400,
    outlineVariant = Slate300,
)

/** Семантические цвета (run/warn/error/info/thinking) — доступ из Compose через [LocalSemanticColors]. */
val LocalSemanticColors = staticCompositionLocalOf { DefaultSemanticColors }

/**
 * Тема приложения: light+dark по системной ([isSystemInDarkTheme]) конфигурации;
 * семантика ([LocalSemanticColors]) переключается синхронно со схемой.
 */
@Composable
fun AgentsClientTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) AgentsClientDarkColors else AgentsClientLightColors,
        typography = AppTypography,
    ) {
        CompositionLocalProvider(
            LocalSemanticColors provides if (darkTheme) DefaultSemanticColors else LightSemanticColors,
        ) {
            content()
        }
    }
}
