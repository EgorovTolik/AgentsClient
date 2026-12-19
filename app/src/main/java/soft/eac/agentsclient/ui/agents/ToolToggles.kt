package soft.eac.agentsclient.ui.agents

/**
 * Чистая логика переключения disabledTools агента (зеркало AgentEditor.tsx toggleTool /
 * master-checkbox групп). Дельта denylist: инструмент «выключен» ⇔ имя в disabledTools;
 * дубликаты не допускаются (сервер делает new Set при merge).
 */
object ToolToggles {

    /** Единичный тулз-чекбокс: выключен → включить (убрать из denylist), иначе → выключить. */
    fun toggle(disabled: List<String>, tool: String): List<String> =
        if (tool in disabled) disabled - tool else disabled + tool

    /**
     * Мастер-чекбокс группы (web: allEnabled ? […disabledTools, …groupNames] : filterNot(groupNames)):
     * все включены → отключить всю группу; иначе → включить всю группу.
     */
    fun toggleGroup(disabled: List<String>, groupNames: List<String>, allEnabled: Boolean): List<String> =
        if (allEnabled) (disabled + groupNames).distinct() else disabled.filterNot { it in groupNames }

    /** включён ли тулз (не в denylist). */
    fun isEnabled(disabled: List<String>, tool: String): Boolean = tool !in disabled

    /** Сколько тулзов группы включено (счётчик «n/m» в шапке группы). */
    fun enabledCount(disabled: List<String>, groupNames: List<String>): Int =
        groupNames.count { isEnabled(disabled, it) }
}
