package soft.eac.agentsclient.ui.plans

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreHoriz
import soft.eac.agentsclient.data.model.Plan
import soft.eac.agentsclient.data.model.PlanStatus
import soft.eac.agentsclient.data.model.PlanStep
import soft.eac.agentsclient.data.model.StepStatus
import soft.eac.agentsclient.data.repo.PlanUtils
import soft.eac.agentsclient.ui.theme.Slate500
import soft.eac.agentsclient.ui.theme.Slate950
import kotlin.math.roundToInt

// Палитра статусов шага (PlanEditorModal.tsx statusColors: Tailwind slate/blue/emerald/rose-400).
private val StepPendingColor = Color(0xFF94A3B8)  // text-slate-400
private val StepInProgressColor = Color(0xFF60A5FA) // text-blue-400
private val StepDoneColor = Color(0xFF34D399)     // text-emerald-400
private val StepBlockedColor = Color(0xFFFB7185)  // text-rose-400

private val EmeraldTrack = Color(0xFF1E293B) // bg-slate-800

/** Русские подписи статусов плана (в вебе — сырой wire-строк; здесь локализованы). */
internal fun PlanStatus.label(): String = when (this) {
    PlanStatus.PLANNING -> "Планируется"
    PlanStatus.APPROVED -> "Согласован"
    PlanStatus.EXECUTING -> "Выполняется"
    PlanStatus.COMPLETED -> "Завершён"
    PlanStatus.ARCHIVED -> "В архиве"
}

private fun StepStatus.color(): Color = when (this) {
    StepStatus.PENDING -> StepPendingColor
    StepStatus.IN_PROGRESS -> StepInProgressColor
    StepStatus.DONE -> StepDoneColor
    StepStatus.BLOCKED -> StepBlockedColor
}

/**
 * Модалка редактора плана — зеркало web/src/components/PlanEditorModal.tsx:
 * заголовок + описание + статус/прогресс, прогресс-бар (рекурсивный done/total),
 * сворачиваемое дерево шагов с чекбоксом done и селектом статуса (⋯ → DropdownMenu).
 * На мобильном — full-screen Dialog (дерево требует места; web-модалка max-w-3xl).
 *
 * @param plan активный план контекста; null — пустое состояние «План не задан».
 */
@Composable
fun PlanEditorModal(
    plan: Plan?,
    onClose: () -> Unit,
    onStatusChange: (stepId: String, status: StepStatus) -> Unit,
    /** Кнопка «Создать план» в пустом состоянии (web create-plan-flow пока не реализован). */
    onCreateClick: () -> Unit = {},
) {
    BackHandler(onBack = onClose)
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(color = Slate950, modifier = Modifier.fillMaxSize()) {
            if (plan == null) {
                EmptyPlanContent(onClose = onClose, onCreateClick = onCreateClick)
            } else {
                PlanContent(plan = plan, onClose = onClose, onStatusChange = onStatusChange)
            }
        }
    }
}

/** Пустое состояние: «План не задан» + заготовка кнопки создания (тост — снаружи). */
@Composable
private fun EmptyPlanContent(onClose: () -> Unit, onCreateClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Filled.Description,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "План не задан",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onCreateClick) { Text("Создать план") }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onClose) { Text("Закрыть") }
    }
}

/** Содержимое модалки с планом: header + прогресс-бар + дерево шагов + footer. */
@Composable
private fun PlanContent(
    plan: Plan,
    onClose: () -> Unit,
    onStatusChange: (stepId: String, status: StepStatus) -> Unit,
) {
    val progress = PlanUtils.planProgressOf(plan)
    val done = progress?.done ?: 0
    val total = progress?.total ?: 0
    val percent = (progress?.percent ?: 0.0).roundToInt()

    Column(modifier = Modifier.fillMaxSize()) {
        // Header: заголовок + статус/прогресс + ✕ (web PlanEditorModal header).
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = plan.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
                if (!plan.description.isNullOrBlank()) {
                    Text(
                        text = plan.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = Slate500,
                    )
                }
                Text(
                    text = "Статус: ${plan.status.label()} | Прогресс: $done/$total ($percent%)",
                    style = MaterialTheme.typography.labelMedium,
                    color = Slate500,
                )
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "Закрыть", tint = Slate500)
            }
        }

        // Progress bar (рекурсивный done/total; emerald-500 на slate-800).
        LinearProgressIndicator(
            progress = { percent / 100f },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            color = StepDoneColor,
            trackColor = EmeraldTrack,
        )

        HorizontalDivider(color = Color(0xFF334155))

        // Дерево шагов.
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (plan.steps.isEmpty()) {
                Text(
                    text = "Шагов нет",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Slate500,
                    modifier = Modifier.padding(8.dp),
                )
            } else {
                plan.steps.forEach { step ->
                    StepItem(step = step, depth = 0, onStatusChange = onStatusChange)
                }
            }
        }

        // Footer: «Закрыть».
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onClose) { Text("Закрыть") }
        }
    }
}

/**
 * Узел дерева шагов — зеркало StepItem.tsx: чекбокс done (toggle done ⇄ in_progress),
 * цветной task-текст по статусу, ⋯ → DropdownMenu из 4 статусов (веб-селект),
 * вложенные подпланы со сворачиванием (chevron ▼/▶, состояние по stepId).
 */
@Composable
private fun StepItem(
    step: PlanStep,
    depth: Int,
    onStatusChange: (stepId: String, status: StepStatus) -> Unit,
) {
    val hasNested = !step.steps.isNullOrEmpty()
    var expanded by rememberSaveable(step.id) { mutableStateOf(true) }
    var menuOpen by remember { mutableStateOf(false) }

    Column(modifier = Modifier.padding(start = (depth * 16).dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Chevron сворачивания вложенных шагов (или пустой слот — выравнивание).
            // Tap-target: стандартный IconButton = 48dp (M3 min touch target).
            if (hasNested) {
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) "Свернуть подплан" else "Развернуть подплан",
                        tint = Slate500,
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else {
                Spacer(Modifier.width(28.dp))
            }

            // Чекбокс done ⇄ in_progress (зеркало onChange из StepItem.tsx).
            Checkbox(
                checked = step.status == StepStatus.DONE,
                onCheckedChange = {
                    onStatusChange(step.id, if (step.status == StepStatus.DONE) StepStatus.IN_PROGRESS else StepStatus.DONE)
                },
            )

            Text(
                text = step.task,
                style = MaterialTheme.typography.bodyMedium,
                color = step.status.color(),
                textDecoration = if (step.status == StepStatus.DONE) TextDecoration.LineThrough else null,
                modifier = Modifier.weight(1f),
            )

            // ⋯ → DropdownMenu статусов (web <select> с 4 опциями).
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreHoriz, contentDescription = "Статус шага", tint = Slate500)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    StepStatus.entries.forEach { status ->
                        DropdownMenuItem(
                            text = { Text(status.label(), color = status.color()) },
                            onClick = {
                                menuOpen = false
                                onStatusChange(step.id, status)
                            },
                        )
                    }
                }
            }
        }

        // Вложенные подпланы (inline-шаги и встроенные подпланы — единый steps[] в модели).
        if (hasNested && expanded) {
            Column(modifier = Modifier.padding(start = 16.dp)) {
                step.steps.forEach { sub ->
                    StepItem(step = sub, depth = depth + 1, onStatusChange = onStatusChange)
                }
            }
        }
    }
}

/** Русские подписи статусов шага (зеркало <option> из PlanEditorModal.tsx). */
internal fun StepStatus.label(): String = when (this) {
    StepStatus.PENDING -> "Ожидание"
    StepStatus.IN_PROGRESS -> "Выполняется"
    StepStatus.DONE -> "Готово"
    StepStatus.BLOCKED -> "Заблокировано"
}
