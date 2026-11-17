package xyz.her3.enco.core.agent

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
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
    val listDate: String? = null,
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
        val history = ArrayDeque<JsonObject>()
        var observedMail = false
        var searched = false
        var openedFrom: String? = null
        var expectedSubject: String? = null
        var subjectVerified = false
        var messageId: String? = null
        val messageText = linkedSetOf<String>()
        val messageHeader = linkedSetOf<String>()
        val titleScan = if (gmailTitlesOnly(goal)) GmailTitleScan(goal, answer) else null
        val needsSearch = titleScan != null || searchGoal.containsMatchIn(goal)
        val needsBody = titleScan == null && bodyGoal.containsMatchIn(goal)
        var unavailable = 0
        var unchanged = 0
        var previous: GmailScreen? = null
        var feedback = ""
        val visitedScreens = mutableSetOf<Int>()
        var repeatedAfterBudget = 0
        var step = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            onStep(++step)
            val screen = observe()?.let { encoJson.decodeFromString<GmailScreen>(it) }
            if (screen == null || (screen.controls.isEmpty() && screen.screenText.isEmpty() && screen.messageBodies.isEmpty())) {
                if (++unavailable >= 3) return titleScan?.partial() ?: TaskResult.ScreenUnavailable
                settle()
                continue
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
            if (titleScan != null && searched && !screen.inConversation &&
                screen.controls.none { it.action == GmailAction.SEARCH }
            ) {
                val rows = screen.controls.filter { it.action == GmailAction.OPEN_MESSAGE && it.subject != null }
                if (rows.isNotEmpty()) {
                    titleScan.record(rows)
                    val nextPage = screen.controls.firstOrNull { it.action == GmailAction.SCROLL_FORWARD }
                    if (nextPage == null) return titleScan.complete()
                    if (!titleScan.tryScroll()) return titleScan.partial() ?: TaskResult.Stalled
                    execute(screen.id, nextPage.id, null)
                    settle()
                    continue
                }
                if (screen.screenText.any { it.substringAfter('：').trim() in emptySearchLabels }) {
                    return titleScan.complete()
                }
            }
            unchanged =
                if (previous?.copy(id = screen.id) == screen) unchanged + 1 else 0
            val newScreen = visitedScreens.add(screen.copy(id = 0).hashCode())
            repeatedAfterBudget = if (step > SOFT_STEP_LIMIT && !newScreen) repeatedAfterBudget + 1 else 0
            if (unchanged >= 4 || repeatedAfterBudget >= 3) {
                return titleScan?.partial() ?: TaskResult.Stalled
            }
            previous = screen
            if (screen.inConversation && openedFrom == null) {
                val back = screen.controls.firstOrNull { it.action == GmailAction.BACK }
                if (back != null) {
                    if (execute(screen.id, back.id, null)) feedback = "已请求返回列表，请从本次任务重新选择邮件。"
                    settle()
                    continue
                }
            }
            val screenForModel =
                if (titleScan == null) {
                    screen.copy(messageBodies = emptyList())
                } else {
                    screen.copy(
                        controls = screen.controls.filter { it.action != GmailAction.OPEN_MESSAGE },
                        screenText = screen.screenText.filterNot { it.startsWith("会话：") },
                        subject = null,
                        messageBodies = emptyList(),
                    )
                }
            val input =
                buildJsonObject {
                    put("goal", goal)
                    put("previous_steps", JsonArray(history))
                    put("screen_data", encoJson.encodeToJsonElement(GmailScreen.serializer(), screenForModel))
                    put("title_scan", titleScan != null)
                    put("over_step_budget", step > SOFT_STEP_LIMIT)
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
                        titleScan == null && observedMail &&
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
                    continue
                }

                Action.TakeOver -> {
                    return TaskResult.TakeOver
                }

                is Action.Wait -> {
                    settle()
                    continue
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
                    (control.action != GmailAction.OPEN_MESSAGE || (titleScan == null && (!needsSearch || searched))) &&
                    (search == null || (search.length <= 160 && search.none(Char::isISOControl)))
            val applied = valid && execute(screen.id, target, search)
            if (applied && search != null) {
                searched = true
                titleScan?.clear()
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
            if (history.size == 8) history.removeFirst()
            history +=
                buildJsonObject {
                    put("control", control?.label)
                    put("query", search)
                    put("executed", applied)
                }
            feedback = if (applied) "上一步已执行，观察新页面核验。" else "动作未执行，请从新页面给出的控件重新选择。"
            settle()
        }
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
        const val SOFT_STEP_LIMIT = 20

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
        val emptySearchLabels = setOf("No results", "No results found", "沒有搜尋結果", "找不到搜尋結果", "未找到结果", "无搜索结果")
    }
}

internal fun gmailTitlesOnly(goal: String): Boolean = gmailTitleDirective.containsMatchIn(goal)

private val gmailTitleDirective =
    Regex(
        "只(?:看|读|讀|按|用|根据|根據|核对|核對|统计|統計).{0,10}(?:标题|標題|主题|主旨)|" +
            "(?:看|读|讀)(?:邮件|郵件)?(?:的)?(?:标题|標題|主题|主旨)就|subjects? only",
        RegexOption.IGNORE_CASE,
    )

private class GmailTitleScan(
    private val goal: String,
    private val answer: suspend (String, String) -> String,
) {
    private val occurrences = linkedMapOf<GmailTitleRow, Int>()
    private var scrollAttempts = 0

    fun clear() {
        occurrences.clear()
        scrollAttempts = 0
    }

    fun record(controls: List<GmailControl>) {
        val page =
            controls.mapNotNull { control ->
                val title = control.subject ?: return@mapNotNull null
                if (control.listDate?.isBlank() == true) return@mapNotNull null
                GmailTitleRow(title, control.label)
            }
        for ((row, count) in page.groupingBy { it }.eachCount()) {
            // 相邻画面可能只露出半行。取同时可见的最大次数，避免把翻页重叠计入总数。
            if (count > (occurrences[row] ?: 0)) {
                occurrences[row] = count
                scrollAttempts = 0
            }
        }
    }

    fun tryScroll(): Boolean {
        if (scrollAttempts > SCROLL_RETRY_LIMIT) return false
        scrollAttempts++
        return true
    }

    suspend fun partial(): TaskResult? = if (occurrences.isEmpty()) null else summarize(complete = false)

    suspend fun complete(): TaskResult = summarize(complete = true)

    private suspend fun summarize(complete: Boolean): TaskResult {
        val (omitted, visible) = occurrences.entries.partition { it.key.title.matches(numericTitle) }
        val input =
            buildJsonObject {
                put("goal", goal)
                put("complete", complete)
                put("row_count", occurrences.values.sum())
                put("omitted_title_count", omitted.sumOf { it.value })
                putJsonArray("titles") {
                    for ((row, count) in visible) {
                        repeat(count) { add(encoJson.encodeToJsonElement(GmailTitleRow.serializer(), row)) }
                    }
                }
            }
        val result = answer(titleAnswerPrompt, input.toString()).trim()
        return if (result.isBlank()) TaskResult.InvalidReply else TaskResult.Finished(complete, result)
    }

    @Serializable
    private data class GmailTitleRow(
        val title: String,
        val listLabel: String,
    )

    private companion object {
        const val SCROLL_RETRY_LIMIT = 3
        val numericTitle = Regex("[\\d\\s-]{4,12}")
        val titleAnswerPrompt = checkNotNull(GmailTitleScan::class.java.getResource("/prompts/gmail-title-answer.md")).readText()
    }
}
