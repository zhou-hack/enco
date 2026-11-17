package xyz.her3.enco.core.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneTaskToolTest {
    @Test
    fun usesTheSameToolForInstalledAppsAndSystemSettings() {
        assertEquals(
            PhoneTaskRequest("打开蓝牙设置", listOf("设置")),
            parse("""{"apps":["设置"],"goal":"打开蓝牙设置"}"""),
        )
        assertEquals(
            PhoneTaskRequest("给联系人发「你好」", listOf("com.google.android.gm", "IG")),
            parse("""{"apps":["com.google.android.gm","IG","IG"],"goal":"给联系人发「你好」"}"""),
        )
    }

    @Test
    fun rejectsMissingScopeAndUnexpectedToolArguments() {
        assertNull(PhoneTaskTool.parse("shell", """{"apps":["设置"],"goal":"打开蓝牙设置"}"""))
        assertNull(parse("""{"apps":[],"goal":"打开蓝牙设置"}"""))
        assertNull(parse("""{"apps":[true],"goal":"打开蓝牙设置"}"""))
        assertNull(parse("""{"apps":["设置"],"goal":"打开蓝牙设置","permission":"full"}"""))
        assertNull(parse("""{"apps":["设置"],"goal":" "}"""))
        assertNull(parse("""{"apps":["设置"],"goal":true}"""))
        assertNull(parse("""{"apps":["设置"],"goal":"${"a".repeat(501)}"}"""))
        assertNull(parse("直接打开微信"))
    }

    private fun parse(arguments: String) = PhoneTaskTool.parse(PhoneTaskTool.NAME, arguments)
}
