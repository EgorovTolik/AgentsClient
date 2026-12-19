package soft.eac.agentsclient.ui.learning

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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.School
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import soft.eac.agentsclient.domain.AppViewModel
import soft.eac.agentsclient.domain.Attachment
import soft.eac.agentsclient.domain.SentState
import soft.eac.agentsclient.ui.chat.InputArea
import soft.eac.agentsclient.ui.chat.MessageRow
import soft.eac.agentsclient.ui.chat.rows.buildChatRows

/**
 * Детальный экран обучающей сессии — упрощённый чат (зеркало LearningPage.tsx правая
 * половина: ChatComponent поверх общего WS). Контракт истории/стрима тот же, что у
 * главного чата: WS load_context(ctxId=sessionId) → context_loaded(messages), далее
 * delta/thinking_delta/assistant_end через общий стор (сессия становится активным
 * контекстом); REST /api/contexts/:id/messages сервер тоже отдаёт для training-сессий
 * (store.get fallback в trainingDir), но веб использует WS — берём WS.
 *
 * Вход: VM.openLearningSession (load_context + запоминание предыдущего активного
 * контекста); выход: VM.closeLearningSession — запомненный prev-контекст перезагружается,
 * главный чат не «тёр» список сессий обучения. Отправка сообщения — тот же
 * [AppViewModel.sendText] (activeCtxId == sessionId). Skills-пилл как в вебе — no-op.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LearningDetailScreen(
    viewModel: AppViewModel,
    agentId: String,
    sessionId: String,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
) {
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val agents by viewModel.agents.collectAsStateWithLifecycle()
    val sessions by viewModel.trainingSessions.collectAsStateWithLifecycle()
    val runnings by viewModel.runnings.collectAsStateWithLifecycle()
    val sentState by viewModel.sentState.collectAsStateWithLifecycle()
    val skills by viewModel.skills.collectAsStateWithLifecycle()

    // Метаданные сессии: из уже загруженного списка; глубокая ссылка — догрузить список агента.
    LaunchedEffect(agentId, sessionId) {
        if (sessions.none { it.id == sessionId }) {
            runCatching { viewModel.refreshTrainingSessions(agentId) }.let { /* глубокая ссылка: ошибка не критична */ }
        }
    }
    val session = remember(sessionId, sessions) { sessions.firstOrNull { it.id == sessionId } }

    val rows = remember(messages) { buildChatRows(messages) }
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var inputText by rememberSaveable { mutableStateOf("") }
    var attachments by remember { mutableStateOf<List<Attachment>>(emptyList()) }

    // Вход/выход: load_context сессии ↔ восстановление предыдущего контекста чата.
    LaunchedEffect(sessionId) { viewModel.openLearningSession(sessionId) }
    DisposableEffect(sessionId) { onDispose { viewModel.closeLearningSession() } }

    // Авто-скролл к последнему сообщению при новых строках.
    LaunchedEffect(rows.size) {
        if (rows.isNotEmpty()) listState.scrollToItem(rows.lastIndex)
    }

    val nameOf: (String?) -> String = { id ->
        agents.firstOrNull { it.id == id }?.name ?: (id ?: "—")
    }
    val agentName = session?.agentId?.let { nameOf(it) } ?: if (agentId.isNotBlank()) nameOf(agentId) else null
    val running = runnings.containsKey(sessionId)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.School,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = session?.name?.ifBlank { defaultSessionName(session) } ?: "Обучение",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                            )
                            Spacer(Modifier.width(8.dp))
                            if (session?.completed == true) {
                                Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "завершена",
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = buildString {
                                agentName?.let { append(it) }
                                if (agentName != null && running) append(" · ")
                                append(if (running) "занят" else "свободен")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (session != null && !session.completed) {
                        TextButton(onClick = {
                            scope.launch {
                                runCatching { viewModel.completeTrainingSession(sessionId) }
                                    .onFailure {
                                        snackbarHostState.showSnackbar(
                                            soft.eac.agentsclient.data.net.describeError(it)
                                        )
                                    }
                            }
                        }) {
                            // material3 1.4.0: иконка кнопки — через RowScope-контент.
                            Icon(Icons.Filled.Check, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Завершить")
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                    InputArea(
                        input = inputText,
                        onInputChange = { inputText = it },
                        attachments = attachments,
                        onAddAttachments = { attachments = attachments + it },
                        onRemoveAttachment = { i -> attachments = attachments.toMutableList().also { it.removeAt(i) } },
                        sentPending = sentState == SentState.SENT_PENDING,
                        enabled = true,
                        placeholder = "Обучение: сообщение…",
                        skills = skills,
                        // Веб-LearningPage: appliedSkills=[] и onApplySkills — no-op; зеркалим.
                        appliedSkills = emptyList(),
                        onApplySkills = {},
                        onSend = {
                            if (viewModel.sendText(inputText, attachments)) {
                                inputText = ""
                                attachments = emptyList()
                            }
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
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
                    text = "Пустая сессия обучения — напишите первое сообщение",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                )
            }
        }
    }
}
