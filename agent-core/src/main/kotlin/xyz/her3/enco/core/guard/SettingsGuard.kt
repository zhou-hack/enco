package xyz.her3.enco.core.guard

import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.RawNode

object SettingsGuard {
    private const val PAGE_TITLE_PREFIX = "当前设置页标题："
    internal const val PACKAGE_NAME = "com.android.settings"

    private val protectedSetting =
        Regex(
            "无障碍|無障礙|開發人員選項|开发者选项|无线调试|無線偵錯|设备管理|權限|权限|密码|密碼|指纹|指紋|" +
                "accessibility|developer options|wireless debugging|device admin|permission|password|fingerprint",
            RegexOption.IGNORE_CASE,
        )
    private val toolbarIds = setOf("action_bar", "toolbar", "action_bar_container")
    private val titleIds = setOf("action_bar_title", "action_bar_title_expand", "action_bar_title_collapse", "toolbar_title")
    private val listClasses = setOf("RecyclerView", "ListView")

    private val navigationLabels =
        setOf(
            "蓝牙",
            "藍牙",
            "Bluetooth",
            "WLAN",
            "Wi-Fi",
            "无线网络",
            "無線網路",
            "显示",
            "顯示",
            "显示与亮度",
            "顯示與亮度",
            "Display",
            "Display & brightness",
            "声音与振动",
            "聲音與觸感",
            "聲音與震動",
            "Sound & vibration",
            "关于手机",
            "關於手機",
            "我的设备",
            "我的裝置",
            "About phone",
            "My device",
            "电池",
            "電池",
            "省电与电池",
            "省電與電池",
            "Battery",
            "网络和互联网",
            "網路和網際網路",
            "Network & internet",
            "已连接的设备",
            "已連接的裝置",
            "Connected devices",
        )

    private val sensitiveTerms =
        listOf(
            "密码",
            "密碼",
            "验证码",
            "驗證碼",
            "付款",
            "支付",
            "转账",
            "轉帳",
            "password",
            "passcode",
            "verification code",
            "payment",
        )

    fun canTap(label: String): Boolean = label.trim() in navigationLabels

    fun pageTitle(label: String): String? = label.takeIf(::canTap)?.let { PAGE_TITLE_PREFIX + it }

    fun isPageTitle(label: String): Boolean = label.startsWith(PAGE_TITLE_PREFIX) && canTap(label.removePrefix(PAGE_TITLE_PREFIX))

    fun canShare(label: String): Boolean =
        canTap(label) || label in
            setOf(
                "设置",
                "設定",
                "Settings",
                "可用设备",
                "可用裝置",
                "Available devices",
                "已配对设备",
                "已配對裝置",
                "Paired devices",
                "设备名称",
                "裝置名稱",
                "Device name",
                "亮度",
                "亮度等级",
                "亮度等級",
                "自动亮度",
                "自動亮度",
                "Brightness",
                "Brightness level",
                "Adaptive brightness",
            )

    fun requiresTakeover(label: String): Boolean = sensitiveTerms.any { label.contains(it, ignoreCase = true) }

    internal fun isProtectedEntry(label: String): Boolean = protectedSetting.containsMatchIn(label)

    internal fun isProtectedPage(nodes: List<RawNode>): Boolean {
        val toolbars = nodes.filter { it.visible && it.resourceId?.substringAfterLast('/') in toolbarIds }
        return nodes.any { node ->
            node.isProtectedSetting() && !node.canTap && !node.canLongPress &&
                (
                    node.resourceId?.substringAfterLast('/') in titleIds ||
                        toolbars.any { node.nodePath.take(it.nodePath.size) == it.nodePath }
                )
        }
    }

    fun isProtectedTouch(
        screen: Observation,
        x: Int,
        y: Int,
    ): Boolean {
        if (screen.packageName != PACKAGE_NAME) return false
        val byPath = screen.rawNodes.associateBy { it.nodePath }
        return screen.rawNodes.any { node ->
            if (!node.isProtectedSetting()) return@any false
            // 部分系统把点击挂在列表上，文字和整行本身都没有点击标记。
            val row =
                (node.nodePath.size downTo 1).firstNotNullOfOrNull { depth ->
                    val parent = byPath[node.nodePath.take(depth - 1)]
                    if (parent?.className?.substringAfterLast('.') in listClasses) {
                        byPath[node.nodePath.take(depth)]
                    } else {
                        byPath[node.nodePath.take(depth)]?.takeIf { it.canTap || it.canLongPress }
                    }
                }
            val bounds = (row ?: node).bounds
            x in bounds.left until bounds.right && y in bounds.top until bounds.bottom
        }
    }

    private fun RawNode.isProtectedSetting(): Boolean = visible && listOfNotNull(text, contentDescription).any(::isProtectedEntry)
}
