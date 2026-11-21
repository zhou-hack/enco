package xyz.her3.enco.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TranscriptionEndpointTest {
    @Test
    fun `adds the standard path to a bare host or versioned base URL`() {
        val endpoint = "https://voice.example/v1/audio/transcriptions"
        assertEquals(endpoint, transcriptionEndpoint("https://voice.example")?.toString())
        assertEquals(endpoint, transcriptionEndpoint("https://voice.example/v1/")?.toString())
        assertEquals(endpoint, transcriptionEndpoint("  $endpoint/  ")?.toString())
    }

    @Test
    fun `retains reverse proxy prefixes and loopback addresses`() {
        assertEquals(
            "https://voice.example/gateway/api/v1/audio/transcriptions",
            transcriptionEndpoint("https://voice.example/gateway/api/v1")?.toString(),
        )
        assertEquals("http://localhost:8080/v1/audio/transcriptions", transcriptionEndpoint("http://localhost:8080")?.toString())
    }

    @Test
    fun `rejects insecure remote URLs and explicit chat endpoints`() {
        assertNull(transcriptionEndpoint("http://voice.example/v1"))
        assertNull(transcriptionEndpoint("https://user:secret@voice.example/v1"))
        assertNull(transcriptionEndpoint("https://voice.example/v1?key=secret"))
        assertNull(transcriptionEndpoint("https://voice.example/v1#fragment"))
        assertNull(transcriptionEndpoint("https://voice.example/v1/chat/completions"))
    }
}
