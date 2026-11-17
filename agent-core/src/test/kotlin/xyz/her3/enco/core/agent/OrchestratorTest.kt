package xyz.her3.enco.core.agent

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.DeviceController
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.ScreenElement
import xyz.her3.enco.core.guard.SettingsGuard

class OrchestratorTest {
    private val home = Observation(1, listOf(ScreenElement(1, "蓝牙", true, false, false)))
    private val destination = Observation(2, listOf(ScreenElement(2, "设备名称", false, false, false)))
    private val plan = """[{"goal":"进入蓝牙设置","evidence":"看到设备名称"}]"""

    @Test
    fun replansWhenOperatorClaimsSuccessWithoutEvidence() =
        runBlocking {
            val device = FakeDevice(listOf(home, home, destination))
            val planner = Replies(plan, plan)
            val reflector = Replies("""{"verified":false}""", """{"verified":true}""")
            val operator = ArrayDeque(listOf(FINISH, """{"action":"tap","target":1}""", FINISH))
            val phases = mutableListOf<TaskPhase>()
            val result =
                Orchestrator(device, Planner(planner), Reflector(reflector)).run(
                    "打开蓝牙设置",
                    decide = { _, _ -> operator.removeFirst() },
                    onPhase = { phase, _ -> phases.add(phase) },
                )
            assertEquals(TaskResult.Finished(true, "已进入"), result)
            assertEquals(listOf(Action.Tap(1)), device.actions)
            assertTrue(planner.inputs.last().contains("可见证据不足"))
            assertTrue(reflector.inputs.last().contains("设备名称"))
            assertEquals(1, phases.count { it == TaskPhase.REPLANNING })
        }

    @Test
    fun advancesToTheNextSubgoalOnlyAfterVerification() =
        runBlocking {
            val device = FakeDevice(listOf(home, home, destination))
            val planner =
                Replies(
                    """[{"goal":"定位蓝牙入口","evidence":"可见蓝牙控件"},{"goal":"进入蓝牙设置","evidence":"看到设备名称"}]""",
                )
            val reflector = Replies("""{"verified":true}""", """{"verified":true}""")
            val operator = ArrayDeque(listOf(FINISH, """{"action":"tap","target":1}""", FINISH))
            val result =
                Orchestrator(device, Planner(planner), Reflector(reflector)).run(
                    "打开蓝牙设置",
                    decide = { _, input ->
                        assertTrue(input.contains(if (operator.size == 3) "定位蓝牙入口" else "进入蓝牙设置"))
                        operator.removeFirst()
                    },
                )
            assertEquals(TaskResult.Finished(true, "已进入"), result)
            assertEquals(listOf(Action.Tap(1)), device.actions)
            assertTrue(reflector.inputs.first().contains("\"final\":false"))
            assertTrue(reflector.inputs.last().contains("\"final\":true"))
        }

    @Test
    fun verifiesWlanFromTrustedPageTitleWithoutCallingTheModelAgain() =
        runBlocking {
            val menu = Observation(1, listOf(ScreenElement(1, "WLAN", true, false, false)))
            val title = checkNotNull(SettingsGuard.pageTitle("WLAN"))
            val wlan = Observation(2, listOf(ScreenElement(1, title, false, false, false)))
            val reflector = Reflector(Replies())
            assertFalse(SettingsGuard.canShare(title))
            assertNull(reflector.verifiedNavigation("打开 WLAN 设置页面", menu))
            assertEquals("WLAN", reflector.verifiedNavigation("打开系统设置中的 WLAN 设置页面", wlan))
            assertNull(reflector.verifiedNavigation("打开 WLAN 设置并连接网络", wlan))
            assertNull(reflector.verifiedNavigation("打开 WLAN", wlan))

            val device = FakeDevice(listOf(menu, wlan))
            val planner = Replies("""[{"goal":"打开 WLAN 设置","evidence":"当前设置页标题为 WLAN"}]""")
            var decisions = 0
            val result =
                Orchestrator(device, Planner(planner), reflector).run(
                    "打开 WLAN 设置页面",
                    decide = { _, _ ->
                        decisions++
                        """{"action":"tap","target":1}"""
                    },
                )
            assertEquals(TaskResult.Finished(true, "已打开「WLAN」设置页面。"), result)
            assertEquals(1, decisions)
            assertEquals(listOf(Action.Tap(1)), device.actions)
        }

    @Test
    fun boundsReplansWhenScreenDoesNotChange() =
        runBlocking {
            val device = FakeDevice(List(10) { home })
            val planner = Replies(plan, plan, plan)
            val result =
                Orchestrator(device, Planner(planner)).run(
                    "打开蓝牙设置",
                    decide = { _, _ -> """{"action":"tap","target":1}""" },
                )
            assertEquals(TaskResult.Stalled, result)
            assertEquals(9, device.actions.size)
            assertEquals(3, planner.inputs.size)
        }

    @Test
    fun neverHandsProtectedScreenToPlannerOrReflector() =
        runBlocking {
            val device = FakeDevice(listOf(home, destination.copy(requiresTakeover = true)))
            val result =
                Orchestrator(device, Planner(Replies(plan)), Reflector(Replies())).run(
                    "打开蓝牙设置",
                    decide = { _, _ -> """{"action":"tap","target":1}""" },
                )
            assertEquals(TaskResult.TakeOver, result)
        }

    private class Replies(
        vararg replies: String,
    ) : LlmClient {
        private val responses = ArrayDeque(replies.toList())
        val inputs = mutableListOf<String>()

        override fun stream(messages: List<LlmMessage>) =
            flowOf(responses.removeFirst()).also {
                inputs.add((messages.last().parts.single() as LlmPart.Text).text)
            }
    }

    private class FakeDevice(
        screens: List<Observation>,
    ) : DeviceController {
        private val frames = ArrayDeque(screens)
        val actions = mutableListOf<Action>()

        override suspend fun observe(): Observation? = frames.removeFirstOrNull()

        override suspend fun perform(
            observation: Observation,
            action: Action,
        ): Boolean = actions.add(action)
    }

    private companion object {
        const val FINISH = """{"action":"finish","success":true,"summary":"已进入"}"""
    }
}
