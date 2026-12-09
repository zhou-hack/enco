package xyz.her3.enco.relay

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
            store.edit { it[record] = KeystoreCipher.encrypt(encoJson.encodeToString(binding), KEY_ALIAS) }
        }

    suspend fun clear() {
        store.edit { it.remove(record) }
    }

    private companion object {
        val record = stringPreferencesKey("binding")
        const val KEY_ALIAS = "enco.relay_binding"
    }
}
