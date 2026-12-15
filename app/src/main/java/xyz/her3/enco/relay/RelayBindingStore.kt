package xyz.her3.enco.relay

import android.content.Context
import androidx.datastore.preferences.core.Preferences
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

internal data class ArchiveTarget(
    val binding: String?,
    val enabled: Boolean?,
    val chats: String?,
    val profile: String?,
)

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
                it.remove(archive)
                it.remove(chats)
                it.remove(profile)
            }
        }

    suspend fun clear() {
        store.edit {
            it.remove(record)
            it.remove(archive)
            it.remove(chats)
            it.remove(profile)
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

    private fun snapshot(p: Preferences) = ArchiveTarget(p[record], p[archive], p[chats], p[profile])

    val archiveTarget = store.data.map(::snapshot).distinctUntilChanged()

    fun decodeChats(value: String?): List<ArchiveChat> =
        value?.let { encoJson.decodeFromString<List<ArchiveChat>>(KeystoreCipher.decrypt(it, ARCHIVE_KEY)) }.orEmpty()

    fun decodeProfile(value: String?): String = value?.let { KeystoreCipher.decrypt(it, ARCHIVE_KEY) }.orEmpty()

    suspend fun setArchive(
        device: String,
        text: String?,
    ) {
        store.edit {
            check(decodeBinding(checkNotNull(it[record])).credential.deviceId == device)
            it[archive] = text != null
            if (text == null) {
                it.remove(chats)
                it.remove(profile)
            } else {
                it[profile] = KeystoreCipher.encrypt(text, ARCHIVE_KEY)
            }
        }
    }

    suspend fun saveChats(
        binding: String,
        current: List<ArchiveChat>,
    ) {
        if (current.isEmpty()) return
        store.edit {
            if (it[record] != binding || it[archive] != true) return@edit
            val previous = decodeChats(it[chats])
            val merged = mergeChats(previous, current)
            if (merged != previous) it[chats] = KeystoreCipher.encrypt(encoJson.encodeToString(merged), ARCHIVE_KEY)
        }
    }

    suspend fun nextArchiveRevision(target: ArchiveTarget): Long {
        val updated =
            store.edit {
                check(snapshot(it) == target)
                it[archiveRevision] = (it[archiveRevision] ?: 0L) + 1
            }
        return checkNotNull(updated[archiveRevision])
    }

    suspend fun finishArchiveClear(
        value: String,
        sent: Long,
    ) {
        store.edit {
            if (it[record] == value && it[archive] == false && it[archiveRevision] == sent) it.remove(archive)
        }
    }

    private companion object {
        val archive = booleanPreferencesKey("archive_enabled")
        val chats = stringPreferencesKey("archive_chats")
        val profile = stringPreferencesKey("archive_profile")
        val archiveRevision = longPreferencesKey("archive_revision")
        const val ARCHIVE_KEY = "enco.relay_archive"
        val revision = longPreferencesKey("campus_revision")
        val campus = booleanPreferencesKey("campus_enabled")
        val record = stringPreferencesKey("binding")
        const val KEY_ALIAS = "enco.relay_binding"
    }
}
