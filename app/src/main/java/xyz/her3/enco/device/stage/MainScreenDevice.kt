package xyz.her3.enco.device.stage

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.RemoteException
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import xyz.her3.enco.core.agent.AppPerformResult
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.ActionResult
import xyz.her3.enco.core.api.Capability
import xyz.her3.enco.core.api.DeviceController
import xyz.her3.enco.core.api.IntRect
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.RawNode
import xyz.her3.enco.core.api.ScreenElement
import xyz.her3.enco.core.api.Screenshot
import xyz.her3.enco.core.api.Stage
import xyz.her3.enco.core.api.StageKind
import xyz.her3.enco.core.api.StageRequest
import xyz.her3.enco.core.perception.ElementCompressor
import xyz.her3.enco.core.privacy.PrivacyRedactor
import xyz.her3.enco.device.a11y.ScreenCaptureAccessibilityService
import xyz.her3.enco.device.shell.IEncoShellService
import xyz.her3.enco.device.shell.IEncoVirtualStage
import xyz.her3.enco.device.shell.ShellCallTimeoutException
import xyz.her3.enco.device.shell.ShellFrame
import xyz.her3.enco.device.shell.ShellNode
import java.io.ByteArrayOutputStream

/**
 * 主屏舞台把控件树压缩为编号元素，动作通过 Shizuku 的固定 AIDL 执行。
 */
internal class MainScreenDevice(
    private var service: IEncoShellService,
    private val readMainScreen: suspend () -> ShellFrame? = {
        ScreenCaptureAccessibilityService.service.value?.observeMainScreen()
    },
    private val captureFrame: suspend (suspend () -> ShellFrame?) -> ShellFrame? = { it() },
    private val performTouch: suspend (Int, Int, Boolean, suspend () -> Boolean) -> Boolean = { _, _, _, action -> action() },
    private val performWithoutOverlay: suspend (suspend () -> Boolean) -> Boolean = { it() },
    private var virtualStage: IEncoVirtualStage? = null,
    private val recoverService: (suspend () -> IEncoShellService)? = null,
    private val recoverVirtualStage: (suspend () -> IEncoVirtualStage?)? = null,
) : DeviceController,
    PhoneControlDevice {
    private var last: Observation? = null
    override val usesShizuku = true

    override val capabilities: Set<Capability> =
        setOf(
            if (virtualStage == null) Capability.MAIN_SCREEN else Capability.VIRTUAL_DISPLAY,
            Capability.OBSERVE,
            Capability.SCREENSHOT,
            Capability.GESTURE,
            Capability.TEXT_INPUT,
            Capability.LAUNCH_APP,
        )

    override suspend fun open(stage: StageRequest): Stage {
        val current = virtualStage
        val kind = if (current == null) StageKind.MAIN else StageKind.VIRTUAL_DISPLAY
        require(stage.kind == kind) { "设备不支持该执行位置" }
        return Stage(kind, id = if (current == null) "main" else withContext(Dispatchers.IO) { current.displayId.toString() })
    }

    override suspend fun observe(): Observation? =
        withContext(Dispatchers.IO) {
            val previousPackage = last?.packageName
            last = null
            val current = virtualStage
            val frame = if (current == null) observeMainFrame() else observeVirtualFrame(current, previousPackage)
            frame?.toObservation()?.also { last = it }
        }

    private suspend fun observeVirtualFrame(
        current: IEncoVirtualStage,
        previousPackage: String?,
    ): ShellFrame? {
        try {
            return current.observe()
        } catch (error: RemoteException) {
            currentCoroutineContext().ensureActive()
            val recover = recoverVirtualStage ?: throw error
            val recovered = recover() ?: return null
            virtualStage = recovered
            if (previousPackage != null && !recovered.launchPackage(previousPackage)) return null
            return recovered.observe()
        }
    }

    private suspend fun observeMainFrame(): ShellFrame? =
        try {
            captureFrame { service.observeMainScreen() }
        } catch (error: RemoteException) {
            currentCoroutineContext().ensureActive()
            val recover = recoverService ?: throw error
            service = recover()
            captureFrame { service.observeMainScreen() }
        }

    override suspend fun observeForModel(): Observation? =
        withContext(Dispatchers.IO) {
            if (virtualStage != null) return@withContext observe()
            val frame =
                try {
                    captureFrame(readMainScreen)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: RuntimeException) {
                    Log.w("enco.device", "无障碍读屏未就绪，交给 Shizuku：${error.javaClass.simpleName}")
                    null
                }
            frame?.toObservation() ?: observe()
        }

    suspend fun observeForAction(): Observation? {
        repeat(3) { attempt ->
            observe()?.let { return it }
            if (attempt < 2) delay(350)
        }
        return null
    }

    override suspend fun observeForAction(
        expected: Observation,
        action: Action,
    ): Observation? = observeForAction()

    override fun acceptsSnapshot(
        expected: Observation,
        current: Observation,
    ): Boolean = true

    override suspend fun perform(
        observation: Observation,
        action: Action,
    ): Boolean = performAction(observation, action) == AppPerformResult.DISPATCHED

    override suspend fun performDetailed(
        observation: Observation,
        action: Action,
    ): AppPerformResult = performAction(observation, action)

    @Volatile
    private var actionChannel: String? = null

    override fun consumeActionChannel(): String? {
        val result = actionChannel
        actionChannel = null
        return result
    }

    private suspend fun performAction(
        observation: Observation,
        action: Action,
    ): AppPerformResult {
        actionChannel = null
        if (observation.id <= 0) return AppPerformResult.DEVICE_FAILED
        val gesture =
            when (action) {
                is Action.Tap -> {
                    center(observation, action.target)?.let { (x, y) -> Touch(x, y) } ?: return AppPerformResult.DEVICE_FAILED
                }

                is Action.TapAt -> {
                    Touch(action.x, action.y)
                }

                is Action.LongPress -> {
                    center(observation, action.target)?.let { (x, y) -> Touch(x, y) }
                        ?: return AppPerformResult.DEVICE_FAILED
                }

                is Action.LongPressAt -> {
                    Touch(action.x, action.y)
                }

                is Action.Scroll -> {
                    scrollTouch(observation, action) ?: return AppPerformResult.DEVICE_FAILED
                }

                is Action.Swipe -> {
                    swipeTouch(observation, action) ?: return AppPerformResult.DEVICE_FAILED
                }

                else -> {
                    null
                }
            }
        var outcome = AppPerformResult.DEVICE_FAILED
        val execute =
            suspend {
                withContext(Dispatchers.IO) {
                    try {
                        outcome =
                            when {
                                action is Action.Type -> executeText(observation, action)
                                gesture == null -> executeOtherDetailed(observation, action)
                                else -> executeTouchDetailed(observation, action, gesture)
                            }
                        outcome == AppPerformResult.DISPATCHED
                    } catch (error: ShellCallTimeoutException) {
                        outcome = AppPerformResult.DEVICE_QUEUE_TIMEOUT
                        false
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: RemoteException) {
                        outcome = AppPerformResult.DEVICE_EXCEPTION
                        false
                    } catch (error: Exception) {
                        Log.w("enco.device", "主屏动作结果未知：${error.javaClass.simpleName}")
                        outcome = AppPerformResult.DEVICE_EXCEPTION
                        false
                    }
                }
            }
        when {
            virtualStage != null -> {
                execute()
            }

            // 上下文菜单和输入法提交也可能被浮窗挡住，整个输入过程都要避让。
            action is Action.Type -> {
                performWithoutOverlay(execute)
            }

            gesture == null -> {
                execute()
            }

            else -> {
                val requiresVisiblePoint = action is Action.TapAt || action is Action.LongPressAt
                performTouch(gesture.x, gesture.y, requiresVisiblePoint, execute)
            }
        }
        currentCoroutineContext().ensureActive()
        return outcome
    }

    override suspend fun perform(action: Action): ActionResult {
        val observation = last ?: observe() ?: return ActionResult(success = false, message = "无可用画面")
        val ok = perform(observation, action)
        return ActionResult(success = ok, message = if (ok) null else "动作未执行")
    }

    override suspend fun launchApp(query: String): ActionResult =
        withContext(Dispatchers.IO) {
            last = null
            ActionResult(success = launch(query))
        }

    private suspend fun executeTouchDetailed(
        observation: Observation,
        action: Action,
        touch: Touch,
    ): AppPerformResult {
        currentCoroutineContext().ensureActive()
        val frameId = observation.id
        return when (action) {
            is Action.Tap -> {
                val semantic = performSemanticActionDetailed(observation, action.target, IEncoShellService.NODE_ACTION_TAP)
                if (semantic == AppPerformResult.DEVICE_FAILED || semantic == AppPerformResult.INJECTION_FAILED) {
                    currentCoroutineContext().ensureActive()
                    actionResult(virtualStage?.tap(frameId, touch.x, touch.y) ?: service.tap(frameId, touch.x, touch.y), "coordinate")
                } else {
                    semantic
                }
            }

            is Action.TapAt -> {
                actionResult(virtualStage?.tap(frameId, touch.x, touch.y) ?: service.tap(frameId, touch.x, touch.y), "coordinate")
            }

            is Action.LongPress -> {
                val semantic = performSemanticActionDetailed(observation, action.target, IEncoShellService.NODE_ACTION_LONG_PRESS)
                if (semantic == AppPerformResult.DEVICE_FAILED || semantic == AppPerformResult.INJECTION_FAILED) {
                    currentCoroutineContext().ensureActive()
                    actionResult(
                        virtualStage?.longPress(frameId, touch.x, touch.y) ?: service.longPress(frameId, touch.x, touch.y),
                        "coordinate",
                    )
                } else {
                    semantic
                }
            }

            is Action.LongPressAt -> {
                actionResult(
                    virtualStage?.longPress(frameId, touch.x, touch.y) ?: service.longPress(frameId, touch.x, touch.y),
                    "coordinate",
                )
            }

            is Action.Scroll -> {
                val semanticAction =
                    if (action.forward) {
                        IEncoShellService.NODE_ACTION_SCROLL_FORWARD
                    } else {
                        IEncoShellService.NODE_ACTION_SCROLL_BACKWARD
                    }
                val semantic = performSemanticActionDetailed(observation, action.target, semanticAction)
                if (semantic == AppPerformResult.DEVICE_FAILED || semantic == AppPerformResult.INJECTION_FAILED) {
                    currentCoroutineContext().ensureActive()
                    actionResult(
                        virtualStage?.swipe(frameId, touch.x, touch.y, touch.toX, touch.toY)
                            ?: service.swipe(frameId, touch.x, touch.y, touch.toX, touch.toY),
                        "coordinate",
                    )
                } else {
                    semantic
                }
            }

            is Action.Swipe -> {
                actionResult(
                    virtualStage?.swipe(frameId, touch.x, touch.y, touch.toX, touch.toY)
                        ?: service.swipe(frameId, touch.x, touch.y, touch.toX, touch.toY),
                    "coordinate",
                )
            }

            else -> {
                AppPerformResult.DEVICE_FAILED
            }
        }
    }

    private fun performSemanticActionDetailed(
        observation: Observation,
        target: Int,
        action: Int,
    ): AppPerformResult {
        val path = observation.elements.firstOrNull { it.id == target }?.nodePath ?: return AppPerformResult.DEVICE_FAILED
        val result =
            virtualStage?.performNodeAction(observation.id, path.toIntArray(), action)
                ?: service.performNodeAction(observation.id, path.toIntArray(), action)
        return actionResult(result, "semantic_node")
    }

    private fun actionResult(
        result: Int,
        channel: String,
    ): AppPerformResult {
        actionChannel = channel
        return when (result) {
            IEncoShellService.ACTION_DISPATCHED -> AppPerformResult.DISPATCHED
            IEncoShellService.ACTION_TARGET_CHANGED -> AppPerformResult.TARGET_CHANGED
            IEncoShellService.ACTION_AUTOMATION_UNAVAILABLE -> AppPerformResult.AUTOMATION_UNAVAILABLE
            IEncoShellService.ACTION_INJECTION_FAILED -> AppPerformResult.INJECTION_FAILED
            IEncoShellService.ACTION_UNKNOWN -> AppPerformResult.DEVICE_UNKNOWN
            else -> AppPerformResult.DEVICE_FAILED
        }
    }

    private suspend fun executeOtherDetailed(
        observation: Observation,
        action: Action,
    ): AppPerformResult {
        currentCoroutineContext().ensureActive()
        val frameId = observation.id
        return when (action) {
            Action.Back -> {
                actionResult(virtualStage?.back(frameId) ?: service.backOnMainScreen(frameId), "key")
            }

            Action.Home -> {
                actionChannel = "key"
                if (virtualStage == null && service.pressHome()) AppPerformResult.DISPATCHED else AppPerformResult.DEVICE_FAILED
            }

            is Action.Launch -> {
                actionChannel = "launch"
                if (launch(action.app)) AppPerformResult.DISPATCHED else AppPerformResult.DEVICE_FAILED
            }

            is Action.Wait -> {
                actionChannel = "wait"
                Thread.sleep(action.ms.toLong())
                AppPerformResult.DISPATCHED
            }

            else -> {
                AppPerformResult.DEVICE_FAILED
            }
        }
    }

    private fun executeText(
        observation: Observation,
        action: Action.Type,
    ): AppPerformResult {
        val frameId = observation.id
        val path = observation.elements.firstOrNull { it.id == action.target }?.editPath ?: return AppPerformResult.DEVICE_FAILED
        actionChannel = "clipboard"
        val current = virtualStage
        val result =
            if (current != null) {
                current.setText(frameId, path.toIntArray(), action.text, action.submit, true)
            } else if (action.submit) {
                service.submitMainScreenText(frameId, path.toIntArray(), action.text, true)
            } else {
                service.setText(frameId, path.toIntArray(), action.text, true)
            }
        return when (result) {
            IEncoShellService.TEXT_INPUT_SUCCEEDED -> AppPerformResult.DISPATCHED
            IEncoShellService.TEXT_INPUT_UNKNOWN -> AppPerformResult.DEVICE_UNKNOWN
            IEncoShellService.TEXT_INPUT_TARGET_CHANGED -> AppPerformResult.TARGET_CHANGED
            IEncoShellService.TEXT_INPUT_AUTOMATION_UNAVAILABLE -> AppPerformResult.AUTOMATION_UNAVAILABLE
            IEncoShellService.TEXT_INPUT_INJECTION_FAILED -> AppPerformResult.INJECTION_FAILED
            else -> AppPerformResult.DEVICE_FAILED
        }
    }

    private fun scrollTouch(
        observation: Observation,
        action: Action.Scroll,
    ): Touch? {
        val (x, y) = center(observation, action.target) ?: return null
        val distance = if (action.forward) SCROLL_DISTANCE else -SCROLL_DISTANCE
        return Touch(x, (y + distance).coerceIn(0, 1000), x, (y - distance).coerceIn(0, 1000))
    }

    private fun swipeTouch(
        observation: Observation,
        action: Action.Swipe,
    ): Touch? {
        val target = action.target
        val (x, y) = if (target == null) SCREEN_CENTER to SCREEN_CENTER else center(observation, target) ?: return null
        val half = action.distance / 2
        val left = (x - half).coerceIn(0, 1000)
        val right = (x + half).coerceIn(0, 1000)
        val top = (y - half).coerceIn(0, 1000)
        val bottom = (y + half).coerceIn(0, 1000)
        return when (action.direction) {
            "left" -> Touch(right, y, left, y)
            "right" -> Touch(left, y, right, y)
            "up" -> Touch(x, bottom, x, top)
            "down" -> Touch(x, top, x, bottom)
            else -> null
        }
    }

    private data class Touch(
        val x: Int,
        val y: Int,
        val toX: Int = x,
        val toY: Int = y,
    )

    private suspend fun launch(app: String): Boolean {
        val current = virtualStage
        try {
            return launchOnce(app)
        } catch (error: RemoteException) {
            currentCoroutineContext().ensureActive()
            if (current != null) {
                val recover = recoverVirtualStage ?: throw error
                val recovered = recover() ?: return false
                virtualStage = recovered
                return launchOnce(app)
            }
            val recover = recoverService ?: throw error
            currentCoroutineContext().ensureActive()
            service = recover()
            return launchOnce(app)
        }
    }

    private fun launchOnce(app: String): Boolean {
        virtualStage?.let { return it.launchPackage(app) }
        if (app.contains('.')) return service.launchPackage(app)
        return when (app.trim().lowercase()) {
            "settings", "设置" -> service.launchApp(IEncoShellService.APP_SETTINGS)
            "wechat", "微信" -> service.launchApp(IEncoShellService.APP_WECHAT)
            "gmail" -> service.launchApp(IEncoShellService.APP_GMAIL)
            else -> false
        }
    }

    private fun center(
        observation: Observation,
        target: Int,
    ): Pair<Int, Int>? {
        val bounds = observation.elements.firstOrNull { it.id == target }?.bounds ?: return null
        return (bounds.left + bounds.right) / 2 to (bounds.top + bounds.bottom) / 2
    }

    private companion object {
        const val SCROLL_DISTANCE = 300
        const val SCREEN_CENTER = 500
    }
}

/** 发给模型的截图是否在本机遮盖敏感内容。默认开启，只在用户于设置里关闭时才为 false。 */
@Volatile
internal var redactScreenshots: Boolean = true

internal fun ShellFrame.toObservation(): Observation {
    val rawNodes = nodes.map(ShellNode::toRawNode)
    val compressed = ElementCompressor.compress(rawNodes, width, height)
    return Observation(
        id = id,
        elements = compressed.elements,
        requiresTakeover = compressed.requiresTakeover,
        rawNodes = rawNodes,
        screenshot =
            image?.let { bitmap ->
                try {
                    bitmap.toScreenshot(rawNodes, width, height)
                } finally {
                    bitmap.recycle()
                }
            },
        packageName = packageName,
    )
}

/**
 * 把截图编码成发给模型用的图片。编码之前先在本机遮盖敏感控件所在的区域。
 * 遮盖只作用于这份发出去的副本，调用方持有的原图不受影响。
 */
private fun Bitmap.toScreenshot(
    rawNodes: List<RawNode>,
    stageWidth: Int,
    stageHeight: Int,
): Screenshot {
    val regions =
        if (redactScreenshots) {
            PrivacyRedactor.regions(rawNodes, stageWidth, stageHeight)
        } else {
            emptyList()
        }
    val marked =
        if (regions.isEmpty()) {
            this
        } else {
            val output = copy(Bitmap.Config.ARGB_8888, true)
            try {
                val canvas = Canvas(output)
                val paint = Paint().apply { color = Color.BLACK }
                for (region in regions) {
                    val box = region.pixels(width, height)
                    canvas.drawRect(box.left.toFloat(), box.top.toFloat(), box.right.toFloat(), box.bottom.toFloat(), paint)
                }
                output
            } catch (error: RuntimeException) {
                output.recycle()
                throw error
            }
        }
    try {
        val stream = ByteArrayOutputStream()
        check(marked.compress(Bitmap.CompressFormat.JPEG, 80, stream))
        return Screenshot(
            bytes = stream.toByteArray(),
            width = width,
            height = height,
            mimeType = "image/jpeg",
            redactedCount = regions.size,
            redactedRegions = regions.map { it.bounds },
        )
    } finally {
        if (marked !== this) marked.recycle()
    }
}

internal fun ShellNode.toRawNode(): RawNode =
    RawNode(
        nodePath = nodePath.toList(),
        bounds = IntRect(left, top, right, bottom),
        packageName = packageName,
        className = className,
        text = text,
        contentDescription = contentDescription,
        hintText = hintText,
        visible = visible,
        enabled = enabled,
        canTap = canTap,
        canLongPress = canLongPress,
        password = password,
        canScrollForward = canScrollForward,
        canScrollBackward = canScrollBackward,
        canEdit = canEdit,
        focused = focused,
        resourceId = resourceId,
    )

private fun Bitmap.toScreenshot(): Screenshot {
    val stream = ByteArrayOutputStream()
    compress(Bitmap.CompressFormat.JPEG, 80, stream)
    return Screenshot(bytes = stream.toByteArray(), width = width, height = height, mimeType = "image/jpeg")
}
