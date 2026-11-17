package xyz.her3.enco.device.stage

import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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
import xyz.her3.enco.device.a11y.ScreenCaptureAccessibilityService
import xyz.her3.enco.device.shell.IEncoShellService
import xyz.her3.enco.device.shell.IEncoVirtualStage
import xyz.her3.enco.device.shell.ShellFrame
import xyz.her3.enco.device.shell.ShellNode
import java.io.ByteArrayOutputStream

/**
 * 主屏舞台把控件树压缩为编号元素，动作通过 Shizuku 的固定 AIDL 执行。
 */
internal class MainScreenDevice(
    private val service: IEncoShellService,
    private val readMainScreen: suspend () -> ShellFrame? = {
        ScreenCaptureAccessibilityService.service.value?.observeMainScreen()
    },
    private val captureFrame: suspend (suspend () -> ShellFrame?) -> ShellFrame? = { it() },
    private val performTouch: suspend (Int, Int, Boolean, suspend () -> Boolean) -> Boolean = { _, _, _, action -> action() },
    private val virtualStage: IEncoVirtualStage? = null,
) : DeviceController {
    private var last: Observation? = null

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
        val kind = if (virtualStage == null) StageKind.MAIN else StageKind.VIRTUAL_DISPLAY
        require(stage.kind == kind) { "设备不支持该执行位置" }
        return Stage(kind, id = if (virtualStage == null) "main" else withContext(Dispatchers.IO) { virtualStage.displayId.toString() })
    }

    override suspend fun observe(): Observation? =
        withContext(Dispatchers.IO) {
            last = null
            val frame = if (virtualStage == null) captureFrame { service.observeMainScreen() } else virtualStage.observe()
            frame?.toObservation()?.also { last = it }
        }

    suspend fun observeForModel(): Observation? =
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

    override suspend fun perform(
        observation: Observation,
        action: Action,
    ): Boolean {
        if (observation.id <= 0) return false
        val gesture =
            when (action) {
                is Action.Tap -> center(observation, action.target)?.let { (x, y) -> Touch(x, y) } ?: return false
                is Action.TapAt -> Touch(action.x, action.y)
                is Action.LongPress -> center(observation, action.target)?.let { (x, y) -> Touch(x, y) } ?: return false
                is Action.LongPressAt -> Touch(action.x, action.y)
                is Action.Scroll -> scrollTouch(observation, action) ?: return false
                is Action.Swipe -> swipeTouch(observation, action) ?: return false
                else -> null
            }
        val execute =
            suspend {
                withContext(Dispatchers.IO) {
                    try {
                        if (gesture == null) executeOther(observation, action) else executeTouch(observation.id, action, gesture)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w("enco.device", "主屏动作未执行：${error.javaClass.simpleName}")
                        false
                    }
                }
            }
        return if (gesture == null || virtualStage != null) {
            execute()
        } else {
            val requiresVisiblePoint = action is Action.TapAt || action is Action.LongPressAt
            performTouch(gesture.x, gesture.y, requiresVisiblePoint, execute)
        }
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

    private fun executeTouch(
        frameId: Long,
        action: Action,
        touch: Touch,
    ): Boolean =
        when (action) {
            is Action.Tap, is Action.TapAt -> {
                virtualStage?.tap(frameId, touch.x, touch.y) ?: service.tap(frameId, touch.x, touch.y)
            }

            is Action.LongPress, is Action.LongPressAt -> {
                virtualStage?.longPress(frameId, touch.x, touch.y)
                    ?: service.longPress(frameId, touch.x, touch.y)
            }

            is Action.Scroll, is Action.Swipe -> {
                virtualStage?.swipe(frameId, touch.x, touch.y, touch.toX, touch.toY)
                    ?: service.swipe(frameId, touch.x, touch.y, touch.toX, touch.toY)
            }

            else -> {
                false
            }
        }

    private fun executeOther(
        observation: Observation,
        action: Action,
    ): Boolean {
        val frameId = observation.id
        return when (action) {
            is Action.Type -> {
                val path = observation.elements.firstOrNull { it.id == action.target }?.editPath ?: return false
                if (virtualStage != null) {
                    virtualStage.setText(frameId, path.toIntArray(), action.text, action.submit)
                } else if (action.submit) {
                    service.submitMainScreenText(frameId, path.toIntArray(), action.text)
                } else {
                    service.setText(frameId, path.toIntArray(), action.text)
                }
            }

            Action.Back -> {
                virtualStage?.back(frameId) ?: service.backOnMainScreen(frameId)
            }

            Action.Home -> {
                virtualStage == null && service.pressHome()
            }

            is Action.Launch -> {
                launch(action.app)
            }

            is Action.Wait -> {
                Thread.sleep(action.ms.toLong())
                true
            }

            else -> {
                false
            }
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

    private fun launch(app: String): Boolean {
        if (virtualStage != null) return virtualStage.launchPackage(app)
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

private fun ShellFrame.toObservation(): Observation {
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
                    bitmap.toScreenshot()
                } finally {
                    bitmap.recycle()
                }
            },
        packageName = packageName,
    )
}

private fun ShellNode.toRawNode(): RawNode =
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
    )

private fun Bitmap.toScreenshot(): Screenshot {
    val stream = ByteArrayOutputStream()
    compress(Bitmap.CompressFormat.JPEG, 80, stream)
    return Screenshot(bytes = stream.toByteArray(), width = width, height = height, mimeType = "image/jpeg")
}
