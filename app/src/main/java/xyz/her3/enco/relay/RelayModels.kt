package xyz.her3.enco.relay

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
internal data class RelayPairing(
    val type: String,
    val version: Int,
    @SerialName("relay_url") val relayUrl: String = "",
    @SerialName("device_name") val deviceName: String,
    val code: String,
)

@Serializable
internal class RelayCredential(
    @SerialName("device_id") val deviceId: String,
    @SerialName("credential_id") val credentialId: String,
    @SerialName("phone_token") val token: String,
)

@Serializable
internal class RelayBinding(
    val address: String,
    val deviceName: String,
    val credential: RelayCredential,
)

@Serializable
internal data class RelayStatus(
    val online: Boolean,
)

@Serializable
internal data class RelaySession(
    @SerialName("session_id") val id: String,
    val title: String,
    @SerialName("latest_task_status") val latestTaskStatus: String? = null,
    @SerialName("last_message") val lastMessage: String? = null,
)

@Serializable
internal data class RelaySubmission(
    @SerialName("session_id") val sessionId: String,
    @SerialName("task_id") val taskId: String,
    val status: String,
)

@Serializable
internal data class RelayMessage(
    val id: Long,
    val role: String,
    val content: String,
    /** 服务端记录的创建时间（ISO 8601），用来把任务过程排进对话流。 */
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("turn_id") val turnId: String? = null,
    @SerialName("client_message_id") val clientMessageId: String? = null,
    val artifacts: List<JsonObject> = emptyList(),
)

@Serializable
internal data class RelayTask(
    @SerialName("task_id") val id: String,
    val status: String,
    val prompt: String,
    val result: String? = null,
    val files: List<RelayFile> = emptyList(),
    /** 服务端记录的创建时间（ISO 8601）；缺少时排在对话的最前面。 */
    @SerialName("created_at") val createdAt: String? = null,
) {
    val active: Boolean get() = status in setOf("pending", "claimed", "running")
}

@Serializable
internal data class RelayFile(
    @SerialName("file_id") val id: String,
    val name: String,
    val size: Long,
    val sha256: String? = null,
    val direction: String? = null,
    val expired: Boolean = false,
    @SerialName("expires_at") val expiresAt: Long? = null,
)

@Serializable
internal data class RelayEvent(
    @SerialName("event_id") val id: Long,
    val type: String,
    val payload: JsonObject,
)

@Serializable
internal data class RelayQuestion(
    val id: String,
    val type: String,
    val question: String,
    val options: List<RelayOption> = emptyList(),
    val required: Boolean = true,
)

@Serializable
internal data class RelayOption(
    val label: String,
)
