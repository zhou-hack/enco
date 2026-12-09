package xyz.her3.enco.relay

import okio.Buffer
import okio.source
import java.io.InputStream

internal fun InputStream.readRelayFile(): ByteArray =
    source().use { source ->
        val buffer = Buffer()
        val limit = RELAY_FILE_LIMIT.toLong()
        while (buffer.size <= limit) {
            if (source.read(buffer, minOf(8192, limit + 1 - buffer.size)) == -1L) return@use buffer.readByteArray()
        }
        throw RelayFileTooLargeException()
    }
