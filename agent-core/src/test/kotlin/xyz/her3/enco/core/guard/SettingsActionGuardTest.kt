package xyz.her3.enco.core.guard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.IntRect
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.RawNode
import xyz.her3.enco.core.perception.ElementCompressor

class SettingsActionGuardTest {
    @Test
    fun ordinarySettingsHomeCanScrollAndOpenDisplayInEitherLanguage() {
        listOf(
            Triple("Settings", "Display", "Password, fingerprint & face"),
            Triple("设置", "显示与亮度", "密码、指纹与面容"),
        ).forEach { (home, display, sensitive) ->
            val screen =
                observe(
                    toolbar,
                    toolbarTitle(home),
                    RawNode(listOf(1), IntRect(0, 100, 1000, 1000), canScrollForward = true),
                    RawNode(listOf(1, 0), IntRect(0, 200, 1000, 300), text = display, canTap = true),
                    RawNode(listOf(1, 1), IntRect(0, 400, 1000, 500), text = sensitive, canTap = true),
                )

            assertFalse(AppActionGuard.protectedScreen(screen))
            assertEquals(
                AppActionDecision.ALLOW,
                AppActionGuard.decide(screen, Action.Scroll(screen.elements.single { it.canScrollForward }.id, true)),
            )
            assertEquals(
                AppActionDecision.ALLOW,
                AppActionGuard.decide(screen, Action.Tap(screen.elements.single { it.label == display }.id)),
            )
            assertEquals(
                AppActionDecision.TAKE_OVER,
                AppActionGuard.decide(
                    screen,
                    Action.Tap(
                        screen.elements
                            .single {
                                it.label ==
                                    sensitive
                            }.id,
                    ),
                ),
            )
        }
    }

    @Test
    fun sensitiveToolbarAndCredentialInputStillRequireTakeover() {
        assertTrue(AppActionGuard.protectedScreen(observe(toolbar, toolbarTitle("Permissions and Privacy"))))
        assertTrue(AppActionGuard.protectedScreen(observe(toolbar, toolbarTitle("开发者选项"))))
        assertTrue(
            AppActionGuard.protectedScreen(
                observe(toolbar, toolbarTitle("Settings"), RawNode(listOf(2), IntRect(0, 100, 1000, 150), canEdit = true, password = true)),
            ),
        )
    }

    @Test
    fun coordinatesOnUnmarkedSensitiveRowAreBlockedOutsideLabelBounds() {
        val screen =
            observe(
                toolbar,
                toolbarTitle("Settings"),
                RawNode(
                    listOf(1),
                    IntRect(0, 100, 1000, 1000),
                    className = "androidx.recyclerview.widget.RecyclerView",
                    canScrollForward = true,
                ),
                RawNode(listOf(1, 0), IntRect(0, 250, 1000, 350)),
                RawNode(listOf(1, 0, 0), IntRect(200, 275, 700, 325), text = "Permissions and Privacy"),
            )

        assertFalse(AppActionGuard.protectedScreen(screen))
        assertTrue(SettingsGuard.isProtectedTouch(screen, 950, 260))
        assertFalse(SettingsGuard.isProtectedTouch(screen, 950, 200))
    }

    private fun observe(vararg nodes: RawNode): Observation =
        Observation(
            1,
            ElementCompressor.compress(nodes.toList(), 1000, 1000).elements,
            rawNodes = nodes.toList(),
            packageName = SettingsGuard.PACKAGE_NAME,
        )

    private fun toolbarTitle(title: String) = RawNode(listOf(0, 0), IntRect(100, 0, 850, 100), text = title)

    private val toolbar = RawNode(listOf(0), IntRect(0, 0, 1000, 100), resourceId = "com.android.settings:id/action_bar")
}
