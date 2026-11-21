package xyz.her3.enco.core.agent

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class DispatchStatus {
    NOT_EXECUTED,
    DISPATCHED,
    UNKNOWN,
}

@Serializable
enum class ActionEffect {
    NO_EFFECT,
    LOCAL_CHANGE,
    NAVIGATION,
    APP_CHANGED,
    UNKNOWN,
}

@Serializable
enum class ActionCause {
    NONE,
    OBSERVATION_FAILED,
    WINDOW_CHANGED,
    GUARD_REJECTED,
    STALE_SNAPSHOT,
    TARGET_AMBIGUOUS,
    IMAGE_CHANGED,
    DEVICE_FAILED,
    AUTOMATION_UNAVAILABLE,
    INJECTION_REJECTED,
    AUTOMATION_EXCEPTION,
    OUTCOME_UNKNOWN,
    TIMEOUT,
}

@Serializable
data class ActionOutcome(
    val dispatch: DispatchStatus,
    val effect: ActionEffect,
    val cause: ActionCause,
    val action: String,
    val channel: String? = null,
    @SerialName("before_snapshot_id") val beforeSnapshotId: Long,
    @SerialName("after_snapshot_id") val afterSnapshotId: Long? = null,
)

internal val AppPerformResult.dispatchStatus: DispatchStatus
    get() =
        when (this) {
            AppPerformResult.DISPATCHED -> DispatchStatus.DISPATCHED

            AppPerformResult.DEVICE_UNKNOWN,
            AppPerformResult.DEVICE_EXCEPTION,
            AppPerformResult.DEVICE_TIMEOUT,
            -> DispatchStatus.UNKNOWN

            else -> DispatchStatus.NOT_EXECUTED
        }

internal val AppPerformResult.actionCause: ActionCause
    get() =
        when (this) {
            AppPerformResult.DISPATCHED -> ActionCause.NONE

            AppPerformResult.OBSERVE_FAILED -> ActionCause.OBSERVATION_FAILED

            AppPerformResult.APP_CHANGED -> ActionCause.WINDOW_CHANGED

            AppPerformResult.GUARD_REJECTED -> ActionCause.GUARD_REJECTED

            AppPerformResult.TARGET_CHANGED -> ActionCause.STALE_SNAPSHOT

            AppPerformResult.TARGET_AMBIGUOUS -> ActionCause.TARGET_AMBIGUOUS

            AppPerformResult.IMAGE_CHANGED -> ActionCause.IMAGE_CHANGED

            AppPerformResult.DEVICE_FAILED -> ActionCause.DEVICE_FAILED

            AppPerformResult.AUTOMATION_UNAVAILABLE -> ActionCause.AUTOMATION_UNAVAILABLE

            AppPerformResult.INJECTION_FAILED -> ActionCause.INJECTION_REJECTED

            AppPerformResult.DEVICE_EXCEPTION -> ActionCause.AUTOMATION_EXCEPTION

            AppPerformResult.DEVICE_UNKNOWN -> ActionCause.OUTCOME_UNKNOWN

            AppPerformResult.DEVICE_QUEUE_TIMEOUT,
            AppPerformResult.DEVICE_TIMEOUT,
            -> ActionCause.TIMEOUT
        }
