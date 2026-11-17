package xyz.her3.enco.core.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.ScreenElement
import xyz.her3.enco.core.guard.SettingsGuard

class Reflector(
    private val model: LlmClient? = null,
) {
    internal fun verifiedNavigation(
        goal: String,
        screen: Observation,
    ): String? {
        val page = SettingsPage.fromGoal(goal) ?: return null
        return page.titles.firstOrNull { title ->
            screen.elements.any { !it.canTap && it.label == SettingsGuard.pageTitle(title) }
        }
    }

    internal fun afterAction(
        performed: Boolean,
        current: List<ScreenElement>,
        recent: List<List<ScreenElement>>,
    ): Reflection =
        when {
            recent.size >= 3 && recent.takeLast(3).all { it == current } -> Reflection.STALLED

            recent.size >= 5 && recent[recent.lastIndex] != current &&
                recent.takeLast(5).let { it[0] == it[2] && it[2] == it[4] && it[1] == it[3] && it[3] == current } -> Reflection.STALLED

            !performed -> Reflection.REJECTED

            recent.last() == current -> Reflection.UNCHANGED

            else -> Reflection.CHANGED
        }

    internal suspend fun verify(
        goal: String,
        subgoal: Subgoal,
        screen: Observation,
        final: Boolean,
    ): Boolean {
        val client = model ?: return true
        val input =
            buildJsonObject {
                put("goal", goal)
                put("subgoal", subgoal.goal)
                put("evidence_expected", subgoal.evidence)
                put("final", final)
                put("visible_settings", screen.visibleSettings())
            }
        return decodeAgentReply<Verdict>(client.agentReply(prompt, input.toString()))?.verified == true
    }

    @Serializable
    private data class Verdict(
        val verified: Boolean,
    )

    private companion object {
        val prompt = checkNotNull(Reflector::class.java.getResource("/prompts/settings-reflector.md")).readText()
    }
}

internal enum class Reflection {
    STALLED,
    REJECTED,
    UNCHANGED,
    CHANGED,
}
