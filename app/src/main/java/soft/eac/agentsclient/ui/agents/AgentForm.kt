package soft.eac.agentsclient.ui.agents

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import soft.eac.agentsclient.data.model.AgentDetail
import soft.eac.agentsclient.data.model.MdFile
import soft.eac.agentsclient.data.model.ToolGroupsResponse
import soft.eac.agentsclient.domain.AgentFormState
import soft.eac.agentsclient.domain.AgentPatchBuilder

/**
 * Detail-форма агента (зеркало правой панели AgentEditor.tsx): ID read-only, name/description,
 * model + «Сбросить», thinking-level dropdown, forgetSessionAfterStep switch, systemPrompt,
 * чеклист pi-инструментов по группам, rules/skills — редакторы файлов.
 *
 * Поля «грязные» подсвечиваются (web Field dirty) по ключам патча [AgentPatchBuilder.build].
 */
@Composable
fun AgentFormPane(
    form: AgentFormState,
    original: AgentDetail,
    tools: ToolGroupsResponse?,
    onReloadTools: () -> Unit,
    saving: Boolean,
    onSave: () -> Unit,
    dirty: Boolean,
    onFormChange: (AgentFormState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dirtyKeys = remember(form, original) { AgentPatchBuilder.build(form, original).keys }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ---------- ID (read-only) ----------
        SectionField(label = "ID", dirty = false) {
            OutlinedTextField(
                value = form.id,
                onValueChange = {},
                readOnly = true,
                enabled = false,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // ---------- Название / Описание ----------
        SectionField(label = "Название (отображаемое)", dirty = "name" in dirtyKeys) {
            OutlinedTextField(
                value = form.name,
                onValueChange = { v -> onFormChange(form.copy(name = v)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        SectionField(label = "Описание", dirty = "description" in dirtyKeys) {
            OutlinedTextField(
                value = form.description,
                onValueChange = { v -> onFormChange(form.copy(description = v)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // ---------- Модель (override) ----------
        SectionField(
            label = "Модель (опционально, override)",
            dirty = "model" in dirtyKeys,
            help = "По умолчанию используется глобальная модель из config.json. Пусто = без override.",
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = form.model,
                    onValueChange = { v -> onFormChange(form.copy(model = v)) },
                    placeholder = { Text("(использовать глобальную)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = { onFormChange(form.copy(model = "")) },
                    enabled = form.model.isNotEmpty(),
                ) { Text("Сбросить") }
            }
        }

        // ---------- Thinking level ----------
        SectionField(label = "Thinking level (опционально)", dirty = "thinkingLevel" in dirtyKeys) {
            ThinkingLevelDropdown(
                value = form.thinkingLevel,
                onSelect = { v -> onFormChange(form.copy(thinkingLevel = v)) },
            )
        }

        // ---------- Забывать сессию после шага ----------
        SectionField(
            label = "Забывать сессию после завершения шага",
            dirty = "forgetSessionAfterStep" in dirtyKeys,
            help = "Pi-сессия агента удаляется после передачи чата другому агенту; при возврате строится новая из истории.",
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = form.forgetSessionAfterStep,
                    onCheckedChange = { v -> onFormChange(form.copy(forgetSessionAfterStep = v)) },
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Удалять pi-сессию агента после передачи чата другому агенту",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        // ---------- Системный промпт (AGENT.md) ----------
        SectionField(label = "Системный промпт (AGENT.md)", dirty = "systemPrompt" in dirtyKeys) {
            OutlinedTextField(
                value = form.systemPrompt,
                onValueChange = { v -> onFormChange(form.copy(systemPrompt = v)) },
                minLines = 8,
                maxLines = 20,
                placeholder = { Text("# Роль\n\nОпиши роль агента, границы ответственности…") },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // ---------- Инструменты PI (группы с сервера) ----------
        SectionField(
            label = "Инструменты PI",
            dirty = "disabledTools" in dirtyKeys,
            help = "Галочки — дельта запретов к серверному дефолтному denylist'у. Снимите галочку, чтобы отключить инструмент или группу целиком.",
        ) {
            ToolGroupsSection(
                tools = tools,
                disabledTools = form.disabledTools,
                onToggleTool = { tool ->
                    onFormChange(form.copy(disabledTools = ToolToggles.toggle(form.disabledTools, tool)))
                },
                onToggleGroup = { groupNames, allEnabled ->
                    onFormChange(
                        form.copy(disabledTools = ToolToggles.toggleGroup(form.disabledTools, groupNames, allEnabled))
                    )
                },
                onReload = onReloadTools,
            )
        }

        // ---------- Правила (rules/) и Навыки (skills/) ----------
        FilesSection(
            title = "Правила (rules/)",
            help = "Отдельные .md-файлы с правилами для агента; содержимое подключается к системному промпту автоматически.",
            files = form.rules,
            dirty = "rules" in dirtyKeys,
            newFile = { MdFile("new-rules.md", "") },
            onFilesChange = { v -> onFormChange(form.copy(rules = v)) },
        )
        FilesSection(
            title = "Навыки (skills/)",
            help = "Markdown-файлы с инструкциями для повторяющихся задач: frontmatter (name, description) + тело. Агент выбирает навык по контексту.",
            files = form.skills,
            dirty = "skills" in dirtyKeys,
            newFile = { MdFile("new-skills.md", "") },
            onFilesChange = { v -> onFormChange(form.copy(skills = v)) },
        )

        // ---------- Кнопка сохранения (низ формы; web «Сохранить изменения») ----------
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            Button(onClick = onSave, enabled = dirty && !saving) {
                Text(if (saving) "Сохранение…" else "Сохранить изменения")
            }
        }
    }
}

// ---------- Секции ----------

/** Секция формы: подпись (+ маркер dirty) + help-текст + контент. */
@Composable
private fun SectionField(
    label: String,
    dirty: Boolean,
    help: String? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (dirty) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "●",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
        if (!help.isNullOrBlank()) {
            Text(
                text = help,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        content()
    }
}

/** Селект thinking-level: «(по умолчанию)» + опции [AgentFormState.THINKING_LEVELS] (web AgentEditor). */
@Composable
private fun ThinkingLevelDropdown(
    value: String,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val options = listOf("") + AgentFormState.THINKING_LEVELS
    Column {
        OutlinedButton(onClick = { expanded = true }) {
            Text(value.ifBlank { "(по умолчанию)" })
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.ifBlank { "(по умолчанию)" }) },
                    onClick = { onSelect(option); expanded = false },
                )
            }
        }
    }
}

/** Чеклист pi-инструментов: раскрываемые группы с мастер-чекбоксом (web toolGroups-секция). */
@Composable
private fun ToolGroupsSection(
    tools: ToolGroupsResponse?,
    disabledTools: List<String>,
    onToggleTool: (String) -> Unit,
    onToggleGroup: (groupNames: List<String>, allEnabled: Boolean) -> Unit,
    onReload: () -> Unit,
) {
    if (tools == null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Список инструментов загружается…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            // material3 1.4.0: иконка кнопки — через RowScope-контент (leadingIcon нет).
            TextButton(onClick = onReload) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Обновить")
            }
        }
        return
    }
    if (tools.groups.isEmpty()) {
        Text(
            text = "Группы инструментов пусты",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    val openGroups = remember { mutableStateMapOf<String, Boolean>() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        tools.groups.forEach { group ->
            val names = group.tools.map { it.name }
            val enabledCount = ToolToggles.enabledCount(disabledTools, names)
            val allEnabled = names.isNotEmpty() && enabledCount == names.size
            val open = openGroups[group.id] == true

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { openGroups[group.id] = !open }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = allEnabled,
                    onCheckedChange = { onToggleGroup(names, allEnabled) },
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = group.title,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "$enabledCount/${group.tools.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = if (open) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (open) {
                Column(
                    modifier = Modifier.padding(start = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    group.tools.forEach { tool ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleTool(tool.name) }
                                .padding(vertical = 2.dp),
                        ) {
                            Checkbox(
                                checked = ToolToggles.isEnabled(disabledTools, tool.name),
                                onCheckedChange = { onToggleTool(tool.name) },
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = tool.name,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Редактор списка md-файлов (rules/skills; web SectionFiles: filename + content + add/remove). */
@Composable
private fun FilesSection(
    title: String,
    help: String,
    files: List<MdFile>,
    dirty: Boolean,
    newFile: () -> MdFile,
    onFilesChange: (List<MdFile>) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
            )
            if (dirty) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "●",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
        Text(
            text = help,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        files.forEachIndexed { index, file ->
            FileRow(
                file = file,
                onFileChange = { updated -> onFilesChange(files.toMutableList().also { it[index] = updated }) },
                onRemove = { onFilesChange(files.filterIndexed { i, _ -> i != index }) },
            )
        }
        FilledTonalButton(onClick = { onFilesChange(files + newFile()) }) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Добавить файл")
        }
    }
}

/** Одна строка файла: имя + содержимое + удалить. */
@Composable
private fun FileRow(
    file: MdFile,
    onFileChange: (MdFile) -> Unit,
    onRemove: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = file.filename,
                onValueChange = { v -> onFileChange(file.copy(filename = v)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(4.dp))
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "Удалить файл",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        OutlinedTextField(
            value = file.content,
            onValueChange = { v -> onFileChange(file.copy(content = v)) },
            minLines = 3,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth(),
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}
