package soft.eac.agentsclient.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import android.content.ClipData
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import soft.eac.agentsclient.ui.chat.rows.ChatRow
import soft.eac.agentsclient.ui.chat.rows.ParsedSystemMessage
import soft.eac.agentsclient.ui.chat.rows.agentColorHex
import soft.eac.agentsclient.ui.theme.LocalSemanticColors

/**
 * Рендер строки чата (зеркало MessageRow.tsx + ChatRows.tsx ThinkingGroupRow).
 *
 * Палитра (R2 §C.2-3): токены темы вместо dark-only hex — user → primaryContainer,
 * assistant/thinking → secondaryContainer, системные пилюли → surfaceVariant;
 * асимметричные радиусы-«стрелки» сохранены. Текст/таймстемпы — on-* токены,
 * light-тема рендерится корректно.
 *
 * @param agentName резолвер id агента → отображаемое имя (из store.agents;
 *   дефолт — сырой id или «система» для null). Прокидывается в AgentBadge.
 * @param onToast опциональный тост-колбэк («Скопировано» при копии msgId);
 *   интеграция с SnackbarHost — волна 2б (ChatScreen прокидывает showSnackbar).
 *
 * TODO фаза файлов: изображение + lightbox — WS-событие `image` пока no-op.
 */
@Composable
fun MessageRow(
    row: ChatRow,
    modifier: Modifier = Modifier,
    agentName: (String?) -> String = { it ?: "система" },
    onToast: ((String) -> Unit)? = null,
) {
    when (row) {
        is ChatRow.UserRow -> UserBubble(row, modifier)
        is ChatRow.AssistantRow -> AssistantBubble(row, agentName, onToast, modifier)
        is ChatRow.ThinkingGroup -> ThinkingGroupBubble(row, agentName, modifier)
        is ChatRow.SystemPill -> SystemPillView(row, modifier)
    }
}

// ── User ──────────────────────────────────────────────────────────────────────

@Composable
private fun UserBubble(row: ChatRow.UserRow, modifier: Modifier) {
    val m = row.msg
    val streaming = m.streaming == true
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Column(modifier = Modifier.fillMaxWidth(0.85f)) {
            Surface(
                color = scheme.primaryContainer,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 2.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (streaming) {
                        Text(
                            text = m.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onPrimaryContainer,
                        )
                    } else {
                        MarkdownText(m.text, modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        text = formatTime(m.ts),
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onPrimaryContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

// ── Assistant ─────────────────────────────────────────────────────────────────

@Composable
private fun AssistantBubble(row: ChatRow.AssistantRow, agentName: (String?) -> String, onToast: ((String) -> Unit)?, modifier: Modifier) {
    val m = row.msg
    val streaming = m.streaming == true
    val scheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AgentBadge(row.agentId, agentName)
            if (row.msgId != null) {
                Spacer(Modifier.padding(horizontal = 4.dp))
                MsgIdChip(row.msgId, onToast) { id ->
                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, id.toString()))) }
                    onToast?.invoke("Скопировано")
                }
            }
        }
        Surface(
            color = scheme.secondaryContainer,
            shape = RoundedCornerShape(topStart = 2.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, scheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                val thinking = m.thinking
                if (!thinking.isNullOrBlank()) {
                    ThinkingBlock(
                        segments = listOf(Segment(thinking.trim(), m.ts, streaming)),
                        expandedInitially = streaming,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                if (m.text.isNotBlank()) {
                    if (streaming) {
                        Text(
                            text = m.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSecondaryContainer,
                        )
                    } else {
                        MarkdownText(m.text, modifier = Modifier.fillMaxWidth())
                    }
                }
                Text(
                    text = formatTime(m.ts),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

// ── ThinkingGroup ─────────────────────────────────────────────────────

@Composable
private fun ThinkingGroupBubble(row: ChatRow.ThinkingGroup, agentName: (String?) -> String, modifier: Modifier) {
    val anyStreaming = row.entries.any { it.streaming }
    val scheme = MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth()) {
        AgentBadge(row.agentId, agentName)
        Surface(
            color = scheme.secondaryContainer,
            shape = RoundedCornerShape(topStart = 2.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, scheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                ThinkingBlock(
                    segments = row.entries.map { Segment(it.thinkingText, it.ts, it.streaming) },
                    expandedInitially = anyStreaming,
                )
                val lastTs = row.entries.lastOrNull()?.ts ?: 0L
                Text(
                    text = formatTime(lastTs),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

// ── SystemPill ────────────────────────────────────────────────────────

@Composable
private fun SystemPillView(row: ChatRow.SystemPill, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val isQuestion = row.parsed is ParsedSystemMessage.Question
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
    ) {
        // Вопросы — многоабзацные карточки: эллипс shape(50) срезал заголовок
        // (фидбек владельца); радиусы как у бабла сообщения (R2 §C.2-3).
        val pillShape = if (isQuestion) {
            RoundedCornerShape(topStart = 2.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 16.dp)
        } else {
            RoundedCornerShape(50)
        }
        Surface(
            color = scheme.surfaceVariant,
            shape = pillShape,
            border = androidx.compose.foundation.BorderStroke(1.dp, scheme.outlineVariant),
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                when (val parsed = row.parsed) {
                    is ParsedSystemMessage.Handoff -> {
                        Text(
                            text = "Передача: ${parsed.from} → ${parsed.to}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = scheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        if (!parsed.reason.isNullOrBlank()) {
                            Text(
                                text = parsed.reason,
                                fontSize = 11.sp,
                                fontStyle = FontStyle.Italic,
                                color = scheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    is ParsedSystemMessage.Question -> {
                        Text(
                            text = "❓ ${parsed.agent} задал вопрос пользователю",
                            fontSize = 12.sp,
                            color = scheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        Surface(
                            color = scheme.surface,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Text(
                                text = "«${parsed.question}»",
                                fontSize = 11.sp,
                                color = scheme.onSurface,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = row.text,
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

// ── Общие блоки ───────────────────────────────────────────────────────

@Composable
private fun AgentBadge(agentId: String?, agentName: (String?) -> String) {
    val hex = agentColorHex(agentId)
    val color = androidx.compose.ui.graphics.Color(hex)
    Box(
        modifier = Modifier
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = agentName(agentId),
            fontSize = 10.sp,
            color = color,
        )
    }
}

@Composable
private fun MsgIdChip(msgId: Int, onToast: ((String) -> Unit)?, onCopy: (Int) -> Unit) {
    var copied by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(500)
            copied = false
        }
    }
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = if (copied) scheme.errorContainer else scheme.surfaceVariant,
        shape = RoundedCornerShape(4.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (copied) scheme.error.copy(alpha = 0.6f) else scheme.outlineVariant,
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .clickable {
                onCopy(msgId)
                copied = true
            },
    ) {
        Text(
            text = "#$msgId",
            fontSize = 10.sp,
            color = if (copied) scheme.onErrorContainer else scheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** Один thinking-сегмент для 💭-блока. */
private data class Segment(val text: String, val ts: Long, val streaming: Boolean)

/**
 * 💭-блок: summary «💭 Размышления ×N · HH:MM» violet (семантический токен); содержимое —
 * сегменты italic onSurfaceVariant с разделителями (линия + время сегмента) и max-height
 * прокруткой. Фон инсет — scheme.surface (читается и в light, и в dark поверх bubble).
 * Старт раскрыт, если хотя бы один сегмент streaming; после этого пользователь управляет сам.
 */
@Composable
private fun ThinkingBlock(segments: List<Segment>, expandedInitially: Boolean) {
    if (segments.isEmpty()) return
    var userToggled by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val expanded = userToggled ?: expandedInitially
    val firstTs = segments.first().ts
    val semantic = LocalSemanticColors.current
    val scheme = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(scheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, scheme.outlineVariant, RoundedCornerShape(8.dp)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { userToggled = !expanded }
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(
                text = "💭 Размышления ×${segments.size} · ${formatClock(firstTs)}",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = semantic.thinking,
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .verticalScroll(rememberScrollState())
                    .border(
                        1.dp,
                        scheme.outlineVariant,
                        RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp),
                    ),
            ) {
                segments.forEachIndexed { idx, seg ->
                    if (idx > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Box(modifier = Modifier.weight(1f).height(1.dp).background(scheme.outline))
                            Text(
                                text = formatClock(seg.ts),
                                fontSize = 10.sp,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                            Box(modifier = Modifier.weight(1f).height(1.dp).background(scheme.outline))
                        }
                    }
                    Text(
                        text = seg.text,
                        fontSize = 12.sp,
                        fontStyle = FontStyle.Italic,
                        lineHeight = 18.sp,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}
