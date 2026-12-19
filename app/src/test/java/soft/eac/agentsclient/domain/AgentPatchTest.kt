package soft.eac.agentsclient.domain

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import soft.eac.agentsclient.data.model.AgentDetail
import soft.eac.agentsclient.data.model.MdFile

/**
 * Тесты dirty-diff патча формы агента (WP-4.1): build() содержит ТОЛЬКО изменённые поля;
 * сброс model/thinkingLevel → явный JsonNull; без изменений → пустой {}; списки уходят целиком.
 */
class AgentPatchTest {

    private val original = AgentDetail(
        id = "agent-1",
        name = "Оркестратор",
        description = "Главный агент",
        disabledTools = listOf("bash"),
        model = "qwen3-coder",
        thinkingLevel = "medium",
        forgetSessionAfterStep = false,
        systemPrompt = "# Роль\nОркестратор.",
        rules = listOf(MdFile("safety.md", "Не ломай прод.")),
        skills = listOf(MdFile("report.md", "# Отчёт")),
    )

    private fun form(block: AgentFormState.() -> AgentFormState) =
        AgentFormState.from(original).block()

    @Test
    fun `без изменений патч пуст и isDirty false`() {
        val f = form { this }
        assertEquals(JsonObject(emptyMap()), AgentPatchBuilder.build(f, original))
        assertFalse(AgentPatchBuilder.isDirty(f, original))
    }

    @Test
    fun `изменён только name — в патче ровно одно поле`() {
        val f = form { copy(name = "Новое имя") }
        val patch = AgentPatchBuilder.build(f, original)
        assertEquals(setOf("name"), patch.keys)
        assertEquals("Новое имя", (patch["name"] as JsonPrimitive).content)
        assertTrue(AgentPatchBuilder.isDirty(f, original))
    }

    @Test
    fun `сброс model пустой строкой даёт явный JsonNull`() {
        val f = form { copy(model = "") }
        val patch = AgentPatchBuilder.build(f, original)
        assertTrue("model должен присутствовать", patch.containsKey("model"))
        assertEquals(JsonNull, patch["model"])
    }

    @Test
    fun `сброс thinkingLevel — тоже JsonNull`() {
        val f = form { copy(thinkingLevel = "") }
        val patch = AgentPatchBuilder.build(f, original)
        assertEquals(JsonNull, patch["thinkingLevel"])
    }

    @Test
    fun `установка model вместо null-оригинала уходит примитивом`() {
        val noModel = original.copy(model = null)
        val f = AgentFormState.from(noModel).copy(model = "gpt-5")
        val patch = AgentPatchBuilder.build(f, noModel)
        assertEquals("gpt-5", (patch["model"] as JsonPrimitive).content)
    }

    @Test
    fun `пробелы вокруг значения не считаются изменением (trim как у сервера)`() {
        val f = form { copy(model = "  qwen3-coder  ", thinkingLevel = " medium ") }
        assertEquals(JsonObject(emptyMap()), AgentPatchBuilder.build(f, original))
        assertFalse(AgentPatchBuilder.isDirty(f, original))
    }

    @Test
    fun `добавление строки rules — массив отправляется целиком с новой записью`() {
        val newRule = MdFile("safety.md", "Не ломай прод.")
        val f = form { copy(rules = rules + MdFile("commit-messages.md", "")) }
        val patch = AgentPatchBuilder.build(f, original)
        val arr = patch["rules"]!!.jsonArray
        assertEquals(2, arr.size)
        val first = arr[0] as JsonObject
        assertEquals(newRule.filename, first["filename"]!!.jsonPrimitive.content)
        assertEquals(newRule.content, first["content"]!!.jsonPrimitive.content)
        assertEquals("commit-messages.md", (arr[1] as JsonObject)["filename"]!!.jsonPrimitive.content)
    }

    @Test
    fun `изменение содержимого существующего skill — skills-массив в патче`() {
        val f = form {
            copy(skills = listOf(MdFile("report.md", "# Отчёт v2")))
        }
        val patch = AgentPatchBuilder.build(f, original)
        assertEquals(setOf("skills"), patch.keys)
        val content = (patch["skills"]!!.jsonArray[0] as JsonObject)["content"]!!.jsonPrimitive.content
        assertEquals("# Отчёт v2", content)
    }

    @Test
    fun `disabledTools — массив при изменении порядка и Removal`() {
        val f = form { copy(disabledTools = emptyList()) }
        val patch = AgentPatchBuilder.build(f, original)
        assertEquals(setOf("disabledTools"), patch.keys)
        assertEquals(0, patch["disabledTools"]!!.jsonArray.size)
    }

    @Test
    fun `forgetSessionAfterStep и systemPrompt — независимые ключи патча`() {
        val f = form { copy(forgetSessionAfterStep = true, systemPrompt = "# Новая роль") }
        val patch = AgentPatchBuilder.build(f, original)
        assertEquals(setOf("forgetSessionAfterStep", "systemPrompt"), patch.keys)
        assertTrue((patch["forgetSessionAfterStep"] as JsonPrimitive).content == "true")
    }

    @Test
    fun `toDetail нормализует blank model-thinking в null для rebaseline`() {
        val f = form { copy(model = "", thinkingLevel = "  ") }
        val detail = f.toDetail()
        assertEquals(null, detail.model)
        assertEquals(null, detail.thinkingLevel)
        assertEquals(original.name, detail.name)
        assertEquals(original.id, detail.id)
    }

    @Test
    fun `toDetail после PUT даёт пустой патч (rebaseline)`() {
        // После успешного сохранения original := form.toDetail() → diff должен быть пуст.
        val f = form { copy(name = "X", model = "", rules = rules.drop(1) + MdFile("extra.md", "e")) }
        val rebased = f.toDetail()
        assertEquals(JsonObject(emptyMap()), AgentPatchBuilder.build(f, rebased))
    }

    @Test
    fun `THINKING_LEVELS совпадают с опциями селекта веб-редактора`() {
        assertEquals(listOf("off", "minimal", "low", "medium", "high", "xhigh"), AgentFormState.THINKING_LEVELS)
    }

    @Test
    fun `from снапшотит detail полностью`() {
        val f = AgentFormState.from(original)
        assertEquals(original.id, f.id)
        assertEquals("qwen3-coder", f.model)
        assertEquals("medium", f.thinkingLevel)
        assertNotNull(f.rules)
        assertTrue(f.forgetSessionAfterStep == false)
    }
}
