package xyz.her3.enco.device.voice

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

internal suspend fun transcribeLocally(
    directory: File,
    recording: VoiceRecording,
): String =
    withContext(Dispatchers.Default) {
        val config =
            OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = VOICE_SAMPLE_RATE, featureDim = 80),
                modelConfig =
                    OfflineModelConfig(
                        senseVoice =
                            OfflineSenseVoiceModelConfig(
                                model = directory.resolve(SenseVoiceModel.MODEL).absolutePath,
                                language = "zh",
                                useInverseTextNormalization = true,
                            ),
                        tokens = directory.resolve(SenseVoiceModel.TOKENS).absolutePath,
                        numThreads = 2,
                        provider = "cpu",
                    ),
            )
        val recognizer = OfflineRecognizer(assetManager = null, config = config)
        try {
            ensureActive()
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(FloatArray(recording.samples.size) { recording.samples[it] / 32768f }, VOICE_SAMPLE_RATE)
                recognizer.decode(stream)
                ensureActive()
                recognizer.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
        } finally {
            recognizer.release()
        }
    }
