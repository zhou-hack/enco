package xyz.her3.enco.core.campus

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.core.agent.agentReply
import xyz.her3.enco.core.agent.decodeAgentReply
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.protocol.encoJson
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

@Serializable
data class CampusCardDocument(
    val summary: String,
    val sections: List<CampusCardSection>,
)

@Serializable
data class CampusCardSection(
    val title: String,
    val text: String,
)

class CampusCardDetailWriter(
    private val model: LlmClient,
) {
    suspend fun write(card: CampusCard): CampusCardDocument? {
        val source = card.detailSource()
        val input =
            buildJsonObject {
                put("title", source.title)
                if (source.detail.isNotBlank()) put("detail", source.detail)
                source.date?.let { put("date", it) }
                source.time?.let { put("time", it) }
                val content = source.content ?: return@buildJsonObject
                if (content is CampusCardContent.Course) {
                    put(
                        "课程",
                        buildJsonObject {
                            put("上课日", DayOfWeek.of(content.weekday).getDisplayName(TextStyle.FULL, Locale.SIMPLIFIED_CHINESE))
                            content.date?.let { put("日期", it) }
                            if (content.start.isNotBlank()) put("开始", content.start)
                            if (content.end.isNotBlank()) put("结束", content.end)
                            content.periodSpan?.let { span ->
                                val first = span.first.readableLabel()
                                put("节次", if (span.first == span.last) first else "$first 至 ${span.last.readableLabel()}")
                            }
                            if (content.room.isNotBlank()) put("教室", content.room)
                        },
                    )
                } else {
                    put("content", encoJson.encodeToJsonElement(content))
                }
            }.toString()
        var correction = ""
        repeat(3) {
            val document = decodeAgentReply<CampusCardDocument>(model.agentReply(prompt, input + correction))
            if (document != null && document.isValid()) return document
            correction = "\n上一条回复格式不正确。请返回 summary 和 1 至 5 个带 title、text 的分区。"
        }
        return null
    }

    private fun CampusCardDocument.isValid(): Boolean =
        summary.isNotBlank() && summary.length <= 200 && sections.size in 1..5 &&
            sections.all { it.title.isNotBlank() && it.title.length <= 30 && it.text.isNotBlank() && it.text.length <= 600 }

    private fun CoursePeriodRef.readableLabel(): String = if (noon) "中午$number" else "第${number}节"

    private companion object {
        val prompt = checkNotNull(CampusCardDetailWriter::class.java.getResource("/prompts/campus-card-detail.md")).readText()
    }
}
