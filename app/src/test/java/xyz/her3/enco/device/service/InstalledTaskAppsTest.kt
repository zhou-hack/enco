package xyz.her3.enco.device.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InstalledTaskAppsTest {
    @Test
    fun matchesLocalizedAppsByAUniquePackageSuffix() {
        val calculator = "com.miui.calculator" to "計算機"
        val other = "com.example.calculator" to "科學計算器"

        assertEquals(calculator, matchInstalledTaskApp(listOf(calculator), "Calculator"))
        assertEquals(calculator, matchInstalledTaskApp(listOf(calculator, other), "計算機"))
        assertNull(matchInstalledTaskApp(listOf(calculator, other), "Calculator"))
    }

    @Test
    fun matchesCommonAliasesAcrossSystemLanguages() {
        val maps = "com.google.android.apps.maps" to "地圖"
        val calculator = "com.miui.calculator" to "計算機"
        val browser = "com.android.browser" to "浏览器"
        val installed = listOf(maps, calculator, browser)

        assertEquals(maps, matchInstalledTaskApp(installed, "Google 地图"))
        assertEquals(maps, matchInstalledTaskApp(installed, "Google Maps"))
        assertEquals(calculator, matchInstalledTaskApp(installed, "计算器"))
        assertEquals(browser, matchInstalledTaskApp(installed, "小米浏览器"))
        assertEquals(browser, matchInstalledTaskApp(installed, "浏览器"))
    }
}
