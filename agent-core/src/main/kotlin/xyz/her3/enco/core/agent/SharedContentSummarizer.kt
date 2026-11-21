package xyz.her3.enco.core.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmPart

@Serializable
data class SharedContentSummary(
    val title: String,
    val points: List<String>,
)

class SharedContentSummarizer(
    private val model: LlmClient,
) {
    suspend fun summarize(
        title: String,
        content: String,
        pageImages: List<String> = emptyList(),
    ): SharedContentSummary? {
        if (content.isBlank() && pageImages.isEmpty()) return null
        repeat(2) { attempt ->
            val input =
                buildJsonObject {
                    put("shared_title", title.take(200))
                    put("shared_body", content.take(BODY_LIMIT))
                    if (attempt > 0) put("format_feedback", "请返回符合协议的 JSON 对象。")
                }
            val parts = listOf(LlmPart.Text(input.toString())) + pageImages.map { LlmPart.Image(it) }
            val result = decodeAgentReply<Result>(model.agentReply(prompt, parts)) ?: return@repeat
            if (result.status == "unreadable") return null
            val summary = SharedContentSummary(result.title.trim(), result.points.map(String::trim).distinct())
            if (result.status == "summary" && summary.title.length in 1..80 && summary.points.size in 1..5 &&
                summary.points.all { it.length in 1..240 }
            ) {
                return summary
            }
        }
        error("模型未返回有效的分享摘要")
    }

    @Serializable
    private data class Result(
        val status: String,
        val title: String = "",
        val points: List<String> = emptyList(),
    )

    companion object {
        const val BODY_LIMIT = 24_000
        private val prompt =
            checkNotNull(
                SharedContentSummarizer::class.java.getResource("/prompts/shared-content-summarizer.md"),
            ).readText()
    }
}
