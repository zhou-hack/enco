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
    val periodCount: Int = 0,
    val noonCount: Int = 0,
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
        val result = model.recognizeCampusImage(prompt, input, imageUrl) ?: return null
        return parseCourseImage(result, periods)
    }

    private companion object {
        val prompt = campusImagePrompt("course-image-import")
    }
}

internal fun parseCourseImage(
    result: JsonObject,
    periods: List<CoursePeriod>,
): CourseImportBatch? {
    val slots = validatedCoursePeriods(periods) ?: return null
    val courses = result["courses"] as? JsonArray ?: return null
    if (courses.size > MAX_COURSES) return null
    val recognized =
        courses.mapNotNull {
            try {
                encoJson.decodeFromJsonElement<RecognizedCourse>(it)
            } catch (_: SerializationException) {
                null
            }
        }
    val referenced = recognized.mapNotNull(RecognizedCourse::span).flatMap { listOf(it.first, it.last) }
    val periodCount = maxOf(result.count("periodCount"), referenced.filterNot(CoursePeriodRef::noon).maxOfOrNull { it.number } ?: 0)
    val noonCount = maxOf(result.count("noonCount"), referenced.filter(CoursePeriodRef::noon).maxOfOrNull { it.number } ?: 0)
    val effective = coursePeriodsWithRows(slots, periodCount, noonCount)
    val valid = recognized.mapNotNull { it.toCard(effective) }
    val unreadable = (result["unreadable"] as? JsonPrimitive)?.intOrNull?.coerceIn(0, MAX_COURSES) ?: 0
    return CourseImportBatch(newCourseCards(emptyList(), valid), unreadable + courses.size - valid.size, periodCount, noonCount)
}

private fun JsonObject.count(key: String): Int = (get(key) as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..MAX_COURSE_PERIODS } ?: 0

@Serializable
private data class RecognizedCourse(
    val title: String,
    val weekday: Int,
    val start: String? = null,
    val end: String? = null,
    val firstPeriod: Int? = null,
    val lastPeriod: Int? = null,
    val firstIsNoon: Boolean = false,
    val lastIsNoon: Boolean = false,
    val room: String = "",
    val detail: String = "",
) {
    fun span(): CoursePeriodSpan? {
        val first = firstPeriod ?: return null
        val last = lastPeriod ?: return null
        return CoursePeriodSpan(CoursePeriodRef(first, firstIsNoon), CoursePeriodRef(last, lastIsNoon)).takeIf { it.isValid }
    }

    fun toCard(periods: List<CoursePeriod>): CampusCard? {
        val span = span()
        val course =
            if (span != null) {
                CampusCardContent.Course(weekday, room = room.trim(), periodSpan = span)
            } else if (start != null && end != null && minutesOfDay(start) != null && minutesOfDay(end) != null && start < end) {
                CampusCardContent.Course(weekday, start, end, room.trim())
            } else {
                return null
            }
        return createCampusCard(
            buildJsonObject {
                put("title", title)
                put("detail", detail)
                put("content", encoJson.encodeToJsonElement<CampusCardContent>(course))
            },
        )?.withCourseTimes(periods)
    }
}

private const val MAX_COURSES = 168

internal fun campusImagePrompt(name: String): String =
    checkNotNull(CourseImageImporter::class.java.getResource("/prompts/$name.md")).readText().replace(
        "{{course_rules}}",
        checkNotNull(CourseImageImporter::class.java.getResource("/prompts/course-image-rules.md")).readText(),
    )

internal suspend fun LlmClient.recognizeCampusImage(
    prompt: String,
    input: String,
    imageUrl: String,
): JsonObject? = recognizeCampusImages(prompt, input, listOf(imageUrl))

internal suspend fun LlmClient.recognizeCampusImages(
    prompt: String,
    input: String,
    imageUrls: List<String>,
): JsonObject? {
    if (imageUrls.isEmpty()) return null
    val reply = StringBuilder()
    var tooLong = false
    stream(
        listOf(
            LlmMessage(LlmRole.SYSTEM, prompt),
            LlmMessage(LlmRole.USER, listOf(LlmPart.Text(input)) + imageUrls.map { LlmPart.Image(it) }),
        ),
    ).takeWhile { chunk ->
        tooLong = chunk.length > 65_536 - reply.length
        !tooLong
    }.collect { reply.append(it) }
    return if (tooLong) null else decodeAgentReply(reply.toString())
}

fun newCourseCards(
    existing: List<CampusCard>,
    candidates: List<CampusCard>,
): List<CampusCard> {
    val seen = existing.flatMap(CampusCard::courseIdentities).toMutableSet()
    return candidates.filter { card ->
        val identities = card.courseIdentities()
        if (identities.isEmpty() || identities.any { it in seen }) false else seen.addAll(identities)
    }
}

private fun CampusCard.courseIdentities(): List<Pair<String, CampusCardContent.Course>> {
    val course = content as? CampusCardContent.Course ?: return emptyList()
    val name = title.trim().lowercase(Locale.ROOT)
    val normalized = course.copy(room = course.room.trim())
    return buildList {
        if (course.start.isNotEmpty() && course.end.isNotEmpty()) add(name to normalized.copy(periodSpan = null))
        if (course.periodSpan != null) add(name to normalized.copy(start = "", end = ""))
    }
}
