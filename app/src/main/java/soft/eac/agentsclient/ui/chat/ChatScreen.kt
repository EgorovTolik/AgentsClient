package soft.eac.agentsclient.ui.chat

import android.Manifest
import android.content.ClipData
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.media.GallerySaver
import soft.eac.agentsclient.data.model.Handoff
import soft.eac.agentsclient.data.model.Plan
import soft.eac.agentsclient.data.net.AuthTokenHolder
import soft.eac.agentsclient.data.net.FileTooLargeException
import soft.eac.agentsclient.data.net.RestClient
import soft.eac.agentsclient.data.net.TEXT_PREVIEW_MAX_DOWNLOAD_BYTES
import soft.eac.agentsclient.data.net.describeError
import soft.eac.agentsclient.data.net.galleryImageTarget
import soft.eac.agentsclient.data.repo.DECISION_TEXTS
import soft.eac.agentsclient.data.repo.PlanUtils
import soft.eac.agentsclient.data.repo.RecoveryEntry
import soft.eac.agentsclient.data.repo.RecoveryEventType
import soft.eac.agentsclient.domain.AppViewModel
import soft.eac.agentsclient.domain.Attachment
import soft.eac.agentsclient.domain.SentState
import soft.eac.agentsclient.domain.WsConnState
import soft.eac.agentsclient.ui.chat.rows.ChatListItem
import soft.eac.agentsclient.ui.chat.rows.ChatRow
import soft.eac.agentsclient.ui.chat.rows.ServerFileType
import soft.eac.agentsclient.ui.chat.rows.buildChatListItems
import soft.eac.agentsclient.ui.chat.rows.buildChatRows
import soft.eac.agentsclient.ui.chat.rows.classifyServerFile
import soft.eac.agentsclient.ui.chat.rows.isServerFileUrl
import soft.eac.agentsclient.ui.files.ServerFileViewer
import soft.eac.agentsclient.ui.plans.PlanEditorModal
import soft.eac.agentsclient.ui.theme.LocalSemanticColors

/**
 * Экран чата (R2 §C.2 — messenger-паттерны): SmallTopAppBar с Menu-иконкой drawer,
 * assist-chip плана «done/total» с иконкой Description, BadgedBox восстановлений
 * (Restore → модалка истории), icon-кнопка Stop при running + subtitle «агент работает…»
 * и тонкий LinearProgressIndicator под баром; лента с date-separator-чипами дней
 * (buildChatListItems); long-press по строке → M3-меню (Копировать / Удалить историю)
 * вместо permanent ⋮; scroll-to-bottom — SmallFAB у правого нижнего угла над input-баром
 * (баннеры handoff/chain_waiting — sticky-зоной ВЫШЕ FAB); empty-state с Forum-иконкой
 * и кнопкой «Новый чат». Панель [InputArea], snackbar-тосты (ошибки WS — глобальный
 * overlay в AppRoot). ☰ открывает drawer (owner — [soft.eac.agentsclient.ui.AppRoot]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: AppViewModel,
    modifier: Modifier = Modifier,
    /** ☰ в топбаре: открыть navigation-drawer (владелец — AppRoot). */
    onMenuClick: () -> Unit = {},
) {
    val activeCtx by viewModel.activeCtx.collectAsStateWithLifecycle()
    val activeCtxId by viewModel.activeCtxId.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val agents by viewModel.agents.collectAsStateWithLifecycle()
    val runnings by viewModel.runnings.collectAsStateWithLifecycle()
    val waitingAgents by viewModel.waitingAgents.collectAsStateWithLifecycle()
    val pendingHandoff by viewModel.pendingHandoff.collectAsStateWithLifecycle()
    val recoveryCounts by viewModel.recoveryCounts.collectAsStateWithLifecycle()
    val recoveryHistories by viewModel.recoveryHistories.collectAsStateWithLifecycle()
    val plans by viewModel.plans.collectAsStateWithLifecycle()
    val sentState by viewModel.sentState.collectAsStateWithLifecycle()
    val skills by viewModel.skills.collectAsStateWithLifecycle()
    val appliedSkills by viewModel.appliedSkills.collectAsStateWithLifecycle()
    val connection by viewModel.connection.collectAsStateWithLifecycle()

    val listState = rememberLazyListState()
    val listScope = rememberCoroutineScope()
    var inputText by rememberSaveable { mutableStateOf("") }
    // Вложения не сериализуем (base64 большой) — живёт до перезапуска активити.
    var attachments by remember { mutableStateOf<List<Attachment>>(emptyList()) }

    // Строки рендера + date-чипы смен дня (web ChatCore: day separators).
    val rows = remember(messages) { buildChatRows(messages) }
    val listItems = remember(rows, messages) {
        buildChatListItems(rows, timestampOf = { row -> messages.getOrNull(row.msgIndex)?.ts ?: 0L })
    }
    val snackbarHostState = remember { SnackbarHostState() }
    // Индекс raw-сообщения для confirm-dialog truncate_history (null — диалог закрыт).
    var truncateTarget by remember { mutableStateOf<Int?>(null) }
    // Модалка истории восстановлений цепочки (BadgedBox Restore в топбаре).
    var showRecoveryHistory by remember { mutableStateOf(false) }
    // Модалка редактора плана (assist-chip плана в топбаре; PlanEditorModal.tsx).
    var showPlanEditor by remember { mutableStateOf(false) }
    // URL картинки для детального просмотра поверх чата (ImageViewer — lightbox;
    // открывает тап по инлайн-картинке через LocalChatImageTap).
    // rememberSaveable: поворот экрана при открытом lightbox не закрывает просмотр
    // (ревью 19 дек, A-7).
    var viewerUrl by rememberSaveable { mutableStateOf<String?>(null) }
    // URL файла сервера для оверлейного просмотра (фича владельца 19 дек: файлы по
    // ссылкам чата): тап по текстовой markdown-ссылке /api/files?… (TEXT/OTHER).
    // IMAGE маршрутизируется в viewerUrl (lightbox) — см. LocalServerFileOpen ниже.
    var serverFileUrl by rememberSaveable { mutableStateOf<String?>(null) }
    // Downloader для ServerFileViewer: RestClient поверх AuthTokenHolder (токен/origin
    // держит MainActivity актуальными, включая bootstrap-ротацию — тот же источник,
    // что и Coil-интерцептор картинок). AppViewModel.api приватен, AppRoot вне зоны
    // задачи, поэтому отдельный клиент здесь (lazy: OkHttpClient не создаём,
    // пока пользователь вообще открыл файл по ссылке); onUnauthorized не подключён —
    // 401 покажет Error-состояние viewer'а с «Повторить» (инвалидация токена живёт в WS/reauth-слое).
    val filesRest by remember { lazy { RestClient(
        baseUrlProvider = { AuthTokenHolder.serverOrigin?.toString().orEmpty() },
        tokenProvider = { AuthTokenHolder.token.ifBlank { null } },
    ) } }

    // Сохранение картинки lightbox в системную галерею (фича владельца 19 дек):
    // кнопка Download в ImageViewer → скачивание через тот же filesRest (X-Token,
    // origin-guard) → MediaStore. Состояние показывает viewer (индикатор/подпись).
    val galleryContext = LocalContext.current
    var gallerySaveUi by remember { mutableStateOf<GallerySaveUi>(GallerySaveUi.Idle) }
    // URL на повторный запуск после выдачи пермиссии WRITE_EXTERNAL_STORAGE (API 28).
    var galleryRetryUrl by remember { mutableStateOf<String?>(null) }

    fun runGallerySave(url: String) {
        listScope.launch {
            gallerySaveUi = GallerySaveUi.Saving
            try {
                val file = filesRest.downloadFile(url)
                val target = galleryImageTarget(file.filename)
                GallerySaver.saveImageToGallery(galleryContext, file.bytes, target.filename, target.mimeType)
                gallerySaveUi = GallerySaveUi.Saved
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Сеть/большой файл — человекочитаемый текст в оверлей viewer'а.
                gallerySaveUi = GallerySaveUi.Error(
                    if (e is FileTooLargeException) {
                        "Изображение слишком большое для сохранения в галерею"
                    } else {
                        describeError(e)
                    },
                )
            }
        }
    }

    // API 28: прямая запись в Pictures требует runtime-пермиссию (API 29+ — scoped storage).
    val galleryPermissionLauncher = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        val retryUrl = galleryRetryUrl
        galleryRetryUrl = null
        if (!granted) {
            // Пермиссия отклонена — сообщение в оверлей viewer'а (retryUrl уже сброшен).
            gallerySaveUi = GallerySaveUi.Error("Нет разрешения на запись в галерею")
        } else if (retryUrl != null) {
            runGallerySave(retryUrl)
        }
        // granted && retryUrl == null — повторять нечего, просто сброс состояния.
    }

    /** Открыть lightbox с сбросом состояния прошлого сохранения (подпись не «залипает»). */
    fun openImageViewer(url: String) {
        gallerySaveUi = GallerySaveUi.Idle
        viewerUrl = url
    }

    val nameOf: (String?) -> String = { id ->
        agents.firstOrNull { it.id == id }?.name ?: (id ?: "—")
    }
    val runningAgentId = activeCtxId?.let { runnings[it] }
    val recoveryCount = activeCtxId?.let { recoveryCounts[it] } ?: 0
    val chainWaitingAgentId = activeCtxId?.let { waitingAgents[it] }
    // Активный план контекста (PlansRepo); чип рендерится только при наличии шагов —
    // условие `planProgress &&` в ChatHeader.tsx (planProgressOf == null без шагов).
    val activePlan: Plan? = activeCtxId?.let { plans[it] }
    val planProgress = activePlan?.let { PlanUtils.planProgressOf(it) }

    // Тосты композера (offline/evictedOlder/watchdog) + уведомления агента → Snackbar.
    // Ошибки WS (store.errors) здесь НЕ показываются: с WP-5.2 их ловит глобальный
    // error-overlay в AppRoot (web useErrorOverlay) — иначе дублирование тост+оверлей.
    // Sticky-уведомления — без таймера, до тапа по «OK» (web notify(text, { sticky })).
    LaunchedEffect(Unit) {
        coroutineScope {
            launch { viewModel.notices.collect { snackbarHostState.showSnackbar(it) } }
            launch {
                viewModel.notifications.collect { n ->
                    if (n.sticky) {
                        snackbarHostState.showSnackbar(
                            message = n.text,
                            actionLabel = "OK",
                            duration = SnackbarDuration.Indefinite,
                        )
                    } else {
                        snackbarHostState.showSnackbar(n.text)
                    }
                }
            }
        }
    }

    // «У дна» с порогом 60dp — авто-скролл и scroll-to-bottom FAB.
    val bottomThresholdPx = with(LocalDensity.current) { 60.dp.toPx() }
    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            if (info.totalItemsCount == 0) {
                true
            } else {
                val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
                !listState.canScrollForward ||
                    (last.index == info.totalItemsCount - 1 &&
                        info.viewportEndOffset - (last.offset + last.size) <= bottomThresholdPx)
            }
        }
    }

    // Авто-скролл К НОВОМУ СООБЩЕНИЮ вне зависимости от АВТОРА (пользователь/агент)
    // (фидбек владельца 19 дек): ключ по числу строк срабатывает и на эхо собственного
    // отправления, и на входящие ответы агента.
    // Компромисс ревью 19 дек (A-4): безусловно прыгаем только когда новая строка —
    // user/assistant; системные pill'ы (handoff и т.п.) при промотанной истории НЕ
    // выдёргивают читающего к низу (для них работает доводка по isNearBottom ниже).
    // Индекс — в listItems (строки + date-чипы дней), а не в rows: чип дня смещает
    // позицию последней строки, и скролл попадал на «предпоследний» элемент
    // (фидбек владельца 19 дек — кнопка «скролл вниз»). Все три call-site ниже.
    // Последняя строка — полноценное сообщение (user/assistant/thinking)?
    val lastRowIsMessage = remember(rows) {
        when (rows.lastOrNull()) {
            is ChatRow.UserRow, is ChatRow.AssistantRow, is ChatRow.ThinkingGroup -> true
            else -> false
        }
    }
    // Условие «дописать вниз»: новая строка — сообщение ИЛИ пользователь уже у дна
    // (ревью правок, N-P1): иначе pill'ы (handoff/system) у дна оставляли новую строку
    // за пределами экрана — tailLen для не-сообщений не меняется и доводка не срабатывает.
    //
    // Открытие/переключение чата — прыжок сразу к хвосту БЕЗ анимации (фидбек владельца
    // 19 дек): полёт сквозь длинную историю выглядит как «полоса прокрутки». Флаг сбрасывается
    // на первой дописанной волне строк после смены activeCtxId; все остальные дорисовки
    // (новое сообщение, рост стрима, FAB) остаются анимированными.
    var openJumpPending by remember(activeCtxId) { mutableStateOf(true) }
    LaunchedEffect(rows.size) {
        if (listItems.isNotEmpty() && (lastRowIsMessage || isNearBottom)) {
            if (openJumpPending) {
                openJumpPending = false
                listState.scrollToItem(listItems.lastIndex)
            } else {
                listState.animateScrollToItem(listItems.lastIndex)
            }
        }
    }

    // Рост внутри последнего сообщения (стриминг delta/thinking) — доводим только если
    // пользователь у дна, чтобы не выдёргивать читающего историю прокрутки.
    val tailLen = remember(messages) {
        messages.lastOrNull()?.let { it.text.length + (it.thinking?.length ?: 0) } ?: 0
    }
    LaunchedEffect(tailLen, isNearBottom) {
        if (isNearBottom && listItems.isNotEmpty()) {
            listState.animateScrollToItem(listItems.lastIndex)
        }
    }

    val clipboard = LocalClipboard.current

    suspend fun copyRowText(row: ChatRow) {
        val text = when (row) {
            is ChatRow.UserRow -> row.msg.text
            is ChatRow.AssistantRow -> row.msg.text
            is ChatRow.ThinkingGroup -> row.entries.joinToString("\n\n") { it.thinkingText }
            is ChatRow.SystemPill -> row.text
        }
        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, text)))
    }

    fun toast(message: String) {
        listScope.launch { snackbarHostState.showSnackbar(message) }
    }

    // Тап по картинке в markdown-пузырях → детальный просмотр (MarkdownText-трансформер
    // читает этот local и вешает clickable на ImageData.modifier). Плюс перехват
    // текстовых ссылок /api/files?… (фича владельца 19 дек): classify ВЫПОЛНЯЕТСЯ В КАЛБЭКЕ
    // ДО открытия — IMAGE идёт в тот же lightbox (никакой двойной загрузки байтов,
    // ImageViewer не трогаем), TEXT/OTHER — в ServerFileViewer-оверлей.
    CompositionLocalProvider(
        LocalChatImageTap provides { url -> openImageViewer(url) },
        LocalServerFileOpen provides { url ->
            if (classifyServerFile(url) == ServerFileType.IMAGE) {
                openImageViewer(url)
            } else {
                serverFileUrl = url
            }
        },
    ) {

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            Column {
                // В разрешённом material3 BOM 2026.02 однострочный вариант — сам `TopAppBar`
                // (Small-варианты из M2-именования в билде отсутствуют; SmallTopAppBar нет).
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                    navigationIcon = {
                        // ☰ — navigation-drawer со списком контекстов (владелец — AppRoot).
                        IconButton(onClick = onMenuClick) {
                            Icon(Icons.Filled.Menu, contentDescription = "Список контекстов")
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = activeCtx?.name ?: "Чат не выбран",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            runningAgentId?.let { agentId ->
                                RunningIndicator(agentName = nameOf(agentId))
                            }
                        }
                    },
                    actions = {
                        if (activePlan != null && planProgress != null) {
                            // Компактный assist-chip плана «done/total» (R2 §C.2-1).
                            AssistChip(
                                onClick = { showPlanEditor = true },
                                label = { Text("${planProgress.done}/${planProgress.total}") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.Description,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                modifier = Modifier.padding(end = 4.dp),
                            )
                        }
                        if (recoveryCount > 0) {
                            // Restore-бейдж кликабелен → модалка истории восстановлений.
                            BadgedBox(
                                badge = { Badge { Text("$recoveryCount") } },
                            ) {
                                IconButton(onClick = { showRecoveryHistory = true }) {
                                    Icon(Icons.Filled.Restore, contentDescription = "История восстановлений")
                                }
                            }
                        }
                        if (runningAgentId != null) {
                            TooltipBox(
                                positionProvider = TooltipDefaults.rememberTooltipPositionProvider(),
                                tooltip = { PlainTooltip { Text("Остановить запуск") } },
                                state = rememberTooltipState(),
                            ) {
                                IconButton(
                                    onClick = viewModel::abortCurrentRun,
                                ) {
                                    Icon(
                                        Icons.Rounded.Stop,
                                        contentDescription = "Остановить запуск",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    },
                )
                // Тонкий running-индикатор под баром (§C.2-1: subtitle + linear progress).
                if (runningAgentId != null) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                    )
                }
            }
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                // Инсеты НЕ применяем здесь: область NavHost уже поднята imePadding'ом
                // AppRoot, а NavigationBar сидит под низом экрана.
                // Собственные ime/nav-паддинги вычитали бы inset дважды от разных баз
                // («поле высоко» + пустая полоса — фидбек владельца 19 дек).
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp),
                ) {
                    // Полоса «Офлайн» (фидбек владельца 19 дек): сервер недоступен — данные
                    // на экране из локального кэша ([AppDataCache]). Видна и при пустом кэше.
                    if (connection == WsConnState.DISCONNECTED) {
                        Text(
                            text = "Офлайн — данные из локального кэша",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        )
                    }
                    InputArea(
                        input = inputText,
                        onInputChange = { inputText = it },
                        attachments = attachments,
                        onAddAttachments = { attachments = attachments + it },
                        onRemoveAttachment = { i -> attachments = attachments.toMutableList().also { it.removeAt(i) } },
                        sentPending = sentState == SentState.SENT_PENDING,
                        enabled = activeCtxId != null,
                        skills = skills,
                        appliedSkills = appliedSkills,
                        onApplySkills = { ids -> viewModel.applySkills(ids) },
                        skillsEnabled = connection == WsConnState.CONNECTED,
                        onSend = {
                            // Чистим поле/вложения только если сообщение реально dispatch'нуто (guard VM).
                            if (viewModel.sendText(inputText, attachments)) {
                                inputText = ""
                                attachments = emptyList()
                            }
                        },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(listItems) { item ->
                    when (item) {
                        is ChatListItem.DateChip -> DateSeparatorChip(item.label)
                        is ChatListItem.RowItem -> ChatRowItem(
                            row = item.row,
                            agentName = nameOf,
                            onToast = ::toast,
                            onCopy = { listScope.launch { copyRowText(item.row) } },
                            onTruncate = { truncateTarget = item.row.msgIndex },
                        )
                    }
                }
            }

            if (messages.isEmpty() && activeCtxId != null) {
                // Empty-state (§C.2-8): иконка + заголовок + подсказка + «Новый чат».
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Forum,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(64.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    // textAlign — выравнивание самого ТЕКСТА (перенесённые строки по
                    // центру), а не только контейнера Column (фидбек владельца 19 дек).
                    Text(
                        text = "Начните диалог",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Выберите контекст слева или создайте новый",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = viewModel::createChat) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Новый чат")
                    }
                }
            }

            // Баннеры поверх контента (handoff pending — amber; chain_waiting — sky):
            // sticky-зона ВЫШЕ scroll-to-bottom FAB (bottom-padding обходит FAB).
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .padding(bottom = 72.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                pendingHandoff?.let { handoff ->
                    HandoffPendingBanner(
                        handoff = handoff,
                        nameOf = nameOf,
                        onCancel = {
                            viewModel.cancelPendingHandoff()
                            toast("Передача отменяется")
                        },
                    )
                }
                chainWaitingAgentId?.let { agentId ->
                    ChainWaitingBanner(agentName = nameOf(agentId))
                }
            }

            // Scroll-to-bottom FAB (§C.2-5): правый нижний угол НАД input-баром,
            // появление/скрытие — scale+fade+slide motion.
            AnimatedVisibility(
                visible = !isNearBottom && rows.isNotEmpty(),
                enter = fadeIn(tween(150)) + scaleIn(tween(150)) + slideInVertically(tween(150)) { it / 2 },
                exit = fadeOut(tween(120)) + scaleOut(tween(120)) + slideOutVertically(tween(120)) { it / 2 },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 16.dp),
            ) {
                SmallFloatingActionButton(
                    onClick = {
                        // Мгновенно, без прокрутки-анимации: пользователь просит «прыжок»
                        // к последнему сообщению по кнопке (фидбек владельца 19 дек).
                        listScope.launch { listState.scrollToItem(listItems.lastIndex) }
                    },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Icon(Icons.Filled.ArrowDownward, contentDescription = "К последнему сообщению")
                }
            }
        }
    }
    } // CompositionLocalProvider(LocalChatImageTap)

    // Детальный просмотр изображения поверх чата (фидбек владельца 19 дек; web-аналог —
    // lightbox в App.tsx): отдельный контейнер поверх, зум/панорама жестами.
    // Кнопка «Сохранить в галерею» — только для серверных ссылок (isServerFileUrl:
    // токен-гейт паритет, чужие хосты не сохраняем).
    viewerUrl?.let { url ->
        val canSaveGallery = isServerFileUrl(url, LocalServerBaseUrl.current)
        ImageViewer(
            url = url,
            onClose = {
                viewerUrl = null
                gallerySaveUi = GallerySaveUi.Idle
            },
            canSave = canSaveGallery,
            onSave = if (canSaveGallery) {
                {
                    val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                        ContextCompat.checkSelfPermission(
                            galleryContext,
                            Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        ) != PackageManager.PERMISSION_GRANTED
                    if (needsPermission) {
                        galleryRetryUrl = url
                        galleryPermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    } else {
                        runGallerySave(url)
                    }
                }
            } else {
                null
            },
            saveUi = gallerySaveUi,
        )
    }

    // Просмотрщик файлов сервера (TEXT/OTHER ссылки /api/files?…; фича владельца 19 дек).
    serverFileUrl?.let { url ->
        ServerFileViewer(
            url = url,
            onClose = { serverFileUrl = null },
            // TEXT-превью — свой cap (R13 L-1): крупный .log не ложится в кучу целиком,
            // превью всё равно обрезается ~1 МБ символов. OTHER идёт ниже через downloadToFile.
            download = { filesRest.downloadFile(it, maxBytes = TEXT_PREVIEW_MAX_DOWNLOAD_BYTES) },
            // OTHER (apk/архивы — крупные) стримится на диск viewer'а: байты не копятся
            // в куче, OOM на большом APK исключён (задача 19 дек).
            downloadToDisk = { link, target -> filesRest.downloadToFile(link, target) },
        )
    }

    // Модалка истории восстановлений цепочки (клик по Restore-бейджу; RecoveryHistoryModal.tsx).
    if (showRecoveryHistory && activeCtxId != null) {
        RecoveryHistoryDialog(
            entries = recoveryHistories[activeCtxId] ?: emptyList(),
            nameOf = nameOf,
            onDismiss = { showRecoveryHistory = false },
        )
    }

    // Редактор плана (клик по assist-chip'у; PlanEditorModal.tsx). План берётся из состояния —
    // при план_deleted/plan_updated модалка отработает на актуальном снимке.
    if (showPlanEditor) {
        PlanEditorModal(
            plan = activePlan,
            onClose = { showPlanEditor = false },
            onStatusChange = { stepId, status -> viewModel.setStepStatus(stepId, status) },
            onCreateClick = { toast("Создание плана — скоро") },
        )
    }

    // Confirm-dialog «Удалить историю начиная с этого сообщения?» (web ChatComponent handleTruncate).
    truncateTarget?.let { idx ->
        AlertDialog(
            onDismissRequest = { truncateTarget = null },
            title = { Text("Удалить историю?") },
            text = { Text("Удалить историю начиная с этого сообщения? Хвост будет удалён включительно.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.truncateHistory(idx)
                    truncateTarget = null
                }) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { truncateTarget = null }) { Text("Отмена") }
            },
        )
    }
}

// ============ Рендер строк ============

/**
 * Строка чата + long-press M3-меню (§C.2-6): permanent ⋮ убран; долгое нажатие по
 * пузырю открывает меню (Копировать текст / Удалить историю с этой строки — для не-системных),
 * якорь — сама строка. Копирование — системный ClipboardManager через LocalClipboard.
 */
@Composable
private fun ChatRowItem(
    row: ChatRow,
    agentName: (String?) -> String,
    onToast: (String) -> Unit,
    onCopy: () -> Unit,
    onTruncate: () -> Unit,
) {
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {},
                onLongClick = { menuOpen = true },
            ),
    ) {
        MessageRow(row = row, agentName = agentName, onToast = onToast)
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text("Копировать") },
                leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                onClick = { menuOpen = false; onCopy() },
            )
            if (row !is ChatRow.SystemPill) {
                DropdownMenuItem(
                    text = {
                        Text("Удалить историю с этой строки", color = MaterialTheme.colorScheme.error)
                    },
                    leadingIcon = {
                        Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    },
                    onClick = { menuOpen = false; onTruncate() },
                )
            }
        }
    }
}

/** Date-separator-чип дня в ленте (§C.2-4): центрированная пилюля labelSmall. */
@Composable
private fun DateSeparatorChip(label: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(50),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp),
            )
        }
    }
}

/** Emerald-пульс «<агент> работает…» (web: pulse dot при running) — subtitle топбара. */
@Composable
private fun RunningIndicator(agentName: String) {
    val transition = rememberInfiniteTransition(label = "runPulse")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "pulseAlpha",
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .graphicsLayer { this.alpha = alpha }
                .background(LocalSemanticColors.current.run, CircleShape),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "$agentName работает…",
            style = MaterialTheme.typography.labelSmall,
            color = LocalSemanticColors.current.run,
        )
    }
}

/**
 * Amber-баннер подтверждаемой передачи (handoff_pending) с кнопкой отмены.
 * Фон — ПЛОТНЫЙ (warnSolidContainer): полупрозрачный контейнер давал наложение
 * букв через контент под баннером (фидбек владельца 19 дек №7).
 */
@Composable
private fun HandoffPendingBanner(
    handoff: Handoff,
    nameOf: (String?) -> String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sem = LocalSemanticColors.current
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = sem.warnSolidContainer),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "⏳ Передача ${nameOf(handoff.from)} → ${nameOf(handoff.to)}: ${handoff.reason}",
                style = MaterialTheme.typography.bodySmall,
                color = sem.warnOnSolidContainer,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onCancel) {
                Text("✕ Отменить", color = sem.warnOnSolidContainer)
            }
        }
    }
}

/**
 * Модалка истории восстановлений цепочки (зеркало RecoveryHistoryModal.tsx, компактный
 * список вместо таблицы): время + текст события по RecoveryEntry из RecoveryRepo.
 */
@Composable
private fun RecoveryHistoryDialog(
    entries: List<RecoveryEntry>,
    nameOf: (String?) -> String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("История восстановлений цепочки") },
        text = {
            if (entries.isEmpty()) {
                Text(
                    text = "Восстановлений не было",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(
                    modifier = Modifier.height(360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    entries.forEach { entry ->
                        Row(verticalAlignment = Alignment.Top) {
                            Text(
                                text = formatClock(entry.ts),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = recoveryEntryText(entry, nameOf),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        },
    )
}

/** Текст записи журнала восстановления (иконка + событие + детали; RecoveryHistoryModal.tsx). */
private fun recoveryEntryText(entry: RecoveryEntry, nameOf: (String?) -> String): String = when (entry.event) {
    RecoveryEventType.STARTED -> buildString {
        append("⚠️ Восстановление #${entry.attempt ?: "?"}")
        append(": цепочка прервалась (${nameOf(entry.brokenAgent)})")
        if (entry.attempt != null && entry.maxAttempts != null) {
            append(", попытка ${entry.attempt}/${entry.maxAttempts}")
        }
    }

    RecoveryEventType.DECISION -> buildString {
        append("🔄 Решение: ${entry.decision?.let { DECISION_TEXTS[it] } ?: entry.decision ?: "—"}")
        entry.targetAgent?.let { append(" → ${nameOf(it)}") }
    }

    RecoveryEventType.COMPLETED -> if (entry.success == true) {
        "✅ Восстановление завершено успешно"
    } else {
        "❌ Восстановление не удалось: ${entry.reason ?: "лимит исчерпан"}"
    }
}

/** Sky-баннер «цепочка ждёт» (chain_waiting): агент занят в другом чате. */
@Composable
private fun ChainWaitingBanner(
    agentName: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = LocalSemanticColors.current.infoContainer,
    ) {
        Text(
            text = "⏸ Агент $agentName занят в другом чате — цепочка ждёт",
            style = MaterialTheme.typography.bodySmall,
            color = LocalSemanticColors.current.info,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}
