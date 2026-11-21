package xyz.her3.enco.device

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import xyz.her3.enco.BuildConfig
import xyz.her3.enco.device.shell.ShellNode
import kotlin.math.roundToInt

internal const val MAX_MAIN_SCREEN_NODE_DEPTH = 40
private const val MAX_NODES = 600
private const val MAX_TEXT_LENGTH = 120
private const val PREVIEW_MAX_SIDE = 1280

@Suppress("DEPRECATION")
internal fun List<AccessibilityWindowInfo>.containsEncoWindow(): Boolean =
    any { window ->
        if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) return@any false
        val root = window.root ?: return@any false
        try {
            root.packageName?.toString() == BuildConfig.APPLICATION_ID
        } finally {
            root.recycle()
        }
    }

internal fun AccessibilityNodeInfo.readMainScreenNodes(): Array<ShellNode> =
    buildList { appendNode(this@readMainScreenNodes, emptyList(), this) }.toTypedArray()

internal fun AccessibilityNodeInfo.exposesTextEditor(): Boolean =
    isEditable || AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT in actionList

@Suppress("DEPRECATION")
private fun appendNode(
    node: AccessibilityNodeInfo,
    path: List<Int>,
    nodes: MutableList<ShellNode>,
) {
    if (path.size > MAX_MAIN_SCREEN_NODE_DEPTH || nodes.size >= MAX_NODES) return
    val bounds = Rect()
    node.getBoundsInScreen(bounds)
    val actions = node.actionList
    nodes.add(
        ShellNode().apply {
            nodePath = path.toIntArray()
            left = bounds.left
            top = bounds.top
            right = bounds.right
            bottom = bounds.bottom
            packageName = node.packageName?.toString()
            className = node.className?.toString()
            resourceId = node.viewIdResourceName
            text = if (node.isPassword) null else node.text?.toString()?.take(MAX_TEXT_LENGTH)
            contentDescription = node.contentDescription?.toString()?.take(MAX_TEXT_LENGTH)
            hintText = node.hintText?.toString()?.take(MAX_TEXT_LENGTH)
            visible = node.isVisibleToUser
            enabled = node.isEnabled
            canTap = node.isClickable
            canLongPress = node.isLongClickable
            password = node.isPassword
            canEdit = node.exposesTextEditor()
            focused = node.isFocused
            canScrollForward = node.isScrollable && actions.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
            canScrollBackward = node.isScrollable && actions.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        },
    )
    repeat(node.childCount) { index ->
        if (nodes.size >= MAX_NODES) return
        val child = node.getChild(index) ?: return@repeat
        try {
            appendNode(child, path + index, nodes)
        } finally {
            child.recycle()
        }
    }
}

internal fun Bitmap.toMainScreenPreview(): Bitmap {
    val scale = PREVIEW_MAX_SIDE.toFloat() / maxOf(width, height)
    if (scale >= 1) return this
    try {
        return Bitmap.createScaledBitmap(
            this,
            (width * scale).roundToInt().coerceAtLeast(1),
            (height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
    } finally {
        recycle()
    }
}
