package xyz.her3.enco.campus

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardChange
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CampusScheduleConflict
import xyz.her3.enco.core.campus.CoursePeriod
import xyz.her3.enco.core.campus.campusScheduleConflicts
import xyz.her3.enco.core.campus.coursePeriodsWithRows
import xyz.her3.enco.core.campus.migrateLegacyCourseCards
import xyz.her3.enco.core.campus.newCourseCards
import xyz.her3.enco.core.campus.storedCoursePeriods
import xyz.her3.enco.core.campus.validatedCoursePeriods
import xyz.her3.enco.core.campus.withCourseTimes
import xyz.her3.enco.core.campus.withSchoolTwelfthPeriod
import xyz.her3.enco.core.protocol.encoJson

private val cardsKey = stringPreferencesKey("cards")
private val periodsKey = stringPreferencesKey("course_periods")
private val legacyPeriodsMigrated = booleanPreferencesKey("legacy_course_periods_migrated")
private val twelfthPeriodMigrated = booleanPreferencesKey("twelfth_course_period_migrated")
private val deliveredRemindersKey = stringPreferencesKey("delivered_reminders")

private val Context.campusBoard by preferencesDataStore(
    name = "campus_board",
    produceMigrations = {
        listOf(
            object : DataMigration<Preferences> {
                override suspend fun shouldMigrate(currentData: Preferences): Boolean =
                    currentData[legacyPeriodsMigrated] != true || currentData[twelfthPeriodMigrated] != true

                override suspend fun migrate(currentData: Preferences): Preferences {
                    val cards = decodeCards(currentData)
                    val savedPeriods = decodeSavedPeriods(currentData)
                    val periods = storedCoursePeriods(savedPeriods)
                    val restored =
                        if (currentData[legacyPeriodsMigrated] == true) cards else migrateLegacyCourseCards(cards, savedPeriods)
                    val updatedPeriods =
                        if (currentData[twelfthPeriodMigrated] == true) periods else withSchoolTwelfthPeriod(periods)
                    val migrated = restored.map { it.withCourseTimes(updatedPeriods) }
                    return currentData.toMutablePreferences().apply {
                        if (migrated != cards) this[cardsKey] = encoJson.encodeToString(migrated)
                        if (updatedPeriods != periods) this[periodsKey] = encoJson.encodeToString(updatedPeriods)
                        this[legacyPeriodsMigrated] = true
                        this[twelfthPeriodMigrated] = true
                    }
                }

                override suspend fun cleanUp() = Unit
            },
        )
    },
)

private fun decodeCards(preferences: Preferences): List<CampusCard> =
    preferences[cardsKey]?.let { encoJson.decodeFromString<List<CampusCard>>(it) }.orEmpty()

private fun decodeSavedPeriods(preferences: Preferences): List<CoursePeriod>? =
    preferences[periodsKey]?.let { encoJson.decodeFromString<List<CoursePeriod>>(it) }

internal class CampusCardStore(
    context: Context,
) {
    private val store = context.applicationContext.campusBoard

    val cards = store.data.map(::decodeCards)
    val periods = store.data.map(::decodePeriods)

    suspend fun deliveredReminders(): Map<String, Long> =
        store.data
            .first()[deliveredRemindersKey]
            ?.let { encoJson.decodeFromString<Map<String, Long>>(it) }
            .orEmpty()

    suspend fun recordDeliveredReminders(delivered: Map<String, Long>) {
        store.edit { it[deliveredRemindersKey] = encoJson.encodeToString(delivered) }
    }

    suspend fun savePeriods(periods: List<CoursePeriod>) {
        val validated = checkNotNull(validatedCoursePeriods(periods))
        store.edit { preferences ->
            val cards = decodeCards(preferences)
            val current = decodePeriods(preferences)
            val removed = current.mapNotNull(CoursePeriod::ref).toSet() - validated.mapNotNull(CoursePeriod::ref).toSet()
            check(
                cards.none { card ->
                    val span = (card.content as? CampusCardContent.Course)?.periodSpan
                    span != null && removed.any { it in span.first..span.last }
                },
            ) { "课程仍在使用要删除的节次" }
            preferences[periodsKey] = encoJson.encodeToString(validated)
            val retimed = cards.map { it.withCourseTimes(validated) }
            if (retimed != cards) preferences[cardsKey] = encoJson.encodeToString(retimed)
        }
    }

    suspend fun importCourses(
        courses: List<CampusCard>,
        periodCount: Int,
        noonCount: Int,
    ): CourseImportResult {
        var result = CourseImportResult(0, 0)
        store.edit { preferences ->
            val existing = decodeCards(preferences)
            val current = decodePeriods(preferences)
            val effective = coursePeriodsWithRows(current, periodCount, noonCount)
            val added = newCourseCards(existing, courses.map { it.withCourseTimes(effective) })
            result = CourseImportResult(added.size, effective.size - current.size)
            if (effective != current) preferences[periodsKey] = encoJson.encodeToString(effective)
            if (added.isNotEmpty()) preferences[cardsKey] = encoJson.encodeToString(existing + added)
        }
        return result
    }

    suspend fun apply(
        change: CampusCardChange,
        expectedPeriods: List<CoursePeriod>? = null,
    ): Boolean = writeChange(change, expectedPeriods) != null

    suspend fun saveScreenshotSchedule(card: CampusCard): List<CampusScheduleConflict>? =
        writeChange(CampusCardChange.Create(card), expectedPeriods = null)?.let { campusScheduleConflicts(card, it) }

    private suspend fun writeChange(
        change: CampusCardChange,
        expectedPeriods: List<CoursePeriod>?,
    ): List<CampusCard>? {
        var written: List<CampusCard>? = null
        store.edit { preferences ->
            val current = decodePeriods(preferences)
            if (expectedPeriods != null && expectedPeriods != current) return@edit
            val next = change.applyTo(decodeCards(preferences)) ?: return@edit
            val retimed = next.map { it.withCourseTimes(current) }
            preferences[cardsKey] = encoJson.encodeToString(retimed)
            written = retimed
        }
        return written
    }

    private fun decodePeriods(preferences: Preferences): List<CoursePeriod> = storedCoursePeriods(decodeSavedPeriods(preferences))
}

internal data class CourseImportResult(
    val courses: Int,
    val periods: Int,
)
