package xyz.her3.enco.device.stage

import xyz.her3.enco.core.agent.AppPerformResult
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.ActionResult
import xyz.her3.enco.core.api.Observation

internal interface PhoneControlDevice {
    val usesShizuku: Boolean

    suspend fun launchApp(query: String): ActionResult

    suspend fun observeForModel(): Observation?

    suspend fun observeForAction(
        expected: Observation,
        action: Action,
    ): Observation?

    fun acceptsSnapshot(
        expected: Observation,
        current: Observation,
    ): Boolean

    suspend fun performDetailed(
        observation: Observation,
        action: Action,
    ): AppPerformResult

    fun consumeActionChannel(): String?
}
