package soft.eac.agentsclient.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

// Dark-only схема (web: bg-slate-950, без light-варианта) — results-web-ui.md §7.
private val AgentsClientDarkColors = darkColorScheme(
    primary = Indigo400,
    onPrimary = Slate950,
    primaryContainer = Indigo600,
    onPrimaryContainer = Slate200,
    secondary = Slate400,
    onSecondary = Slate950,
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
    outline = Slate700,
    outlineVariant = Slate800,
    scrim = Slate950,
)

/** Семантические цвета (run/warn/error/info/thinking) — доступ из Compose через [LocalSemanticColors]. */
val LocalSemanticColors = staticCompositionLocalOf { DefaultSemanticColors }

@Composable
fun AgentsClientTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = AgentsClientDarkColors,
        typography = AppTypography,
    ) {
        CompositionLocalProvider(LocalSemanticColors provides DefaultSemanticColors) {
            content()
        }
    }
}