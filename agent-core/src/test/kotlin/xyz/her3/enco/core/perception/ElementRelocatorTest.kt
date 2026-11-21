package xyz.her3.enco.core.perception

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.IntRect
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.ScreenElement

class ElementRelocatorTest {
    @Test
    fun relocatesUniqueResourceTargetToCurrentId() {
        val expected = screen(element(1, resourceId = "app:id/search", bounds = IntRect(100, 100, 200, 200)))
        val current = screen(element(9, resourceId = "app:id/search", bounds = IntRect(150, 150, 250, 250)))

        val result = ElementRelocator.relocate(expected, current, Action.Tap(1))

        assertEquals(RelocationStatus.RELOCATED, result.status)
        assertEquals(Action.Tap(9), result.action)
    }

    @Test
    fun usesParentContextWhenResourceIdsAreReused() {
        val expected = screen(element(2, resourceId = "app:id/item", contextLabel = "结果B"))
        val current =
            screen(
                element(7, resourceId = "app:id/item", contextLabel = "结果A"),
                element(8, resourceId = "app:id/item", contextLabel = "结果B"),
            )

        val result = ElementRelocator.relocate(expected, current, Action.Tap(2))

        assertEquals(RelocationStatus.RELOCATED, result.status)
        assertEquals(Action.Tap(8), result.action)
    }

    @Test
    fun rejectsDuplicateSemanticCandidatesInsteadOfChoosingFirst() {
        val expected = screen(element(1, resourceId = null, contextLabel = null))
        val current = screen(element(4, resourceId = null, contextLabel = null), element(5, resourceId = null, contextLabel = null))

        val result = ElementRelocator.relocate(expected, current, Action.Tap(1))

        assertEquals(RelocationStatus.AMBIGUOUS, result.status)
        assertEquals(null, result.action)
    }

    @Test
    fun rejectsTargetThatMovedTooFar() {
        val expected = screen(element(1, resourceId = "app:id/search", bounds = IntRect(0, 0, 100, 100)))
        val current = screen(element(9, resourceId = "app:id/search", bounds = IntRect(800, 800, 900, 900)))

        val result = ElementRelocator.relocate(expected, current, Action.Tap(1))

        assertEquals(RelocationStatus.NOT_FOUND, result.status)
    }

    @Test
    fun relocatedTypeUsesCurrentEditableTarget() {
        val expected = screen(element(1, resourceId = "app:id/editor"))
        val current = screen(element(6, resourceId = "app:id/editor"))

        val result = ElementRelocator.relocate(expected, current, Action.Type(1, "标题", submit = true))

        assertEquals(RelocationStatus.RELOCATED, result.status)
        assertEquals(Action.Type(6, "标题", submit = true), result.action)
    }

    private fun screen(vararg elements: ScreenElement): Observation = Observation(1, elements.toList(), packageName = "test.app")

    private fun element(
        id: Int,
        resourceId: String? = "app:id/search",
        contextLabel: String? = "首页",
        bounds: IntRect = IntRect(100, 100, 200, 200),
    ): ScreenElement =
        ScreenElement(
            id = id,
            label = "搜索",
            canTap = true,
            canScrollForward = false,
            canScrollBackward = false,
            bounds = bounds,
            canEdit = true,
            className = "android.widget.TextView",
            resourceId = resourceId,
            contextLabel = contextLabel,
        )
}
