package xyz.her3.enco.relay

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.R
import xyz.her3.enco.campus.CampusCardStore
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CoursePeriod
import xyz.her3.enco.core.protocol.encoJson
import java.time.ZoneId

internal fun campusBoard(
    cards: List<CampusCard>,
    periods: List<CoursePeriod>,
) = buildJsonObject {
    val shared =
        cards.map { card ->
            val parcel = card.content as? CampusCardContent.Parcel
            if (parcel == null) card else card.copy(content = parcel.copy(pickupCode = ""))
        }
    put("cards", encoJson.encodeToJsonElement(shared))
    put("periods", encoJson.encodeToJsonElement(periods))
    put("timezone", ZoneId.systemDefault().id)
}

internal object CampusSync {
    val status = MutableStateFlow<Int?>(null)

    suspend fun run(context: Context) {
        val store = RelayBindingStore(context)
        val client = RelayClient()
        val campus = CampusCardStore(context)
        store.campusTarget
            .retryWhen { _, _ ->
                status.value = R.string.relay_campus_retry
                delay(15000)
                true
            }.collectLatest { (value, enabled) ->
                if (value == null || enabled == null) {
                    status.value = null
                    return@collectLatest
                }
                val boards = if (enabled) campus.board.distinctUntilChanged().map { campusBoard(it.first, it.second) } else flowOf(null)
                boards
                    .retryWhen { _, _ ->
                        status.value = R.string.relay_campus_retry
                        delay(15000)
                        true
                    }.collectLatest { board ->
                        status.value = R.string.relay_campus_pending
                        var backoff = 2000L
                        while (true) {
                            try {
                                val target = store.decodeBinding(value)
                                val revision = store.nextRevision(value, enabled)
                                client.pushCampus(target, revision, board)
                                if (!enabled) store.finishClear(value, revision)
                                status.value = if (enabled) R.string.relay_campus_sent else null
                                break
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                status.value = R.string.relay_campus_retry
                                delay(backoff)
                                backoff = (backoff * 2).coerceAtMost(120000L)
                            }
                        }
                    }
            }
    }
}
