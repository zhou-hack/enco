package xyz.her3.enco.core.demo

/**
 * 录制器看到的控件树中的一个节点。只包含判断页面时需要的属性，
 * 不包含用户输入的文字。
 */
data class DemoNode(
    val visible: Boolean,
    val password: Boolean,
    val editable: Boolean,
    /** 输入框的提示文字或内容描述。 */
    val hints: List<String>,
    /** 页面上显示的文字。密码框的文字不应放进这里。 */
    val text: String,
)

/**
 * 在录制示教时对控件树做的两种判断。这里不依赖 Android，可以在电脑上直接执行。
 */
object DemoTreeWalk {
    /** 一棵树最多检查多少个节点。 */
    const val MAX_NODES = 400

    /** 最多向下检查多少层。 */
    const val MAX_DEPTH = 25

    /** 页面签名的最大长度。 */
    const val MAX_SIGNATURE_LENGTH = 2000

    private const val SIGNATURE_TEXT_LENGTH = 40

    private val credential =
        Regex("密码|密碼|验证码|驗證碼|动态码|動態碼|password|passcode|verification.?code|\\botp\\b", RegexOption.IGNORE_CASE)

    /**
     * 页面上是否有需要暂停录制的输入框。
     *
     * 没有检查完整棵树时返回 true：无法确认页面安全，就按敏感页面处理。
     *
     * @param T 控件节点的类型。真实应用中是无障碍节点，测试里可以是任何对象。
     * @param describe 读取一个节点上判断所需的属性。
     * @param children 取出一个节点的直接子节点。
     */
    fun <T> containsCredential(
        root: T,
        describe: (T) -> DemoNode,
        children: (T) -> List<T>,
    ): Boolean {
        val visited = IntArray(1)
        val pending = ArrayDeque<Pair<T, Int>>()
        pending.addLast(root to 0)
        // 按层从上到下检查，和屏幕上的阅读顺序一致。
        while (pending.isNotEmpty()) {
            val (node, depth) = pending.removeFirst()
            if (visited[0]++ >= MAX_NODES || depth > MAX_DEPTH) return true
            val info = describe(node)
            if (info.visible) {
                if (info.password) return true
                if (info.editable && info.hints.any(credential::containsMatchIn)) return true
            }
            for (child in children(node)) pending.addLast(child to depth + 1)
        }
        return false
    }

    /** 页面上可见文字的摘要，用来判断一个动作之后页面有没有变化。 */
    fun <T> signature(
        root: T,
        describe: (T) -> DemoNode,
        children: (T) -> List<T>,
    ): String {
        val builder = StringBuilder()
        val visited = IntArray(1)
        val pending = ArrayDeque<Pair<T, Int>>()
        pending.addLast(root to 0)
        while (pending.isNotEmpty()) {
            val (node, depth) = pending.removeFirst()
            if (visited[0]++ >= MAX_NODES || depth > MAX_DEPTH || builder.length > MAX_SIGNATURE_LENGTH) break
            val info = describe(node)
            if (info.visible && !info.password && info.text.isNotBlank()) {
                builder.append(info.text.take(SIGNATURE_TEXT_LENGTH)).append('\n')
            }
            for (child in children(node)) pending.addLast(child to depth + 1)
        }
        return builder.toString()
    }
}
