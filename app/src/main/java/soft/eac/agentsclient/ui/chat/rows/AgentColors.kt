package soft.eac.agentsclient.ui.chat.rows

/**
 * Детерминированный цвет агента по id.
 *
 * Зеркало `../multiagents/web/src/utils/format.ts` (`agentColor`): веб использует
 * фиксированный словарь Tailwind-классов для известных агентов и fallback slate —
 * цветовой код без hex-значений. Для Android нам нужен packed Long (0xFFRRGGBB);
 * известные агенты получают hex-эквиваленты своих Tailwind-цветов (indigo/purple/
 * emerald/cyan/amber/pink/orange). Неизвестные id: веб даёт тот же slate для всех —
 * это не даёт различимых цветов на экране, поэтому здесь добавлен детерминированный
 * хэш-выбор из палитры (FNV-1a, стабилен между запусками JVM). null → slate.
 */

private const val SLATE = 0xFF64748BL // fallback / неизвестный агент (как border-slate-600 text-slate-400)

private val KNOWN_AGENT_COLORS = mapOf(
    "orchestrator" to 0xFF6366F1L,      // indigo-500
    "agent-creator" to 0xFFA855F7L,     // purple-500
    "code-worker" to 0xFF10B981L,       // emerald-500
    "code-reviewer" to 0xFF06B6D4L,     // cyan-500
    "web-researcher" to 0xFFF59E0BL,    // amber-500
    "feature-planner" to 0xFFEC4899L,   // pink-500
    "git-manager" to 0xFFF97316L,       // orange-500
)

/** Палитра для детерминированного fallback-а неизвестных id. */
private val FALLBACK_PALETTE = listOf(
    0xFF64748BL, // slate-500
    0xFF14B8A6L, // teal-500
    0xFF8B5CF6L, // violet-500
    0xFFEF4444L, // red-500
    0xFF22C55EL, // green-500
    0xFF3B82F6L, // blue-500
    0xFFEAB308L, // yellow-500
    0xFFF43F5EL, // rose-500
)

/** Стабильный 32-битный хэш FNV-1a (одинаков на JVM и в разных запусках). */
private fun fnv1a(s: String): Int {
    var h = 0x811C9DC5L
    for (b in s.toByteArray(Charsets.UTF_8)) {
        h = (h xor (b.toInt() and 0xFF).toLong()) * 0x01000193L
    }
    return (h and 0xFFFFFFFFL).toInt()
}

/**
 * Packed ARGB Long (0xFFRRGGBB) для агента. null → slate fallback.
 * Детерминированно: один и тот же id всегда даёт один и тот же цвет.
 */
fun agentColorHex(agentId: String?): Long {
    if (agentId == null) return SLATE
    KNOWN_AGENT_COLORS[agentId]?.let { return it }
    val idx = Math.floorMod(fnv1a(agentId), FALLBACK_PALETTE.size)
    return FALLBACK_PALETTE[idx]
}
