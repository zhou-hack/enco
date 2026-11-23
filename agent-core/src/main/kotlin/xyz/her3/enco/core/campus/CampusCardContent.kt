package xyz.her3.enco.core.campus

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed interface CampusCardContent {
    @Serializable
    @SerialName("course")
    data class Course(
        val weekday: Int,
        val start: String = "",
        val end: String = "",
        val room: String = "",
        val periodSpan: CoursePeriodSpan? = null,
        val date: String? = null,
    ) : CampusCardContent

    @Serializable
    @SerialName("checklist")
    data class Checklist(
        val items: List<CheckItem>,
    ) : CampusCardContent

    @Serializable
    @SerialName("countdown")
    data object Countdown : CampusCardContent

    @Serializable
    @SerialName("event")
    data class CalendarEvent(
        val location: String = "",
        val endTime: String? = null,
    ) : CampusCardContent

    @Serializable
    @SerialName("parcel")
    data class Parcel(
        val carrier: String = "",
        val pickupPoint: String = "",
        val pickupCode: String = "",
    ) : CampusCardContent

    @Serializable
    @SerialName("comparison")
    data class Comparison(
        val columns: List<String>,
        val rows: List<ComparisonRow>,
    ) : CampusCardContent

    @Serializable
    @SerialName("bar_chart")
    data class BarChart(
        val points: List<BarPoint>,
        val unit: String = "",
    ) : CampusCardContent

    @Serializable
    @SerialName("goal")
    data class Goal(
        val current: Double,
        val target: Double,
        val unit: String = "",
    ) : CampusCardContent

    @Serializable
    @SerialName("timeline")
    data class Timeline(
        val steps: List<TimelineStep>,
    ) : CampusCardContent
}

@Serializable
data class CheckItem(
    val label: String,
    val done: Boolean = false,
)

@Serializable
data class ComparisonRow(
    val label: String,
    val values: List<String>,
)

@Serializable
data class BarPoint(
    val label: String,
    val value: Double,
)

@Serializable
data class TimelineStep(
    val label: String,
    val detail: String = "",
    val state: StepState = StepState.PLANNED,
)

@Serializable
enum class StepState {
    @SerialName("done")
    DONE,

    @SerialName("active")
    ACTIVE,

    @SerialName("planned")
    PLANNED,
}
