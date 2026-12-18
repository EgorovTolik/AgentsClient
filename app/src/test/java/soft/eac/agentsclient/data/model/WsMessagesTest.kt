package soft.eac.agentsclient.data.model

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WsMessagesTest {

    // ============ Декодирование репрезентативных событий сервера ============

    @Test
    fun decodesMessageStart() {
        val json = """{"type":"message_start","ctxId":"ctx1","agentId":"coder","msgId":42}"""
        val msg = ServerJson.decodeFromString<ServerMsg>(json)
        val m = msg as ServerMsg.MessageStartMsg
        assertEquals("ctx1", m.ctxId)
        assertEquals("coder", m.agentId)
        assertEquals(42, m.msgId)
    }

    @Test
    fun decodesDelta() {
        val json = """{"type":"delta","ctxId":"ctx1","agentId":"coder","msgId":7,"text":"привет"}"""
        val m = ServerJson.decodeFromString<ServerMsg>(json) as ServerMsg.DeltaMsg
        assertEquals("ctx1", m.ctxId)
        assertEquals("coder", m.agentId)
        assertEquals(7, m.msgId)
        assertEquals("привет", m.text)
    }

    @Test
    fun decodesThinkingDelta() {
        val json = """{"type":"thinking_delta","ctxId":"ctx2","agentId":"reviewer","msgId":9,"text":"думаю..."}"""
        val m = ServerJson.decodeFromString<ServerMsg>(json) as ServerMsg.ThinkingDeltaMsg
        assertEquals("ctx2", m.ctxId)
        assertEquals("reviewer", m.agentId)
        assertEquals(9, m.msgId)
        assertEquals("думаю...", m.text)
    }

    @Test
    fun decodesAssistantEnd() {
        val json = """{"type":"assistant_end","ctxId":"ctx1","agentId":"coder","msgId":42,"text":"готово","thinking":"размышления"}"""
        val m = ServerJson.decodeFromString<ServerMsg>(json) as ServerMsg.AssistantEndMsg
        assertEquals("готово", m.text)
        assertEquals("размышления", m.thinking)
    }

    @Test
    fun decodesHandoffPending() {
        val json = """
        {"type":"handoff_pending","ctxId":"ctx1","handoff":{"from":"orchestrator","to":"coder","reason":"задача","context":"ctx-context","fileRef":{"path":"/tmp/task-001.md","type":"task","title":"Задача 1","timestamp":1700000000000},"id":3,"ts":1700000000000}}
        """
        val m = ServerJson.decodeFromString<ServerMsg>(json) as ServerMsg.HandoffPendingMsg
        assertEquals("ctx1", m.ctxId)
        assertEquals("orchestrator", m.handoff.from)
        assertEquals("coder", m.handoff.to)
        assertEquals("задача", m.handoff.reason)
        assertEquals("ctx-context", m.handoff.context)
        assertEquals(3, m.handoff.id)
        assertEquals(1700000000000L, m.handoff.ts)
        assertEquals("/tmp/task-001.md", m.handoff.fileRef?.path)
        assertEquals("task", m.handoff.fileRef?.type)
        assertEquals(1700000000000L, m.handoff.fileRef?.timestamp)
    }

    @Test
    fun decodesAskUser() {
        val json = """{"type":"ask_user","ctxId":"ctx1","agentId":"coder","question":"Что делать?"}"""
        val m = ServerJson.decodeFromString<ServerMsg>(json) as ServerMsg.AskUserMsg
        assertEquals("ctx1", m.ctxId)
        assertEquals("coder", m.agentId)
        assertEquals("Что делать?", m.question)
    }

    @Test
    fun decodesRecoveryDecision() {
        val json = """{"type":"recovery_decision","ctxId":"ctx1","decision":"route_to_router","targetAgent":"router","reason":"разбор маршрута"}"""
        val m = ServerJson.decodeFromString<ServerMsg>(json) as ServerMsg.RecoveryDecisionMsg
        assertEquals("ctx1", m.ctxId)
        assertEquals("route_to_router", m.decision)
        assertEquals("router", m.targetAgent)
        assertEquals("разбор маршрута", m.reason)
    }

    @Test
    fun decodesPlanUpdated() {
        val json = """{"type":"plan_updated","ctxId":"ctx1","planId":"plan-42"}"""
        val m = ServerJson.decodeFromString<ServerMsg>(json) as ServerMsg.PlanUpdatedMsg
        assertEquals("ctx1", m.ctxId)
        assertEquals("plan-42", m.planId)
    }

    @Test
    fun decodesPlanWithNestedSteps() {
        // План из REST (web api.ts: Plan) с вложенными шагами и подпланом.
        val json = """
        {"id":"plan-1","title":"Заголовок","description":"описание","createdBy":"orchestrator","createdAt":1700000000000,"status":"executing","steps":[
          {"id":"step-1","task":"Задача 1","file":"/tmp/task-001.md","taskFiles":[{"file":"/tmp/task-001.md","timestamp":1700000001000}],"resultsFiles":[],"status":"done","steps":[
            {"id":"sub-1","task":"Подзадача","status":"pending"}
          ]},
          {"id":"step-2","task":"Задача 2","planFile":"/tmp/plan-002.json","status":"in_progress"}
        ]}
        """
        val plan = ServerJson.decodeFromString<Plan>(json)
        assertEquals("plan-1", plan.id)
        assertEquals("Заголовок", plan.title)
        assertEquals(1700000000000L, plan.createdAt)
        assertEquals(PlanStatus.EXECUTING, plan.status)
        assertEquals(2, plan.steps.size)
        assertEquals(StepStatus.DONE, plan.steps[0].status)
        assertEquals(1, plan.steps[0].steps?.size)
        assertEquals("sub-1", plan.steps[0].steps?.get(0)?.id)
        assertEquals(StepStatus.PENDING, plan.steps[0].steps?.get(0)?.status)
        assertEquals(StepStatus.IN_PROGRESS, plan.steps[1].status)
        assertEquals("/tmp/plan-002.json", plan.steps[1].planFile)
    }

    @Test
    fun decodesContextLoadedWithMessages() {
        val json = """
        {"type":"context_loaded","context":{"id":"ctx1","name":"Контекст","createdAt":1700000000000,"activeAgentId":"coder","handoffs":[],"skills":["skill-a"],"recoveryCount":2},"messages":[
          {"role":"user","text":"привет","ts":1700000001000},
          {"role":"assistant","agentId":"coder","msgId":5,"text":"ответ","thinking":"думаю","ts":1700000002000,"streaming":false,"completed":true}
        ]}
        """
        val m = ServerJson.decodeFromString<ServerMsg>(json) as ServerMsg.ContextLoadedMsg
        assertNotNull(m.context)
        assertEquals("ctx1", m.context?.id)
        assertEquals("Контекст", m.context?.name)
        assertEquals("coder", m.context?.activeAgentId)
        assertEquals(listOf("skill-a"), m.context?.skills)
        assertEquals(2, m.context?.recoveryCount)
        assertEquals(2, m.messages.size)
        assertEquals(ChatRole.USER, m.messages[0].role)
        assertEquals("привет", m.messages[0].text)
        assertEquals(ChatRole.ASSISTANT, m.messages[1].role)
        assertEquals("coder", m.messages[1].agentId)
        assertEquals(5, m.messages[1].msgId)
        assertEquals("думаю", m.messages[1].thinking)
        assertEquals(false, m.messages[1].streaming)
        assertEquals(true, m.messages[1].completed)
    }

    @Test
    fun decodesContextsWithSkillsAndHandoffs() {
        val json = """
        {"type":"contexts","contexts":[
          {"id":"ctx1","name":"Контекст 1","createdAt":1700000000000,"activeAgentId":"coder","handoffs":[{"from":"orchestrator","to":"coder","reason":"задача","ts":1700000001000}],"skills":["a","b"],"recoveryCount":1,"lastMessageAt":1700000003000,"activePlanId":"plan-9"},
          {"id":"ctx2","name":"Контекст 2","createdAt":1700000000100,"activeAgentId":"reviewer","handoffs":[]}
        ]}
        """
        val m = ServerJson.decodeFromString<ServerMsg>(json) as ServerMsg.ContextsMsg
        assertEquals(2, m.contexts.size)
        val c1 = m.contexts[0]
        assertEquals("ctx1", c1.id)
        assertEquals(1700000000000L, c1.createdAt)
        assertEquals(1, c1.handoffs.size)
        assertEquals("orchestrator", c1.handoffs[0].from)
        assertEquals("coder", c1.handoffs[0].to)
        assertEquals(listOf("a", "b"), c1.skills)
        assertEquals(1, c1.recoveryCount)
        assertEquals(1700000003000L, c1.lastMessageAt)
        assertEquals("plan-9", c1.activePlanId)
        assertEquals("Контекст 2", m.contexts[1].name)
        assertTrue(m.contexts[1].handoffs.isEmpty())
    }

    @Test
    fun decodesError() {
        val json = """{"type":"error","message":"что-то пошло не так","ctxId":"ctx1","error":{"code":"TIMEOUT","details":{"retry":true}}}"""
        val m = ServerJson.decodeFromString<ServerMsg>(json) as ServerMsg.ErrorMsg
        assertEquals("что-то пошло не так", m.message)
        assertEquals("ctx1", m.ctxId)
        assertNotNull(m.error)
    }

    @Test
    fun decodesArchiveStatus() {
        val json = """{"type":"archive_status","ctxId":"ctx1","state":"ready","url":"/api/archive?id=1"}"""
        val m = ServerJson.decodeFromString<ServerMsg>(json) as ServerMsg.ArchiveStatusMsg
        assertEquals("ctx1", m.ctxId)
        assertEquals(ArchiveState.READY, m.state)
        assertEquals("/api/archive?id=1", m.url)
    }

    @Test
    fun decodesRunState() {
        val json = """{"type":"run_state","actives":[{"ctxId":"ctx1","agentId":"coder"},{"ctxId":"ctx2","agentId":"reviewer"}]}"""
        val m = ServerJson.decodeFromString<ServerMsg>(json) as ServerMsg.RunStateMsg
        assertEquals(2, m.actives.size)
        assertEquals("ctx1", m.actives[0].ctxId)
        assertEquals("coder", m.actives[0].agentId)
        assertEquals("ctx2", m.actives[1].ctxId)
    }

    // ============ Round-trip CliMsg ============

    @Test
    fun roundTripMessageWithFiles() {
        val original = CliMsg.Message(
            ctxId = "ctx1",
            text = "текст сообщения",
            files = listOf(WsFile("a.txt", "содержимое-а"), WsFile("b.md", "содержимое-б"))
        )
        val json = ServerJson.encodeToString(CliMsg.serializer(), original)
        val decoded = ServerJson.decodeFromString(CliMsg.serializer(), json) as CliMsg.Message
        assertEquals("ctx1", decoded.ctxId)
        assertEquals("текст сообщения", decoded.text)
        assertEquals(2, decoded.files?.size)
        assertEquals("a.txt", decoded.files?.get(0)?.filename)
        assertEquals("содержимое-а", decoded.files?.get(0)?.content)
        assertEquals("b.md", decoded.files?.get(1)?.filename)
    }

    @Test
    fun roundTripListContexts() {
        val original = CliMsg.ListContexts
        val json = ServerJson.encodeToString(CliMsg.serializer(), original)
        val decoded = ServerJson.decodeFromString(CliMsg.serializer(), json)
        assertTrue(decoded is CliMsg.ListContexts)
    }

    // ============ Граничные случаи ============

    @Test
    fun unknownTypeThrowsException() {
        val json = """{"type":"totally_unknown_event","foo":"bar"}"""
        val result = runCatching { ServerJson.decodeFromString<ServerMsg>(json) }
        assertTrue("Ожидалась ошибка декодирования для неизвестного type", result.isFailure)
    }

    @Test
    fun unknownExtraFieldsAreIgnored() {
        val json = """{"type":"delta","ctxId":"ctx1","agentId":"coder","msgId":3,"text":"x","futureField":12345,"anotherNew":{"nested":true}}"""
        val m = ServerJson.decodeFromString<ServerMsg>(json) as ServerMsg.DeltaMsg
        assertEquals("ctx1", m.ctxId)
        assertEquals("x", m.text)
    }

}
