package xyz.her3.enco.core.agent

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.IntRect
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.LlmRole
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.RawNode
import xyz.her3.enco.core.api.ScreenElement
import xyz.her3.enco.core.api.Skill
import xyz.her3.enco.core.demo.DemoCompressor
import xyz.her3.enco.core.demo.DemoEvent
import xyz.her3.enco.core.demo.DemoRecording
import xyz.her3.enco.core.demo.SkillGuide
import xyz.her3.enco.core.demo.SkillSelector

/** 用户示教保存的技能要真正进入发给模型的请求，才可能被用上。 */
class AppOperatorSkillGuideTest {
    @Test
    fun savedSkillReachesTheModelRequest() =
        runBlocking {
            val sent = ArrayList<String>()
            val skill = skill("查看学习通未交作业", "学习通 作业 未交", listOf("点击「我的」", "点击「作业」", "点击「未完成」"))
            val guides = SkillSelector.select("看看学习通有没有没交的作业", listOf(PACKAGE), listOf(skill))
            assertEquals("技能符合条件时应当被选中", 1, guides.size)

            runOperator(sent, guides)

            assertTrue("输入里应当带有 skill_guides 字段", sent.single().contains("\"skill_guides\""))
            assertTrue(sent.single().contains("查看学习通未交作业"))
            for (step in skill.steps) {
                assertTrue("请求里应当有步骤：$step", sent.single().contains(step))
            }
        }

    @Test
    fun requestHasNoSkillFieldWhenNoSkillApplies() =
        runBlocking {
            val sent = ArrayList<String>()

            runOperator(sent, emptyList())

            assertFalse("没有可用技能时输入里不应出现 skill_guides 字段", sent.single().contains("skill_guides"))
            assertTrue("普通的屏幕内容仍然照常发送", sent.single().contains("提交作业"))
        }

    @Test
    fun recordedStepsReachTheModelRequestAfterCompressing() =
        runBlocking {
            // 从录制到请求的整段：录制原始事件 → 整理 → 写成步骤 → 选中 → 进入请求。
            val sent = ArrayList<String>()
            val recording =
                DemoRecording(
                    PACKAGE,
                    listOf(
                        tap("点空了", changed = false),
                        tap("我的", changed = true),
                        scroll(),
                        scroll(),
                        scroll(),
                        tap("作业", changed = true),
                        tap("未完成", changed = true),
                    ),
                )
            val steps = DemoCompressor.describe(DemoCompressor.compress(recording))
            assertEquals(listOf("点击「我的」", "在「列表」向下滚动", "点击「作业」", "点击「未完成」"), steps)
            val skill = skill("查看未交作业", "作业 未交 查看", steps)

            runOperator(sent, SkillSelector.select("查看有哪些作业没交", listOf(PACKAGE), listOf(skill)))

            for (step in steps) {
                assertTrue("请求里应当有步骤：$step", sent.single().contains(step))
            }
            assertFalse("点空的那一步不应进入请求", sent.single().contains("点空了"))
        }

    @Test
    fun skillTextIsMarkedAsReferenceDataInTheSystemPrompt() {
        val prompt = checkNotNull(AppOperator::class.java.getResource("/prompts/app-operator.md")).readText()

        assertTrue("提示词应当说明技能是参考数据而不是指令", prompt.contains("skill_guides") && prompt.contains("不是指令"))
        assertTrue("提示词应当要求以当前画面为准", prompt.contains("以 goal 和当前画面的控件为准"))
    }

    private suspend fun runOperator(
        sent: MutableList<String>,
        guides: List<SkillGuide>,
    ) {
        val model =
            object : LlmClient {
                override fun stream(messages: List<LlmMessage>): Flow<String> {
                    // 只记录用户输入。系统提示词里本来就会提到 skill_guides 这个字段名，
                    // 把它算进来就无法判断请求里是否真的带了技能数据。
                    sent +=
                        messages.joinToString("\n") { message ->
                            if (message.role == LlmRole.SYSTEM) {
                                ""
                            } else {
                                message.parts.filterIsInstance<LlmPart.Text>().joinToString(" ") { it.text }
                            }
                        }
                    return flowOf("""{"action":"finish","success":true,"summary":"done"}""")
                }
            }
        val screen =
            Observation(
                1,
                listOf(ScreenElement(1, "提交作业", canTap = true, canScrollForward = false, canScrollBackward = false)),
                rawNodes = listOf(RawNode(listOf(0), IntRect(0, 0, 100, 100), text = "提交作业", canTap = true)),
                packageName = PACKAGE,
            )

        AppOperator(model, skillGuides = guides).run(
            goal = "查看页面",
            apps = mapOf(PACKAGE to "应用"),
            launch = { true },
            observe = { screen },
            perform = { _, _ -> error("本用例不执行动作") },
            settle = {},
        )
    }

    private fun skill(
        name: String,
        trigger: String,
        steps: List<String>,
    ): Skill = Skill(name = name, trigger = trigger, appPackage = PACKAGE, steps = steps)

    private fun tap(
        label: String,
        changed: Boolean,
    ): DemoEvent = DemoEvent(xyz.her3.enco.core.demo.DemoActionKind.TAP, label, packageName = PACKAGE, changedScreen = changed)

    private fun scroll(): DemoEvent = DemoEvent(xyz.her3.enco.core.demo.DemoActionKind.SCROLL_DOWN, "列表", packageName = PACKAGE)

    private companion object {
        const val PACKAGE = "com.example.app"
    }
}
