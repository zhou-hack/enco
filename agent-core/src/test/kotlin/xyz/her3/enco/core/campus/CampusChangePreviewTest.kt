package xyz.her3.enco.core.campus

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.FakeLlmClient
import xyz.her3.enco.core.api.LlmPart
import java.time.ZonedDateTime

class CampusChangePreviewTest {
    private val now = ZonedDateTime.parse("2026-11-23T10:00:00+08:00[Asia/Taipei]")

    @Test
    fun `语音识别的一条日程和一项待办在同一批次`() =
        runBlocking {
            val model =
                FakeLlmClient(
                    """
                    {"op":"batch","operations":[
                      {"op":"create","fields":{"title":"组会","date":"2026-11-24","time":"14:00","content":{"type":"event"}}},
                      {"op":"create","fields":{"title":"交报告","date":"2026-11-24","time":"20:00"}}
                    ]}
                    """.trimIndent(),
                )
            val cards = listOf(CampusCard("existing", "原有记录"))
            val change =
                CampusCardEditor(model).decide(
                    "明天下午两点开组会，晚上八点前交报告",
                    cards,
                    now,
                    voiceInput = true,
                ) as CampusCardChange
            val input =
                (
                    model.requests
                        .single()
                        .last()
                        .parts
                        .single() as LlmPart.Text
                ).text
            assertTrue(input.contains("\"voice_input\":true"))
            val preview = checkNotNull(change.previewCampusRecords(cards, now.toLocalDate()))
            assertEquals("14:00", preview.schedules.single().time)
            assertEquals("20:00", preview.tasks.single().time)
            assertEquals("原有记录", cards.single().title)
            assertEquals(cards + preview.schedules + preview.tasks, preview.change.applyTo(cards))
        }

    @Test
    fun `预览保留批次里的删除目标和并发核对`() {
        val deleted = CampusCard("existing", "旧待办", date = "2026-11-25")
        val checklist = CampusCard("new", "买教材", content = CampusCardContent.Checklist(listOf(CheckItem("买教材"))))
        val view = listOf(deleted)
        val batch = CampusCardChange.Batch(listOf(CampusCardChange.Delete(deleted), CampusCardChange.Create(checklist)))
        val preview = checkNotNull(batch.previewCampusRecords(view, now.toLocalDate()))
        assertEquals(listOf(deleted), preview.removed)
        assertEquals(listOf(checklist), preview.tasks)
        assertNull(preview.change.applyTo(listOf(deleted.copy(title = "刚修改"))))
        assertNotNull(preview.change.applyTo(view))
        assertNull(CampusCardChange.Delete(deleted).previewCampusRecords(view, now.toLocalDate()))
    }

    @Test
    fun `撤销一批新增和改期只恢复本次改动`() {
        val old = CampusCard("schedule", "组会", date = "2026-11-25", time = "14:00")
        val changed = old.copy(time = "15:00")
        val added = CampusCard("task", "交报告", date = "2026-11-25", time = "20:00")
        val other = CampusCard("other", "原有卡片")
        val batch = CampusCardChange.Batch(listOf(CampusCardChange.Update(old, changed), CampusCardChange.Create(added)))
        val saved = checkNotNull(batch.applyTo(listOf(old, other)))
        val undo = checkNotNull(batch.undoFor(listOf(old, other), saved))
        val editedOther = other.copy(title = "无关记录后来又调整了")
        assertEquals(listOf(old, editedOther), undo.applyTo(listOf(changed, editedOther, added)))
        assertNull(undo.applyTo(listOf(changed, other, added.copy(completed = true))))
        assertNull(undo.applyTo(listOf(changed.copy(time = "16:00"), other, added)))
    }

    @Test
    fun `撤销匹配保存后的实际卡片并可恢复删除`() {
        val deleted = CampusCard("old", "旧课程")
        val beforeSave = CampusCard("new", "新课程")
        val actual = beforeSave.copy(detail = "写入时补齐的信息")
        val batch = CampusCardChange.Batch(listOf(CampusCardChange.Delete(deleted), CampusCardChange.Create(beforeSave)))
        val undo = checkNotNull(batch.undoFor(listOf(deleted), listOf(actual)))
        assertEquals(listOf(deleted), undo.applyTo(listOf(actual)))
        assertNull(undo.applyTo(listOf(beforeSave)))
    }
}
