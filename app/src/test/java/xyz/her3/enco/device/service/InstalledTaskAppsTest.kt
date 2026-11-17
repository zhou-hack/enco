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
}
