package xyz.her3.enco.relay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CoursePeriod

class CampusSyncTest {
    @Test
    fun includesScheduleAndCompletedCardsWithoutPickupCode() {
        val cards =
            listOf(
                CampusCard("1", "取件", content = CampusCardContent.Parcel(pickupCode = "private-code")),
                CampusCard("2", "实验课", content = CampusCardContent.Course(1, room = "A101")),
                CampusCard("3", "报告", completed = true),
            )
        val json = campusBoard(cards, listOf(CoursePeriod("08:00", "08:45"))).toString()
        assertTrue(json.contains("A101") && json.contains("08:45") && json.contains("completed"))
        assertFalse(json.contains("private-code"))
    }
}
