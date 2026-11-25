package xyz.her3.enco.core.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneTaskToolTest {
    @Test
    fun parsesExplicitSingleCountdownInChineseAndEnglish() {
        assertEquals(1_500, countdown("帮我开一个 25 分钟的倒计时。"))
        assertEquals(1_500, countdown("Open com.google.android.deskclock, start a 25-minute timer."))
        assertEquals(30, countdown("Start a 30-second countdown in Clock."))
        assertEquals(86_400, countdown("開始一個24小時的倒計時"))
    }

    @Test
    fun doesNotStartTimersFromPreparationQuestionsOrOtherActions() {
        assertNull(countdown("打开时钟并显示25分钟倒计时，不要启动"))
        assertNull(countdown("怎样启动25分钟倒计时？"))
        assertNull(countdown("Start a 25-minute timer and open Gmail"))
        assertNull(countdown("Open Gmail, start a 25-minute timer."))
        assertNull(countdown("Start a 25-hour countdown in Clock."))
        assertNull(countdown("启动0秒倒计时"))
    }

    private fun countdown(goal: String) = PhoneTaskTool.countdownSeconds(goal, "com.google.android.deskclock", "Clock")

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

    @Test
    fun automaticStartUsesTheOriginalExplicitCommand() {
        val request = PhoneTaskRequest("打开时钟并启动秒表", listOf("时钟"))
        val userCommand = "帮我打开时钟，切到秒表页面"
        assertEquals(userCommand, PhoneTaskTool.automaticStartGoal(userCommand, request))
        val browser = PhoneTaskRequest("搜索天气", listOf("小米浏览器"))
        assertEquals("在小米浏览器搜索今日天气", PhoneTaskTool.automaticStartGoal("在小米浏览器搜索今日天气", browser))
    }

    @Test
    fun automaticStartNeedsASingleNamedAppAndAnExplicitCommand() {
        val request = PhoneTaskRequest("打开时钟", listOf("时钟"))
        assertNull(PhoneTaskTool.automaticStartGoal("如何打开时钟？", request))
        assertNull(PhoneTaskTool.automaticStartGoal("打开时钟店的网站", request))
        assertNull(PhoneTaskTool.automaticStartGoal("打开它", request))
        assertNull(PhoneTaskTool.automaticStartGoal("打开浏览器，搜索时钟", request))
        assertNull(PhoneTaskTool.automaticStartGoal("打开时钟", request.copy(apps = listOf("时钟", "浏览器"))))
    }

    @Test
    fun automaticStartLeavesExternalActionsForExplicitApproval() {
        val request = PhoneTaskRequest("打开微信", listOf("微信"))
        assertNull(PhoneTaskTool.automaticStartGoal("打开微信发送消息", request))
        assertNull(PhoneTaskTool.automaticStartGoal("打开微信，删除聊天记录", request))
        assertNull(PhoneTaskTool.automaticStartGoal("在微信里查看账单并付款", request))
    }

    private fun parse(arguments: String) = PhoneTaskTool.parse(PhoneTaskTool.NAME, arguments)
}
