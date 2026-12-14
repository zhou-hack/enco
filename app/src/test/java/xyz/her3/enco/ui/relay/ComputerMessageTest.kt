package xyz.her3.enco.ui.relay

import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.her3.enco.core.protocol.encoJson
import xyz.her3.enco.relay.RelayEvent
import xyz.her3.enco.relay.RelayMessage

class ComputerMessageTest {
    @Test
    fun requiresServerFileMetadata() {
        val file =
            encoJson
                .parseToJsonElement(
                    """{"kind":"file","name":"实验报告.md","size":4,"sha256":"${"a".repeat(
                        64,
                    )}","file_id":"56a970c7-1f12-4c0b-92dd-4dfb987f2121","expires_at":12345,"expired":true}""",
                ).jsonObject
        val message = RelayMessage(1, "assistant", "文件", clientMessageId = "m", artifacts = listOf(file, file))
        assertEquals(true, message.sharedFiles().single().expired)
        assertEquals(0, message.copy(role = "user").sharedFiles().size)
        assertEquals(0, message.copy(clientMessageId = null).sharedFiles().size)
        assertEquals(0, message.copy(artifacts = listOf(kotlinx.serialization.json.JsonObject(file - "sha256"))).sharedFiles().size)
    }

    @Test
    fun onlyLocalMetadataCreatesCards() {
        val message =
            encoJson.decodeFromString<RelayMessage>(
                """{"id":1,"role":"assistant","content":"已补充","artifacts":[{"kind":"local","name":"实验报告.md"},{"kind":"file","name":"未知"},{"kind":"local","name":"../key"}]}""",
            )
        assertEquals(listOf("实验报告.md"), message.localNames())
        assertEquals(emptyList<String>(), message.copy(role = "user").localNames())
        assertEquals(emptyList<String>(), RelayMessage(2, "assistant", "[enco-artifacts][]").localNames())
    }

    @Test
    fun requireSuccessfulMatchedEdit() {
        val call = RelayEvent(1, "tool_call", encoJson.parseToJsonElement("""{"call_id":"c","name":"edit_file"}""").jsonObject)
        val result =
            RelayEvent(
                2,
                "tool_result",
                encoJson
                    .parseToJsonElement(
                        """{"call_id":"c","result":{"ok":true,"data":{"changed":true,"path":"a/实验报告.md"}}}""",
                    ).jsonObject,
            )
        assertEquals(emptyList<String>(), editedFiles(listOf(result, call)))
        assertEquals(listOf("实验报告.md"), editedFiles(listOf(call, result)))
    }
}
