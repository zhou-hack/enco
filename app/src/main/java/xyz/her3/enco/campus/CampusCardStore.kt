package xyz.her3.enco.campus

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardChange
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CoursePeriod
import xyz.her3.enco.core.campus.coursePeriodsWithRows
import xyz.her3.enco.core.campus.newCourseCards
import xyz.her3.enco.core.campus.storedCoursePeriods
import xyz.her3.enco.core.campus.validatedCoursePeriods
import xyz.her3.enco.core.campus.withCourseTimes
import xyz.her3.enco.core.protocol.encoJson

private val Context.campusBoard by preferencesDataStore("campus_board")

internal class CampusCardStore(
    context: Context,
) {
    private val store = context.applicationContext.campusBoard

    val cards = store.data.map(::decode)
    val periods = store.data.map(::decodePeriods)

    suspend fun savePeriods(periods: List<CoursePeriod>) {
        val validated = checkNotNull(validatedCoursePeriods(periods))
        store.edit { preferences ->
            val cards = decode(preferences)
            val current = decodePeriods(preferences)
            val removed = current.mapNotNull(CoursePeriod::ref).toSet() - validated.mapNotNull(CoursePeriod::ref).toSet()
            check(
                cards.none { card ->
                    val span = (card.content as? CampusCardContent.Course)?.periodSpan
                    span != null && removed.any { it in span.first..span.last }
                },
            ) { "课程仍在使用要删除的节次" }
            preferences[PERIODS] = encoJson.encodeToString(validated)
            val retimed = cards.map { it.withCourseTimes(validated) }
            if (retimed != cards) preferences[CARDS] = encoJson.encodeToString(retimed)
        }
    }

    suspend fun importCourses(
        courses: List<CampusCard>,
        periodCount: Int,
        noonCount: Int,
    ): CourseImportResult {
        var result = CourseImportResult(0, 0)
        store.edit { preferences ->
            val existing = decode(preferences)
            val current = decodePeriods(preferences)
            val effective = coursePeriodsWithRows(current, periodCount, noonCount)
            val added = newCourseCards(existing, courses.map { it.withCourseTimes(effective) })
            result = CourseImportResult(added.size, effective.size - current.size)
            if (effective != current) preferences[PERIODS] = encoJson.encodeToString(effective)
            if (added.isNotEmpty()) preferences[CARDS] = encoJson.encodeToString(existing + added)
        }
        return result
    }

    suspend fun apply(change: CampusCardChange): Boolean {
        var applied = false
        store.edit { preferences ->
            val next = change.applyTo(decode(preferences)) ?: return@edit
            val current = decodePeriods(preferences)
            preferences[CARDS] = encoJson.encodeToString(next.map { it.withCourseTimes(current) })
            applied = true
        }
        return applied
    }

    private fun decode(preferences: Preferences): List<CampusCard> =
        preferences[CARDS]?.let { encoJson.decodeFromString<List<CampusCard>>(it) }.orEmpty()

    private fun decodePeriods(preferences: Preferences): List<CoursePeriod> =
        storedCoursePeriods(preferences[PERIODS]?.let { encoJson.decodeFromString<List<CoursePeriod>>(it) })

    private companion object {
        val CARDS = stringPreferencesKey("cards")
        val PERIODS = stringPreferencesKey("course_periods")
    }
}

internal data class CourseImportResult(
    val courses: Int,
    val periods: Int,
)
