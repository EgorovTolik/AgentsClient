package soft.eac.agentsclient.data.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import soft.eac.agentsclient.data.model.Plan
import soft.eac.agentsclient.data.model.PlanStatus
import soft.eac.agentsclient.data.model.PlanStep
import soft.eac.agentsclient.data.model.StepStatus

/**
 * Тесты чистых функций дерева плана — зеркало web/src/utils/plan.ts.
 */
class PlanUtilsTest {

    private fun step(id: String, status: StepStatus, vararg sub: PlanStep) =
        PlanStep(id = id, task = "task-$id", status = status, steps = sub.toList().ifEmpty { null })

    @Test
    fun `setStepStatusInTree обновляет вложенный уровень`() {
        val tree = listOf(
            step("s1", StepStatus.PENDING, step("s1a", StepStatus.PENDING)),
            step("s2", StepStatus.PENDING)
        )
        val next = PlanUtils.setStepStatusInTree(tree, "s1a", StepStatus.DONE)
        // Новый массив (изменения ниже по дереву)
        assertNotSameRef(tree, next)
        assertEquals(StepStatus.PENDING, next[0].status)
        assertEquals(StepStatus.DONE, next[0].steps!![0].status)
        // Исходное дерево не мутировано
        assertEquals(StepStatus.PENDING, tree[0].steps!![0].status)
    }

    @Test
    fun `setStepStatusInTree — статус уже совпадает, тот же массив по ссылке`() {
        val tree = listOf(step("s1", StepStatus.DONE), step("s2", StepStatus.PENDING))
        val same = PlanUtils.setStepStatusInTree(tree, "s1", StepStatus.DONE)
        assertSame("Без изменений должен вернуться ТОТ ЖЕ массив", tree, same)
    }

    @Test
    fun `setStepStatusInTree — шаг не найден, тот же массив`() {
        val tree = listOf(step("s1", StepStatus.PENDING))
        assertSame(tree, PlanUtils.setStepStatusInTree(tree, "nope", StepStatus.DONE))
    }

    @Test
    fun `setStepStatusInTree — несколько изменений в разных ветках`() {
        val tree = listOf(
            step("a", StepStatus.PENDING, step("a1", StepStatus.PENDING)),
            step("b", StepStatus.PENDING, step("b1", StepStatus.PENDING))
        )
        var next = PlanUtils.setStepStatusInTree(tree, "a1", StepStatus.IN_PROGRESS)
        next = PlanUtils.setStepStatusInTree(next, "b1", StepStatus.DONE)
        assertEquals(StepStatus.IN_PROGRESS, next[0].steps!![0].status)
        assertEquals(StepStatus.DONE, next[1].steps!![0].status)
    }

    @Test
    fun `stepStatusAt находит вложенные шаги и возвращает null для отсутствующих`() {
        val tree = listOf(step("s1", StepStatus.PENDING, step("deep", StepStatus.BLOCKED)))
        assertEquals(StepStatus.BLOCKED, PlanUtils.stepStatusAt(tree, "deep"))
        assertEquals(StepStatus.PENDING, PlanUtils.stepStatusAt(tree, "s1"))
        assertNull(PlanUtils.stepStatusAt(tree, "missing"))
        assertNull(PlanUtils.stepStatusAt(null, "s1"))
    }

    @Test
    fun `planProgressOf рекурсивно считает done-total-percent`() {
        // 2 done из 5 шагов всего по всем уровням вложенности (s1, s2, s2a, s2b, s3) → 40%
        val plan = Plan(
            id = "p1", title = "T", createdBy = "", createdAt = 0,
            status = PlanStatus.EXECUTING,
            steps = listOf(
                step("s1", StepStatus.DONE),
                step("s2", StepStatus.IN_PROGRESS, step("s2a", StepStatus.DONE), step("s2b", StepStatus.PENDING)),
                step("s3", StepStatus.PENDING)
            )
        )
        val progress = PlanUtils.planProgressOf(plan)!!
        assertEquals(2, progress.done)
        assertEquals(5, progress.total)
        assertEquals(40.0, progress.percent, 0.001)
        assertEquals(PlanStatus.EXECUTING, progress.status)
    }

    @Test
    fun `planProgressOf округляет percent до целого`() {
        // 2 done из 3 → 66.67 → 67
        val plan = Plan(
            id = "p1", title = "T", createdBy = "", createdAt = 0,
            status = PlanStatus.PLANNING,
            steps = listOf(
                step("s1", StepStatus.DONE),
                step("s2", StepStatus.DONE),
                step("s3", StepStatus.PENDING)
            )
        )
        assertEquals(67.0, PlanUtils.planProgressOf(plan)!!.percent, 0.001)
    }

    @Test
    fun `planProgressOf null без плана и при пустых шагах`() {
        assertNull(PlanUtils.planProgressOf(null))
        val empty = Plan("p", "T", createdBy = "", createdAt = 0, status = PlanStatus.PLANNING, steps = emptyList())
        assertNull(PlanUtils.planProgressOf(empty))
    }

    @Test
    fun `wireName даёт строковые статусы REST`() {
        with(PlanUtils) {
            assertEquals("pending", StepStatus.PENDING.wireName())
            assertEquals("in_progress", StepStatus.IN_PROGRESS.wireName())
            assertEquals("done", StepStatus.DONE.wireName())
            assertEquals("blocked", StepStatus.BLOCKED.wireName())
        }
    }

    private fun assertNotSameRef(a: List<*>, b: List<*>) {
        org.junit.Assert.assertNotSame("Ожидался новый массив", a, b)
    }
}
