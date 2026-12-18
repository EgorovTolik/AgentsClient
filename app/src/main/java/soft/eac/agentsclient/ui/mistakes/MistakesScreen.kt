package soft.eac.agentsclient.ui.mistakes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.model.ChatMessage
import soft.eac.agentsclient.data.model.MistakesSession
import soft.eac.agentsclient.data.model.ServerMsg
import soft.eac.agentsclient.data.net.describeError
import soft.eac.agentsclient.data.repo.MessageStreamer
import soft.eac.agentsclient.domain.AppViewModel
import soft.eac.agentsclient.domain.Attachment
import soft.eac.agentsclient.ui.chat.InputArea
import soft.eac.agentsclient.ui.chat.MessageRow
import soft.eac.agentsclient.ui.chat.rows.buildChatRows

/** Состояние find-or-create сессии (зеркало useFlowManagerApi: sessionId + sessionError). */
private sealed interface SessionLoad {
    data object Loading : SessionLoad
    data class Ready(val session: MistakesSession) : SessionLoad
    data class Failed(val error: String) : SessionLoad
}

/**
 * Экран «Работа над ошибками» — зеркало web MistakesPage.tsx (#/mistakes/:ctxId):
 * панель A — read-only история анализируемого контекста (REST /api/contexts/:id/messages,
 * filtered flow-manager; SimpleChat без InputArea), панель B — чат синтетической
 * mistakes-сессии (find-or-create POST /api/mistakes/sessions через
 * [AppViewModel.ensureMistakesSession] с in-flight дедупом; история — REST, стрим и
 * рантайм — общий WS с фильтром ctxId == sessionCtxId; отправка явным ctxId;
 * activeAgentId — бейдж активного агента в подзаголовке).
 *
 * **Раскладка (решение):** веб — десктопные две колонки 50/50 без responsive-брейкпоинтов;
 * на мобильном две живые панели не помещаются, поэтому вкладки TabRow
 * «История задачи / Анализ ошибок». Дефолтная вкладка — «Анализ ошибок»: это рабочая
 * поверхность (компоновщик + стрим агента), историю смотрят осознанно переключением.
 * Ошибка сессии видна на обеих вкладках: тост + полноэкранный retry.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MistakesScreen(
    viewModel: AppViewModel,
    analyzedCtxId: String,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
) {
    val agents by viewModel.agents.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var sessionLoad by remember(analyzedCtxId) { mutableStateOf<SessionLoad>(SessionLoad.Loading) }
    var retryTick by rememberSaveable { mutableIntStateOf(0) }

    // ---------- Find-or-create сессии (in-flight дедуп внутри VM) ----------
    LaunchedEffect(analyzedCtxId, retryTick) {
        sessionLoad = SessionLoad.Loading
        viewModel.ensureMistakesSession(analyzedCtxId)
            .onSuccess { sessionLoad = SessionLoad.Ready(it) }
            .onFailure { e ->
                val text = describeError(e)
                sessionLoad = SessionLoad.Failed(text)
                // Тост ошибки сессии (web: banner + console.error; здесь — snackbar).
                scope.launch { snackbarHostState.showSnackbar("Не удалось открыть «Работу над ошибками»: $text") }
            }
    }

    val session = (sessionLoad as? SessionLoad.Ready)?.session

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = { MistakesTopBar(session = session, onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when (val load = sessionLoad) {
                SessionLoad.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is SessionLoad.Failed -> MistakesRetry(
                    error = load.error,
                    onRetry = { retryTick++ },
                    modifier = Modifier.align(Alignment.Center),
                )
                is SessionLoad.Ready -> MistakesTabs(viewModel = viewModel, session = load.session)
            }
        }
    }
}

// ---------- Топбар ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MistakesTopBar(session: MistakesSession?, onBack: () -> Unit) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
            }
        },
        title = {
            Column {
                Text(
                    text = MISTAKES_DEFAULT_TITLE,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                )
                if (session != null) {
                    Text(
                        text = "${mistakesSessionTitle(session)} · ${mistakesSessionStatusLabel(session.found)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        },
    )
}

// ---------- Полноэкранный retry при ошибке сессии ----------

@Composable
private fun MistakesRetry(error: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Empty/error-state: иконка + заголовок + detail + ActionButton (аудит №16).
        Icon(
            Icons.Filled.Warning,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(32.dp),
        )
        Text(
            text = "Не удалось открыть «Работу над ошибками»",
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            text = error,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        Button(onClick = onRetry) {
            // material3 1.4.0: иконка кнопки — через RowScope-контент.
            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Повторить")
        }
    }
}

// ---------- Вкладки + панели ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MistakesTabs(viewModel: AppViewModel, session: MistakesSession) {
    // Дефолт — рабочая панель «Анализ ошибок» (см. KDoc экрана).
    var tab by rememberSaveable { mutableIntStateOf(1) }

    Column(modifier = Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("История задачи") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Анализ ошибок") })
        }
        when (tab) {
            0 -> AnalyzedHistoryPanel(viewModel = viewModel, analyzedCtxId = session.analyzedCtxId)
            else -> SessionChatPanel(viewModel = viewModel, session = session)
        }
    }
}

// ---------- Панель A: read-only история анализируемого контекста ----------

@Composable
private fun AnalyzedHistoryPanel(viewModel: AppViewModel, analyzedCtxId: String) {
    val agents by viewModel.agents.collectAsStateWithLifecycle()

    var ctxName by remember(analyzedCtxId) { mutableStateOf<String?>(null) }
    var messages by remember(analyzedCtxId) { mutableStateOf<List<ChatMessage>>(emptyList()) }

    LaunchedEffect(analyzedCtxId) {
        // Имя контекста — как web getJSON /api/contexts/:id (ошибка не критична: показываем id).
        runCatching { viewModel.contextInfo(analyzedCtxId) }.getOrNull()?.let { ctxName = it.name }
        // История: REST + фильтр flow-manager (SimpleChat.tsx-ветка MistakesPage).
        runCatching { viewModel.contextHistory(analyzedCtxId) }
            .onSuccess { raw ->
                messages = mapAnalyzedMessages(raw) { System.currentTimeMillis() }
            }
    }

    val rows = remember(messages) { buildChatRows(messages) }
    val listState = rememberLazyListState()
    LaunchedEffect(rows.size) {
        if (rows.isNotEmpty()) listState.scrollToItem(rows.lastIndex)
    }
    val nameOf: (String?) -> String = { id ->
        agents.firstOrNull { it.id == id }?.name ?: (id ?: "система")
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(rows) { row ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            MessageRow(row = row, agentName = nameOf)
                        }
                    }
                }
            }
            if (messages.isEmpty()) {
                Text(
                    text = "Пустая история анализируемого контекста",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                )
            }
        }
        // Sticky-футер (web: «История: <имя>»).
        HorizontalDivider()
        Surface(color = MaterialTheme.colorScheme.surface) {
            Text(
                text = "История: ${ctxName ?: analyzedCtxId}",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(12.dp).fillMaxWidth(),
                maxLines = 1,
            )
        }
    }
}

// ---------- Панель B: чат сессии Mistakes (flow-manager) ----------

@Composable
private fun SessionChatPanel(viewModel: AppViewModel, session: MistakesSession) {
    val agents by viewModel.agents.collectAsStateWithLifecycle()
    val sid = session.id
    val streamer = remember(sid) { MessageStreamer() }
    val messages by streamer.messages.collectAsStateWithLifecycle()

    var running by remember(sid) { mutableStateOf(false) }
    var sentPending by remember(sid) { mutableStateOf(false) }
    var inputText by rememberSaveable(sid) { mutableStateOf("") }
    var attachments by remember(sid) { mutableStateOf<List<Attachment>>(emptyList()) }

    // История существующей сессии (web loadHistory при found=true) — REST, все сообщения.
    LaunchedEffect(sid) {
        if (session.found) {
            runCatching { viewModel.contextHistory(sid) }
                .onSuccess { raw -> streamer.replaceMessages(mapSessionMessages(raw) { System.currentTimeMillis() }) }
        }
    }

    // Общий WS с фильтром по ctxId сессии (useFlowManagerApi subscribe-эффект).
    LaunchedEffect(sid) {
        viewModel.wsIncoming.collect { msg ->
            val ctx = serverMsgCtxId(msg)
            if (ctx != sid) return@collect
            when (msg) {
                is ServerMsg.RunStartMsg -> running = true
                is ServerMsg.RunEndMsg -> running = false
                // WP-G/M4-зеркало: sentText сбрасывается по assistant_end или
                // message_received сессии (а не по !running — окно double-send).
                is ServerMsg.MessageReceivedMsg -> sentPending = false
                else -> if (isMistakesStreamEvent(msg, sid)) {
                    streamer.handleStreamEvent(msg)
                    if (msg is ServerMsg.AssistantEndMsg) sentPending = false
                }
            }
        }
    }

    val rows = remember(messages) { buildChatRows(messages) }
    val listState = rememberLazyListState()
    LaunchedEffect(rows.size) {
        if (rows.isNotEmpty()) listState.scrollToItem(rows.lastIndex)
    }
    val nameOf: (String?) -> String = { id ->
        agents.firstOrNull { it.id == id }?.name ?: (id ?: "система")
    }
    // Активный агент сессии = MistakesSession.activeAgentId (flow-manager).
    val activeAgentName = nameOf(session.activeAgentId)

    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(rows) { row ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            MessageRow(row = row, agentName = nameOf)
                        }
                    }
                }
            }
            if (messages.isEmpty()) {
                Text(
                    text = "Анализ ошибок: напишите первое сообщение агенту «$activeAgentName»",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                )
            }
        }

        HorizontalDivider()
        // Статус-строка + стоп (web onAbort при running).
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                if (running) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "$activeAgentName выполняет анализ…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = { viewModel.abortMistakesRun(session.id.ifBlank { session.analyzedCtxId }) }) {
                            Text("Стоп")
                        }
                    }
                }
                InputArea(
                    input = inputText,
                    onInputChange = { inputText = it },
                    attachments = attachments,
                    onAddAttachments = { attachments = attachments + it },
                    onRemoveAttachment = { i -> attachments = attachments.toMutableList().also { it.removeAt(i) } },
                    sentPending = sentPending,
                    enabled = true,
                    placeholder = "Работа над ошибками: сообщение…",
                    // Веб FlowManagerChat: skills=[] / appliedSkills=[] / onApplySkills — no-op.
                    skills = emptyList(),
                    appliedSkills = emptyList(),
                    onApplySkills = {},
                    onSend = {
                        val result = viewModel.sendMistakesMessage(sid, inputText, attachments)
                        if (result != null) {
                            inputText = ""
                            attachments = emptyList()
                            // evictedOlder — мгновенная разблокировка (web iter4 #4/W1).
                            sentPending = !result.evictedOlder
                        }
                    },
                )
            }
        }
    }
}
