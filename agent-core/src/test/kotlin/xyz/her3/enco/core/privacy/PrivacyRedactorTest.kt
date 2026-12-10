package xyz.her3.enco.core.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.IntRect
import xyz.her3.enco.core.api.RawNode

class PrivacyRedactorTest {
    @Test
    fun masksMainlandPhoneNumbers() {
        val result = PrivacyRedactor.redactText("联系电话 13812345678，请尽快联系")

        assertEquals("联系电话 ${PrivacyRedactor.MASK}，请尽快联系", result.text)
        assertEquals(listOf(SensitiveKind.PHONE), result.matches.map { it.kind })
    }

    @Test
    fun treatsAnyEighteenDigitRunAsIdNumber() {
        // 18 位数字和身份证格式相同，规则无法区分订单号与身份证，这里选择一律遮盖。
        val result = PrivacyRedactor.redactText("订单号 202313812345678001")

        assertEquals("订单号 ${PrivacyRedactor.MASK}", result.text)
        assertEquals(SensitiveKind.ID_NUMBER, result.matches.single().kind)
    }

    @Test
    fun phoneRuleDoesNotMatchInsideLongerNumber() {
        // 去掉身份证规则后，手机号规则也不应命中长数字串中间的一段。
        val text = "流水 9202313812345678001"

        val matches = PrivacyRedactor.findIn(text)

        assertTrue(matches.none { it.kind == SensitiveKind.PHONE })
    }

    @Test
    fun masksIdNumbersIncludingXTail() {
        val result = PrivacyRedactor.redactText("身份证 35010219990101234X")

        assertEquals("身份证 ${PrivacyRedactor.MASK}", result.text)
        assertEquals(SensitiveKind.ID_NUMBER, result.matches.single().kind)
    }

    @Test
    fun masksIdNumberWithGroupingSpaces() {
        val result = PrivacyRedactor.redactText("350102 19990101 2345")

        assertEquals(PrivacyRedactor.MASK, result.text)
    }

    @Test
    fun masksBankCardGroupedBySpaces() {
        val result = PrivacyRedactor.redactText("卡号 6222 0212 3456 7890")

        assertEquals("卡号 ${PrivacyRedactor.MASK}", result.text)
    }

    @Test
    fun masksStandaloneDigitsOnlyWhenCodeIsMentioned() {
        val code = PrivacyRedactor.redactText("您的验证码是 482913，5 分钟内有效")
        val plain = PrivacyRedactor.redactText("教室 A505，第 3 节，共 48 人")

        assertEquals("您的验证码是 ${PrivacyRedactor.MASK}，5 分钟内有效", code.text)
        assertEquals("教室 A505，第 3 节，共 48 人", plain.text)
    }

    @Test
    fun doesNotMaskTimesDatesAndAmounts() {
        val text = "08:00 高等数学 2026-12-10 ¥128.50 3.14159 12:30:45"

        assertFalse(PrivacyRedactor.isSensitive(text))
    }

    @Test
    fun treatsDigitsAsCodeWhenFieldIsACodeField() {
        val result = PrivacyRedactor.redactText("482913", isCode = true)

        assertEquals(PrivacyRedactor.MASK, result.text)
        assertEquals(SensitiveKind.VERIFICATION_CODE, result.matches.single().kind)
    }

    @Test
    fun keepsCourseNumbersAndRooms() {
        val text = "高等数学（上） B2103 2026 秋 第 3 学分 13800"

        assertFalse(PrivacyRedactor.isSensitive(text))
    }

    @Test
    fun prefersIdNumberOverOverlappingDigits() {
        val result = PrivacyRedactor.redactText("身份证 110101199001011234")

        assertEquals(1, result.matches.size)
        assertEquals(SensitiveKind.ID_NUMBER, result.matches.single().kind)
    }

    @Test
    fun masksSeveralOccurrences() {
        val result = PrivacyRedactor.redactText("张老师 13812345678，李老师 13987654321")

        assertEquals("张老师 ${PrivacyRedactor.MASK}，李老师 ${PrivacyRedactor.MASK}", result.text)
        assertEquals(2, result.matches.size)
    }

    @Test
    fun leavesOrdinaryTextUntouched() {
        val text = "提交作业后点击完成，老师是张伟"

        assertEquals(text, PrivacyRedactor.redactText(text).text)
    }

    @Test
    fun regionsCoverVisibleSensitiveNodesAndPasswords() {
        val nodes =
            listOf(
                node(IntRect(100, 200, 400, 260), text = "13812345678"),
                node(IntRect(100, 300, 400, 360), text = "提交作业"),
                node(IntRect(100, 400, 400, 460), text = "13987654321", visible = false),
                node(IntRect(100, 500, 400, 560), password = true, text = null),
            )

        val regions = PrivacyRedactor.regions(nodes, 1000, 2000)

        assertEquals(2, regions.size)
        assertEquals(IntRect(100, 100, 400, 130), regions[0].bounds)
        assertEquals(SensitiveKind.PASSWORD, regions[1].kind)
        assertEquals(IntRect(100, 250, 400, 280), regions[1].bounds)
    }

    @Test
    fun mergesOverlappingRegionsIntoOne() {
        val nodes =
            listOf(
                node(IntRect(100, 100, 300, 200), text = "13812345678"),
                node(IntRect(250, 150, 500, 260), text = "13987654321"),
            )

        val regions = PrivacyRedactor.regions(nodes, 1000, 1000)

        assertEquals(1, regions.size)
        assertEquals(IntRect(100, 100, 500, 260), regions.single().bounds)
    }

    @Test
    fun stillRedactsLargeNodes() {
        // 控件再大也要遮盖：漏遮会把个人信息发给模型。
        val nodes = listOf(node(IntRect(0, 0, 1000, 600), text = "13812345678"))

        val regions = PrivacyRedactor.regions(nodes, 1000, 1000)

        assertEquals(1, regions.size)
        assertEquals(IntRect(0, 0, 1000, 600), regions.single().bounds)
    }

    @Test
    fun ignoresDegenerateStageSize() {
        assertTrue(PrivacyRedactor.regions(listOf(node(IntRect(0, 0, 10, 10), text = "13812345678")), 0, 100).isEmpty())
    }

    @Test
    fun redactsNodesWhoseNumberWasAlreadyReplacedByTheDeviceLayer() {
        // 设备层读控件时已把长号码换成占位标记，原始数字看不到，但截图上仍然显示着。
        val nodes =
            listOf(
                node(IntRect(100, 100, 400, 160), text = "身份证 ${PrivacyRedactor.PRE_REDACTED}"),
                node(IntRect(100, 200, 400, 260), text = "姓名 张三"),
            )

        val regions = PrivacyRedactor.regions(nodes, 1000, 1000)

        assertEquals(1, regions.size)
        assertEquals(IntRect(100, 100, 400, 160), regions.single().bounds)
    }

    @Test
    fun mapsControlPositionOntoAScaledDownScreenshot() {
        // 归一化 500–750 对应截图宽 540 上的 270–405，200–300 对应高 1200 上的 240–360。
        val region = RedactionRegion(IntRect(500, 200, 750, 300), SensitiveKind.PHONE)

        assertEquals(IntRect(270, 240, 405, 360), region.pixels(540, 1200))
    }

    @Test
    fun mapsControlPositionOntoFullResolutionScreenshot() {
        val region = RedactionRegion(IntRect(500, 250, 750, 375), SensitiveKind.PHONE)

        assertEquals(IntRect(540, 300, 810, 450), region.pixels(1080, 1200))
    }

    @Test
    fun pixelMappingCoversWholeImageAtTheExtremes() {
        val whole = RedactionRegion(IntRect(0, 0, 1000, 1000), SensitiveKind.PASSWORD)

        assertEquals(IntRect(0, 0, 720, 1600), whole.pixels(720, 1600))
    }

    @Test
    fun controlPositionSurvivesTheWholePipeline() {
        // 控件在 1080×2400 的屏幕上位于 (108,240)–(324,360)，截图随后缩到长边 1280（即 576×1280）。
        val screen = node(IntRect(108, 240, 324, 360), text = "13812345678")
        val region = PrivacyRedactor.regions(listOf(screen), 1080, 2400).single()
        val pixels = region.pixels(576, 1280)

        assertEquals(IntRect(57, 128, 172, 192), pixels)
        // 控件缩放后位于 x 57.6–172.8，中心约 115；遮盖区域的中心应与它相差不超过 1 像素。
        val centerX = (pixels.left + pixels.right) / 2
        val centerY = (pixels.top + pixels.bottom) / 2
        assertTrue(kotlin.math.abs(centerX - 115) <= 1 && kotlin.math.abs(centerY - 160) <= 1)
    }

    private fun node(
        bounds: IntRect,
        text: String? = null,
        visible: Boolean = true,
        password: Boolean = false,
    ): RawNode =
        RawNode(
            nodePath = listOf(bounds.left),
            bounds = bounds,
            text = text,
            visible = visible,
            password = password,
        )
}
