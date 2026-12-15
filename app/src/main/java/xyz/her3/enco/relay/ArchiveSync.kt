package xyz.her3.enco.relay

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import xyz.her3.enco.R
import xyz.her3.enco.core.api.Skill
import xyz.her3.enco.core.protocol.encoJson
import xyz.her3.enco.llm.ChatMessage
import xyz.her3.enco.memory.SkillStore

@Serializable
internal data class ArchiveMessage(
    val role: String,
    val text: String,
)

@Serializable
internal data class ArchiveChat(
    val id: String,
    val messages: List<ArchiveMessage>,
)

@Serializable
internal data class ArchiveSkill(
    val name: String,
    val trigger: String,
    val steps: List<String>,
    val notes: String,
)

@Serializable
internal data class PhoneArchive(
    val chats: List<ArchiveChat>,
    val profile: String,
    val skills: List<ArchiveSkill>,
)

internal fun archiveChat(
    id: String,
    messages: List<ChatMessage>,
): ArchiveChat? {
    val visible =
        messages.mapNotNull {
            if (it.role != "user" && it.role != "assistant") return@mapNotNull null
            ArchiveMessage(it.role, it.content?.takeIf(String::isNotBlank) ?: return@mapNotNull null)
        }
    return if (visible.isEmpty()) null else ArchiveChat(id, visible)
}

internal fun mergeChats(
    previous: List<ArchiveChat>,
    current: List<ArchiveChat>,
): List<ArchiveChat> {
    val ids = current.mapTo(mutableSetOf()) { it.id }
    return current + previous.filterNot { it.id in ids }
}

internal fun archivePayload(
    chats: List<ArchiveChat>,
    profile: String,
    skills: List<Skill>,
) = encoJson
    .encodeToJsonElement(
        PhoneArchive(chats, profile, skills.map { ArchiveSkill(it.name, it.trigger, it.steps, it.notes) }),
    ).jsonObject

internal object ArchiveSync {
    val status = MutableStateFlow<Int?>(null)

    suspend fun run(context: Context) {
        val store = RelayBindingStore(context)
        val client = RelayClient()
        store.archiveTarget
            .retryWhen { _, _ ->
                status.value = R.string.archive_retry
                delay(15000)
                true
            }.collectLatest { target ->
                val value = target.binding
                if (value == null || target.enabled == null) {
                    status.value = null
                    return@collectLatest
                }
                SkillStore.changes.map { if (target.enabled) it else 0 }.distinctUntilChanged().collectLatest {
                    var backoff = 2000L
                    status.value = R.string.archive_pending
                    while (true) {
                        try {
                            val payload =
                                if (target.enabled) {
                                    val skills = SkillStore(context).skills.value
                                    archivePayload(store.decodeChats(target.chats), store.decodeProfile(target.profile), skills)
                                } else {
                                    null
                                }
                            if (payload != null && payload.toString().toByteArray().size > 8 * 1024 * 1024) {
                                status.value = R.string.archive_large
                                break
                            }
                            val binding = store.decodeBinding(value)
                            val revision = store.nextArchiveRevision(target)
                            client.pushArchive(binding, revision, payload)
                            if (!target.enabled) store.finishArchiveClear(value, revision)
                            status.value = if (target.enabled) R.string.archive_sent else null
                            break
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Exception) {
                            status.value =
                                if (error is RelayHttpException && error.status == 404) R.string.archive_upgrade else R.string.archive_retry
                            delay(backoff)
                            backoff = (backoff * 2).coerceAtMost(120000L)
                        }
                    }
                }
            }
    }
}
