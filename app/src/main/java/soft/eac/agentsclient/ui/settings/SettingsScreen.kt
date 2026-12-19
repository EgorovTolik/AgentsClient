package soft.eac.agentsclient.ui.settings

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.model.SessionsState
import soft.eac.agentsclient.data.model.SystemConfig
import soft.eac.agentsclient.data.net.describeError
import soft.eac.agentsclient.domain.AppViewModel
import soft.eac.agentsclient.ui.theme.LocalSemanticColors

/**
 * Экран «Настройки системы» (#/settings; зеркало web/src/SettingsPage.tsx).
 *
 * Секции: Сессии агентов (busy-индикатор, активные пары, сброс с confirm-диалогом),
 * Модель (провайдер + модель из GET /api/providers/:id/models, stale/error-метки),
 * Порт сервера, Провайдеры (url + API-ключ masked-полем), Токен доступа (authToken),
 * Ограничения (числовые поля + режим восстановления) и примечание о рестарте.
 *
 * Формат сохранения — dirty-diff ([buildUpdateConfigBody]): в PUT /api/config уходят только
 * изменённые поля; «***» без изменения пользователя не отправляется. Уход при dirty —
 * confirm-диалог (зеркало useDirtyFormGuard); ошибки → тосты. Тост успеха отличается, если
 * менялись port/authToken (требуют перезапуска сервера).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: AppViewModel,
    onBack: () -> Unit,
    /** Выход из подключения: стереть креды и вернуться на экран подключения (фидбек 19 дек). */
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    fun toast(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    // ---------- Конфигурация (GET /api/config) ----------
    var original by remember { mutableStateOf<SystemConfig?>(null) }
    var form by remember { mutableStateOf<SettingsFormData?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var retryTick by remember { mutableStateOf(0) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(retryTick) {
        if (original != null && retryTick > 0) return@LaunchedEffect // retry только при ошибке загрузки
        runCatching { viewModel.systemConfig() }
            .onSuccess { cfg ->
                original = cfg
                form = SettingsFormData.fromConfig(cfg)
                loadError = null
            }
            .onFailure { loadError = describeError(it) }
    }

    // ---------- Сессии (GET /api/sessions; busy + активные пары) ----------
    var sessions by remember { mutableStateOf<SessionsState?>(null) }
    var resetting by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    val contexts by viewModel.contexts.collectAsStateWithLifecycle()
    val agents by viewModel.agents.collectAsStateWithLifecycle()

    suspend fun refreshSessions() {
        runCatching { viewModel.sessionsState() }
            .onSuccess { sessions = it }
            .onFailure { toast(describeError(it)) }
    }

    LaunchedEffect(Unit) { refreshSessions() }

    fun contextName(id: String): String = contexts.firstOrNull { it.id == id }?.name ?: id
    fun agentName(id: String): String = agents.firstOrNull { it.id == id }?.name ?: id

    // ---------- Модель (список моделей провайдера) ----------
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelsLoading by remember { mutableStateOf(false) }
    var modelsStale by remember { mutableStateOf(false) }

    // Загрузка моделей при смене провайдера; guard по id — ответ старого запроса не перетирает
    // модели нового (зеркало cancelled-flag в web useEffect).
    val providerId = form?.selectedProviderId
    LaunchedEffect(providerId) {
        if (providerId.isNullOrBlank()) return@LaunchedEffect
        modelsLoading = true
        modelsStale = false
        runCatching { viewModel.providerModels(providerId) }
            .onSuccess { resp ->
                if (form?.selectedProviderId == providerId) {
                    modelsStale = resp.stale == true
                    if (!resp.error.isNullOrEmpty()) {
                        models = emptyList()
                        toast("Не удалось загрузить модели: ${resp.error}")
                    } else {
                        models = resp.models
                    }
                }
            }
            .onFailure {
                if (form?.selectedProviderId == providerId) {
                    models = emptyList()
                    toast(describeError(it))
                }
            }
        modelsLoading = false
    }

    // ---------- Dirty / save ----------
    val orig = original
    val frm = form
    val dirty = frm != null && orig != null && isSettingsDirty(frm, orig)
    val draft = frm?.let { f -> orig?.let { o -> buildUpdateConfigBody(o, f) } }

    suspend fun save() {
        val f = form ?: return
        val o = original ?: return
        if (saving) return
        val d = buildUpdateConfigBody(o, f)
        val firstError = d.errors.values.firstOrNull()
        if (firstError != null) {
            toast(firstError)
            return
        }
        val body = d.body ?: return // нечего отправлять — всё совпадает с сервером
        saving = true
        runCatching { viewModel.saveSystemConfig(body) }
            .onSuccess {
                // Ребейзлайн: перечитываем конфиг — сервер отдаёт свежие значения с "***" вместо секретов.
                runCatching { viewModel.systemConfig() }
                    .onSuccess { cfg ->
                        original = cfg
                        form = SettingsFormData.fromConfig(cfg)
                    }
                // port/authToken применяются только после рестарта сервера (mobile-api-guide.md §3.4/§2.3).
                toast(if (d.requiresRestart) "Настройки сохранены — сервер перезапускается…" else "Настройки сохранены")
            }
            .onFailure { toast(describeError(it)) }
        saving = false
    }

    fun setForm(transform: (SettingsFormData) -> SettingsFormData) {
        form = form?.let(transform)
    }

    // Dirty-guard ухода с экрана (web useDirtyFormGuard).
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun guard(action: () -> Unit) {
        if (dirty) pendingAction = action else action()
    }
    BackHandler { guard(onBack) }

    // ---------- Выход из подключения (logout) ----------
    var showLogoutConfirm by remember { mutableStateOf(false) }

    // ---------- Сброс сессий ----------
    suspend fun doResetSessions() {
        resetting = true
        runCatching { viewModel.resetAllSessions() }
            .onSuccess { res ->
                toast(if (res.ok) "Сброшено сессий: ${res.sessions}" else "Сброс не выполнен")
                refreshSessions()
            }
            .onFailure { toast(describeError(it)) }
        resetting = false
    }

    val busyCount = sessions?.active?.size ?: 0

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Настройки системы", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { guard(onBack) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                actions = {
                    Button(
                        onClick = { scope.launch { save() } },
                        enabled = dirty && draft?.errors.isNullOrEmpty() && !saving,
                        modifier = Modifier.padding(end = 8.dp),
                    ) {
                        Text(if (saving) "Сохранение…" else "Сохранить")
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            when {
                frm == null && loadError != null -> Column(Modifier.fillMaxSize()) {
                    // Ошибка загрузки вытесняла секцию «Подключение» — logout становился
                    // недостижим ровно в сценарии «сервер пропал» (ревью 19 дек, B-M2).
                    // Теперь кнопка «Выйти» есть и здесь.
                    Box(Modifier.weight(1f)) { LoadErrorPane(loadError!!) { retryTick++ } }
                    OutlinedButton(
                        onClick = { guard { showLogoutConfirm = true } },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                    ) {
                        Icon(Icons.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Выйти из подключения")
                    }
                }
                frm == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                else -> SettingsContent(
                    form = frm,
                    errors = draft?.errors ?: emptyMap(),
                    busyCount = busyCount,
                    resetting = resetting,
                    sessions = sessions,
                    contextName = ::contextName,
                    agentName = ::agentName,
                    models = models,
                    modelsLoading = modelsLoading,
                    modelsStale = modelsStale,
                    onFormChange = ::setForm,
                    onRefreshSessions = { scope.launch { refreshSessions() } },
                    onResetRequest = { showResetConfirm = true },
                    onLogoutRequest = { guard { showLogoutConfirm = true } },
                )
            }
        }
    }

    // Confirm выхода из подключения: последствия + возврат на экран подключения.
    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = { Text("Выйти из подключения?") },
            text = {
                Text(
                    "Сохранённые адрес сервера и токен будут удалены с устройства — " +
                        "появится экран подключения.\n\n" +
                        "История чатов останется на сервере.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showLogoutConfirm = false
                    onLogout()
                }) {
                    Text("Выйти", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) { Text("Отмена") }
            },
        )
    }

    // Confirm «Есть несохранённые изменения» (уход с экрана при dirty).
    pendingAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            title = { Text("Несохранённые изменения") },
            text = { Text("Есть несохранённые изменения.\nПродолжить?") },
            confirmButton = {
                TextButton(onClick = { pendingAction = null; action() }) { Text("Уйти") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) { Text("Отмена") }
            },
        )
    }

    // Confirm сброса сессий: последствия + список активных цепочек (web resetSessions confirm).
    if (showResetConfirm) {
        val active = sessions?.active.orEmpty()
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Сбросить все сессии агентов?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Последствия:\n" +
                            "• Закроются ВСЕ в-памяти сессии всех чатов.\n" +
                            "• При следующем сообщении история перечитается из файлов — всё, что модель знала, но не записала в чат, будет потеряно для неё.\n" +
                            "• Навыки контекстов будут переданы агентам заново.\n\n" +
                            "Сама история чатов на диске не меняется.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (active.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Активные цепочки:", style = MaterialTheme.typography.labelLarge)
                        active.forEach { a ->
                            Text(
                                text = "• ${contextName(a.ctxId)} · ${agentName(a.agentId)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showResetConfirm = false
                    scope.launch { doResetSessions() }
                }) {
                    Text(if (busyCount > 0) "Всё равно сбросить" else "Сбросить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("Отмена") }
            },
        )
    }
}

// ---------- Контент ----------

@Composable
private fun SettingsContent(
    form: SettingsFormData,
    errors: Map<String, String>,
    busyCount: Int,
    resetting: Boolean,
    sessions: SessionsState?,
    contextName: (String) -> String,
    agentName: (String) -> String,
    models: List<String>,
    modelsLoading: Boolean,
    modelsStale: Boolean,
    onFormChange: ((SettingsFormData) -> SettingsFormData) -> Unit,
    onRefreshSessions: () -> Unit,
    onResetRequest: () -> Unit,
    onLogoutRequest: () -> Unit,
) {
    val semantic = LocalSemanticColors.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // ---------- Сессии агентов ----------
        SettingsSectionHeader("Сессии")
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (sessions == null) {
                Text("Загрузка статуса сессий…", style = MaterialTheme.typography.bodyMedium)
            } else if (busyCount > 0) {
                Text(
                    text = "Активных цепочек: $busyCount. Сброс станет доступен, когда все агенты завершат работу.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = semantic.warn,
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    sessions.active.forEach { a ->
                        Text(
                            text = "• ${contextName(a.ctxId)} · ${agentName(a.agentId)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Text("Все агенты свободны.", style = MaterialTheme.typography.bodyMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onResetRequest,
                    enabled = busyCount == 0 && !resetting,
                ) {
                    // material3 1.4.0: иконка кнопки — через RowScope-контент (leadingIcon нет).
                    Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (resetting) "Сброс…" else "Сбросить сессии")
                }
                OutlinedButton(onClick = onRefreshSessions, enabled = !resetting) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Обновить")
                }
            }
        }

        // ---------- Модель ИИ ----------
        ModelSection(
            form = form,
            models = models,
            modelsLoading = modelsLoading,
            modelsStale = modelsStale,
            onFormChange = onFormChange,
        )

        // ---------- Порт сервера ----------
        SettingsSectionHeader("Порт")
        LabeledNumberField(
            label = "Порт сервера",
            help = "Изменение порта требует перезапуск сервера.",
            value = form.portText,
            error = errors["port"],
            onValueChange = { v -> onFormChange { it.copy(portText = v) } },
        )

        // ---------- Провайдеры ----------
        ProvidersSection(form = form, onFormChange = onFormChange)

        // ---------- Токен доступа ----------
        SettingsSectionHeader("Токен доступа")
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SecretTextField(
                value = form.authToken,
                placeholder = if (!form.authToken.isNullOrEmpty() && form.authToken.trim() == MASKED_SECRET) "$MASKED_SECRET — токен сохранён" else "authToken",
                savedNote = form.authToken.trim() == MASKED_SECRET,
                onValueChange = { v -> onFormChange { it.copy(authToken = v) } },
            )
            Text(
                text = "Минимум 8 символов. Пустое значение — токен будет очищен. " +
                    "«$MASKED_SECRET» без изменения означает «оставить текущий токен».",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // ---------- Ограничения ----------
        SettingsSectionHeader("Ограничения")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LabeledNumberField(
                label = "Макс. передач в цепочке",
                help = "Защита от бесконечных циклов.",
                value = form.maxHandoffsText,
                error = errors["maxHandoffs"],
                onValueChange = { v -> onFormChange { it.copy(maxHandoffsText = v) } },
                modifier = Modifier.weight(1f),
            )
            LabeledNumberField(
                label = "Макс. авто-восстановлений",
                help = "Сколько раз система чинит прерванную цепочку.",
                value = form.maxRecoveriesText,
                error = errors["maxRecoveries"],
                onValueChange = { v -> onFormChange { it.copy(maxRecoveriesText = v) } },
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LabeledNumberField(
                label = "Таймаут зависшей сессии (сек)",
                help = "Нет событий дольше — сессия прерывается.",
                value = form.stallSecondsText,
                error = errors["stallTimeoutMs"],
                onValueChange = { v -> onFormChange { it.copy(stallSecondsText = v) } },
                modifier = Modifier.weight(1f),
            )
            LabeledNumberField(
                label = "Макс. размер файла (МБ)",
                help = "Ограничение на загрузку файлов.",
                value = form.maxUploadMbText,
                error = errors["maxUploadSizeMb"],
                onValueChange = { v -> onFormChange { it.copy(maxUploadMbText = v) } },
                modifier = Modifier.weight(1f),
            )
        }

        // ---------- Режим восстановления ----------
        SectionField(
            label = "Режим восстановления цепочки",
            help = "Что делать, если агент завершил ход, не передав диалог дальше.",
        ) {
            EnumDropdown(
                options = SettingsDefaults.RECOVERY_MODES,
                selected = form.recoveryMode,
                labelOf = { mode ->
                    when (mode) {
                        SettingsDefaults.RECOVERY_MODE_ROUTER -> "Агент-маршрутизатор (chain-router)"
                        else -> "Автопроверка оркестратором"
                    }
                },
                onSelect = { mode -> onFormChange { it.copy(recoveryMode = mode) } },
            )
        }

        // ---------- Подключение (logout) ----------
        SettingsSectionHeader("Подключение")
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Адрес сервера и токен хранятся в настройках приложения на этом устройстве.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(
                onClick = onLogoutRequest,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = semantic.error),
            ) {
                Icon(Icons.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Выйти")
            }
        }

        // ---------- Примечание ----------
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp).padding(top = 2.dp),
            )
            Text(
                text = "Ограничения применяются после рестарта сервера. Модель и провайдеры — для новых сессий.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------- Секция «Модель» ----------

@Composable
private fun ModelSection(
    form: SettingsFormData,
    models: List<String>,
    modelsLoading: Boolean,
    modelsStale: Boolean,
    onFormChange: ((SettingsFormData) -> SettingsFormData) -> Unit,
) {
    val semantic = LocalSemanticColors.current
    val providerIds = form.providers.map { it.id.trim() }.filter { it.isNotEmpty() }
    // Значение модели в дропдауне — суффикс после «provider/».
    val modelValue = form.model
    val currentSuffix = if (modelValue.contains('/')) modelValue.substringAfter('/') else modelValue

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSectionHeader("Модель", padded = false)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EnumDropdown(
                options = providerIds.ifEmpty { listOf(form.selectedProviderId).filter { it.isNotBlank() } },
                selected = form.selectedProviderId,
                labelOf = { it },
                onSelect = { pid ->
                    // Смена провайдера очищает модель (web onChange: set("model", "")).
                    onFormChange { it.copy(selectedProviderId = pid, model = "") }
                },
                modifier = Modifier.widthIn(min = 140.dp, max = 200.dp),
            )
            ModelDropdown(
                models = models,
                loading = modelsLoading,
                currentSuffix = currentSuffix,
                providerId = form.selectedProviderId,
                onSelect = { name ->
                    onFormChange { it.copy(model = if (name.isEmpty()) "" else "${it.selectedProviderId}/$name") }
                },
                modifier = Modifier.weight(1f),
            )
        }
        if (modelsStale) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = null,
                    tint = semantic.warn,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Провайдер недоступен — показан кеш моделей.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.warn,
                )
            }
        }
        if (modelValue.isNotEmpty()) {
            Text(
                text = "Текущая: $modelValue",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------- Секция «Провайдеры» ----------

@Composable
private fun ProvidersSection(
    form: SettingsFormData,
    onFormChange: ((SettingsFormData) -> SettingsFormData) -> Unit,
) {
    // Удаление провайдера — через подтверждение и из заголовка карточки-секции, чтобы поля
    // ввода не сдвигались (фидбек владельца 18 дек: ✕ инлайн резал поле id, а Card-фон
    // выпирал из тёмной палитры). Секция провайдера — плоский grouped-list как остальные.
    var pendingDeleteIndex by remember { mutableStateOf<Int?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSectionHeader("Провайдеры")
        if (form.providers.isEmpty()) {
            Text(
                text = "Провайдеры не настроены.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        form.providers.forEachIndexed { index, entry ->
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Провайдер ${index + 1}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { pendingDeleteIndex = index }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "Удалить провайдера ${entry.id}",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                OutlinedTextField(
                    value = entry.id,
                    onValueChange = { v -> updateProviderEntry(onFormChange, index) { it.copy(id = v) } },
                    singleLine = true,
                    placeholder = { Text("id (например eac-mac-ai)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = entry.url,
                    onValueChange = { v -> updateProviderEntry(onFormChange, index) { it.copy(url = v) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    placeholder = { Text("URL (например http://localhost:44221)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                SecretTextField(
                    value = entry.apiKey,
                    placeholder = if (entry.apiKey.trim() == MASKED_SECRET) "$MASKED_SECRET — ключ сохранён" else "API key",
                    savedNote = entry.apiKey.trim() == MASKED_SECRET,
                    onValueChange = { v -> updateProviderEntry(onFormChange, index) { it.copy(apiKey = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        OutlinedButton(
            onClick = {
                onFormChange { it.copy(providers = it.providers + SettingsProviderEntry()) }
            },
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Добавить провайдера")
        }

        // Подтверждение удаления (деструктивное действие без Undo).
        pendingDeleteIndex?.let { idx ->
            val targetId = form.providers.getOrNull(idx)?.id.orEmpty()
            AlertDialog(
                onDismissRequest = { pendingDeleteIndex = null },
                title = { Text("Удалить провайдера?") },
                text = { Text("Провайдер «$targetId» будет удалён из списка. Изменение применится на сервере при сохранении.") },
                confirmButton = {
                    TextButton(onClick = {
                        onFormChange { f -> f.copy(providers = f.providers.filterIndexed { i, _ -> i != idx }) }
                        pendingDeleteIndex = null
                    }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDeleteIndex = null }) { Text("Отмена") }
                },
            )
        }
    }
}

private fun updateProviderEntry(
    onFormChange: ((SettingsFormData) -> SettingsFormData) -> Unit,
    index: Int,
    transform: (SettingsProviderEntry) -> SettingsProviderEntry,
) {
    onFormChange { f ->
        f.copy(providers = f.providers.mapIndexed { i, e -> if (i == index) transform(e) else e })
    }
}

// ---------- Переиспользуемые поля ----------

/** Заголовок секции grouped-list (§C/A4): labelMedium + onSurfaceVariant. */
@Composable
private fun SettingsSectionHeader(title: String, padded: Boolean = true) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = if (padded) {
            Modifier.padding(top = 8.dp, bottom = 4.dp)
        } else {
            Modifier.padding(bottom = 4.dp)
        },
    )
}

/** Секция формы: подпись + help-текст + контент. */
@Composable
private fun SectionField(
    label: String,
    help: String? = null,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!help.isNullOrBlank()) {
            Text(
                text = help,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        content()
    }
}

/** Числовое поле с подписью/help/ошибкой валидации (NumberKeyboard).
 * Заголовок — одна строка с ellipsis (не переносится), описание — максимум две
 * строки с ellipsis (фидбек владельца 18 дек, секция «Ограничения»). */
@Composable
private fun LabeledNumberField(
    label: String,
    help: String?,
    value: String,
    error: String?,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (help != null) {
            Text(
                text = help,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = error != null,
            supportingText = error?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Masked-ввод секрета (API-ключ/authToken): PasswordVisualTransformation + 👁 show/hide (web ApiKeyInput).
 * (В M3 2026.02 VisualTransformation устарел в пользу BasicSecureTextField — оставлен явно
 * указанный в ТЗ PasswordVisualTransformation; подавление точечное.) */
@Suppress("DEPRECATION")
@Composable
private fun SecretTextField(
    value: String,
    placeholder: String,
    savedNote: Boolean,
    onValueChange: (String) -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                placeholder = { Text(placeholder) },
                trailingIcon = {
                    IconButton(onClick = { shown = !shown }) {
                        Icon(
                            if (shown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (shown) "Скрыть" else "Показать",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                },
                modifier = Modifier.weight(1f),
            )
        }
        if (savedNote) {
            Text(
                text = "Значение сохранено на сервере: «$MASKED_SECRET» отправится как есть, существующий ключ не перезапишется.",
                style = MaterialTheme.typography.labelSmall,
                color = LocalSemanticColors.current.run,
            )
        }
    }
}

/** Дропдаун-селект из фиксированного списка (провайдеры/режим восстановления). */
@Composable
private fun <T> EnumDropdown(
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(text = labelOf(selected), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(labelOf(option), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = { expanded = false; onSelect(option) },
                )
            }
        }
    }
}

/** Дропдаун выбора модели провайдера (зеркало select с «Загрузка…/Недоступно»). */
@Composable
private fun ModelDropdown(
    models: List<String>,
    loading: Boolean,
    currentSuffix: String,
    providerId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val enabled = !loading && models.isNotEmpty()
    val display = currentSuffix.ifEmpty { "Выберите модель" }
    Box(modifier) {
        OutlinedButton(
            onClick = { if (enabled) expanded = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (loading) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.5.dp)
                    Text("Загрузка…", maxLines = 1)
                }
            } else {
                Text(display, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            // Пустой вариант — сброс модели (web <option value="">).
            DropdownMenuItem(text = { Text("— без модели —") }, onClick = { expanded = false; onSelect("") })
            models.forEach { m ->
                DropdownMenuItem(
                    text = { Text(m, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = { expanded = false; onSelect(m) },
                )
            }
        }
    }
}

/** Ошибка загрузки конфига + повтор (как loadError-панель в SkillsScreen). */
@Composable
private fun LoadErrorPane(error: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onRetry) { Text("Повторить") }
    }
}
