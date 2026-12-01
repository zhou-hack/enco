package xyz.her3.enco.campus

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CoursePeriodRef
import xyz.her3.enco.core.campus.CoursePeriodSpan
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.text.Regex
import kotlin.text.RegexOption

internal class FzScheduleImporter {
    suspend fun fetch(
        cookie: String,
        onWeekProgress: (Int) -> Unit,
    ): FzScheduleBatch =
        withContext(Dispatchers.IO) {
            val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
            val courses = linkedMapOf<String, CampusCard>()
            for (week in 1..25) {
                val url = WEEK_URL.format(week)
                val request =
                    Request
                        .Builder()
                        .url(url)
                        .header("Cookie", cookie)
                        .header("User-Agent", USER_AGENT)
                        .build()
                val html = client.get(request)
                check(!html.contains("登录", ignoreCase = true) || html.contains("班级周课程表")) {
                    "教务登录已失效，请重新登录后重试"
                }
                parseWeek(html).forEach { card -> courses.putIfAbsent(card.identity(), card) }
                onWeekProgress(week)
                if (week < 25) delay(250L)
            }
            val imported = courses.values.toList()
            val refs = imported.mapNotNull { (it.content as? CampusCardContent.Course)?.periodSpan }.flatMap { listOf(it.first, it.last) }
            FzScheduleBatch(
                courses = imported,
                periodCount = refs.filterNot(CoursePeriodRef::noon).maxOfOrNull(CoursePeriodRef::number) ?: 0,
                noonCount = refs.filter(CoursePeriodRef::noon).maxOfOrNull(CoursePeriodRef::number) ?: 0,
            )
        }

    internal fun parseWeek(html: String): List<CampusCard> {
        val rows = ROW.findAll(html).map { it.groupValues[1] }.toList()
        require(rows.isNotEmpty()) { "没有读取到课表页面" }
        val dates =
            DATE.findAll(rows.first()).associate { match ->
                weekday(match.groupValues[1]) to LocalDate.parse(match.groupValues[2])
            }
        require(dates.size == 7) { "课表日期不完整" }
        val periodRows = rows.drop(1).map { row -> PERIOD.find(row)?.value?.let(::parsePeriod) }
        val occupied = mutableSetOf<Pair<Int, Int>>()
        val result = mutableListOf<CampusCard>()
        rows.drop(1).forEachIndexed { rowIndex, row ->
            val period = PERIOD.find(row)?.value ?: return@forEachIndexed
            var column = 0
            CELL.findAll(row).forEach { cell ->
                if (PERIOD.containsMatchIn(cell.value)) return@forEach
                while ((rowIndex to column) in occupied) column++
                val title = TITLE.find(cell.groupValues[1])?.groupValues?.get(1)
                val span =
                    ROWSPAN
                        .find(cell.value)
                        ?.groupValues
                        ?.get(1)
                        ?.toIntOrNull()
                        ?.coerceAtLeast(1) ?: 1
                if (title != null && column in 0..6) {
                    val details = title.decodeEntities().split(Regex("\\r?\\n")).map(String::trim)
                    val first = parsePeriod(period) ?: return@forEach
                    val last = periodRows.getOrNull(rowIndex + span - 1) ?: advance(first, span - 1)
                    val date = dates[column + 1] ?: return@forEach
                    val courseName = details.firstOrNull().orEmpty()
                    if (courseName.isNotBlank()) {
                        result +=
                            CampusCard(
                                id = UUID.randomUUID().toString(),
                                title = courseName,
                                detail = details.getOrNull(1).orEmpty(),
                                content =
                                    CampusCardContent.Course(
                                        weekday = column + 1,
                                        room = details.getOrNull(2).orEmpty(),
                                        periodSpan = CoursePeriodSpan(first, last),
                                        date = date.toString(),
                                    ),
                            )
                    }
                }
                repeat(span) { occupied += (rowIndex + it) to column }
                column++
            }
        }
        return result
    }

    private fun String.decodeEntities(): String = org.htmlcleaner.Utils.deserializeEntities(this, true)

    private suspend fun OkHttpClient.get(request: Request): String =
        suspendCancellableCoroutine { continuation ->
            val call = newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: java.io.IOException,
                    ) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        try {
                            response.use {
                                check(it.isSuccessful) { "教务系统返回 HTTP ${it.code}" }
                                val body = checkNotNull(it.body) { "教务系统响应为空" }.string()
                                if (continuation.isActive) continuation.resume(body)
                            }
                        } catch (error: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(error)
                        }
                    }
                },
            )
        }

    private fun CampusCard.identity(): String {
        val course = content as? CampusCardContent.Course ?: return title.trim()
        return "${course.date}|${course.weekday}|${title.trim()}|${course.periodSpan}|${course.room.trim()}"
    }

    private fun weekday(value: String): Int = "一二三四五六日".indexOf(value.last()) + 1

    private fun parsePeriod(value: String): CoursePeriodRef? =
        when {
            value.startsWith("第") -> value.filter(Char::isDigit).toIntOrNull()?.let(::CoursePeriodRef)
            value.startsWith("中午") -> value.filter(Char::isDigit).toIntOrNull()?.let { CoursePeriodRef(it, noon = true) }
            else -> null
        }

    private fun advance(
        first: CoursePeriodRef,
        count: Int,
    ): CoursePeriodRef {
        val order = if (first.noon) 100 + first.number else first.number
        val result = order + count
        return if (result >= 100) CoursePeriodRef(result - 100, noon = true) else CoursePeriodRef(result)
    }

    private companion object {
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36"
        const val WEEK_URL =
            "https://jw.fzrjxy.com/studentportal.php/Jxxx/xskbxx/optype/2/xn/2026-2027/xq/1/dqz/%d/" +
                "sybmdmstr/10651,2026200204/bjmc/2026%%E6%%99%%BA%%E8%%83%%BD%%E6%%9C%%BA%%E5%%99%%A8%%E4%%BA%%BA%%E6%%8A%%80%%E6%%9C%%AF4%%E7%%8F%%AD"
        val ROW = Regex("<tr(?:\\s[^>]*)?>(.*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val CELL = Regex("<td(?:\\s[^>]*)?>(.*?)</td>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val DATE = Regex("星期([一二三四五六日])<br\\s*/?>(\\d{4}-\\d{2}-\\d{2})", RegexOption.IGNORE_CASE)
        val PERIOD = Regex("第(\\d+)节|中午(\\d+)")
        val TITLE = Regex("<div[^>]*title=['\"]([^'\"]+)['\"]", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val ROWSPAN = Regex("rowspan=['\"](\\d+)['\"]", RegexOption.IGNORE_CASE)
    }
}

internal data class FzScheduleBatch(
    val courses: List<CampusCard>,
    val periodCount: Int,
    val noonCount: Int,
)
