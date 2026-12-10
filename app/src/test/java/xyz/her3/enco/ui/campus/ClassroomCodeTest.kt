package xyz.her3.enco.ui.campus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClassroomCodeTest {
    @Test
    fun `extracts the classroom code from timetable labels`() {
        assertEquals("A301", classroomCode(" Ａ－３０１ "))
        assertEquals("D南305", classroomCode("d南-305"))
        assertEquals("C505", classroomCode("C505多媒体(本部教学楼)"))
        assertEquals("F517", classroomCode("Ｆ－５１７数据科学实训室.（本部教学楼）"))
        assertEquals("C201", classroomCode("C201机房(本部教学楼)"))
        assertEquals("F319", classroomCode("F319多媒体(本部教学楼)"))
        assertEquals("A103", classroomCode("A103电工实训室(本部教学楼)"))
    }

    @Test
    fun `leaves other locations and ambiguous labels intact`() {
        assertNull(classroomCode("C505多媒体(其他校区)"))
        assertNull(classroomCode("C5050多媒体(本部教学楼)"))
        assertNull(classroomCode("C505、C201"))
        assertNull(classroomCode("线上直播34(本部教学楼)"))
        assertNull(classroomCode("田径场(本部教学楼)"))
        assertNull(classroomCode("五四大厅"))
    }
}
