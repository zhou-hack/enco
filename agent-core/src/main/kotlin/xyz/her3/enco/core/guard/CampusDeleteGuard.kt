package xyz.her3.enco.core.guard

internal object CampusDeleteGuard {
    private const val VERB = "(?>删除|刪除|删掉|刪掉|删了|刪了|删|刪|移除|去掉|清空|delete\\b|remove\\b)"
    private val quoted = Regex("""「[^」]*」|『[^』]*』|“[^”]*”|"[^"]*"""")
    private val clauses = Regex("[，,。；;\\n]|然后|然後|并且|並且")
    private val prefix = "(?:请|請|帮我|幫我|麻烦|麻煩|再|并|並|顺便|順便|在看板上|在看板里|从看板|從看板|please\\s+)"
    private val explicit =
        Regex(
            "^(?:$prefix\\s*)*(?:$VERB\\s*[^\\s]+|(?:把|将|將).+?$VERB(?:[了吧]|一下|\\s)*$)",
            RegexOption.IGNORE_CASE,
        )
    private val noTarget = Regex("^(?:$prefix\\s*)*$VERB(?:一下|它|这个|那条|吧|\\s)*[!?！？]*$", RegexOption.IGNORE_CASE)
    private val denies =
        Regex("(?:别|別|不要|不用|不必|无需|無需|不|禁止|取消)\\s*(?:再|去)?\\s*$VERB|\\b(?:do not|don't|never)\\s+$VERB", RegexOption.IGNORE_CASE)
    private val question = Regex("(?:怎么|怎麼|如何|方法|步骤|步驟|示例|举例|舉例|假设|假設|如果|\\b(?:how|example)\\b)", RegexOption.IGNORE_CASE)
    private val newRequest =
        Regex(
            "^(?:$prefix\\s*)*(?:新增|添加|增加|加一|创建|建立|加上|记录|记下|修改|改成|查询|查看|列出|把|将|將|不要|别|算了|都不|不用|停|add\\b|create\\b|cancel\\b|show\\b|list\\b)",
            RegexOption.IGNORE_CASE,
        )

    fun allows(
        instruction: String,
        previousInstruction: String?,
        previousQuestion: String?,
    ): Boolean {
        val message = quoted.replace(instruction, "该项").trim()
        if (denies.containsMatchIn(message) || question.containsMatchIn(message)) return false
        if (requestsDeletion(message)) return true
        return message.isNotEmpty() && previousQuestion != null && previousInstruction != null &&
            !newRequest.containsMatchIn(message) && requestsDeletion(quoted.replace(previousInstruction, "该项"))
    }

    private fun requestsDeletion(text: String): Boolean =
        !denies.containsMatchIn(text) && !question.containsMatchIn(text) &&
            clauses.split(text).any { clause ->
                val command = clause.trim()
                explicit.containsMatchIn(command) && !noTarget.matches(command)
            }
}
