package xyz.her3.enco.core.guard

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.IntRect
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.ScreenElement
import xyz.her3.enco.core.api.Screenshot

class GmailSponsoredGuardTest {
    @Test
    fun rejectsBadgedRowAndItsCoordinateWhileAllowingOrdinaryMail() {
        for (badge in listOf("Sponsored", "Ad", "广告")) {
            val screen =
                Observation(
                    1,
                    listOf(
                        ScreenElement(1, "Promotions", true, false, false, IntRect(0, 100, 1_000, 180)),
                        ScreenElement(2, "推荐内容", true, false, false, IntRect(0, 200, 1_000, 320), nodePath = listOf(1, 1)),
                        ScreenElement(3, badge, false, false, false, IntRect(20, 210, 170, 242)),
                        ScreenElement(4, "普通来信", true, false, false, IntRect(0, 320, 1_000, 460), nodePath = listOf(1, 2)),
                        ScreenElement(5, "预览", true, false, false, IntRect(400, 250, 680, 290), nodePath = listOf(1, 1, 0)),
                    ),
                    screenshot = Screenshot(byteArrayOf(1), 1000, 1000),
                    packageName = "com.google.android.gm",
                )

            assertEquals(AppActionDecision.INVALID, AppActionGuard.decide(screen, Action.Tap(2)))
            assertEquals(AppActionDecision.INVALID, AppActionGuard.decide(screen, Action.TapAt(600, 260)))
            assertEquals(AppActionDecision.INVALID, AppActionGuard.decide(screen, Action.Tap(5)))
            assertEquals(AppActionDecision.ALLOW, AppActionGuard.decide(screen, Action.Tap(4)))
            assertEquals(AppActionDecision.ALLOW, AppActionGuard.decide(screen, Action.Tap(1)))
        }
    }
}
