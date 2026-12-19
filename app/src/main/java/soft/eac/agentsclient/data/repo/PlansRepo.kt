package soft.eac.agentsclient.data.repo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import soft.eac.agentsclient.data.model.ContextMeta
import soft.eac.agentsclient.data.model.Plan
import soft.eac.agentsclient.data.model.PlanStatus
import soft.eac.agentsclient.data.model.PlanStep
import soft.eac.agentsclient.data.model.StepStatus
import soft.eac.agentsclient.data.net.MultiagentsApi
import soft.eac.agentsclient.data.net.describeError

/**
 * Состояние активных планов контекстов.
 * Зеркало web/src/hooks/usePlansState.ts + optimistic-патч статуса шага из App.tsx
 * (handlePlanStepStatus, WP-G/M3, откат WP-R2d).
 *
 * Ключ = ctxId; значение null — заглушка «Загрузка…»/«нет данных», отсутствие ключа — плана нет.
 */
class PlansRepo(
    private val api: MultiagentsApi,
    private val scope: CoroutineScope,
    /** Ошибки загрузки/оптимистичного патча (web: console.warn / notify sticky). По умолчанию глотаем. */
    private val onError: (String) -> Unit = {}
) {

    private val _plans = MutableStateFlow<Map<String, Plan?>>(emptyMap())

    /** ctxId → активный план (null — «загружается/нет данных», ключ отсутствует — плана нет). */
    val plans: StateFlow<Map<String, Plan?>> = _plans.asStateFlow()

    /** Заглушка «Загрузка…» (зеркало usePlansState.ts: stubPlan). */
    private fun stubPlan(planId: String) = Plan(
        id = planId,
        title = "Загрузка...",
        createdBy = "",
        createdAt = 0,
        status = PlanStatus.PLANNING,
        steps = emptyList()
    )

    /**
     * Инициализация из context.json (событие WS `contexts`).
     * Ревью 19 дек (B-M3): НЕ затираем уже загруженный план заглушкой «Загрузка…» —
     * существующее состояние сохраняем, а активный план переспрашиваем у сервера
     * (план мог поменяться между событиями). Новые контексты получают заглушки.
     *
     * Ревью правок (F-3/F-4/F-6/L-1):
     * - merge выполняется внутри [_plans.update] — запись атомарна относительно
     *   параллельного fetchActivePlan (Dispatchers.Default): свежий план, прилетевший
     *   между «прочитали/присвоили», не перезапишется заглушкой (L-1);
     * - в CAS-лямбду — только чистый расчёт next, без side-effect'ов (F-3); refetch
     *   активного ctx собирается по предварительному чтению и выполняется ПОСЛЕ update
     *   (даже теоретический stale-refetch безвреден: GET идемпотентен);
     * - [containsKey] различает «ключа нет» и «null = in-flight resetFirst»: null
     *   сохраняем и не дёргаем второй fetch (первый уже работает);
     * - refetch только активного контекста — остальные подтянутся WS-событиями плана.
     */
    fun initFromContexts(contexts: List<ContextMeta>, activeCtxId: String? = null) {
        // Refetch-цель определяется по предварительному состоянию; активный контекст
        // должен быть в списке и иметь не-null состояние (in-flight null не дёргаем).
        val pre = _plans.value
        val needsRefetch = activeCtxId != null &&
            pre[activeCtxId] != null &&
            contexts.any { it.id == activeCtxId && it.activePlanId != null }
        val toReload = if (needsRefetch) listOf(activeCtxId) else emptyList()

        _plans.update { latest ->
            val next = LinkedHashMap<String, Plan?>()
            for (c in contexts) {
                val pid = c.activePlanId ?: continue
                if (!latest.containsKey(c.id)) {
                    // Новый контекст — обычная заглушка.
                    next[c.id] = stubPlan(pid)
                } else {
                    // Актуальное значение из latest (могло обновиться параллельным fetch'ем).
                    next[c.id] = latest[c.id]
                }
            }
            next
        }
        toReload.forEach { reload(it) }
    }

    /** Заглушка + асинхронная загрузка активного плана контекста (context_loaded). */
    fun loadForContext(ctxId: String, planId: String) {
        _plans.update { it + (ctxId to stubPlan(planId)) }
        scope.launch { fetchActivePlan(ctxId) }
    }

    /** Перезагрузка активного плана (plan_created — resetFirst, plan_updated). */
    fun reload(ctxId: String, resetFirst: Boolean = false) {
        if (resetFirst) _plans.update { it + (ctxId to null) }
        scope.launch { fetchActivePlan(ctxId) }
    }

    /** Убрать план (plan_deleted). */
    fun clear(ctxId: String) {
        _plans.update { it - ctxId }
    }

    /**
     * Оптимистичный патч дерева шагов плана (результат [PlanUtils.setStepStatusInTree]).
     * Мгновенный отклик чекбоксов редактора до ответа сервера.
     */
    fun patchSteps(ctxId: String, steps: List<PlanStep>) {
        _plans.update { ap ->
            val plan = ap[ctxId] ?: return@update ap
            ap + (ctxId to plan.copy(steps = steps))
        }
    }

    /**
     * Optimistic-смена статуса шага: REST setStepStatus + откат при ошибке —
     * семантика App.tsx handlePlanStepStatus:
     *  - снапшот «до» берём из ТЕКУЩЕГО состояния (не stale);
     *  - если статус уже совпадает — no-op;
     *  - откат ставит назад ТОЛЬКО статус нашего шага против текущего дерева
     *    (за время pending-запроса plan_updated мог принести чужие успешные правки).
     */
    suspend fun setStepStatusOptimistic(ctxId: String, stepId: String, status: StepStatus) {
        val snapshot = _plans.value[ctxId] ?: return
        val prevStatus = PlanUtils.stepStatusAt(snapshot.steps, stepId) ?: return
        if (prevStatus == status) return
        patchSteps(ctxId, PlanUtils.setStepStatusInTree(snapshot.steps, stepId, status))
        try {
            api.setStepStatus(ctxId, snapshot.id, stepId, with(PlanUtils) { status.wireName() })
        } catch (e: Exception) {
            // Откат против ТЕКУЩЕГО дерева и только если это тот же план.
            val current = _plans.value[ctxId]
            if (current != null && current.id == snapshot.id) {
                patchSteps(ctxId, PlanUtils.setStepStatusInTree(current.steps, stepId, prevStatus))
            }
            onError("Не удалось обновить статус шага: ${describeError(e)}")
        }
    }

    /** GET active-plan; ошибки — в onError. План не найден — состояние не трогаем (зеркало web). */
    private suspend fun fetchActivePlan(ctxId: String) {
        try {
            val plan = api.activePlan(ctxId)
            if (plan != null) _plans.update { it + (ctxId to plan) }
        } catch (e: Exception) {
            onError("Не удалось загрузить активный план ${ctxId}: ${describeError(e)}")
        }
    }
}
