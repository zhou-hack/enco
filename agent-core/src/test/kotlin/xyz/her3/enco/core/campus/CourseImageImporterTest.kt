package xyz.her3.enco.core.campus

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart

class CourseImageImporterTest {
    private val periods = listOf(CoursePeriod("07:50", "08:40"), CoursePeriod("08:50", "09:50"))

    @Test
    fun sendsImageAndCustomPeriodsAndKeepsOnlyValidUniqueCourses() =
        runBlocking {
            val image = "data:image/jpeg;base64,dGVzdA=="
            val reply =
                """
                {"courses":[
                {"title":"Math","weekday":1,"firstPeriod":1,"lastPeriod":2,"room":"A302","detail":"第1–16周"},
                {"title":" math ","weekday":1,"firstPeriod":1,"lastPeriod":2,"room":"A302"},
                {"title":"Physics","weekday":7,"start":"10:00","end":"11:00"},
                {"title":"bad","weekday":8,"start":"10:00","end":"11:00"},
                {"title":"missing","weekday":2,"firstPeriod":1,"lastPeriod":3},
                {"title":"partial","weekday":2,"start":"11:30"}
                ],"unreadable":2}
                """.trimIndent()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) =
                        flowOf(reply.take(20), reply.drop(20)).also {
                            val (text, photo) = messages.last().parts
                            assertTrue((text as LlmPart.Text).text.contains("07:50"))
                            assertEquals(image, (photo as LlmPart.Image).url)
                        }
                }
            val batch = checkNotNull(CourseImageImporter(model).recognize(image, periods))
            val math = batch.courses.first()

            assertEquals(2, batch.courses.size)
            assertEquals(CampusCardContent.Course(1, "07:50", "09:50", "A302"), math.content)
            assertEquals("第1–16周", math.detail)
            assertEquals(CampusCardContent.Course(7, "10:00", "11:00"), batch.courses.last().content)
            assertEquals(5, batch.unreadable)
            assertEquals(listOf(batch.courses.last()), newCourseCards(listOf(math), batch.courses))
        }

    @Test
    fun refusesInvalidOrOversizeModelOutput() =
        runBlocking {
            for (reply in listOf("模型回答", "{\"courses\":true}", "-".repeat(65_537))) {
                val model =
                    object : LlmClient {
                        override fun stream(messages: List<LlmMessage>) = flowOf(reply)
                    }
                assertNull(CourseImageImporter(model).recognize("image", periods))
            }
        }
}
