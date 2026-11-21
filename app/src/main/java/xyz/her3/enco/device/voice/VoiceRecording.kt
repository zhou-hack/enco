package xyz.her3.enco.device.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val SAMPLE_RATE = 16_000
private const val SAMPLE_BYTES = 2
private const val MIN_SAMPLES = SAMPLE_RATE / 4
private const val MAX_SAMPLES = SAMPLE_RATE * 30
private const val HEADER_BYTES = 44

@SuppressLint("MissingPermission")
internal suspend fun recordVoiceWav(released: Deferred<Unit>): ByteArray? =
    withContext(Dispatchers.IO) {
        if (released.isCompleted) return@withContext null
        val channels = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minimumBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, channels, encoding)
        check(minimumBuffer > 0)
        val audio = AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, channels, encoding, minimumBuffer)
        val wav = ByteBuffer.allocate(HEADER_BYTES + MAX_SAMPLES * SAMPLE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        wav.position(HEADER_BYTES)
        val chunk = ShortArray(SAMPLE_RATE / 50)
        var samples = 0
        try {
            check(audio.state == AudioRecord.STATE_INITIALIZED)
            if (released.isCompleted) return@withContext null
            audio.startRecording()
            check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            while (!released.isCompleted && samples < MAX_SAMPLES) {
                ensureActive()
                val count = audio.read(chunk, 0, minOf(chunk.size, MAX_SAMPLES - samples))
                check(count > 0)
                repeat(count) { wav.putShort(chunk[it]) }
                samples += count
            }
        } finally {
            try {
                if (audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop()
            } finally {
                audio.release()
            }
        }
        if (samples < MIN_SAMPLES) return@withContext null
        val dataBytes = samples * SAMPLE_BYTES
        wav.rewind()
        wav.put("RIFF".encodeToByteArray()).putInt(36 + dataBytes)
        wav.put("WAVEfmt ".encodeToByteArray()).putInt(16)
        wav.putShort(1).putShort(1)
        wav.putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * SAMPLE_BYTES)
        wav.putShort(SAMPLE_BYTES.toShort()).putShort((SAMPLE_BYTES * 8).toShort())
        wav.put("data".encodeToByteArray()).putInt(dataBytes)
        wav.array().copyOf(HEADER_BYTES + dataBytes)
    }
