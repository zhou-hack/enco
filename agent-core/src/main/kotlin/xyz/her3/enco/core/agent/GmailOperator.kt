package xyz.her3.enco.core.agent

import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.protocol.encoJson
import xyz.her3.enco.core.protocol.parseAction

@Serializable
data class GmailScreen(
    val id: Long,
    val controls: List<GmailControl>,
    val screenText: List<String>,
    val hasMailResults: Boolean = false,
    val messageBodies: List<GmailMessageBody> = emptyList(),
    val subject: String? = null,
    val inConversation: Boolean = false,
)

@Serializable
data class GmailMessageBody(
    val id: String,
    val lines: List<String>,
)

@Serializable
data class GmailControl(
    val id: Int,
    val label: String,
    val action: GmailAction,
    val subject: String? = null,
)

@Serializable
enum class GmailAction { TAP, BACK, OPEN_MESSAGE, SEARCH, SCROLL_FORWARD, SCROLL_BACKWARD }

class GmailOperator {
    suspend fun run(
        goal: String,
        observe: suspend () -> String?,
        execute: suspend (Long, Int, String?) -> Boolean,
        decide: suspend (String, String) -> String,
        answer: suspend (String, String) -> String = decide,
        onStep: (Int) -> Unit = {},
        settle: suspend () -> Unit = { delay(700) },
    ): TaskResult {
        val history = mutableListOf<JsonObject>()
        var observedMail = false
        var searched = false
        var openedFrom: String? = null
        var expectedSubject: String? = null
        var subjectVerified = false
        var messageId: String? = null
        val messageText = linkedSetOf<String>()
        val messageHeader = linkedSetOf<String>()
        val needsSearch = searchGoal.containsMatchIn(goal)
        val needsBody = bodyGoal.containsMatchIn(goal)
        var unavailable = 0
        var unchanged = 0
        var previous: GmailScreen? = null
        var feedback = ""
        repeat(20) { step ->
            onStep(step + 1)
            val screen = observe()?.let { encoJson.decodeFromString<GmailScreen>(it) }
            if (screen == null || (screen.controls.isEmpty() && screen.screenText.isEmpty() && screen.messageBodies.isEmpty())) {
                if (++unavailable >= 3) return TaskResult.ScreenUnavailable
                settle()
                return@repeat
            }
            unavailable = 0
            observedMail = observedMail || screen.hasMailResults || screen.messageBodies.isNotEmpty()
            val body = screen.messageBodies.singleOrNull()
            if (screen.hasMailResults || screen.messageBodies.size > 1 ||
                (subjectVerified && screen.subject != null && !subjectMatches(screen.subject, expectedSubject)) ||
                (messageId != null && body != null && messageId != body.id)
            ) {
                openedFrom = null
                expectedSubject = null
                subjectVerified = false
                messageId = null
                messageText.clear()
                messageHeader.clear()
            }
            if (openedFrom != null && !screen.hasMailResults && screen.messageBodies.size <= 1) {
                if (screen.subject != null) subjectVerified = subjectMatches(screen.subject, expectedSubject)
                if (subjectVerified) screen.screenText.filterTo(messageHeader) { headerFields.any(it::startsWith) }
                if (subjectVerified && body != null) {
                    messageId = body.id
                    var length = messageText.sumOf(String::length)
                    for (line in body.lines) {
                        if (length + line.length > 12_000) break
                        if (messageText.add(line)) length += line.length
                    }
                }
            }
            unchanged =
                if (previous?.copy(id = screen.id) == screen) unchanged + 1 else 0
            if (unchanged >= 4) return TaskResult.Stalled
            previous = screen
            if (screen.inConversation && openedFrom == null) {
                val back = screen.controls.firstOrNull { it.action == GmailAction.BACK }
                if (back != null) {
                    if (execute(screen.id, back.id, null)) feedback = "已请求返回列表，请从本次任务重新选择邮件。"
                    settle()
                    return@repeat
                }
            }
            val input =
                buildJsonObject {
                    put("goal", goal)
                    put("previous_steps", JsonArray(history.takeLast(8)))
                    put("screen_data", encoJson.encodeToJsonElement(GmailScreen.serializer(), screen.copy(messageBodies = emptyList())))
                    put("selected_message", openedFrom)
                    put("search_pending", needsSearch && !searched)
                    put("body_ready", subjectVerified && body?.id == messageId && messageText.isNotEmpty())
                    put("feedback", feedback)
                }
            val action = decideAction(input.toString(), decide) ?: return TaskResult.InvalidReply
            when (action) {
                is Action.Finish -> {
                    if (!action.success) return TaskResult.Finished(false, action.summary)
                    val hasVerifiedBody = subjectVerified && body != null && body.id == messageId && messageText.isNotEmpty()
                    val enough =
                        observedMail &&
                            (!needsSearch || searched) &&
                            (!needsBody || hasVerifiedBody)
                    if (enough) {
                        if (!hasVerifiedBody) return TaskResult.Finished(true, action.summary)
                        val evidence =
                            buildJsonObject {
                                put("goal", goal)
                                put("selected_message", openedFrom)
                                put("header", encoJson.encodeToJsonElement(messageHeader.toList()))
                                put("body", encoJson.encodeToJsonElement(messageText.toList()))
                            }
                        val result = answer(answerPrompt, evidence.toString()).trim()
                        return if (result.isBlank()) TaskResult.InvalidReply else TaskResult.Finished(true, result)
                    }
                    feedback = "还未实际完成相关搜索或读到正文，请继续查看 Gmail。"
                    return@repeat
                }

                Action.TakeOver -> {
                    return TaskResult.TakeOver
                }

                is Action.Wait -> {
                    settle()
                    return@repeat
                }

                else -> {
                }
            }
            val target =
                when (action) {
                    is Action.Tap -> action.target
                    is Action.Type -> action.target
                    else -> return TaskResult.InvalidReply
                }
            val control = screen.controls.firstOrNull { it.id == target }
            val search = (action as? Action.Type)?.text
            val valid =
                control != null && (search != null) == (control.action == GmailAction.SEARCH) &&
                    (control.action != GmailAction.OPEN_MESSAGE || !needsSearch || searched) &&
                    (search == null || (search.length <= 160 && search.none(Char::isISOControl)))
            val applied = valid && execute(screen.id, target, search)
            if (applied && search != null) {
                searched = true
                openedFrom = null
                expectedSubject = null
                subjectVerified = false
                messageId = null
                messageText.clear()
                messageHeader.clear()
            }
            if (applied && control.action == GmailAction.OPEN_MESSAGE) {
                openedFrom = control.label
                expectedSubject = control.subject
                subjectVerified = false
                messageId = null
                messageText.clear()
                messageHeader.clear()
            }
            history +=
                buildJsonObject {
                    put("control", control?.label)
                    put("query", search)
                    put("executed", applied)
                }
            feedback = if (applied) "上一步已执行，观察新页面核验。" else "动作未执行，请从新页面给出的控件重新选择。"
            settle()
        }
        return TaskResult.StepLimit
    }

    private suspend fun decideAction(
        input: String,
        decide: suspend (String, String) -> String,
    ): Action? {
        repeat(3) { attempt ->
            val reply = decide(prompt, if (attempt == 0) input else "$input\n上一回复无效，请只输出一个有效动作。")
            try {
                parseAction(reply)?.let { return it }
            } catch (_: SerializationException) {
                // 允许模型修正本步输出。
            }
        }
        return null
    }

    private companion object {
        fun subjectMatches(
            header: String,
            subject: String?,
        ): Boolean = subject != null && (header == subject || header.startsWith("$subject ") || header.startsWith("$subject\n"))

        val prompt = checkNotNull(GmailOperator::class.java.getResource("/prompts/gmail-operator.md")).readText()
        val answerPrompt = checkNotNull(GmailOperator::class.java.getResource("/prompts/gmail-answer.md")).readText()
        val headerFields =
            listOf("subject_and_folder_view：", "sender_name：", "upper_date：", "details_from：", "sender_email：", "details_date：")
        val searchGoal = Regex("查找|找一下|找到|搜[索尋]|发来|發來|寄來|寄来|from\\s*:|sent by|search|find", RegexOption.IGNORE_CASE)
        val bodyGoal = Regex("总结|總結|概括|摘要|正文|内[容文]|內[容文]|summari[sz]e|summary|body", RegexOption.IGNORE_CASE)
    }
}
