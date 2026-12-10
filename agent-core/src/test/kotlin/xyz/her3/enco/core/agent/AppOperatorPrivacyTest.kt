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
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.RawNode
import xyz.her3.enco.core.api.ScreenElement
import xyz.her3.enco.core.privacy.PrivacyRedactor

/** 发给模型的请求里不能出现屏幕上的手机号、证件号和验证码。 */
class AppOperatorPrivacyTest {
    @Test
    fun phoneNumbersAndCodesNeverReachTheModelRequest() =
        runBlocking {
            val requests = ArrayList<LlmMessage>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>): Flow<String> {
                        requests += messages
                        return flowOf("""{"action":"finish","success":true,"summary":"done"}""")
                    }
                }

            val result =
                AppOperator(model).run(
                    goal = "查看页面",
                    apps = mapOf(PACKAGE to "应用"),
                    launch = { true },
                    observe = { contactPage() },
                    perform = { _, _ -> error("本用例不执行动作") },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "done"), result)
            assertTrue("模型至少应收到一次请求", requests.isNotEmpty())
            val sent =
                requests.joinToString(
                    "\n",
                ) { message -> message.parts.joinToString(" ") { part -> (part as? LlmPart.Text)?.text.orEmpty() } }
            assertFalse("请求中出现了手机号：$sent", sent.contains(PHONE))
            assertFalse("请求中出现了身份证号：$sent", sent.contains(ID_NUMBER))
            assertFalse("请求中出现了验证码：$sent", sent.contains(CODE))
            assertTrue("非敏感文字应原样保留", sent.contains("提交作业"))
            assertTrue("应注明这里遮盖过内容", sent.contains(PrivacyRedactor.MASK))
        }

    @Test
    fun parentContextLabelIsRedactedToo() =
        runBlocking {
            val requests = ArrayList<LlmMessage>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>): Flow<String> {
                        requests += messages
                        return flowOf("""{"action":"finish","success":true,"summary":"done"}""")
                    }
                }
            val screen =
                Observation(
                    1,
                    listOf(
                        ScreenElement(
                            2,
                            "提交",
                            canTap = true,
                            canScrollForward = false,
                            canScrollBackward = false,
                            contextLabel = "联系人 $PHONE",
                        ),
                    ),
                    rawNodes =
                        listOf(
                            RawNode(listOf(0), IntRect(0, 0, 100, 100), text = "联系人 $PHONE"),
                            RawNode(listOf(0, 0), IntRect(10, 10, 90, 90), text = "提交", canTap = true),
                        ),
                    packageName = PACKAGE,
                )

            AppOperator(model).run(
                goal = "查看页面",
                apps = mapOf(PACKAGE to "应用"),
                launch = { true },
                observe = { screen },
                perform = { _, _ -> error("本用例不执行动作") },
                settle = {},
            )

            val sent =
                requests.joinToString(
                    "\n",
                ) { message -> message.parts.filterIsInstance<LlmPart.Text>().joinToString(" ") { it.text } }
            assertFalse("父级标签里的手机号也必须遮盖：$sent", sent.contains(PHONE))
        }

    private fun contactPage(): Observation =
        Observation(
            1,
            listOf(
                ScreenElement(1, "提交作业", canTap = true, canScrollForward = false, canScrollBackward = false),
                ScreenElement(2, "联系电话 $PHONE", canTap = false, canScrollForward = false, canScrollBackward = false),
                ScreenElement(3, "身份证 $ID_NUMBER", canTap = false, canScrollForward = false, canScrollBackward = false),
                ScreenElement(4, "验证码 $CODE", canTap = false, canScrollForward = false, canScrollBackward = false),
            ),
            rawNodes =
                listOf(
                    RawNode(listOf(0), IntRect(0, 0, 100, 100), text = "提交作业", canTap = true),
                    RawNode(listOf(1), IntRect(0, 100, 100, 200), text = "联系电话 $PHONE"),
                    RawNode(listOf(2), IntRect(0, 200, 100, 300), text = "身份证 $ID_NUMBER"),
                    RawNode(listOf(3), IntRect(0, 300, 100, 400), text = "验证码 $CODE"),
                ),
            packageName = PACKAGE,
        )

    private companion object {
        const val PACKAGE = "com.example.app"
        const val PHONE = "13812345678"
        const val ID_NUMBER = "35010219990101234X"
        const val CODE = "482913"
    }
}
