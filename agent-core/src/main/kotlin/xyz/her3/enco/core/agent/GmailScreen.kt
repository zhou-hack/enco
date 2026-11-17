package xyz.her3.enco.core.agent

import kotlinx.serialization.Serializable

@Serializable
data class GmailScreen(
    val id: Long,
    val controls: List<GmailControl>,
    val screenText: List<String>,
    val hasMailResults: Boolean = false,
    val messageBodies: List<GmailMessageBody> = emptyList(),
    val subject: String? = null,
    val inConversation: Boolean = false,
)

@Serializable
data class GmailMessageBody(
    val id: String,
    val lines: List<String>,
)

@Serializable
data class GmailControl(
    val id: Int,
    val label: String,
    val action: GmailAction,
    val subject: String? = null,
    val listDate: String? = null,
)

@Serializable
enum class GmailAction { TAP, BACK, OPEN_MESSAGE, SEARCH, SCROLL_FORWARD, SCROLL_BACKWARD }
