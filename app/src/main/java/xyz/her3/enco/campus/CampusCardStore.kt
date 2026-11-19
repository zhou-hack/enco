package xyz.her3.enco.campus

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardChange
import xyz.her3.enco.core.campus.CoursePeriod
import xyz.her3.enco.core.campus.defaultCoursePeriods
import xyz.her3.enco.core.campus.newCourseCards
import xyz.her3.enco.core.campus.validatedCoursePeriods
import xyz.her3.enco.core.protocol.encoJson

private val Context.campusBoard by preferencesDataStore("campus_board")

internal class CampusCardStore(
    context: Context,
) {
    private val store = context.applicationContext.campusBoard

    val cards = store.data.map(::decode)
    val periods =
        store.data.map { preferences ->
            preferences[PERIODS]
                ?.let { encoJson.decodeFromString<List<CoursePeriod>>(it) }
                ?.let(::validatedCoursePeriods)
                ?: defaultCoursePeriods
        }

    suspend fun savePeriods(periods: List<CoursePeriod>) {
        val validated = checkNotNull(validatedCoursePeriods(periods))
        store.edit { it[PERIODS] = encoJson.encodeToString(validated) }
    }

    suspend fun importCourses(courses: List<CampusCard>): Int {
        var count = 0
        store.edit { preferences ->
            val existing = decode(preferences)
            val added = newCourseCards(existing, courses)
            count = added.size
            if (added.isNotEmpty()) preferences[CARDS] = encoJson.encodeToString(existing + added)
        }
        return count
    }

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
        val PERIODS = stringPreferencesKey("course_periods")
    }
}
