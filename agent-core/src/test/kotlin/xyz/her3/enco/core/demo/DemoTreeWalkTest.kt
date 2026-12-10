package xyz.her3.enco.core.demo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoTreeWalkTest {
    @Test
    fun ordinaryPageIsNotSensitive() {
        assertFalse(containsCredential(page("我的", "作业", "未完成")))
    }

    @Test
    fun visiblePasswordFieldPausesRecording() {
        val page = node(children = listOf(node(), node(password = true, editable = true)))

        assertTrue(containsCredential(page))
    }

    @Test
    fun hiddenPasswordFieldDoesNotPauseRecording() {
        val page = node(children = listOf(node(password = true, editable = true, visible = false)))

        assertFalse(containsCredential(page))
    }

    @Test
    fun verificationCodeFieldPausesRecordingByChineseHint() {
        val page = node(children = listOf(node(editable = true, hints = listOf("请输入验证码"))))

        assertTrue(containsCredential(page))
    }

    @Test
    fun verificationCodeFieldPausesRecordingByEnglishHint() {
        val page = node(children = listOf(node(editable = true, hints = listOf("Enter verification code"))))

        assertTrue(containsCredential(page))
    }

    @Test
    fun passwordHintOnAnEditableFieldPausesRecording() {
        val page = node(children = listOf(node(editable = true, hints = listOf("Password"))))

        assertTrue(containsCredential(page))
    }

    @Test
    fun ordinaryEditableFieldDoesNotPauseRecording() {
        val page = node(children = listOf(node(editable = true, hints = listOf("搜索课程"))))

        assertFalse(containsCredential(page))
    }

    @Test
    fun credentialHintOnANonEditableLabelDoesNotPauseRecording() {
        // “请勿泄露验证码”这类提示文字不是输入框，不应当让录制停下来。
        val page = node(children = listOf(node(editable = false, hints = listOf("请勿泄露验证码"))))

        assertFalse(containsCredential(page))
    }

    @Test
    fun aTreeTooLargeToInspectIsTreatedAsSensitive() {
        // 密码框排在第 401 个节点。检查不完时不能当作页面安全。
        val filler = (1..DemoTreeWalk.MAX_NODES).map { node() }
        val page = node(children = filler + node(password = true, editable = true))

        assertTrue(containsCredential(page))
    }

    @Test
    fun aTreeWithinTheBudgetIsJudgedByItsContent() {
        val filler = (1 until DemoTreeWalk.MAX_NODES).map { node() }
        val page = node(children = filler)

        assertFalse(containsCredential(page))
    }

    @Test
    fun aTreeTooDeepToInspectIsTreatedAsSensitive() {
        var current = node(password = true, editable = true)
        repeat(DemoTreeWalk.MAX_DEPTH + 2) { current = node(children = listOf(current)) }

        assertTrue(containsCredential(current))
    }

    @Test
    fun signatureJoinsVisibleTextInReadingOrder() {
        assertEquals("我的\n作业\n未完成\n", signature(page("我的", "作业", "未完成")))
    }

    @Test
    fun signatureIgnoresHiddenTextAndPasswords() {
        val page =
            node(
                children =
                    listOf(
                        node(text = "可见"),
                        node(text = "不可见", visible = false),
                        node(text = "123456", password = true),
                    ),
            )

        assertEquals("可见\n", signature(page))
    }

    @Test
    fun signatureChangesWhenThePageChanges() {
        val before = page("我的", "作业", "未完成")
        val after = page("我的", "作业", "已提交")

        assertNotEquals(signature(before), signature(after))
        assertEquals(signature(before), signature(page("我的", "作业", "未完成")))
    }

    @Test
    fun signatureStopsAtItsLengthLimit() {
        val page = node(children = (1..200).map { node(text = "很".repeat(40)) })

        val result = signature(page)

        assertTrue(result.length <= DemoTreeWalk.MAX_SIGNATURE_LENGTH + 41)
    }

    @Test
    fun readsEachNodeExactlyOnce() {
        val seen = ArrayList<TreeNode>()
        val root = page("一", "二", "三")

        DemoTreeWalk.containsCredential(
            root,
            describe = { node ->
                seen.add(node)
                node.info
            },
            children = { it.children },
        )

        assertEquals(listOf("", "一", "二", "三"), seen.map { it.info.text })
    }

    @Test
    fun worksWithAnyNodeType() {
        // 节点类型由调用方决定，这里用字符串代替控件，确认遍历不依赖具体类型。
        val labels = listOf("验证码输入框", "普通输入框")
        val hints = mapOf("验证码输入框" to "请输入验证码", "普通输入框" to "姓名")

        val sensitive =
            DemoTreeWalk.containsCredential(
                "root",
                describe = { label -> DemoNode(true, false, true, listOf(hints[label].orEmpty()), label) },
                children = { label -> if (label == "root") labels else emptyList() },
            )

        assertTrue(sensitive)
    }

    private fun containsCredential(root: TreeNode): Boolean = DemoTreeWalk.containsCredential(root, { it.info }, { it.children })

    private fun signature(root: TreeNode): String = DemoTreeWalk.signature(root, { it.info }, { it.children })

    private fun page(vararg texts: String): TreeNode = node(children = texts.map { node(text = it) })

    private fun node(
        visible: Boolean = true,
        password: Boolean = false,
        editable: Boolean = false,
        hints: List<String> = emptyList(),
        text: String = "",
        children: List<TreeNode> = emptyList(),
    ): TreeNode = TreeNode(DemoNode(visible, password, editable, hints, text), children)

    /** 测试用的节点：带上属性和子节点，对应真实应用里的无障碍节点。 */
    private class TreeNode(
        val info: DemoNode,
        val children: List<TreeNode>,
    )
}
