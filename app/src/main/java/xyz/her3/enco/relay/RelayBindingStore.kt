package xyz.her3.enco.relay

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import xyz.her3.enco.core.protocol.encoJson
import xyz.her3.enco.security.KeystoreCipher

private val Context.relaySettings by preferencesDataStore("relay_settings")

internal class RelayBindingStore(
    context: Context,
) {
    private val store = context.applicationContext.relaySettings

    suspend fun load(): RelayBinding? =
        withContext(Dispatchers.IO) {
            store.data.first()[record]?.let { encoJson.decodeFromString(KeystoreCipher.decrypt(it, KEY_ALIAS)) }
        }

    suspend fun save(binding: RelayBinding) =
        withContext(Dispatchers.IO) {
            store.edit {
                it[record] = KeystoreCipher.encrypt(encoJson.encodeToString(binding), KEY_ALIAS)
                it.remove(campus)
            }
        }

    suspend fun clear() {
        store.edit {
            it.remove(record)
            it.remove(campus)
        }
    }

    val campusTarget = store.data.map { it[record] to it[campus] }.distinctUntilChanged()

    suspend fun setCampus(
        device: String,
        enabled: Boolean,
    ) {
        store.edit {
            val binding = decodeBinding(checkNotNull(it[record]))
            check(binding.credential.deviceId == device)
            it[campus] = enabled
        }
    }

    fun decodeBinding(value: String): RelayBinding = encoJson.decodeFromString(KeystoreCipher.decrypt(value, KEY_ALIAS))

    suspend fun nextRevision(
        value: String,
        enabled: Boolean,
    ): Long {
        val updated =
            store.edit {
                check(it[record] == value && it[campus] == enabled)
                it[revision] = (it[revision] ?: 0L) + 1L
            }
        return checkNotNull(updated[revision])
    }

    suspend fun finishClear(
        value: String,
        sent: Long,
    ) {
        store.edit {
            if (it[record] == value && it[campus] == false && it[revision] == sent) it.remove(campus)
        }
    }

    private companion object {
        val revision = longPreferencesKey("campus_revision")
        val campus = booleanPreferencesKey("campus_enabled")
        val record = stringPreferencesKey("binding")
        const val KEY_ALIAS = "enco.relay_binding"
    }
}
