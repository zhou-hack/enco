package xyz.her3.enco.core.campus

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.her3.enco.core.protocol.encoJson
import java.time.ZonedDateTime

object CampusCardTool {
    const val NAME = "display_campus_card"
    const val EDIT_NAME = "edit_campus_board"
    const val QUERY_NAME = "query_campus_board"

    val parameters: JsonObject =
        CampusCardTool::class.java
            .getResource("/prompts/display-campus-card.json")
            .let { encoJson.decodeFromString(checkNotNull(it).readText()) }

    val queryParameters: JsonObject =
        buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "scopes",
                        buildJsonObject {
                            put("type", "array")
                            put("minItems", 1)
                            put("maxItems", CampusCardScope.entries.size)
                            put(
                                "items",
                                buildJsonObject {
                                    put("type", "string")
                                    put("enum", buildJsonArray { CampusCardScope.entries.forEach { add(it.name.lowercase()) } })
                                },
                            )
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("scopes") })
            put("additionalProperties", false)
        }

    private val instructions = checkNotNull(CampusCardTool::class.java.getResource("/prompts/chat-campus-card.md")).readText()
    private val sectionNames =
        mapOf(
            "待办事项" to CampusCardScope.TASK,
            "待办" to CampusCardScope.TASK,
            "代办" to CampusCardScope.TASK,
            "日程" to CampusCardScope.SCHEDULE,
            "快递" to CampusCardScope.PARCEL,
            "课表" to CampusCardScope.COURSE,
            "课程" to CampusCardScope.COURSE,
            "校园看板" to CampusCardScope.BOARD,
            "看板" to CampusCardScope.BOARD,
        )
    private val sectionName = Regex(sectionNames.keys.joinToString("|") { Regex.escape(it) })
    private val listRequest =
        Regex("(?:(?:请|帮我)?(?:看看|看一下|查看|显示|列出|给我看)(?:一下)?)?(?:我的)?((?:$sectionName|[、，,和与及\\s])+)[。！？!?]?")

    fun prompt(now: ZonedDateTime): String = "$instructions\n本地日期：${now.toLocalDate()}，时区：${now.zone.id}。"

    fun directQueryScopes(text: String): List<CampusCardScope> {
        if (text.length > 80) return emptyList()
        val sections = listRequest.matchEntire(text.trim())?.groupValues?.get(1) ?: return emptyList()
        val scopes =
            sectionName
                .findAll(sections)
                .map { sectionNames.getValue(it.value) }
                .distinct()
                .toList()
        return if (CampusCardScope.BOARD in scopes) listOf(CampusCardScope.BOARD) else scopes
    }

    fun parseQueryScopes(arguments: String): List<CampusCardScope>? {
        val fields =
            try {
                encoJson.parseToJsonElement(arguments) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: return null
        if (fields.keys != setOf("scopes")) return null
        val values = fields["scopes"] as? JsonArray ?: return null
        if (values.size !in 1..CampusCardScope.entries.size) return null
        val scopes =
            values
                .map { value ->
                    CampusCardScope.entries.firstOrNull { it.name.lowercase() == value.stringValue() } ?: return null
                }.distinct()
        return scopes.takeUnless { it.size > 1 && CampusCardScope.BOARD in it }
    }

    fun parse(arguments: String): CampusCard? =
        try {
            val fields = encoJson.parseToJsonElement(arguments) as? JsonObject
            fields?.let(::createCampusCard)
        } catch (_: SerializationException) {
            null
        }
}
