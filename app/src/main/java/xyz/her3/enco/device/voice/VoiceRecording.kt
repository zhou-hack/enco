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

internal const val VOICE_SAMPLE_RATE = 16_000
private const val SAMPLE_BYTES = 2
private const val MIN_SAMPLES = VOICE_SAMPLE_RATE / 4
private const val MAX_SAMPLES = VOICE_SAMPLE_RATE * 30
private const val HEADER_BYTES = 44

internal class VoiceRecording(
    val samples: ShortArray,
) {
    fun toWav(): ByteArray {
        val dataBytes = samples.size * SAMPLE_BYTES
        val wav = ByteBuffer.allocate(HEADER_BYTES + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".encodeToByteArray()).putInt(36 + dataBytes)
        wav.put("WAVEfmt ".encodeToByteArray()).putInt(16)
        wav.putShort(1).putShort(1)
        wav.putInt(VOICE_SAMPLE_RATE).putInt(VOICE_SAMPLE_RATE * SAMPLE_BYTES)
        wav.putShort(SAMPLE_BYTES.toShort()).putShort((SAMPLE_BYTES * 8).toShort())
        wav.put("data".encodeToByteArray()).putInt(dataBytes)
        wav.asShortBuffer().put(samples)
        return wav.array()
    }
}

@SuppressLint("MissingPermission")
internal suspend fun recordVoice(released: Deferred<Unit>): VoiceRecording? =
    withContext(Dispatchers.IO) {
        if (released.isCompleted) return@withContext null
        val channels = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minimumBuffer = AudioRecord.getMinBufferSize(VOICE_SAMPLE_RATE, channels, encoding)
        check(minimumBuffer > 0)
        val audio = AudioRecord(MediaRecorder.AudioSource.MIC, VOICE_SAMPLE_RATE, channels, encoding, minimumBuffer)
        val samples = ShortArray(MAX_SAMPLES)
        var recorded = 0
        try {
            check(audio.state == AudioRecord.STATE_INITIALIZED)
            if (released.isCompleted) return@withContext null
            audio.startRecording()
            check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            while (!released.isCompleted && recorded < MAX_SAMPLES) {
                ensureActive()
                val count = audio.read(samples, recorded, minOf(VOICE_SAMPLE_RATE / 50, MAX_SAMPLES - recorded))
                check(count > 0)
                recorded += count
            }
        } finally {
            try {
                if (audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop()
            } finally {
                audio.release()
            }
        }
        if (recorded < MIN_SAMPLES) null else VoiceRecording(samples.copyOf(recorded))
    }
