package xyz.her3.enco.campus

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardChange
import xyz.her3.enco.core.protocol.encoJson

private val Context.campusBoard by preferencesDataStore("campus_board")

internal class CampusCardStore(
    context: Context,
) {
    private val store = context.applicationContext.campusBoard

    val cards = store.data.map(::decode)

    suspend fun apply(change: CampusCardChange): Boolean {
        var applied = false
        store.edit { preferences ->
            val next = change.applyTo(decode(preferences)) ?: return@edit
            preferences[CARDS] = encoJson.encodeToString(next)
            applied = true
        }
        return applied
    }

    private fun decode(preferences: Preferences): List<CampusCard> =
        preferences[CARDS]?.let { encoJson.decodeFromString<List<CampusCard>>(it) }.orEmpty()

    private companion object {
        val CARDS = stringPreferencesKey("cards")
    }
}
