package soft.eac.agentsclient.ui.skills

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import soft.eac.agentsclient.data.model.SkillInfo
import soft.eac.agentsclient.ui.theme.LocalSemanticColors

/** web indigo-600 (#4F46E5) — кнопка «Применить». */
private val Indigo600 = Color(0xFF4F46E5)

/**
 * Кнопка «🧩 Навыки» + нижний лист выбора навыков (WP-4.2; зеркало web SkillPicker.tsx).
 * Триггер и контент разделены: сам лист вынесен в переиспользуемый [SkillPickerSheet]
 * (InputArea открывает его программно из ☰-меня «📎»); [SkillPicker] — совместимая обёртка
 * «свой триггер + шит». Выбор копят локальный [SkillSelection]: чекбоксы копят выбор,
 * кнопка «Применить» (indigo, disabled при пустом выборе) вызывает [onApply] с id выбранных,
 * затем сбрасывает выбор и закрывает шит. Чипов над полем ввода нет — выбор виден только
 * внутри шита. Состояния строк: обычный — доступен, клик переключает выбор; зелёный — выбран;
 * серый — уже применён к контексту (не кликабелен, метка «(применён)»).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillPicker(
    skills: List<SkillInfo>,
    appliedSkills: List<String>,
    onApply: (List<String>) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clickable(enabled = enabled && skills.isNotEmpty()) { open = true }
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                text = "🧩 Навыки",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (appliedSkills.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.extraSmall,
                ) {
                    Text(
                        text = "${appliedSkills.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }

    if (open) {
        SkillPickerSheet(
            skills = skills,
            appliedSkills = appliedSkills,
            onApply = onApply,
            onDismiss = { open = false },
        )
    }
}

/**
 * Контент нижнего листа выбора навыков — отдельно от триггера, чтобы открываться
 * программно (DropdownMenu «📎» в InputArea). Выбор копят локальный [SkillSelection];
 * «Применить» вызывает [onApply], сбрасывает выбор и закрывает лист через [onDismiss].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillPickerSheet(
    skills: List<SkillInfo>,
    appliedSkills: List<String>,
    onApply: (List<String>) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selection = remember { SkillSelection() }
    val selectedIds by selection.selected.collectAsStateWithLifecycle()
    val semantic = LocalSemanticColors.current

    ModalBottomSheet(onDismissRequest = onDismiss, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = "Навыки для этого чата",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            if (skills.isEmpty()) {
                Text(
                    text = "Навыков пока нет.\nСоздайте их на странице «Навыки».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    skills.forEach { skill ->
                        SkillPickerRow(
                            skill = skill,
                            applied = appliedSkills.contains(skill.id),
                            selected = skill.id in selectedIds,
                            onToggle = { selection.toggle(skill.id) },
                            warnColor = semantic.warn,
                        )
                    }
                }
            }
            // Кнопка «Применить» (web: indigo, disabled при пустом выборе).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                Button(
                    onClick = {
                        val ids = selection.current.toList()
                        if (ids.isEmpty()) return@Button
                        onApply(ids)
                        selection.clear()
                        onDismiss()
                    },
                    enabled = selectedIds.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = Indigo600),
                ) {
                    Text(
                        text = if (selectedIds.isEmpty()) "Применить" else "Применить (${selectedIds.size})",
                        color = Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun SkillPickerRow(
    skill: SkillInfo,
    applied: Boolean,
    selected: Boolean,
    onToggle: () -> Unit,
    warnColor: androidx.compose.ui.graphics.Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !applied, onClick = onToggle)
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.small,
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Checkbox(
            checked = selected,
            enabled = !applied,
            onCheckedChange = { onToggle() },
        )
        Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = skill.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = when {
                        applied -> MaterialTheme.colorScheme.onSurfaceVariant
                        selected -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (skill.autoApply == true) {
                    Text(
                        text = "авто",
                        style = MaterialTheme.typography.labelSmall,
                        color = warnColor,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                if (applied) {
                    Text(
                        text = "(применён)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
            if (!skill.description.isNullOrBlank()) {
                Text(
                    text = skill.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
