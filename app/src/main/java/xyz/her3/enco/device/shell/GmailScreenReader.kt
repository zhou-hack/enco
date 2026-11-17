package xyz.her3.enco.device.shell

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import xyz.her3.enco.core.agent.GmailAction
import xyz.her3.enco.core.agent.GmailControl
import xyz.her3.enco.core.agent.GmailMessageBody
import xyz.her3.enco.core.agent.GmailScreen

@Suppress("DEPRECATION")
internal class GmailScreenReader(
    root: AccessibilityNodeInfo,
    frameId: Long,
) {
    private val controls = mutableListOf<Entry>()
    private val text = linkedSetOf<String>()
    private val bodies = linkedMapOf<String, LinkedHashSet<String>>()
    private var rowsRead = false
    private var subject: String? = null
    private var collapsedMessage = false
    private var bodyLength = 0
    private var composing = false
    private var visited = 0
    val screen: GmailScreen

    init {
        val editors = root.findAccessibilityNodeInfosByViewId("$PACKAGE:id/open_search_view_edit_text")
        val editingSearch =
            try {
                editors.any { it.isVisibleToUser && it.isFocused }
            } finally {
                editors.forEach(AccessibilityNodeInfo::recycle)
            }
        val page = activeConversationPage(root)
        visit(root, emptyList(), messageId = null, inSort = false, inToolbar = false, activePage = page)
        if (collapsedMessage) bodies.clear()
        if (editingSearch) {
            controls.removeAll { it.viewId == "$PACKAGE:id/open_search" || it.action == GmailAction.OPEN_MESSAGE }
            text.removeAll { it.startsWith("会话：") }
            rowsRead = false
        }
        screen =
            GmailScreen(
                frameId,
                if (composing) {
                    emptyList()
                } else {
                    controls.mapIndexed { index, entry ->
                        GmailControl(index + 1, entry.label, entry.action, entry.subject, entry.listDate)
                    }
                },
                text.toList(),
                hasMailResults = rowsRead,
                messageBodies = bodies.map { (id, lines) -> GmailMessageBody(id, lines.toList()) },
                subject = subject,
                inConversation = page != null,
            )
    }

    fun entry(id: Int): Entry? = if (composing || id <= 0) null else controls.getOrNull(id - 1)

    private fun visit(
        node: AccessibilityNodeInfo,
        path: List<Int>,
        messageId: String?,
        inSort: Boolean,
        inToolbar: Boolean,
        activePage: List<Int>?,
    ) {
        if (path.size > 40 || visited++ >= 1000 || node.isPassword) return
        val id = node.viewIdResourceName.orEmpty().removePrefix("$PACKAGE:id/")
        val inActivePage = activePage != null && path.take(activePage.size) == activePage
        val bodyId = if (inActivePage) messageId ?: bodyMarker.matchEntire(id)?.groupValues?.get(1) else null
        val body = bodyId != null
        val sort = inSort || id == "compose_sort_header"
        val toolbar = inToolbar || id in setOf("open_search_view_toolbar", "conversation_toolbar", "toolbar")
        if (id in setOf("compose_body", "compose_area", "send")) composing = true
        if (node.isVisibleToUser) {
            val value =
                node.text
                    ?.toString()
                    ?.trim()
                    .orEmpty()
            val description =
                node.contentDescription
                    ?.toString()
                    ?.trim()
                    .orEmpty()
            if (inActivePage && visibleArea(node)) {
                if (id == "subject_and_folder_view" && value.isNotBlank()) subject = redact(value).take(400)
                if (id == "email_snippet" && value.isNotBlank()) collapsedMessage = true
            }
            if (id == "viewified_conversation_item_view") {
                val sender = field(node, "senders")
                val visibleSubject = field(node, "subject")
                val date = field(node, "date")
                if (sender.isNotBlank() && visibleSubject.isNotBlank()) {
                    val parent = node.parent
                    try {
                        val fullSubject = subjectFromRow(sender, visibleSubject, parent?.text?.toString())
                        val label = "会话：${redact(sender)} · ${redact(fullSubject)} · ${redact(date)}"
                        text += label
                        rowsRead = true
                        if (parent?.isClickable == true && path.isNotEmpty()) {
                            add(parent, path.dropLast(1), label, GmailAction.OPEN_MESSAGE, redact(fullSubject), date)
                        }
                    } finally {
                        parent?.recycle()
                    }
                }
                return
            }
            when {
                (id == "open_search_view_edit_text" || id == "open_search") && node.isEditable && node.isFocused -> {
                    val query = value.takeUnless { node.isShowingHintText }.orEmpty()
                    add(node, path, "搜索邮件（当前查询：${redact(query)}）", GmailAction.SEARCH)
                }

                id == "open_search" && node.isClickable -> {
                    add(node, path, "打开 Gmail 搜索框", GmailAction.TAP)
                }

                id == "upper_header" && inActivePage && node.isClickable &&
                    hasVisibleField(node, "email_snippet") -> {
                    add(node, path, "展开当前折叠邮件", GmailAction.TAP)
                }

                id in safeClicks && node.isClickable && (inActivePage || id.startsWith("open_search")) -> {
                    add(node, path, safeClicks.getValue(id), GmailAction.TAP)
                }

                sort && node.isClickable && !body -> {
                    add(node, path, "排序：${redact(value.ifBlank { description }.ifBlank { descendantsText(node) })}", GmailAction.TAP)
                }

                value in sortOptions && path.isNotEmpty() && !body -> {
                    val parent = node.parent
                    try {
                        if (parent?.isClickable == true && parent.className == "android.view.View") {
                            add(parent, path.dropLast(1), "排序：$value", GmailAction.TAP)
                        }
                    } finally {
                        parent?.recycle()
                    }
                }

                id == "thread_list_view" || id == "conversation_webview" || node.className == "android.webkit.WebView" -> {
                    addScrolling(node, path)
                }

                node.isClickable && node.className == "android.widget.ImageButton" &&
                    (toolbar || path.size < 22) && description in backLabels -> {
                    add(node, path, "返回上一页", GmailAction.BACK)
                }

                !body && node.isClickable && description in drawerLabels -> {
                    add(node, path, "打开导航菜单", GmailAction.TAP)
                }

                id == "hub_drawer_label_title" && value in inboxLabels -> {
                    val parent = node.parent
                    try {
                        if (parent?.isClickable == true && path.isNotEmpty()) add(parent, path.dropLast(1), "打开收件箱", GmailAction.TAP)
                    } finally {
                        parent?.recycle()
                    }
                }
            }
            if (!node.isEditable && text.size < 100 && (value.isNotBlank() || description.isNotBlank())) {
                when {
                    bodyId != null && value.isNotBlank() && bodyLength < 9000 && visibleArea(node) -> {
                        val line = redact(value).take(minOf(1500, 9000 - bodyLength))
                        if (bodies.getOrPut(bodyId) { linkedSetOf() }.add(line)) bodyLength += line.length
                    }

                    id in evidenceIds && (inActivePage || id in listEvidenceIds) -> {
                        text += "$id：${redact(value.ifBlank { description }).take(350)}"
                    }

                    sort || value in emptyLabels -> {
                        text += redact(value.ifBlank { description }).take(350)
                    }
                }
            }
        }
        repeat(node.childCount) { index ->
            val child = node.getChild(index) ?: return@repeat
            try {
                visit(child, path + index, bodyId, sort, toolbar, activePage)
            } finally {
                child.recycle()
            }
        }
    }

    private fun visibleArea(node: AccessibilityNodeInfo): Boolean = !Rect().also(node::getBoundsInScreen).isEmpty

    private fun activeConversationPage(root: AccessibilityNodeInfo): List<Int>? {
        val pages = root.findAccessibilityNodeInfosByViewId("$PACKAGE:id/conversation_view_gsao_window_inset_aware_layout")
        try {
            val window = Rect().also(root::getBoundsInScreen)
            val page =
                pages.singleOrNull {
                    val bounds = Rect().also(it::getBoundsInScreen)
                    it.isVisibleToUser && bounds.left <= window.left && bounds.right >= window.right && !bounds.isEmpty
                } ?: return null
            return pathOf(root, page)
        } finally {
            pages.forEach(AccessibilityNodeInfo::recycle)
        }
    }

    private fun pathOf(
        root: AccessibilityNodeInfo,
        target: AccessibilityNodeInfo,
    ): List<Int>? {
        var node = AccessibilityNodeInfo.obtain(target)
        val indexes = mutableListOf<Int>()
        try {
            while (node != root && indexes.size < 40) {
                val parent = node.parent ?: return null
                val index =
                    (0 until parent.childCount).firstOrNull {
                        val child = parent.getChild(it) ?: return@firstOrNull false
                        try {
                            child == node
                        } finally {
                            child.recycle()
                        }
                    }
                node.recycle()
                node = parent
                indexes += index ?: return null
            }
            return indexes.asReversed().takeIf { node == root }
        } finally {
            node.recycle()
        }
    }

    private fun addScrolling(
        node: AccessibilityNodeInfo,
        path: List<Int>,
    ) {
        val actions = node.actionList.map { it.id }
        if (AccessibilityNodeInfo.ACTION_SCROLL_FORWARD in actions) add(node, path, "向下滚动", GmailAction.SCROLL_FORWARD)
        if (AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD in actions) add(node, path, "向上滚动", GmailAction.SCROLL_BACKWARD)
    }

    private fun add(
        node: AccessibilityNodeInfo,
        path: List<Int>,
        label: String,
        action: GmailAction,
        subject: String? = null,
        listDate: String? = null,
    ) {
        if (!node.isEnabled || !node.isVisibleToUser || controls.size >= 55) return
        val bounds = Rect().also(node::getBoundsInScreen)
        controls += Entry(path, node.viewIdResourceName, node.className?.toString(), bounds, label, action, subject, listDate)
    }

    private fun field(
        node: AccessibilityNodeInfo,
        name: String,
    ): String {
        val nodes = node.findAccessibilityNodeInfosByViewId("$PACKAGE:id/$name")
        return try {
            nodes
                .firstOrNull()
                ?.text
                ?.toString()
                ?.trim()
                ?.take(400)
                .orEmpty()
        } finally {
            nodes.forEach(AccessibilityNodeInfo::recycle)
        }
    }

    private fun hasVisibleField(
        node: AccessibilityNodeInfo,
        name: String,
    ): Boolean {
        val fields = node.findAccessibilityNodeInfosByViewId("$PACKAGE:id/$name")
        return try {
            fields.any { it.isVisibleToUser && visibleArea(it) }
        } finally {
            fields.forEach(AccessibilityNodeInfo::recycle)
        }
    }

    private fun descendantsText(node: AccessibilityNodeInfo): String {
        val children = (0 until node.childCount).mapNotNull(node::getChild)
        return try {
            children.mapNotNull { it.text?.toString() ?: it.contentDescription?.toString() }.joinToString(" ").take(150)
        } finally {
            children.forEach(AccessibilityNodeInfo::recycle)
        }
    }

    data class Entry(
        val path: List<Int>,
        val viewId: String?,
        val className: String?,
        val bounds: Rect,
        val label: String,
        val action: GmailAction,
        val subject: String?,
        val listDate: String?,
    )

    companion object {
        const val PACKAGE = "com.google.android.gm"
        private val safeClicks =
            mapOf(
                "open_search_bar_clear_button" to "清除当前搜索",
                "open_search_view_clear_button" to "清除搜索框",
                "recipient_summary_container" to "展开或收起发件人详情",
            )
        private val backLabels = setOf("Navigate up", "Back", "返回", "向上瀏覽", "向上导航", "向上巡覽")
        private val drawerLabels = setOf("開啟導覽匣", "打开导航抽屉", "Open navigation drawer")
        private val inboxLabels = setOf("Inbox", "收件箱", "收件匣", "Primary", "主要", "主收件箱")
        private val sortOptions = setOf("最新", "Most recent", "Most relevant", "最相關", "最相关")
        private val emptyLabels = setOf("No results", "No results found", "沒有搜尋結果", "找不到搜尋結果", "未找到结果", "无搜索结果")
        private val listEvidenceIds = setOf("open_search_bar_text_view", "no_conversations_text", "empty_text")
        private val evidenceIds =
            listEvidenceIds +
                setOf(
                    "sender_name",
                    "upper_date",
                    "subject_and_folder_view",
                    "sender_email",
                    "details_from",
                    "details_date",
                    "details_subject",
                    "recipient_summary",
                )
        private val credentials = Regex("(?i)(验证码|驗證碼|verification code|your code|security code|one.time (?:code|password)|passcode|otp)")
        private val bodyMarker = Regex("(m[^\\s]*#msg-[A-Za-z]:[0-9]+)-content")
        private val numbers = Regex("(?<!\\d)\\d{4,8}(?!\\d)")

        private fun redact(value: String): String = if (credentials.containsMatchIn(value)) value.replace(numbers, "[已隐藏]") else value
    }
}

internal fun subjectFromRow(
    sender: String,
    subject: String,
    announcement: String?,
): String {
    // Gmail 搜索有时只在主题控件里暴露片段，行的朗读文字仍包含完整主题。
    if (announcement == null || !announcement.startsWith(sender)) return subject
    val afterSender = announcement.removePrefix(sender)
    val separator = listOf("、", ", ", "，", "\n").firstOrNull(afterSender::startsWith) ?: return subject
    val fullSubject = afterSender.removePrefix(separator).substringBefore(separator).trim()
    return fullSubject.takeIf { it.length <= 400 && subject in it } ?: subject
}
