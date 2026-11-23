package xyz.her3.enco.core.campus

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import xyz.her3.enco.core.protocol.encoJson
import java.time.ZonedDateTime

object CampusCardTool {
    const val NAME = "display_campus_card"
    const val EDIT_NAME = "edit_campus_board"

    val parameters: JsonObject =
        CampusCardTool::class.java
            .getResource("/prompts/display-campus-card.json")
            .let { encoJson.decodeFromString(checkNotNull(it).readText()) }

    private val instructions = checkNotNull(CampusCardTool::class.java.getResource("/prompts/chat-campus-card.md")).readText()

    fun prompt(now: ZonedDateTime): String = "$instructions\n本地日期：${now.toLocalDate()}，时区：${now.zone.id}。"

    fun parse(arguments: String): CampusCard? =
        try {
            val fields = encoJson.parseToJsonElement(arguments) as? JsonObject
            fields?.let(::createCampusCard)
        } catch (_: SerializationException) {
            null
        }
}
