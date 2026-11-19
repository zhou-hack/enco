package xyz.her3.enco.llm

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CourseImageImporter
import xyz.her3.enco.core.campus.CoursePeriod
import xyz.her3.enco.core.campus.CoursePeriodRef
import xyz.her3.enco.core.campus.CoursePeriodSpan
import xyz.her3.enco.core.protocol.encoJson

class CourseImageImportNetworkTest {
    @Test
    fun sendsTheSelectedPhotoThroughTheConfiguredVisionEndpointAndReadsThePreview() {
        MockWebServer().use { server ->
            server.start()
            val result = """{"courses":[{"title":"物理","weekday":2,"firstPeriod":1,"lastPeriod":1}],"unreadable":0}"""
            val event = """{"choices":[{"index":0,"delta":{"content":${encoJson.encodeToString(result)}}}]}"""
            server.enqueue(
                MockResponse
                    .Builder()
                    .addHeader("Content-Type", "text/event-stream")
                    .body("data: $event\n\ndata: [DONE]\n\n")
                    .build(),
            )
            val config = ModelConfig(server.url("/v1/chat/completions"), "vision-test", "")
            val photo = "data:image/jpeg;base64,c2NoZWR1bGU="
            val response =
                runBlocking {
                    CourseImageImporter(ChatLlmClient(config)).recognize(photo, listOf(CoursePeriod("07:50", "08:40")))
                }
            assertEquals(
                CampusCardContent.Course(2, "07:50", "08:40", periodSpan = CoursePeriodSpan(CoursePeriodRef(1))),
                response?.courses?.single()?.content,
            )
            val request = encoJson.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
            val image =
                request
                    .getValue("messages")
                    .jsonArray[1]
                    .jsonObject
                    .getValue("content")
                    .jsonArray[1]
                    .jsonObject
            assertEquals("vision-test", request.getValue("model").jsonPrimitive.content)
            assertEquals("image_url", image.getValue("type").jsonPrimitive.content)
            assertEquals(
                photo,
                image
                    .getValue("image_url")
                    .jsonObject
                    .getValue("url")
                    .jsonPrimitive.content,
            )
        }
    }
}
