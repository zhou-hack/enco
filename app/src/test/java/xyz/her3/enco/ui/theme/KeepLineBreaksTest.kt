package xyz.her3.enco.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class KeepLineBreaksTest {
    @Test
    fun `keeps a line break between two adjacent lines of a paragraph`() {
        assertEquals("1 — 最基础的单位  \n2 — 唯一的偶质数", keepLineBreaks("1 — 最基础的单位\n2 — 唯一的偶质数"))
    }

    @Test
    fun `leaves a blank line between paragraphs untouched`() {
        assertEquals("第一段\n\n第二段", keepLineBreaks("第一段\n\n第二段"))
    }

    @Test
    fun `does not add line breaks inside a code block`() {
        val text = "```\nprint(1)\nprint(2)\n```"
        assertEquals(text, keepLineBreaks(text))
    }

    @Test
    fun `does not add a line break on the line that closes or opens a code block`() {
        val text = "说明\n```\nprint(1)\n```\n结尾"
        assertEquals("说明\n```\nprint(1)\n```\n结尾", keepLineBreaks(text))
    }

    @Test
    fun `keeps list items on their own lines`() {
        assertEquals("- 一  \n- 二  \n- 三", keepLineBreaks("- 一\n- 二\n- 三"))
    }

    @Test
    fun `returns blank input unchanged`() {
        assertEquals("", keepLineBreaks(""))
    }
}
