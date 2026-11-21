package xyz.her3.enco.device.stage

import android.os.RemoteException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.agent.AppPerformResult
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.StageKind
import xyz.her3.enco.core.api.StageRequest
import xyz.her3.enco.device.shell.IEncoShellService
import xyz.her3.enco.device.shell.IEncoVirtualStage
import xyz.her3.enco.device.shell.ScreenFrame
import xyz.her3.enco.device.shell.SettingsFrame
import xyz.her3.enco.device.shell.ShellCallTimeoutException
import xyz.her3.enco.device.shell.ShellFrame
import xyz.her3.enco.device.shell.ShellNode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MainScreenDeviceTest {
    @Test
    fun observeMapsNodesAndCompressesElements() =
        runBlocking {
            val service = FakeShell()
            val device = MainScreenDevice(service)

            val observation = device.observe()

            assertNotNull(observation)
            assertEquals("com.android.settings", observation?.packageName)
            assertEquals(2, observation?.rawNodes?.size)
            assertEquals(1, observation?.elements?.size)
            assertEquals("搜索", observation?.elements?.single()?.label)
            assertTrue(observation?.elements?.single()?.canEdit == true)
            assertEquals("android.widget.EditText", observation?.elements?.single()?.className)
            assertEquals("com.android.settings:id/search", observation?.elements?.single()?.resourceId)
            assertEquals("com.android.settings:id/search", observation?.rawNodes?.get(1)?.resourceId)
        }

    @Test
    fun missingFrameDiscardsThePreviousActionTarget() =
        runBlocking {
            val service = FakeShell()
            val device = MainScreenDevice(service)
            val observation = requireNotNull(device.observe())

            service.frameAvailable = false
            assertNull(device.observe())
            assertFalse(device.perform(Action.Tap(observation.elements.single().id)).success)
            assertNull(service.tapArgs)

            service.frameAvailable = true
            assertNotNull(device.observe())
        }

    @Test
    fun modelCanReadWhileShellIsBusyAndActionsRequireAShellFrame() =
        runBlocking {
            val service = FakeShell()
            val readOnlyFrame = requireNotNull(service.observeMainScreen()).apply { id = 0 }
            service.missingFrames = 1
            val device = MainScreenDevice(service, readMainScreen = { readOnlyFrame })

            val readOnly = requireNotNull(device.observeForModel())
            val action = Action.Tap(readOnly.elements.single().id)
            assertEquals(0L, readOnly.id)
            assertFalse(device.perform(readOnly, action))
            assertNull(service.tapArgs)
            assertEquals(1, service.missingFrames)

            val checked = requireNotNull(device.observeForAction())
            assertEquals(7L, checked.id)
            assertEquals(readOnly.elements, checked.elements)
            assertTrue(device.perform(checked, action))
            assertEquals(listOf(500, 50), service.tapArgs)
        }

    @Test
    fun tapUsesElementCenterAndTypeUsesEditPath() =
        runBlocking {
            val service = FakeShell()
            val device = MainScreenDevice(service)
            val observation = requireNotNull(device.observe())
            val element = observation.elements.single()

            assertTrue(device.perform(observation, Action.Tap(element.id)))
            assertEquals(listOf(500, 50), service.tapArgs)

            assertTrue(device.perform(observation, Action.Type(element.id, "亮度", submit = true)))
            assertEquals(listOf(0, 0), service.setTextPath?.toList())
            assertEquals("亮度", service.setTextValue)
            assertTrue(service.enterPressed)
        }

    @Test
    fun touchInterceptorGetsTheActualStartAndCanRejectBlindCoordinates() =
        runBlocking {
            val service = FakeShell()
            val starts = mutableListOf<Pair<Int, Int>>()
            val device =
                MainScreenDevice(
                    service,
                    performTouch = { x, y, requiresVisiblePoint, perform ->
                        starts += x to y
                        !requiresVisiblePoint && perform()
                    },
                )
            val observation = requireNotNull(device.observe())

            assertTrue(device.perform(observation, Action.Tap(observation.elements.single().id)))
            assertFalse(device.perform(observation, Action.TapAt(900, 300)))
            assertEquals(listOf(500 to 50, 900 to 300), starts)
            assertEquals(listOf(500, 50), service.tapArgs)
        }

    @Test
    fun typeHidesMainScreenOverlayThroughoutPasteAndSubmit() =
        runBlocking {
            val service = FakeShell()
            var withoutOverlayCalls = 0
            val device =
                MainScreenDevice(
                    service,
                    performWithoutOverlay = { action ->
                        withoutOverlayCalls++
                        action()
                    },
                )
            val observation = requireNotNull(device.observe())
            val element = observation.elements.single()

            assertTrue(device.perform(observation, Action.Type(element.id, "标题", submit = true)))
            assertEquals(1, withoutOverlayCalls)
            assertEquals("标题", service.setTextValue)
            assertTrue(service.enterPressed)
        }

    @Test
    fun typeAllowsUnpreservableClipboardByDefault() =
        runBlocking {
            val service = FakeShell()
            val device = MainScreenDevice(service)
            val observation = requireNotNull(device.observe())

            assertTrue(device.perform(observation, Action.Type(observation.elements.single().id, "标题")))
            assertEquals(listOf(true), service.allowUnpreservedValues)
        }

    @Test
    fun unverifiedTextInputIsUnknownInsteadOfSuccess() =
        runBlocking {
            val service = FakeShell().apply { textResult = IEncoShellService.TEXT_INPUT_UNKNOWN }
            val device = MainScreenDevice(service)
            val observation = requireNotNull(device.observe())
            val action = Action.Type(observation.elements.single().id, "标题", submit = true)

            assertEquals(AppPerformResult.DEVICE_UNKNOWN, device.performDetailed(observation, action))
            assertFalse(device.perform(observation, action))
            assertFalse(service.enterPressed)
        }

    @Test
    fun detailedTextFailuresKeepTheirInternalReasons() =
        runBlocking {
            val expected =
                mapOf(
                    IEncoShellService.TEXT_INPUT_TARGET_CHANGED to AppPerformResult.TARGET_CHANGED,
                    IEncoShellService.TEXT_INPUT_AUTOMATION_UNAVAILABLE to AppPerformResult.AUTOMATION_UNAVAILABLE,
                    IEncoShellService.TEXT_INPUT_INJECTION_FAILED to AppPerformResult.INJECTION_FAILED,
                )
            expected.forEach { (textResult, performResult) ->
                val service = FakeShell().apply { this.textResult = textResult }
                val device = MainScreenDevice(service)
                val observation = requireNotNull(device.observe())
                val action = Action.Type(observation.elements.single().id, "标题")

                assertEquals(performResult, device.performDetailed(observation, action))
            }
        }

    @Test
    fun successfulSemanticTapNeverAddsCoordinateTap() =
        runBlocking {
            val service =
                FakeShell().apply {
                    frameNodes = clickableNodes()
                    semanticResult = IEncoShellService.ACTION_DISPATCHED
                }
            val device = MainScreenDevice(service)
            val observation = requireNotNull(device.observe())
            val element = observation.elements.single()

            assertTrue(device.perform(observation, Action.Tap(element.id)))
            assertEquals(listOf(listOf(0) to IEncoShellService.NODE_ACTION_TAP), service.semanticActions)
            assertNull(service.tapArgs)
            assertEquals("semantic_node", device.consumeActionChannel())
            assertNull(device.consumeActionChannel())
        }

    @Test
    fun failedSemanticTapFallsBackToClickableAncestorCenter() =
        runBlocking {
            val service =
                FakeShell().apply {
                    frameNodes = clickableNodes()
                    semanticResult = IEncoShellService.ACTION_FAILED
                }
            val device = MainScreenDevice(service)
            val observation = requireNotNull(device.observe())
            val element = observation.elements.single()

            assertTrue(device.perform(observation, Action.Tap(element.id)))
            assertEquals(listOf(listOf(0) to IEncoShellService.NODE_ACTION_TAP), service.semanticActions)
            assertEquals(listOf(300, 200), service.tapArgs)
            assertEquals("coordinate", device.consumeActionChannel())
        }

    @Test
    fun cancelledSemanticCallNeverFallsBackToCoordinates() =
        runBlocking {
            val finished = CountDownLatch(1)
            val service =
                FakeShell().apply {
                    frameNodes = clickableNodes()
                    semanticResult = IEncoShellService.ACTION_FAILED
                    semanticDelayMs = 50
                    semanticFinished = finished
                }
            val device = MainScreenDevice(service)
            val observation = requireNotNull(device.observe())
            val element = observation.elements.single()

            val result = withTimeoutOrNull(5) { device.performDetailed(observation, Action.Tap(element.id)) }

            assertNull(result)
            assertTrue(finished.await(1, TimeUnit.SECONDS))
            assertEquals(0, service.tapCalls)
        }

    @Test
    fun unknownCoordinateTapDoesNotRetryOrLoseItsChannel() =
        runBlocking {
            val service =
                FakeShell().apply {
                    frameNodes = clickableNodes()
                    semanticResult = IEncoShellService.ACTION_FAILED
                    tapResult = IEncoShellService.ACTION_UNKNOWN
                }
            val device = MainScreenDevice(service)
            val observation = requireNotNull(device.observe())
            val element = observation.elements.single()

            assertEquals(AppPerformResult.DEVICE_UNKNOWN, device.performDetailed(observation, Action.Tap(element.id)))
            assertEquals(1, service.tapCalls)
            assertEquals("coordinate", device.consumeActionChannel())
        }

    @Test
    fun staleSemanticTargetDoesNotFallBackToBlindCoordinates() =
        runBlocking {
            val service =
                FakeShell().apply {
                    frameNodes = clickableNodes()
                    semanticResult = IEncoShellService.ACTION_TARGET_CHANGED
                }
            val device = MainScreenDevice(service)
            val observation = requireNotNull(device.observe())
            val element = observation.elements.single()

            assertEquals(AppPerformResult.TARGET_CHANGED, device.performDetailed(observation, Action.Tap(element.id)))
            assertEquals(0, service.tapCalls)
            assertEquals("semantic_node", device.consumeActionChannel())
        }

    @Test
    fun launchRoutesPackageAndKnownNamesAndRejectsUnknown() =
        runBlocking {
            val service = FakeShell()
            val device = MainScreenDevice(service)

            assertTrue(device.launchApp("com.android.settings").success)
            assertEquals("com.android.settings", service.launchedPackage)
            assertTrue(device.launchApp("设置").success)
            assertEquals(IEncoShellService.APP_SETTINGS, service.launchedApp)
            assertFalse(device.launchApp("bad package;rm").success)
            assertFalse(device.perform(Action.Finish(true, "done")).success)
        }

    @Test
    fun openRejectsNonMainStage() =
        runBlocking {
            val device = MainScreenDevice(FakeShell())
            val error = runCatching { device.open(StageRequest(StageKind.VIRTUAL_DISPLAY)) }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
        }

    @Test
    fun virtualStageDoesNotUseMainScreenOrItsOverlayWhenAnActionFails() =
        runBlocking {
            val service = FakeShell()
            val frame = requireNotNull(service.observeMainScreen())
            var virtualTap: List<Int>? = null
            val virtual =
                object : IEncoVirtualStage {
                    override fun getDisplayId() = 12

                    override fun launchPackage(packageName: String) = true

                    override fun observe() = frame

                    override fun tap(
                        frameId: Long,
                        x: Int,
                        y: Int,
                    ): Int {
                        virtualTap = listOf(x, y)
                        return IEncoShellService.ACTION_FAILED
                    }

                    override fun longPress(
                        frameId: Long,
                        x: Int,
                        y: Int,
                    ) = IEncoShellService.ACTION_FAILED

                    override fun swipe(
                        frameId: Long,
                        fromX: Int,
                        fromY: Int,
                        toX: Int,
                        toY: Int,
                    ) = IEncoShellService.ACTION_FAILED

                    override fun setText(
                        frameId: Long,
                        path: IntArray,
                        text: String,
                        submit: Boolean,
                        allowUnpreserved: Boolean,
                    ) = IEncoShellService.TEXT_INPUT_FAILED

                    override fun back(frameId: Long) = IEncoShellService.ACTION_FAILED

                    override fun performNodeAction(
                        frameId: Long,
                        path: IntArray,
                        action: Int,
                    ) = IEncoShellService.ACTION_FAILED

                    override fun close() = Unit

                    override fun asBinder(): android.os.IBinder = error("本地测试不使用 Binder")
                }
            val device =
                MainScreenDevice(
                    service,
                    readMainScreen = { error("虚拟屏不读物理屏") },
                    captureFrame = { error("虚拟屏不取物理屏画面") },
                    performTouch = { _, _, _, _ -> error("虚拟屏不操作物理屏浮层") },
                    virtualStage = virtual,
                )

            assertEquals("12", device.open(StageRequest(StageKind.VIRTUAL_DISPLAY)).id)
            assertTrue(device.launchApp("test.calculator").success)
            val observation = requireNotNull(device.observeForModel())
            assertFalse(device.perform(observation, Action.Tap(observation.elements.single().id)))
            assertEquals(listOf(500, 50), virtualTap)
            assertNull(service.tapArgs)
            assertNull(service.launchedPackage)
        }

    @Test
    fun observationReconnectsOnceAndLaterActionUsesRecoveredService() =
        runBlocking {
            val failed = FakeShell().apply { observeError = RemoteException("dead") }
            val recovered = FakeShell()
            var recoveries = 0
            val device =
                MainScreenDevice(
                    failed,
                    recoverService = {
                        recoveries++
                        recovered
                    },
                )

            val observation = requireNotNull(device.observeForAction())
            val performed = device.perform(observation, Action.Tap(observation.elements.single().id))

            assertTrue(performed)
            assertEquals(1, recoveries)
            assertNull(failed.tapArgs)
            assertEquals(listOf(500, 50), recovered.tapArgs)
        }

    @Test
    fun launchReconnectsOnceAndOnlyLaunchesOnRecoveredService() =
        runBlocking {
            val failed = FakeShell().apply { launchError = RemoteException("dead") }
            val recovered = FakeShell()
            var recoveries = 0
            val device =
                MainScreenDevice(
                    failed,
                    recoverService = {
                        recoveries++
                        recovered
                    },
                )

            val result = device.launchApp("com.android.settings")

            assertTrue(result.success)
            assertEquals(1, recoveries)
            assertNull(failed.launchedPackage)
            assertEquals("com.android.settings", recovered.launchedPackage)
        }

    @Test
    fun remoteActionFailureIsUnknownAndNeverRetriedOrReconnected() =
        runBlocking {
            val service = FakeShell().apply { tapError = RemoteException("dead") }
            val device = MainScreenDevice(service, recoverService = { error("动作异常后不得重连") })
            val observation = requireNotNull(device.observe())

            val result = device.performDetailed(observation, Action.Tap(observation.elements.single().id))

            assertEquals(AppPerformResult.DEVICE_EXCEPTION, result)
            assertEquals(1, service.tapCalls)
            assertNull(service.tapArgs)
        }

    @Test
    fun queueTimeoutIsNotExecutedForTouchOrTextInput() =
        runBlocking {
            val tapService = FakeShell().apply { tapError = ShellCallTimeoutException() }
            val tapDevice = MainScreenDevice(tapService)
            val tapObservation = requireNotNull(tapDevice.observe())

            assertEquals(
                AppPerformResult.DEVICE_QUEUE_TIMEOUT,
                tapDevice.performDetailed(tapObservation, Action.Tap(tapObservation.elements.single().id)),
            )
            assertEquals(1, tapService.tapCalls)

            val textService = FakeShell().apply { textError = ShellCallTimeoutException() }
            val textDevice = MainScreenDevice(textService)
            val textObservation = requireNotNull(textDevice.observe())

            assertEquals(
                AppPerformResult.DEVICE_QUEUE_TIMEOUT,
                textDevice.performDetailed(textObservation, Action.Type(textObservation.elements.single().id, "标题")),
            )
            assertEquals(1, textService.textCalls)
        }

    @Test
    fun virtualObservationRebuildsStageAndRelaunchesCurrentApp() =
        runBlocking {
            val frame = requireNotNull(FakeShell().observeMainScreen())
            val failed = FakeVirtualStage(frame)
            val recovered = FakeVirtualStage(frame, displayId = 13)
            var recoveries = 0
            val device =
                MainScreenDevice(
                    FakeShell(),
                    virtualStage = failed,
                    recoverVirtualStage = {
                        recoveries++
                        recovered
                    },
                )
            assertNotNull(device.observeForModel())
            failed.observeError = RemoteException("dead")

            val observation = requireNotNull(device.observeForAction())

            assertEquals("com.android.settings", observation.packageName)
            assertEquals(1, recoveries)
            assertEquals(listOf("com.android.settings"), recovered.launchedPackages)
            assertEquals("13", device.open(StageRequest(StageKind.VIRTUAL_DISPLAY)).id)
        }

    @Test
    fun virtualLaunchRebuildsStageAndLaunchesOnlyOnReplacement() =
        runBlocking {
            val frame = requireNotNull(FakeShell().observeMainScreen())
            val failed = FakeVirtualStage(frame).apply { launchError = RemoteException("dead") }
            val recovered = FakeVirtualStage(frame)
            var recoveries = 0
            val device =
                MainScreenDevice(
                    FakeShell(),
                    virtualStage = failed,
                    recoverVirtualStage = {
                        recoveries++
                        recovered
                    },
                )

            assertTrue(device.launchApp("test.calculator").success)
            assertEquals(1, recoveries)
            assertEquals(1, failed.launchCalls)
            assertTrue(failed.launchedPackages.isEmpty())
            assertEquals(listOf("test.calculator"), recovered.launchedPackages)
        }

    @Test
    fun virtualRemoteActionFailureIsUnknownAndDoesNotRebuildOrRetry() =
        runBlocking {
            val frame = requireNotNull(FakeShell().observeMainScreen())
            val failed = FakeVirtualStage(frame)
            val recovered = FakeVirtualStage(frame)
            var recoveries = 0
            val device =
                MainScreenDevice(
                    FakeShell(),
                    virtualStage = failed,
                    recoverVirtualStage = {
                        recoveries++
                        recovered
                    },
                )
            val observation = requireNotNull(device.observeForModel())
            failed.tapError = RemoteException("dead")

            val result = device.performDetailed(observation, Action.Tap(observation.elements.single().id))

            assertEquals(AppPerformResult.DEVICE_EXCEPTION, result)
            assertEquals(1, failed.tapCalls)
            assertEquals(0, recovered.tapCalls)
            assertEquals(0, recoveries)
        }

    private fun clickableNodes(): Array<ShellNode> =
        arrayOf(
            ShellNode().apply {
                nodePath = intArrayOf(0)
                left = 100
                top = 200
                right = 500
                bottom = 600
                packageName = "com.android.settings"
                contentDescription = "项目"
                visible = true
                enabled = true
                canTap = true
            },
            ShellNode().apply {
                nodePath = intArrayOf(0, 0)
                left = 120
                top = 220
                right = 180
                bottom = 280
                packageName = "com.android.settings"
                text = "项目"
                visible = true
                enabled = true
            },
        )

    private class FakeVirtualStage(
        private val frame: ShellFrame,
        private val displayId: Int = 12,
    ) : IEncoVirtualStage {
        var observeError: RemoteException? = null
        var launchError: RemoteException? = null
        var tapError: RemoteException? = null
        var launchCalls = 0
        var tapCalls = 0
        val launchedPackages = mutableListOf<String>()

        override fun getDisplayId() = displayId

        override fun launchPackage(packageName: String): Boolean {
            launchCalls++
            launchError?.let { throw it }
            launchedPackages += packageName
            return true
        }

        override fun observe(): ShellFrame? {
            observeError?.let { throw it }
            return frame
        }

        override fun tap(
            frameId: Long,
            x: Int,
            y: Int,
        ): Int {
            tapCalls++
            tapError?.let { throw it }
            return IEncoShellService.ACTION_DISPATCHED
        }

        override fun longPress(
            frameId: Long,
            x: Int,
            y: Int,
        ) = IEncoShellService.ACTION_FAILED

        override fun swipe(
            frameId: Long,
            fromX: Int,
            fromY: Int,
            toX: Int,
            toY: Int,
        ) = IEncoShellService.ACTION_FAILED

        override fun setText(
            frameId: Long,
            path: IntArray,
            text: String,
            submit: Boolean,
            allowUnpreserved: Boolean,
        ) = IEncoShellService.TEXT_INPUT_FAILED

        override fun back(frameId: Long) = IEncoShellService.ACTION_FAILED

        override fun performNodeAction(
            frameId: Long,
            path: IntArray,
            action: Int,
        ) = IEncoShellService.ACTION_FAILED

        override fun close() = Unit

        override fun asBinder(): android.os.IBinder = error("本地测试不使用 Binder")
    }

    private class FakeShell : IEncoShellService {
        var frameAvailable = true
        var observeError: RemoteException? = null
        var launchError: RemoteException? = null
        var tapError: Exception? = null
        var textError: Exception? = null
        var tapCalls = 0
        var textCalls = 0
        var missingFrames = 0
        var frameNodes: Array<ShellNode>? = null
        var semanticResult = IEncoShellService.ACTION_FAILED
        var semanticDelayMs = 0L
        var semanticFinished: CountDownLatch? = null
        var tapResult = IEncoShellService.ACTION_DISPATCHED
        val semanticActions = mutableListOf<Pair<List<Int>, Int>>()
        var tapArgs: List<Int>? = null
        var setTextPath: IntArray? = null
        var setTextValue: String? = null
        var textResult = IEncoShellService.TEXT_INPUT_SUCCEEDED
        val allowUnpreservedValues = mutableListOf<Boolean>()
        var enterPressed = false
        var launchedPackage: String? = null
        var launchedApp: Int? = null

        override fun observeMainScreen(): ShellFrame? {
            val error = observeError
            if (error != null) {
                observeError = null
                throw error
            }
            if (!frameAvailable) return null
            if (missingFrames > 0) {
                missingFrames--
                return null
            }
            return ShellFrame().apply {
                id = 7
                image = null
                packageName = "com.android.settings"
                width = 1000
                height = 2000
                nodes =
                    frameNodes ?: arrayOf(
                        ShellNode().apply {
                            nodePath = intArrayOf(0)
                            left = 0
                            top = 0
                            right = 1000
                            bottom = 200
                            packageName = "com.android.settings"
                            visible = true
                            enabled = true
                        },
                        ShellNode().apply {
                            nodePath = intArrayOf(0, 0)
                            left = 0
                            top = 0
                            right = 1000
                            bottom = 200
                            packageName = "com.android.settings"
                            className = "android.widget.EditText"
                            resourceId = "com.android.settings:id/search"
                            text = "搜索"
                            visible = true
                            enabled = true
                            canEdit = true
                        },
                    )
            }
        }

        override fun tap(
            frameId: Long,
            x: Int,
            y: Int,
        ): Int {
            tapCalls++
            tapError?.let { throw it }
            tapArgs = listOf(x, y)
            return tapResult
        }

        override fun performNodeAction(
            frameId: Long,
            path: IntArray,
            action: Int,
        ): Int {
            semanticActions += path.toList() to action
            try {
                if (semanticDelayMs > 0) Thread.sleep(semanticDelayMs)
            } finally {
                semanticFinished?.countDown()
            }
            return semanticResult
        }

        override fun setText(
            frameId: Long,
            path: IntArray,
            text: String,
            allowUnpreserved: Boolean,
        ): Int {
            textCalls++
            textError?.let { throw it }
            setTextPath = path
            setTextValue = text
            allowUnpreservedValues += allowUnpreserved
            return textResult
        }

        override fun submitMainScreenText(
            frameId: Long,
            path: IntArray,
            text: String,
            allowUnpreserved: Boolean,
        ): Int {
            val result = setText(frameId, path, text, allowUnpreserved)
            if (result == IEncoShellService.TEXT_INPUT_SUCCEEDED) enterPressed = true
            return result
        }

        override fun backOnMainScreen(frameId: Long): Int = IEncoShellService.ACTION_DISPATCHED

        override fun pressKey(keyCode: Int): Boolean {
            if (keyCode == android.view.KeyEvent.KEYCODE_ENTER) enterPressed = true
            return true
        }

        override fun launchPackage(packageName: String): Boolean {
            launchError?.let { throw it }
            launchedPackage = packageName
            return true
        }

        override fun launchApp(app: Int): Boolean {
            launchedApp = app
            return true
        }

        override fun asBinder(): android.os.IBinder? = null

        override fun getProcessUid(): Int = 2000

        override fun captureScreen(): ScreenFrame = ScreenFrame()

        override fun swipe(
            frameId: Long,
            fromX: Int,
            fromY: Int,
            toX: Int,
            toY: Int,
        ): Int = IEncoShellService.ACTION_DISPATCHED

        override fun pressBack(): Boolean = true

        override fun pressHome(): Boolean = true

        override fun observeSettings(): SettingsFrame? = null

        override fun performSettingsAction(
            frameId: Long,
            target: Int,
            command: Int,
        ): Boolean = false

        override fun pasteWeChatText(
            frameId: Long,
            text: String,
        ): Boolean = false

        override fun observeGmail(): String? = null

        override fun actInGmail(
            frameId: Long,
            target: Int,
            query: String?,
        ): Boolean = false

        override fun grantSelfPermissions(): Int = 0

        override fun grantAccessibilityRecovery(): Boolean = false

        override fun reconnectScreenshotAccessibility(): Boolean = false

        override fun watchScreenshotClient(client: android.os.IBinder) = Unit

        override fun openVirtualStage(
            owner: android.os.IBinder,
            packages: Array<String>,
        ) = null

        override fun longPress(
            frameId: Long,
            x: Int,
            y: Int,
        ): Int = IEncoShellService.ACTION_DISPATCHED

        override fun destroy() = Unit
    }
}
