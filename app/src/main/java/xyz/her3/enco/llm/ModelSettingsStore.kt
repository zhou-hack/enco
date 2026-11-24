package xyz.her3.enco.llm

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.modelSettings by preferencesDataStore("model_settings")
private val Context.transcriptionSettings by preferencesDataStore("transcription_settings")

internal enum class TranscriptionMode { LOCAL, CLOUD }

internal class TranscriptionConfig(
    val endpoint: HttpUrl,
    val model: String,
    val apiKey: String,
)

internal class ModelSettingsStore(
    context: Context,
) {
    private val store = context.applicationContext.modelSettings
    private val voiceStore = context.applicationContext.transcriptionSettings

    suspend fun load(): ModelConfig? =
        withContext(Dispatchers.IO) {
            val values = store.data.first()
            val migrateLegacy = values[EXPLICIT_MODEL_PROTOCOL] != true
            val endpoint = values[ENDPOINT]?.let { chatEndpoint(it, migrateLegacy) } ?: return@withContext null
            val model = values[MODEL] ?: return@withContext null
            val secret = values[SECRET]?.let { decrypt(it, KEY_ALIAS) }.orEmpty()
            ModelConfig(endpoint, model, secret)
        }

    suspend fun save(config: ModelConfig) =
        withContext(Dispatchers.IO) {
            store.edit { values ->
                values[ENDPOINT] = config.endpoint.toString()
                values[EXPLICIT_MODEL_PROTOCOL] = true
                values[MODEL] = config.model
                if (config.apiKey.isEmpty()) {
                    values.remove(SECRET)
                } else {
                    values[SECRET] = encrypt(config.apiKey, KEY_ALIAS)
                }
            }
        }

    suspend fun loadTranscription(): TranscriptionConfig? =
        withContext(Dispatchers.IO) {
            val values = voiceStore.data.first()
            val endpoint = values[ENDPOINT]?.let(::transcriptionEndpoint) ?: return@withContext null
            val model = values[MODEL] ?: return@withContext null
            TranscriptionConfig(endpoint, model, values[SECRET]?.let { decrypt(it, VOICE_KEY_ALIAS) }.orEmpty())
        }

    suspend fun loadTranscriptionMode(): TranscriptionMode {
        val values = voiceStore.data.first()
        return when (values[TRANSCRIPTION_MODE]) {
            TranscriptionMode.LOCAL.name -> {
                TranscriptionMode.LOCAL
            }

            TranscriptionMode.CLOUD.name -> {
                TranscriptionMode.CLOUD
            }

            else -> {
                val hasCloudConfig = values[ENDPOINT]?.let(::transcriptionEndpoint) != null && !values[MODEL].isNullOrBlank()
                if (hasCloudConfig) TranscriptionMode.CLOUD else TranscriptionMode.LOCAL
            }
        }
    }

    suspend fun useLocalTranscription() {
        voiceStore.edit { it[TRANSCRIPTION_MODE] = TranscriptionMode.LOCAL.name }
    }

    suspend fun voiceCalibrationEnabled(): Boolean = voiceStore.data.first()[VOICE_CALIBRATION] ?: false

    suspend fun setVoiceCalibration(enabled: Boolean) {
        voiceStore.edit { it[VOICE_CALIBRATION] = enabled }
    }

    suspend fun saveTranscription(
        endpoint: HttpUrl,
        model: String,
        apiKey: String,
    ) = withContext(Dispatchers.IO) {
        voiceStore.edit { values ->
            if (apiKey.isNotEmpty()) {
                values[SECRET] = encrypt(apiKey, VOICE_KEY_ALIAS)
            } else if (values[ENDPOINT] != endpoint.toString()) {
                values.remove(SECRET)
            }
            values[ENDPOINT] = endpoint.toString()
            values[MODEL] = model
            values[TRANSCRIPTION_MODE] = TranscriptionMode.CLOUD.name
        }
    }

    private fun encrypt(
        value: String,
        alias: String,
    ): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(alias, create = true))
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(
        value: String,
        alias: String,
    ): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(alias, create = false), GCMParameterSpec(128, bytes, 0, IV_LENGTH))
        return cipher.doFinal(bytes, IV_LENGTH, bytes.size - IV_LENGTH).decodeToString()
    }

    private fun key(
        alias: String,
        create: Boolean,
    ): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keys.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        check(create) { "模型设置密钥不可用" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec
                    .Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        val ENDPOINT = stringPreferencesKey("endpoint")
        val MODEL = stringPreferencesKey("model")
        val SECRET = stringPreferencesKey("secret")
        val TRANSCRIPTION_MODE = stringPreferencesKey("transcription_mode")
        val EXPLICIT_MODEL_PROTOCOL = booleanPreferencesKey("explicit_model_protocol")
        val VOICE_CALIBRATION = booleanPreferencesKey("voice_calibration")
        const val KEY_ALIAS = "enco.model_key"
        const val VOICE_KEY_ALIAS = "enco.transcription_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
    }
}
