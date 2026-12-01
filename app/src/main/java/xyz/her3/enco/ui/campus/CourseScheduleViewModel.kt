package xyz.her3.enco.ui.campus

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xyz.her3.enco.R
import xyz.her3.enco.campus.CampusCardStore
import xyz.her3.enco.campus.FzScheduleImporter
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CourseImageImporter
import xyz.her3.enco.core.campus.CoursePeriod
import xyz.her3.enco.core.campus.coursePeriodsWithRows
import xyz.her3.enco.core.campus.defaultCoursePeriods
import xyz.her3.enco.core.campus.newCourseCards
import xyz.her3.enco.device.ScreenCapture
import xyz.her3.enco.llm.ChatClient
import xyz.her3.enco.llm.ChatException
import xyz.her3.enco.llm.ChatFailure
import xyz.her3.enco.llm.ChatLlmClient
import xyz.her3.enco.llm.ModelSettingsStore

internal data class CourseImportPreview(
    val courses: List<CampusCard>,
    val unreadable: Int,
    val periodCount: Int,
    val noonCount: Int,
    val newPeriods: Int,
    val selected: Set<String> = courses.map(CampusCard::id).toSet(),
) {
    val canConfirm: Boolean get() = selected.isNotEmpty() || newPeriods > 0
}

internal data class CourseScheduleState(
    val periods: List<CoursePeriod> = defaultCoursePeriods,
    val periodsReady: Boolean = false,
    val periodsFailed: Boolean = false,
    val savingPeriods: Boolean = false,
    val analyzing: Boolean = false,
    val portalProgress: Int? = null,
    val savingCourses: Boolean = false,
    val preview: CourseImportPreview? = null,
    val notice: Int? = null,
    val added: Int? = null,
    val addedPeriods: Int = 0,
) {
    val canImport: Boolean get() = periodsReady && !savingPeriods && !analyzing && preview == null
}

internal class CourseScheduleViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val store = CampusCardStore(application)
    private val settings = ModelSettingsStore(application)
    private val client = ChatClient()
    private val mutableState = MutableStateFlow(CourseScheduleState())
    val state = mutableState.asStateFlow()
    private var importJob: Job? = null

    init {
        loadPeriods()
    }

    fun retryPeriods() {
        if (state.value.periodsFailed) loadPeriods()
    }

    private fun loadPeriods() {
        mutableState.update { it.copy(periodsFailed = false) }
        viewModelScope.launch {
            try {
                store.periods.collect { periods -> mutableState.update { it.copy(periods = periods, periodsReady = true) } }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "读取节次时间失败：${error.javaClass.simpleName}")
                mutableState.update { it.copy(periodsFailed = true, periodsReady = false) }
            }
        }
    }

    fun savePeriods(
        periods: List<CoursePeriod>,
        onSaved: () -> Unit,
    ) {
        if (!state.value.periodsReady || state.value.savingPeriods) return
        mutableState.update { it.copy(savingPeriods = true, notice = null, added = null) }
        viewModelScope.launch {
            try {
                store.savePeriods(periods)
                mutableState.update { it.copy(notice = R.string.schedule_period_saved) }
                onSaved()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "保存节次时间失败：${error.javaClass.simpleName}")
                notice(R.string.schedule_period_save_failed)
            } finally {
                mutableState.update { it.copy(savingPeriods = false) }
            }
        }
    }

    fun analyze(uri: Uri) {
        val current = state.value
        if (!current.canImport) return
        mutableState.update { it.copy(analyzing = true, portalProgress = null, notice = null, added = null) }
        importJob =
            viewModelScope.launch {
                try {
                    val config = settings.load()
                    if (config == null) {
                        notice(R.string.campus_model_required)
                        return@launch
                    }
                    val imageUrl = loadImage(uri)
                    val proposal =
                        withTimeoutOrNull(90_000L) {
                            CourseImageImporter(ChatLlmClient(config, client)).recognize(imageUrl, current.periods)
                        }
                    if (proposal == null) {
                        notice(R.string.schedule_import_invalid)
                    } else {
                        val candidates = newCourseCards(emptyList(), proposal.courses)
                        val effective = coursePeriodsWithRows(current.periods, proposal.periodCount, proposal.noonCount)
                        val newPeriods = effective.size - current.periods.size
                        if (candidates.isEmpty() && newPeriods == 0) {
                            notice(if (proposal.courses.isEmpty()) R.string.schedule_import_empty else R.string.schedule_import_duplicates)
                        } else {
                            val preview =
                                CourseImportPreview(
                                    candidates,
                                    proposal.unreadable,
                                    proposal.periodCount,
                                    proposal.noonCount,
                                    newPeriods,
                                )
                            mutableState.update { it.copy(preview = preview) }
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "识别课表失败：${error.javaClass.simpleName}")
                    val message =
                        when {
                            error is ChatException && error.reason in setOf(ChatFailure.HTTP, ChatFailure.INVALID_RESPONSE) -> {
                                R.string.schedule_import_vision_error
                            }

                            error is ChatException && error.reason == ChatFailure.UNAUTHORIZED -> {
                                R.string.model_unauthorized
                            }

                            error is ChatException -> {
                                R.string.schedule_import_failed
                            }

                            else -> {
                                R.string.schedule_image_failed
                            }
                        }
                    notice(message)
                } finally {
                    mutableState.update { it.copy(analyzing = false) }
                }
            }
    }

    fun importFromPortal(sessionId: String) {
        val current = state.value
        if (!current.canImport || sessionId.isBlank()) return
        mutableState.update { it.copy(analyzing = true, portalProgress = 0, notice = null, added = null) }
        importJob =
            viewModelScope.launch {
                try {
                    val batch =
                        FzScheduleImporter().fetch("PHPSESSID=$sessionId") { week ->
                            mutableState.update { it.copy(portalProgress = week) }
                        }
                    val candidates = newCourseCards(emptyList(), batch.courses)
                    val effectivePeriods = coursePeriodsWithRows(current.periods, batch.periodCount, batch.noonCount)
                    val newPeriods = effectivePeriods.size - current.periods.size
                    if (candidates.isEmpty() && newPeriods == 0) {
                        notice(if (batch.courses.isEmpty()) R.string.schedule_import_empty else R.string.schedule_import_duplicates)
                    } else {
                        mutableState.update {
                            it.copy(
                                preview =
                                    CourseImportPreview(
                                        courses = candidates,
                                        unreadable = 0,
                                        periodCount = batch.periodCount,
                                        noonCount = batch.noonCount,
                                        newPeriods = newPeriods,
                                    ),
                            )
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "读取教务课表失败：${error.javaClass.simpleName}")
                    notice(R.string.schedule_portal_failed)
                } finally {
                    mutableState.update { it.copy(analyzing = false, portalProgress = null) }
                }
            }
    }

    fun cancelImport() {
        if (state.value.savingCourses) return
        importJob?.cancel()
        mutableState.update { it.copy(preview = null, portalProgress = null) }
    }

    fun selectCourse(
        id: String,
        selected: Boolean,
    ) {
        mutableState.update { state ->
            val preview = state.preview ?: return@update state
            if (state.savingCourses || preview.courses.none { it.id == id }) return@update state
            state.copy(preview = preview.copy(selected = if (selected) preview.selected + id else preview.selected - id))
        }
    }

    fun confirmImport() {
        val current = state.value
        val preview = current.preview ?: return
        if (current.savingCourses || !preview.canConfirm) return
        mutableState.update { it.copy(savingCourses = true, notice = null) }
        viewModelScope.launch {
            try {
                val result =
                    store.replaceCourses(
                        preview.courses.filter { it.id in preview.selected },
                        preview.periodCount,
                        preview.noonCount,
                    )
                mutableState.update { it.copy(preview = null, added = result.courses, addedPeriods = result.periods) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "导入课程失败：${error.javaClass.simpleName}")
                notice(R.string.schedule_import_save_failed)
            } finally {
                mutableState.update { it.copy(savingCourses = false) }
            }
        }
    }

    private suspend fun loadImage(uri: Uri): String {
        val bitmap = ScreenCapture.loadPhoto(getApplication<Application>(), uri, MAX_SIDE)
        return try {
            ScreenCapture.imageDataUrl(bitmap, MAX_SIDE)
        } finally {
            bitmap.recycle()
        }
    }

    private fun notice(message: Int) {
        mutableState.update { it.copy(notice = message, added = null) }
    }

    private companion object {
        const val MAX_SIDE = 2048
        const val TAG = "enco.campus.schedule"
    }
}
