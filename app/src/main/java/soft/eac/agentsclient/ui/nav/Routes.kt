package soft.eac.agentsclient.ui.nav

/**
 * Навигационные маршруты — зеркала hash-роутов веб-версии (web/src/App.tsx):
 * #chat (главный), #agents, #skills, #settings, #training/:agentId/:sessionId (WP-6.1).
 * Drawer/sidebar — волна 3. R1: tab-root'ы нижнего NavigationBar описаны в [Routes.TAB_ROOTS].
 */
object Routes {
    const val CHAT = "chat"
    const val AGENTS = "agents"
    const val SKILLS = "skills"
    const val SETTINGS = "settings"

    /**
     * Корневые маршруты вкладок bottom-бара (Чат/Агенты/Навыки/Обучение/Настройки).
     * Вложенные роуты (training/{agentId}[/sessionId], mistakes/{ctxId}) бар скрывают —
     * back на них системный.
     */
    val TAB_ROOTS = setOf(CHAT, AGENTS, SKILLS, TRAINING, SETTINGS)

    /** Бар вкладок показывать только на tab-root; на вложенных экранах — скрыт. */
    fun isTabRoot(route: String?): Boolean = route != null && route in TAB_ROOTS

    // ---------- Обучение (WP-6.1; web App.tsx: route.startsWith("#/training/")) ----------

    /** Вход из drawer без агента: экран обучения с выбором агента. */
    const val TRAINING = "training"

    /** Список сессий обучения выбранного агента (#/training/:agentId). */
    const val TRAINING_AGENT = "training/{agentId}"

    /** Детальный экран (чат) сессии обучения (#/training/:agentId/:sessionId). */
    const val TRAINING_DETAIL = "training/{agentId}/{sessionId}"

    const val ARG_AGENT_ID = "agentId"
    const val ARG_SESSION_ID = "sessionId"

    fun trainingAgent(agentId: String): String = "training/$agentId"

    fun trainingDetail(agentId: String, sessionId: String): String = "training/$agentId/$sessionId"

    // ---------- Работа над ошибками (WP-6.2; web App.tsx: route.startsWith("#/mistakes/")) ----------

    /** Экран «Работа над ошибками» анализируемого контекста (#/mistakes/:ctxId). */
    const val MISTAKES = "mistakes/{ctxId}"

    const val ARG_CTX_ID = "ctxId"

    fun mistakes(ctxId: String): String = "mistakes/$ctxId"
}
