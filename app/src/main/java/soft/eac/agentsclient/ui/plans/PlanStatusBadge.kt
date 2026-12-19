package soft.eac.agentsclient.ui.plans

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import soft.eac.agentsclient.data.model.Plan
import soft.eac.agentsclient.data.model.PlanStatus
import soft.eac.agentsclient.data.repo.PlanUtils
import kotlin.math.roundToInt

// Палитра статусов плана — Tailwind (PlanStatusBadge.tsx): planning=yellow /
// approved|executing=blue / completed=green / archived=gray (border-500/60, bg-500/10).
private data class PlanBadgePalette(val border: Color, val background: Color, val text: Color)

private fun planBadgePalette(status: PlanStatus): PlanBadgePalette = when (status) {
    PlanStatus.PLANNING -> PlanBadgePalette(
        border = Color(0x99EAB308), background = Color(0x1AEAB308), text = Color(0xFFFDE047)
    )

    PlanStatus.APPROVED, PlanStatus.EXECUTING -> PlanBadgePalette(
        border = Color(0x993B82F6), background = Color(0x1A3B82F6), text = Color(0xFF93C5FD)
    )

    PlanStatus.COMPLETED -> PlanBadgePalette(
        border = Color(0x9922C55E), background = Color(0x1A22C55E), text = Color(0xFF86EFAC)
    )

    PlanStatus.ARCHIVED -> PlanBadgePalette(
        border = Color(0x996B7280), background = Color(0x1A6B7280), text = Color(0xFF9CA3AF)
    )
}

/**
 * Компактный бейдж плана «Description-иконка done/total (p%)» в топбаре чата — зеркало
 * web/src/components/PlanStatusBadge.tsx. Рендерится только когда у плана есть шаги
 * (planProgressOf != null — как условие `planProgress &&` в ChatHeader.tsx).
 *
 * @param plan активный план контекста; клик — открыть [PlanEditorModal].
 */
@Composable
fun PlanStatusBadge(
    plan: Plan,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = PlanUtils.planProgressOf(plan) ?: return
    val percent = progress.percent.roundToInt()
    val palette = planBadgePalette(plan.status)
    val description = "План: ${progress.done}/${progress.total} шагов ($percent%) — статус: ${plan.status.name.lowercase()}"
    Surface(
        modifier = modifier
            .semantics { contentDescription = description }
            .clickable(onClick = onClick),
        color = palette.background,
        border = BorderStroke(1.dp, palette.border),
        shape = RoundedCornerShape(4.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Description,
                contentDescription = null,
                tint = palette.text,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = "${progress.done}/${progress.total} ($percent%)",
                style = MaterialTheme.typography.labelSmall,
                color = palette.text,
            )
        }
    }
}
