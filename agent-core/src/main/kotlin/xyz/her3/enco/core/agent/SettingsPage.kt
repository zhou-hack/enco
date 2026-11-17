package xyz.her3.enco.core.agent

internal enum class SettingsPage(
    val titles: List<String>,
) {
    BLUETOOTH(listOf("蓝牙", "藍牙", "Bluetooth")),
    WLAN(listOf("WLAN", "Wi-Fi", "无线网络", "無線網路")),
    ;

    companion object {
        private val openPage =
            Regex(
                "(?:请(?:帮我)?\\s*|帮我\\s*)?(?:打开|进入|開啟|進入)\\s*" +
                    "(?:手机的?|手機的?)?\\s*(?:(?:系统设置|系統設定)(?:中|里|裡)?的?\\s*)?" +
                    "(蓝牙|藍牙|bluetooth|wlan|wi-fi|无线网络|無線網路)\\s*" +
                    "(?:(?:设置|設定)(?:页面|頁面|页|頁)?|页面|頁面|页|頁)[。！.!]?",
                RegexOption.IGNORE_CASE,
            )

        fun fromGoal(goal: String): SettingsPage? {
            val name = openPage.matchEntire(goal.trim())?.groupValues?.get(1) ?: return null
            return entries.firstOrNull { page -> page.titles.any { it.equals(name, ignoreCase = true) } }
        }
    }
}
