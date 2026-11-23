package xyz.her3.enco.core.agent

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.FakeLlmClient
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.LlmRole
import xyz.her3.enco.core.campus.CampusCardScope
import xyz.her3.enco.core.protocol.encoJson

class VoiceTranscriptCalibratorTest {
    @Test
    fun `校准后保留同一条指令中的全部操作`() =
        runBlocking {
            val transcript = "明天14:30提醒我交坐业 再建个买教材的待办"
            val corrected = "明天14:30提醒我交作业，再建个买教材的待办。"
            val model = FakeLlmClient("""{"status":"ready","text":"$corrected"}""")

            assertEquals(corrected, VoiceTranscriptCalibrator(model).check(transcript))
            val request = model.requests.single()
            assertEquals(listOf(LlmRole.SYSTEM, LlmRole.USER), request.map { it.role })
            val input = encoJson.decodeFromString<JsonObject>((request.last().parts.single() as LlmPart.Text).text)
            assertEquals(JsonPrimitive(transcript), input["transcript"])
        }

    @Test
    fun `需要检查时保留原文且无需再请求模型`() =
        runBlocking {
            val model = FakeLlmClient("""{"status":"review"}""")

            assertNull(VoiceTranscriptCalibrator(model).check("帮我把那个移到……"))
            assertEquals(1, model.requests.size)
        }

    @Test
    fun `校准结果更改时间时不自动发送`() =
        runBlocking {
            val model = FakeLlmClient("""{"status":"ready","text":"明天16:30提醒我交作业。"}""")

            assertNull(VoiceTranscriptCalibrator(model).check("明天14:30提醒我交坐业"))
        }

    @Test
    fun `格式不符时只重试一次`() =
        runBlocking {
            val model =
                FakeLlmClient(
                    """{"status":"ready","text":123}""",
                    """{"status":"ready","text":"新增代办","execute":true}""",
                )

            assertNull(VoiceTranscriptCalibrator(model).check("新增代办"))
            assertEquals(2, model.requests.size)
            val retryInput =
                encoJson.decodeFromString<JsonObject>(
                    (
                        model.requests
                            .last()
                            .last()
                            .parts
                            .single() as LlmPart.Text
                    ).text,
                )
            assertTrue("format_feedback" in retryInput)
        }

    @Test
    fun `主页校准同时返回栏目和查询意图`() =
        runBlocking {
            val model = FakeLlmClient("""{"status":"ready","text":"我的快递取件码是多少？","destination":"parcel","action":"query"}""")
            val result = VoiceTranscriptCalibrator(model).routeHome("我的快递取件码是多少", false)
            assertEquals(VoiceRoute(CampusCardScope.PARCEL, VoiceAction.QUERY), result?.route)
            val input =
                (
                    model.requests
                        .single()
                        .last()
                        .parts
                        .single() as LlmPart.Text
                ).text
            assertEquals(JsonPrimitive(true), encoJson.decodeFromString<JsonObject>(input)["route_home"])
        }

    @Test
    fun `主页拒绝非法目的地以及修改编号的结果`() =
        runBlocking {
            val invalid = """{"status":"ready","text":"查取件码","destination":"settings","action":"open"}"""
            assertNull(VoiceTranscriptCalibrator(FakeLlmClient(invalid, invalid)).routeHome("查取件码", false))
            val changed = """{"status":"ready","text":"取件码是007-04","destination":"parcel","action":"edit"}"""
            assertNull(VoiceTranscriptCalibrator(FakeLlmClient(changed)).routeHome("取件码是007-03", false))
        }
}
