package xyz.her3.enco.core.agent

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.IntRect
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.RawNode
import xyz.her3.enco.core.api.ScreenElement

class AppOperatorScreenTextTest {
    @Test
    fun keepsOrderNumberAndCourseReferenceInScreenLabels() =
        runBlocking {
            val requests = mutableListOf<LlmMessage>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>): Flow<String> {
                        requests += messages
                        return flowOf("""{"action":"finish","success":true,"summary":"done"}""")
                    }
                }
            val order = "订单号 202612131234567890"
            val reference = "课程编号 13812345678"
            val screen =
                Observation(
                    1,
                    listOf(
                        ScreenElement(
                            2,
                            order,
                            canTap = true,
                            canScrollForward = false,
                            canScrollBackward = false,
                            contextLabel = reference,
                        ),
                    ),
                    rawNodes =
                        listOf(
                            RawNode(listOf(0), IntRect(0, 0, 100, 100), text = reference),
                            RawNode(listOf(0, 0), IntRect(10, 10, 90, 90), text = order, canTap = true),
                        ),
                    packageName = "com.example.app",
                )
            val result =
                AppOperator(model).run(
                    goal = "查看页面",
                    apps = mapOf("com.example.app" to "应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, _ -> error("本用例不执行动作") },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "done"), result)
            val sent = requests.flatMap { it.parts }.filterIsInstance<LlmPart.Text>().joinToString(" ") { it.text }
            assertTrue(sent.contains(order))
            assertTrue(sent.contains(reference))
        }
}
