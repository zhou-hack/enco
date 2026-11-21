package xyz.her3.enco.core.perception

import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.IntRect
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.ScreenElement
import kotlin.math.abs

enum class RelocationStatus {
    RELOCATED,
    NOT_FOUND,
    AMBIGUOUS,
}

data class RelocationResult(
    val status: RelocationStatus,
    val action: Action? = null,
)

object ElementRelocator {
    private const val RESOURCE_MOVE_LIMIT = 240
    private const val SEMANTIC_MOVE_LIMIT = 160

    fun relocate(
        expected: Observation,
        current: Observation,
        action: Action,
    ): RelocationResult {
        val expectedTarget =
            expected.elements.firstOrNull { it.id == action.targetId() } ?: return RelocationResult(RelocationStatus.NOT_FOUND)
        val candidates =
            current.elements.filter { candidate ->
                candidate.label == expectedTarget.label &&
                    (expectedTarget.className == null || candidate.className == expectedTarget.className) &&
                    (expectedTarget.contextLabel == null || candidate.contextLabel == expectedTarget.contextLabel) &&
                    (
                        expectedTarget.resourceId.isNullOrBlank() || candidate.resourceId.isNullOrBlank() ||
                            candidate.resourceId == expectedTarget.resourceId
                    ) &&
                    candidate.supports(action)
            }
        if (candidates.size > 1) return RelocationResult(RelocationStatus.AMBIGUOUS)
        val candidate = candidates.singleOrNull() ?: return RelocationResult(RelocationStatus.NOT_FOUND)
        val resourceMatched =
            !expectedTarget.resourceId.isNullOrBlank() && candidate.resourceId == expectedTarget.resourceId
        val moveLimit = if (resourceMatched) RESOURCE_MOVE_LIMIT else SEMANTIC_MOVE_LIMIT
        if (!withinMoveLimit(expectedTarget.bounds, candidate.bounds, moveLimit)) {
            return RelocationResult(RelocationStatus.NOT_FOUND)
        }
        return RelocationResult(RelocationStatus.RELOCATED, action.withTarget(candidate.id))
    }

    private fun Action.targetId(): Int? =
        when (this) {
            is Action.Tap -> target
            is Action.LongPress -> target
            is Action.Scroll -> target
            is Action.Type -> target
            else -> null
        }

    private fun ScreenElement.supports(action: Action): Boolean =
        when (action) {
            is Action.Tap -> canTap
            is Action.LongPress -> canLongPress
            is Action.Scroll -> if (action.forward) canScrollForward else canScrollBackward
            is Action.Type -> canEdit
            else -> false
        }

    private fun Action.withTarget(target: Int): Action =
        when (this) {
            is Action.Tap -> copy(target = target)
            is Action.LongPress -> copy(target = target)
            is Action.Scroll -> copy(target = target)
            is Action.Type -> copy(target = target)
            else -> this
        }

    private fun withinMoveLimit(
        expected: IntRect?,
        current: IntRect?,
        limit: Int,
    ): Boolean {
        if (expected == null || current == null) return false
        val expectedX = (expected.left + expected.right) / 2
        val expectedY = (expected.top + expected.bottom) / 2
        val currentX = (current.left + current.right) / 2
        val currentY = (current.top + current.bottom) / 2
        return maxOf(abs(expectedX - currentX), abs(expectedY - currentY)) <= limit
    }
}
