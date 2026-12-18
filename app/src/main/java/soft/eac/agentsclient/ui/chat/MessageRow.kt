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
import androidx.compose.ui.graphics.Color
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

// ── Палитра (results-web-ui.md §7) ────────────────────────────────────────────
private val UserBubbleBg = Color(0xB34F46E5) // indigo-600/80
private val UserBubbleBorder = Color(0x666366F1) // indigo-500/40
private val AssistantBubbleBg = Color(0xFF0F172A) // slate-900
private val AssistantBubbleBorder = Color(0xFF1E293B) // slate-800
private val ThinkingBoxBg = Color(0x990F172A) // slate-950/60 поверх slate-900
private val SystemPillBg = Color(0x991E293B) // slate-800/60
private val SystemPillBorder = Color(0xFF334155) // slate-700
private val TimeUser = Color(0xFFC7D2FE) // indigo-200/70
private val TimeAssistant = Color(0xFF64748B) // slate-500
private val ContentText = Color(0xFFE2E8F0) // slate-200
private val SecondaryText = Color(0xFF94A3B8) // slate-400
private val MutedText = Color(0xFF475569) // slate-600

/** Один thinking-сегмент для 💭-блока. */
private data class Segment(val text: String, val ts: Long, val streaming: Boolean)

/**
 * Рендер строки чата (зеркало MessageRow.tsx + ChatRows.tsx ThinkingGroupRow).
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
private fun UserBubble(row: ChatRow.UserRow, modifier: Modifier = Modifier) {
    val m = row.msg
    val streaming = m.streaming == true
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Column(modifier = Modifier.fillMaxWidth(0.85f)) {
            Surface(
                color = UserBubbleBg,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 2.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, UserBubbleBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (streaming) {
                        Text(
                            text = m.text,
                            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                        )
                    } else {
                        MarkdownText(m.text, modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        text = formatTime(m.ts),
                        fontSize = 10.sp,
                        color = TimeUser,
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
private fun AssistantBubble(row: ChatRow.AssistantRow, agentName: (String?) -> String, onToast: ((String) -> Unit)?, modifier: Modifier = Modifier) {
    val m = row.msg
    val streaming = m.streaming == true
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
            color = AssistantBubbleBg,
            shape = RoundedCornerShape(topStart = 2.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, AssistantBubbleBorder),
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
                            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                            color = ContentText,
                        )
                    } else {
                        MarkdownText(m.text, modifier = Modifier.fillMaxWidth())
                    }
                }
                Text(
                    text = formatTime(m.ts),
                    fontSize = 10.sp,
                    color = TimeAssistant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

// ── ThinkingGroup ─────────────────────────────────────────────────────────────

@Composable
private fun ThinkingGroupBubble(row: ChatRow.ThinkingGroup, agentName: (String?) -> String, modifier: Modifier = Modifier) {
    val anyStreaming = row.entries.any { it.streaming }
    Column(modifier = modifier.fillMaxWidth()) {
        AgentBadge(row.agentId, agentName)
        Surface(
            color = AssistantBubbleBg,
            shape = RoundedCornerShape(topStart = 2.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, AssistantBubbleBorder),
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
                    fontSize = 10.sp,
                    color = TimeAssistant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

// ── SystemPill ────────────────────────────────────────────────────────────────

@Composable
private fun SystemPillView(row: ChatRow.SystemPill, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
    ) {
        Surface(
            color = SystemPillBg,
            shape = RoundedCornerShape(50),
            border = androidx.compose.foundation.BorderStroke(1.dp, SystemPillBorder),
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                when (val parsed = row.parsed) {
                    is ParsedSystemMessage.Handoff -> {
                        Text(
                            text = "Передача: ${parsed.from} → ${parsed.to}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFCBD5E1), // slate-300
                            textAlign = TextAlign.Center,
                        )
                        if (!parsed.reason.isNullOrBlank()) {
                            Text(
                                text = parsed.reason,
                                fontSize = 11.sp,
                                fontStyle = FontStyle.Italic,
                                color = SecondaryText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    is ParsedSystemMessage.Question -> {
                        Text(
                            text = "❓ ${parsed.agent} задал вопрос пользователю",
                            fontSize = 12.sp,
                            color = Color(0xFFCBD5E1),
                            textAlign = TextAlign.Center,
                        )
                        Surface(
                            color = Color(0xFF1E293B), // slate-800
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Text(
                                text = "«${parsed.question}»",
                                fontSize = 11.sp,
                                color = ContentText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = row.text,
                            fontSize = 12.sp,
                            color = SecondaryText,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

// ── Общие блоки ───────────────────────────────────────────────────────────────

@Composable
private fun AgentBadge(agentId: String?, agentName: (String?) -> String) {
    val hex = agentColorHex(agentId)
    val color = Color(hex)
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
    Surface(
        color = if (copied) Color(0xFF7F1D1D) else Color(0xFF0F172A), // red-900 / slate-900
        shape = RoundedCornerShape(4.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (copied) Color(0xFFF87171) else Color(0xFF334155)),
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
            color = SecondaryText,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/**
 * 💭-блок: summary «💭 Размышления ×N · HH:MM» violet; содержимое — сегменты italic
 * slate-400 с разделителями (линия + время сегмента) и max-height прокруткой.
 * Старт раскрыт, если хотя бы один сегмент streaming; после этого пользователь управляет сам.
 */
@Composable
private fun ThinkingBlock(segments: List<Segment>, expandedInitially: Boolean) {
    if (segments.isEmpty()) return
    var userToggled by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val expanded = userToggled ?: expandedInitially
    val firstTs = segments.first().ts
    val semantic = LocalSemanticColors.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ThinkingBoxBg, RoundedCornerShape(8.dp))
            .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(8.dp)),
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
                    .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp)),
            ) {
                segments.forEachIndexed { idx, seg ->
                    if (idx > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Box(modifier = Modifier.weight(1f).height(1.dp).background(Color(0xFF334155)))
                            Text(
                                text = formatClock(seg.ts),
                                fontSize = 10.sp,
                                color = MutedText,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                            Box(modifier = Modifier.weight(1f).height(1.dp).background(Color(0xFF334155)))
                        }
                    }
                    Text(
                        text = seg.text,
                        fontSize = 12.sp,
                        fontStyle = FontStyle.Italic,
                        lineHeight = 18.sp,
                        color = SecondaryText,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}
