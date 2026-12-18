package soft.eac.agentsclient.ui.skills

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.model.CreateSkillBody
import soft.eac.agentsclient.data.model.SkillBody
import soft.eac.agentsclient.data.model.SkillDetail
import soft.eac.agentsclient.data.model.SkillInfo
import soft.eac.agentsclient.data.net.describeError
import soft.eac.agentsclient.domain.AppViewModel
import soft.eac.agentsclient.ui.theme.LocalSemanticColors
import java.security.SecureRandom

/** Форма редактора навыка (зеркало data формы AgentEditor; dirty — сравнение с original). */
private data class SkillFormState(
    val id: String,
    val name: String,
    val description: String,
    val autoApply: Boolean,
    val body: String,
) {
    companion object {
        fun from(detail: SkillDetail) = SkillFormState(
            id = detail.id,
            name = detail.name,
            description = detail.description ?: "",
            autoApply = detail.autoApply == true,
            body = detail.body,
        )

        /** Свежая форма нового навыка: id генерируется как в web SkillsPage (skill- + 4 hex). */
        fun fresh() = SkillFormState(
            id = genSkillId(),
            name = "",
            description = "",
            autoApply = false,
            body = "",
        )
    }
}

/** Генерация id нового навыка (web genId: skill- + 4 hex, crypto случайность). */
private fun genSkillId(): String {
    val bytes = ByteArray(2)
    SecureRandom().nextBytes(bytes)
    return "skill-" + bytes.joinToString("") { "%02x".format(it) }
}

/** ID навыка: строчные a-z, цифры, _ и дефис; начинается с буквы или цифры (server isValidId). */
private fun isValidSkillId(id: String): Boolean = Regex("^[a-z0-9][a-z0-9_-]*$").matches(id)

/**
 * Экран «Навыки» (#/skills; зеркало web/src/SkillsPage.tsx).
 *
 * Слева — список навыков (store.skills из WS-событий + REST-рефреш при входе и кнопкой «↻ Обновить»);
 * справа — форма создания/редактирования (name/description/autoApply/body; файлы навыка не редактируются —
 * см. отчёт WP-4.2). Save = PUT (или POST при создании) через [AppViewModel]; ошибки → тосты.
 * Уход при dirty (назад / смена навыка) — confirm-диалог (зеркало useDirtyFormGuard).
 *
 * Узкие экраны: список/fullscreen-форма; возврат к списку — стрелка-back в detail и
 * системный back (BackHandler); широкие — Row list|form.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillsScreen(
    viewModel: AppViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val storeSkills by viewModel.skills.collectAsStateWithLifecycle()

    // Локальная копия списка: REST-рефреш при входе + WS-обновления из стора.
    var localSkills by remember { mutableStateOf<List<SkillInfo>?>(null) }
    LaunchedEffect(storeSkills) {
        if (storeSkills.isNotEmpty()) localSkills = storeSkills
    }

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    fun toast(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    suspend fun refreshList() {
        runCatching { viewModel.refreshSkills() }
            .onSuccess { localSkills = it }
            .onFailure { toast(describeError(it)) }
    }

    // REST-загрузка при входе на экран (сервер broadcast'ит skills после мутаций, но при первом
    // открытии список может быть пустым — как в web refreshList в useEffect).
    LaunchedEffect(Unit) { refreshList() }

    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var isNew by rememberSaveable { mutableStateOf(false) }
    var original by remember { mutableStateOf<SkillFormState?>(null) }
    var form by remember { mutableStateOf<SkillFormState?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var filesCount by remember { mutableStateOf(0) }
    var retryTick by remember { mutableStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var detailLoading by remember { mutableStateOf(false) }

    // Загрузка деталей выбранного навыка (зеркало web useEffect по selectedId).
    LaunchedEffect(selectedId, retryTick) {
        val id = selectedId ?: return@LaunchedEffect
        detailLoading = true
        runCatching { viewModel.skillDetail(id) }
            .onSuccess { detail ->
                original = SkillFormState.from(detail)
                form = SkillFormState.from(detail)
                filesCount = detail.files?.size ?: 0
                loadError = null
            }
            .onFailure { loadError = describeError(it) }
        detailLoading = false
    }

    // Списки: локальная копия → фолбэк на стор.
    val skills = localSkills ?: storeSkills

    val orig = original
    val frm = form
    val dirty = frm != null && orig != null && (
        frm.name != orig.name ||
            frm.description != orig.description ||
            frm.autoApply != orig.autoApply ||
            frm.body != orig.body ||
            (isNew && frm.id != orig.id)
        )

    // ---------- Save / Delete / New ----------

    suspend fun save() {
        val f = form ?: return
        if (saving) return
        val name = f.name.trim()
        if (name.isEmpty()) {
            toast("Укажите название навыка")
            return
        }
        if (isNew) {
            val id = f.id.trim()
            if (id.isEmpty()) {
                toast("Укажите ID навыка")
                return
            }
            if (!isValidSkillId(id)) {
                toast("ID: только строчные a-z, цифры, _ и дефис; начинается с буквы или цифры")
                return
            }
            saving = true
            runCatching {
                viewModel.createSkill(
                    CreateSkillBody(
                        id = id,
                        name = name,
                        description = f.description.trim(),
                        autoApply = f.autoApply,
                        body = f.body,
                    )
                )
            }.onSuccess { created ->
                // Rebaseline формы на ответ сервера; список обновится сам — сервер broadcast'ит skills.
                val saved = SkillFormState.from(created)
                original = saved
                form = saved
                isNew = false
                selectedId = created.id
                toast("Навык создан")
            }.onFailure { toast(describeError(it)) }
            saving = false
        } else {
            val id = f.id // форма не редактирует id при обновлении — равен id навыка
            saving = true
            runCatching {
                viewModel.updateSkill(
                    id,
                    SkillBody(
                        name = name,
                        description = f.description.trim(),
                        autoApply = f.autoApply,
                        body = f.body,
                        // files опущены (null → encode() prunes): файлы навыка сохраняются на диске.
                    ),
                )
            }.onSuccess { updated ->
                val saved = SkillFormState.from(updated)
                original = saved
                form = saved
                toast("Навык сохранён")
            }.onFailure { toast(describeError(it)) }
            saving = false
        }
    }

    fun selectSkill(id: String) {
        selectedId = id
        isNew = false
        original = null
        form = null
        loadError = null
        filesCount = 0
        detailLoading = true
    }

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun guard(action: () -> Unit) {
        if (dirty) pendingAction = action else action()
    }

    // Узкий экран: список / fullscreen-форма. Состояние поднято в тело экрана, чтобы единая
    // шапка знала, что показано, и куда ведёт стрелка-back (как в AgentsScreen).
    var mobileShowList by rememberSaveable { mutableStateOf(true) }

    BackHandler { guard(onBack) }

    var showDeleteConfirm by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    suspend fun deleteSkill(id: String, name: String) {
        deleting = true
        runCatching { viewModel.deleteSkill(id) }
            .onSuccess {
                // Сбрасываем редактор только если удалённый навык был открыт в нём.
                if (selectedId == id || form?.id == id) {
                    original = null
                    form = null
                    selectedId = null
                    isNew = false
                    detailLoading = false
                }
                toast("Навык удалён")
            }
            .onFailure { toast(describeError(it)) }
        deleting = false
    }

    // БЕЗ внутреннего guard'а: единственная точка подтверждения — guard'ы на call-site'ах
    // (wide onNew / narrow onNew), иначе при dirty-форме диалог «Несохранённые изменения»
    // всплывал дважды (ревью правок, F-1). В narrow-ветке мобильный переход
    // (createNew + mobileShowList=false) выполняется целиком ПОСЛЕ подтверждения в диалоге.
    fun createNew() {
        val fresh = SkillFormState.fresh()
        original = fresh
        form = fresh
        isNew = true
        selectedId = null
        filesCount = 0
        loadError = null
    }

    // Системные навыки (имя с префиксом skill-) нельзя удалять (web isSystemSkill) — проверка до диалога.
    fun requestDelete() {
        val name = original?.name ?: return
        if (name.startsWith("skill-")) {
            toast("Системные навыки нельзя удалять. «$name» — это системный навык.")
            return
        }
        showDeleteConfirm = true
    }

    // Контейнер с constraint-шириной поднимает «wide» до шапки (title/navigate по режиму).
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val wide = maxWidth >= 720.dp
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            // На узком экране с открытым detail шапка показывает имя навыка (или «Новый
            // навык»), а стрелка-back возвращает к списку; из списка — выход на прошлый экран.
            val narrowDetail = !wide && frm != null && !mobileShowList
            TopAppBar(
                title = {
                    Text(
                        text = if (narrowDetail) {
                            if (isNew) {
                                "Новый навык"
                            } else {
                                frm.name.ifBlank { frm.id }.ifBlank { "Навыки" }
                            }
                        } else {
                            "Навыки"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        // Узкий detail → к списку через dirty-guard (ревью 19 дек, B-M1):
                        // несохранённые правки формы не теряются молча.
                        if (narrowDetail) guard { mobileShowList = true } else guard(onBack)
                    }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (narrowDetail) "Назад к списку навыков" else "Назад",
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { scope.launch { refreshList() } }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Обновить список навыков")
                    }
                },
            )
        },
    ) { innerPadding ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when {
                wide -> Row(Modifier.fillMaxSize()) {
                    SkillsListPane(
                        skills = skills,
                        selectedId = if (isNew) null else selectedId,
                        onSelect = { id ->
                        if (id != selectedId || isNew) guard { selectSkill(id) }
                    },
                        onNew = { guard { createNew() } },
                        modifier = Modifier.width(280.dp),
                    )
                    VerticalDividerThin()
                    SkillsDetailPane(
                        form = frm,
                        original = orig,
                        loadError = loadError,
                        isNew = isNew,
                        saving = saving,
                        deleting = deleting,
                        dirty = dirty,
                        filesCount = filesCount,
                        loading = detailLoading,
                        onRetry = { retryTick++ },
                        onFormChange = { form = it },
                        onSave = { scope.launch { save() } },
                        onDeleteClick = { requestDelete() },
                        modifier = Modifier.weight(1f),
                    )
                }

                mobileShowList || frm == null -> SkillsListPane(
                    skills = skills,
                    selectedId = if (isNew) null else selectedId,
                    // Узкий экран: выбор навыка открывает detail (mobileShowList = false);
                    // dirty-guard общий — подтверждение «Уйти» тоже откроет форму.
                    onSelect = { id ->
                        guard {
                            if (id != selectedId || isNew) selectSkill(id)
                            mobileShowList = false
                        }
                    },
                    onNew = { guard { createNew(); mobileShowList = false } },
                    modifier = Modifier.fillMaxSize(),
                )

                else -> Column(Modifier.fillMaxSize()) {
                    // Системный back при открытом detail возвращает к списку (perennial back-паттерн);
                    // тоже через dirty-guard (ревью 19 дек).
                    BackHandler(enabled = !mobileShowList) { guard { mobileShowList = true } }
                    SkillsDetailPane(
                        form = frm,
                        original = orig,
                        loadError = loadError,
                        isNew = isNew,
                        saving = saving,
                        deleting = deleting,
                        dirty = dirty,
                        filesCount = filesCount,
                        loading = detailLoading,
                        onRetry = { retryTick++ },
                        onFormChange = { form = it },
                        onSave = { scope.launch { save() } },
                        onDeleteClick = { requestDelete() },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
    } // BoxWithConstraints (constraint-ширина для шапки)

    // Диалог «Есть несохранённые изменения» (уход назад или смена навыка при dirty).
    pendingAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            title = { Text("Несохранённые изменения") },
            text = {
                Text(
                    "Если вы уйдёте сейчас, внесённые данные будут потеряны.\n\nПродолжить?"
                )
            },
            confirmButton = {
                TextButton(onClick = { pendingAction = null; action() }) { Text("Уйти") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) { Text("Отмена") }
            },
        )
    }

    // Подтверждение удаления навыка (web removeSkill: confirm + isSystemSkill-проверка).
    if (showDeleteConfirm && !isNew && orig != null) {
        val id = orig.id
        val name = orig.name
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Удалить навык?") },
            text = { Text("Удалить навык «${name}»? Это действие необратимо.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    scope.launch { deleteSkill(id, name) }
                }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Отмена") }
            },
        )
    }
}

// ---------- Список навыков ----------

@Composable
private fun SkillsListPane(
    skills: List<SkillInfo>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onNew: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalSemanticColors.current
    Column(modifier) {
        Text(
            text = "Навыки (${skills.size})",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
        HorizontalDivider()
        if (skills.isEmpty()) {
            Text(
                text = "Загрузка списка навыков…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(skills, key = { it.id }) { skill ->
                    val selected = skill.id == selectedId
                    // ListItem-строка: min 64dp, leading Bolt в container-круге (M3-list pattern).
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .clickable { onSelect(skill.id) }
                            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f) else MaterialTheme.colorScheme.background)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    }
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.Bolt,
                                contentDescription = null,
                                tint = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    semantic.warn
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = skill.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (skill.autoApply == true) {
                                    // Авто-apply — компактный M3-chip вместо текстовой пилюли.
                                    AssistChip(
                                        onClick = {},
                                        label = { Text("авто") },
                                        colors = AssistChipDefaults.assistChipColors(
                                            containerColor = semantic.warnContainer,
                                            labelColor = semantic.warn,
                                        ),
                                        modifier = Modifier.heightIn(min = 28.dp),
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
                            Text(
                                text = skill.id,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider()
        OutlinedButton(onClick = onNew, modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            // material3 1.4.0: иконка кнопки — через RowScope-контент (leadingIcon нет).
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Новый навык")
        }
    }
}

// ---------- Правая панель: загрузка/ошибка + форма ----------

@Composable
private fun SkillsDetailPane(
    form: SkillFormState?,
    original: SkillFormState?,
    loadError: String?,
    isNew: Boolean,
    saving: Boolean,
    deleting: Boolean,
    dirty: Boolean,
    filesCount: Int?,
    loading: Boolean,
    onRetry: () -> Unit,
    onFormChange: (SkillFormState) -> Unit,
    onSave: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        when {
            form == null && loadError != null -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = loadError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = onRetry) { Text("Повторить") }
                }
            }

            form == null && (loading || isNew) -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            form == null -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = "Выберите навык слева или создайте новый…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            else -> SkillsFormPane(
                form = form,
                original = original!!,
                isNew = isNew,
                saving = saving,
                deleting = deleting,
                dirty = dirty,
                filesCount = filesCount,
                onFormChange = onFormChange,
                onSave = onSave,
                onDeleteClick = onDeleteClick,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Тонкий вертикальный разделитель list|form (wide-layout). */
@Composable
private fun VerticalDividerThin() {
    Box(
        Modifier
            .width(1.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

// ---------- Форма ----------

@Composable
private fun SkillsFormPane(
    form: SkillFormState,
    original: SkillFormState,
    isNew: Boolean,
    saving: Boolean,
    deleting: Boolean,
    dirty: Boolean,
    filesCount: Int?,
    onFormChange: (SkillFormState) -> Unit,
    onSave: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nameDirty = form.name != original.name
    val descDirty = form.description != original.description
    val autoDirty = form.autoApply != original.autoApply
    val bodyDirty = form.body != original.body
    val idDirty = isNew && form.id != original.id

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ---------- ID ----------
        SectionField(
            label = "ID",
            dirty = idDirty,
            help = "Уникальный идентификатор: строчные латинские буквы, цифры, _ и дефис. После создания изменить нельзя.",
        ) {
            OutlinedTextField(
                value = form.id,
                onValueChange = { v -> onFormChange(form.copy(id = v.trim())) },
                enabled = isNew,
                singleLine = true,
                readOnly = !isNew,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // ---------- Название ----------
        SectionField(label = "Название (отображаемое)", dirty = nameDirty) {
            OutlinedTextField(
                value = form.name,
                onValueChange = { v -> onFormChange(form.copy(name = v)) },
                singleLine = true,
                placeholder = { Text("Например: Формат отчёта") },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // ---------- Описание ----------
        SectionField(
            label = "Короткое описание",
            dirty = descDirty,
            help = "Показывается в списке навыков при выборе для чата. Опишите, что умеет навык и когда его применять.",
        ) {
            OutlinedTextField(
                value = form.description,
                onValueChange = { v -> onFormChange(form.copy(description = v)) },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // ---------- Auto-apply ----------
        SectionField(
            label = "Разрешить автоприменение агентом",
            dirty = autoDirty,
            help = "Любой агент может сам применить этот навык к себе в рамках чата (инструмент use_skill) — без вашего участия. В чате появится системное сообщение о применении.",
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = form.autoApply,
                    onCheckedChange = { v -> onFormChange(form.copy(autoApply = v)) },
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (form.autoApply) "Автоприменение включено" else "Автоприменение выключено",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        // ---------- Тело навыка ----------
        SectionField(
            label = "Тело навыка (SKILL.md)",
            dirty = bodyDirty,
            help = "Детальные инструкции, которые агент получит и должен выполнять. Markdown поддерживается.",
        ) {
            OutlinedTextField(
                value = form.body,
                onValueChange = { v -> onFormChange(form.copy(body = v)) },
                minLines = 10,
                maxLines = 30,
                placeholder = { Text("## Инструкция\n\nОпиши пошагово, что агент должен делать…") },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // ---------- Дополнительные файлы (не редактируются в WP-4.2) ----------
        filesCount?.takeIf { it > 0 }?.let { count ->
            Text(
                text = "Дополнительные файлы: $count (редактирование файлов навыка не реализовано в WP-4.2; они сохраняются при обновлении).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // ---------- Кнопки ----------
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!isNew) {
                TextButton(
                    onClick = onDeleteClick,
                    enabled = !saving && !deleting,
                ) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (deleting) "Удаление…" else "Удалить", color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.width(8.dp))
            }
            Button(onClick = onSave, enabled = dirty && !saving) {
                Text(if (saving) "Сохранение…" else "Сохранить")
            }
        }
    }
}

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
