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
import xyz.her3.enco.core.campus.CampusCardScope
import xyz.her3.enco.core.campus.CampusScheduleConflict
import xyz.her3.enco.core.campus.CoursePeriod
import xyz.her3.enco.core.campus.ScreenshotCampusDraft
import xyz.her3.enco.core.campus.campusScheduleConflicts
import xyz.her3.enco.core.campus.coursePeriodsWithRows
import xyz.her3.enco.core.campus.hasCourseRows
import xyz.her3.enco.core.campus.migrateLegacyCourseCards
import xyz.her3.enco.core.campus.newCourseCards
import xyz.her3.enco.core.campus.removeDuplicateCreates
import xyz.her3.enco.core.campus.storedCoursePeriods
import xyz.her3.enco.core.campus.undoFor
import xyz.her3.enco.core.campus.validatedCoursePeriods
import xyz.her3.enco.core.campus.withCourseTimes
import xyz.her3.enco.core.campus.withSchoolTwelfthPeriod
import xyz.her3.enco.core.protocol.encoJson
import java.time.LocalDate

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

    val board = store.data.map { decodeCards(it) to decodePeriods(it) }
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

    suspend fun replaceCourses(
        courses: List<CampusCard>,
        periodCount: Int,
        noonCount: Int,
    ): CourseImportResult {
        var result = CourseImportResult(0, 0)
        store.edit { preferences ->
            val existing = decodeCards(preferences)
            val current = decodePeriods(preferences)
            val effective = coursePeriodsWithRows(current, periodCount, noonCount)
            val replacement = newCourseCards(emptyList(), courses.map { it.withCourseTimes(effective) })
            val next = existing.filterNot { it.content is CampusCardContent.Course } + replacement
            result = CourseImportResult(replacement.size, effective.size - current.size)
            if (effective != current) preferences[periodsKey] = encoJson.encodeToString(effective)
            if (next != existing) preferences[cardsKey] = encoJson.encodeToString(next)
        }
        return result
    }

    suspend fun importScreenshot(draft: ScreenshotCampusDraft): ScreenshotImportResult {
        val timetable = draft.timetable?.takeIf { it.courses.isNotEmpty() }
        return importCards(
            timetable?.courses.orEmpty(),
            timetable?.periodCount ?: 0,
            timetable?.noonCount ?: 0,
            draft.cards,
        )
    }

    private suspend fun importCards(
        courses: List<CampusCard>,
        periodCount: Int,
        noonCount: Int,
        cards: List<CampusCard>,
    ): ScreenshotImportResult {
        var result = ScreenshotImportResult(CourseImportResult(0, 0), 0, 0, 0, emptyList())
        store.edit { preferences ->
            val existing = decodeCards(preferences)
            val current = decodePeriods(preferences)
            val effective = coursePeriodsWithRows(current, periodCount, noonCount)
            val added = newCourseCards(existing, courses.map { it.withCourseTimes(effective) })
            val other =
                if (cards.isEmpty()) {
                    emptyList()
                } else {
                    val fingerprints = existing.map { it.detailSource().copy(id = "") }.toMutableSet()
                    cards.filter { fingerprints.add(it.detailSource().copy(id = "")) }
                }
            val next = existing + added + other
            val events = other.filter { it.content is CampusCardContent.CalendarEvent }
            result =
                ScreenshotImportResult(
                    CourseImportResult(added.size, effective.size - current.size),
                    events.size,
                    other.count { it.content is CampusCardContent.Parcel },
                    CampusCardScope.TASK.select(other, LocalDate.now()).size,
                    eventWarnings(events, next),
                )
            if (effective != current) preferences[periodsKey] = encoJson.encodeToString(effective)
            if (added.isNotEmpty() || other.isNotEmpty()) preferences[cardsKey] = encoJson.encodeToString(next)
        }
        return result
    }

    suspend fun apply(
        change: CampusCardChange,
        expectedPeriods: List<CoursePeriod>? = null,
    ): Boolean = writeChange(change, expectedPeriods) != null

    suspend fun applyWithEventWarnings(
        change: CampusCardChange,
        scheduleIds: Set<String>,
        deduplicateCreates: Boolean = false,
        expectedPeriods: List<CoursePeriod>? = null,
    ): CampusSavedChange? {
        val written = writeChange(change, expectedPeriods, deduplicateCreates) ?: return null
        return CampusSavedChange(
            eventWarnings(written.after.filter { it.id in scheduleIds }, written.after),
            change.undoFor(written.before, written.after),
        )
    }

    private suspend fun writeChange(
        change: CampusCardChange,
        expectedPeriods: List<CoursePeriod>?,
        deduplicateCreates: Boolean = false,
    ): CampusWrite? {
        var written: CampusWrite? = null
        store.edit { preferences ->
            val current = decodePeriods(preferences)
            if (expectedPeriods != null && expectedPeriods != current) return@edit
            val saved = decodeCards(preferences)
            if (deduplicateCreates && change.removeDuplicateCreates(saved) != change) return@edit
            val next = change.applyTo(saved) ?: return@edit
            val savedById = saved.associateBy(CampusCard::id)
            if (next.any { it.content != savedById[it.id]?.content && !it.hasCourseRows(current) }) return@edit
            val retimed = next.map { it.withCourseTimes(current) }
            preferences[cardsKey] = encoJson.encodeToString(retimed)
            written = CampusWrite(saved, retimed)
        }
        return written
    }

    private fun decodePeriods(preferences: Preferences): List<CoursePeriod> = storedCoursePeriods(decodeSavedPeriods(preferences))

    private data class CampusWrite(
        val before: List<CampusCard>,
        val after: List<CampusCard>,
    )
}

internal data class CampusSavedChange(
    val warnings: List<CampusEventWarning>,
    val undo: CampusCardChange?,
)

internal data class CourseImportResult(
    val courses: Int,
    val periods: Int,
)

internal data class ScreenshotImportResult(
    val courses: CourseImportResult,
    val events: Int,
    val parcels: Int,
    val tasks: Int,
    val warnings: List<CampusEventWarning>,
) {
    val isEmpty: Boolean get() = courses.courses == 0 && courses.periods == 0 && events == 0 && parcels == 0 && tasks == 0
}

internal data class CampusEventWarning(
    val card: CampusCard,
    val conflicts: List<CampusScheduleConflict>,
)

private fun eventWarnings(
    schedules: List<CampusCard>,
    allCards: List<CampusCard>,
): List<CampusEventWarning> =
    schedules.mapNotNull { card ->
        val event = card.content as? CampusCardContent.CalendarEvent ?: return@mapNotNull null
        val conflicts = campusScheduleConflicts(card, allCards)
        if (conflicts.isEmpty() && event.endTime != null) null else CampusEventWarning(card, conflicts)
    }
