package xyz.her3.enco.core.campus

import kotlinx.coroutines.flow.takeWhile
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import xyz.her3.enco.core.agent.decodeAgentReply
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.LlmRole
import xyz.her3.enco.core.protocol.encoJson
import java.util.Locale

data class CourseImportBatch(
    val courses: List<CampusCard>,
    val unreadable: Int,
)

class CourseImageImporter(
    private val model: LlmClient,
) {
    suspend fun recognize(
        imageUrl: String,
        periods: List<CoursePeriod>,
    ): CourseImportBatch? {
        val slots = validatedCoursePeriods(periods) ?: return null
        val input =
            buildJsonObject {
                put("periods", encoJson.encodeToJsonElement(slots))
            }.toString()
        val reply = StringBuilder()
        var tooLong = false
        model
            .stream(
                listOf(LlmMessage(LlmRole.SYSTEM, prompt), LlmMessage(LlmRole.USER, listOf(LlmPart.Text(input), LlmPart.Image(imageUrl)))),
            ).takeWhile { chunk ->
                tooLong = chunk.length > MAX_REPLY_LENGTH - reply.length
                !tooLong
            }.collect { reply.append(it) }
        if (tooLong) return null
        val result = decodeAgentReply<JsonObject>(reply.toString()) ?: return null
        val courses = result["courses"] as? JsonArray ?: return null
        if (courses.size > MAX_COURSES) return null
        val valid =
            courses.mapNotNull {
                try {
                    encoJson.decodeFromJsonElement<RecognizedCourse>(it).toCard(slots)
                } catch (_: SerializationException) {
                    null
                }
            }
        val unreadable = (result["unreadable"] as? JsonPrimitive)?.intOrNull?.coerceIn(0, MAX_COURSES) ?: 0
        return CourseImportBatch(newCourseCards(emptyList(), valid), unreadable + courses.size - valid.size)
    }

    @Serializable
    private data class RecognizedCourse(
        val title: String,
        val weekday: Int,
        val start: String? = null,
        val end: String? = null,
        val firstPeriod: Int? = null,
        val lastPeriod: Int? = null,
        val room: String = "",
        val detail: String = "",
    ) {
        fun toCard(periods: List<CoursePeriod>): CampusCard? {
            val slot =
                if (start != null && end != null) {
                    CoursePeriod(start, end)
                } else if (start == null && end == null &&
                    firstPeriod != null && lastPeriod != null && firstPeriod in 1..lastPeriod
                ) {
                    val first = periods.getOrNull(firstPeriod - 1) ?: return null
                    val last = periods.getOrNull(lastPeriod - 1) ?: return null
                    CoursePeriod(first.start, last.end)
                } else {
                    return null
                }
            return createCampusCard(
                buildJsonObject {
                    put("title", title)
                    put("detail", detail)
                    put(
                        "content",
                        encoJson.encodeToJsonElement<CampusCardContent>(
                            CampusCardContent.Course(weekday, slot.start, slot.end, room.trim()),
                        ),
                    )
                },
            )
        }
    }

    private companion object {
        val prompt = checkNotNull(CourseImageImporter::class.java.getResource("/prompts/course-image-import.md")).readText()
        const val MAX_COURSES = 168
        const val MAX_REPLY_LENGTH = 65_536
    }
}

fun newCourseCards(
    existing: List<CampusCard>,
    candidates: List<CampusCard>,
): List<CampusCard> {
    val seen = existing.mapNotNull(CampusCard::courseIdentity).toMutableSet()
    return candidates.filter { card -> card.courseIdentity()?.let(seen::add) == true }
}

private fun CampusCard.courseIdentity(): Pair<String, CampusCardContent.Course>? =
    (content as? CampusCardContent.Course)?.let { title.trim().lowercase(Locale.ROOT) to it.copy(room = it.room.trim()) }
