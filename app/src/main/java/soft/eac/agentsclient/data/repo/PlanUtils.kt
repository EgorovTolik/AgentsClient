package soft.eac.agentsclient.data.repo

import soft.eac.agentsclient.data.model.Plan
import soft.eac.agentsclient.data.model.PlanProgress
import soft.eac.agentsclient.data.model.PlanStep
import soft.eac.agentsclient.data.model.StepStatus

/**
 * Чистые функции над деревом шагов плана.
 * Зеркало web/src/utils/plan.ts (1:1 семантика, включая identity-сохранение
 * «без лишних ререндеров» — здесь «без лишних emit StateFlow»).
 */
object PlanUtils {

    /**
     * Рекурсивный поиск шага по id (inline-шаги + встроенные подпланы через [PlanStep.steps]).
     * Зеркало plan.ts: findStep.
     */
    fun findStep(steps: List<PlanStep>?, stepId: String): PlanStep? {
        if (steps == null) return null
        for (s in steps) {
            if (s.id == stepId) return s
            val found = findStep(s.steps, stepId)
            if (found != null) return found
        }
        return null
    }

    /**
     * Прогресс плана (done/total по всем уровням вложенности). null — плана/шагов нет.
     * Зеркало plan.ts: planProgressOf (percent округляется до целого, как Math.round в web).
     */
    fun planProgressOf(plan: Plan?): PlanProgress? {
        if (plan == null || plan.steps.isEmpty()) return null
        var done = 0
        var total = 0
        fun countSteps(steps: List<PlanStep>) {
            for (step in steps) {
                total++
                if (step.status == StepStatus.DONE) done++
                val sub = step.steps
                if (!sub.isNullOrEmpty()) countSteps(sub)
            }
        }
        countSteps(plan.steps)
        return PlanProgress(
            done = done,
            total = total,
            percent = if (total > 0) Math.round(done.toDouble() / total * 100).toDouble() else 0.0,
            status = plan.status
        )
    }

    /**
     * Статус шага по id (для снапшота «до» при optimistic update). null — не найден.
     * Зеркало plan.ts: stepStatusAt.
     */
    fun stepStatusAt(steps: List<PlanStep>?, stepId: String): StepStatus? =
        findStep(steps, stepId)?.status

    /**
     * Immutable-обновление статуса шага в дереве: возвращает НОВЫЙ массив, если что-то
     * изменилось, и ТОТ ЖЕ самый массив-ссылка, если статус уже совпадал
     * (экономия emit StateFlow; зеркало plan.ts: setStepStatusInTree).
     */
    fun setStepStatusInTree(
        steps: List<PlanStep>,
        stepId: String,
        status: StepStatus
    ): List<PlanStep> {
        var changed = false
        val next = steps.map { s ->
            if (s.id == stepId) {
                if (s.status == status) return@map s
                changed = true
                s.copy(status = status)
            } else {
                val sub = s.steps
                if (!sub.isNullOrEmpty()) {
                    val newSub = setStepStatusInTree(sub, stepId, status)
                    if (newSub !== sub) {
                        changed = true
                        s.copy(steps = newSub)
                    } else s
                } else s
            }
        }
        return if (changed) next else steps
    }

    /** Имя статуса на проводе для REST тела {"status": ...} (план-эндпоинты web App.tsx). */
    fun StepStatus.wireName(): String = when (this) {
        StepStatus.PENDING -> "pending"
        StepStatus.IN_PROGRESS -> "in_progress"
        StepStatus.DONE -> "done"
        StepStatus.BLOCKED -> "blocked"
    }
}
