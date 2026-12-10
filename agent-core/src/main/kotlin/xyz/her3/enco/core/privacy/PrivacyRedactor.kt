package xyz.her3.enco.core.privacy

import xyz.her3.enco.core.api.IntRect
import xyz.her3.enco.core.api.RawNode

/** 敏感内容的种类。 */
enum class SensitiveKind {
    PHONE,
    ID_NUMBER,
    VERIFICATION_CODE,
    PASSWORD,
}

/** 一段文字里的一处敏感内容。[range] 是在原文字里的下标区间。 */
data class SensitiveMatch(
    val kind: SensitiveKind,
    val range: IntRange,
)

/** 文字脱敏的结果。 */
data class RedactedText(
    val text: String,
    val matches: List<SensitiveMatch>,
)

/**
 * 需要在截图上遮盖的矩形。坐标是 0–1000 的归一化坐标，和截图的分辨率无关。
 */
data class RedactionRegion(
    val bounds: IntRect,
    val kind: SensitiveKind,
) {
    /**
     * 把归一化坐标换算成某张截图上的像素矩形。
     *
     * 截图可能已经缩小过，但归一化坐标和分辨率无关，所以直接按截图的宽高放大。
     */
    fun pixels(
        imageWidth: Int,
        imageHeight: Int,
    ): IntRect =
        IntRect(
            left = (bounds.left * imageWidth / 1000f).toInt().coerceIn(0, imageWidth),
            top = (bounds.top * imageHeight / 1000f).toInt().coerceIn(0, imageHeight),
            right = (bounds.right * imageWidth / 1000f).toInt().coerceIn(0, imageWidth),
            bottom = (bounds.bottom * imageHeight / 1000f).toInt().coerceIn(0, imageHeight),
        )
}

/**
 * 发给模型之前的本地脱敏。只靠规则，不调用模型，不联网。
 *
 * 只处理格式明确的字段：手机号、身份证号、银行卡号、验证码和密码框。
 * 姓名不处理，因为规则分不清人名和普通词语，误遮会让课表、通知识别不出结果。
 */
object PrivacyRedactor {
    /** 替换后的占位文字。 */
    const val MASK = "〔已隐藏〕"

    /**
     * 设备层在读控件时已经替换过长号码的标记。读到这个标记说明控件原本含有证件号或卡号，
     * 即使规则已经看不到原始数字，也要遮盖它在截图上的位置。
     */
    const val PRE_REDACTED = "〔号码已隐藏〕"

    // 身份证：18 位，末位可以是 X，允许用空格或短横线分组。
    private val idNumber = Regex("""(?<![\dXx])(?:\d[ -]?){17}[\dXx](?![\dXx])""")

    // 银行卡：16–19 位，允许 4 位一组用空格或短横线分隔。
    private val bankCard = Regex("""(?<!\d)(?:\d{4}[ -]?){3}\d{1,7}(?!\d)""")

    // 大陆手机号：1 开头的 11 位；前后不能再挨着数字，避免把长数字串的一段当成手机号。
    private val phoneNumber = Regex("""(?<!\d)1[3-9]\d{9}(?!\d)""")

    // 独立的 4–8 位数字。前后不能挨着数字、小数点、日期或时间分隔符。
    private val standaloneNumber = Regex("""(?<![\d.\-/:：])\d{4,8}(?![\d.\-/:：])""")

    // 只有附近的文字在说“验证码”时，上面的数字才被当作验证码。
    private val codeContext =
        Regex(
            "验证码|驗證碼|校验码|校驗碼|动态码|動態碼|动态密码|動態密碼|短信码|識別碼|识别码|" +
                "\\b(?:code|otp|pin)\\b",
            RegexOption.IGNORE_CASE,
        )

    /** 这段文字里是否有需要脱敏的内容。 */
    fun isSensitive(text: String): Boolean = findIn(text).isNotEmpty()

    /**
     * 找出一段文字里的敏感内容。
     *
     * [isCode] 为 true 时，把这段文字里的独立数字当作验证码。调用方只在控件本身
     * 带有“验证码”字样时才传 true。
     */
    fun findIn(
        text: String,
        isCode: Boolean = false,
    ): List<SensitiveMatch> {
        if (text.isEmpty()) return emptyList()
        val found = ArrayList<SensitiveMatch>()
        idNumber.findAll(text).forEach { found.add(SensitiveMatch(SensitiveKind.ID_NUMBER, it.range)) }
        bankCard.findAll(text).forEach { found.add(SensitiveMatch(SensitiveKind.ID_NUMBER, it.range)) }
        phoneNumber.findAll(text).forEach { found.add(SensitiveMatch(SensitiveKind.PHONE, it.range)) }
        val codeHints = codeContext.findAll(text).map { it.range }.toList()
        standaloneNumber.findAll(text).forEach { number ->
            if (isCode || codeHints.isNotEmpty()) {
                found.add(SensitiveMatch(SensitiveKind.VERIFICATION_CODE, number.range))
            }
        }
        return found
            .sortedWith(compareBy<SensitiveMatch> { it.range.first }.thenByDescending { it.range.last })
            .fold(ArrayList<SensitiveMatch>()) { kept, match ->
                // 重叠时保留先出现、更长的那个，例如身份证优先于它内部的数字片段。
                if (kept.none { it.range.intersects(match.range) }) {
                    kept.add(match)
                }
                kept
            }
    }

    /** 把一段文字里的敏感内容替换成占位符。 */
    fun redactText(
        text: String,
        isCode: Boolean = false,
    ): RedactedText {
        val matches = findIn(text, isCode)
        if (matches.isEmpty()) return RedactedText(text, emptyList())
        val builder = StringBuilder(text.length + matches.size * MASK.length)
        var cursor = 0
        for (match in matches) {
            builder.append(text, cursor, match.range.first)
            builder.append(MASK)
            cursor = match.range.last + 1
        }
        builder.append(text, cursor, text.length)
        return RedactedText(builder.toString(), matches)
    }

    /**
     * 根据控件树算出截图上要遮盖的矩形。
     *
     * 只遮盖带有敏感文字、并且确实显示在屏幕上的控件。密码框一律遮盖，
     * 即使它的文字没有被读出来。
     */
    fun regions(
        nodes: List<RawNode>,
        stageWidth: Int,
        stageHeight: Int,
    ): List<RedactionRegion> {
        if (stageWidth <= 0 || stageHeight <= 0) return emptyList()
        val regions = ArrayList<RedactionRegion>()
        for (node in nodes) {
            if (!node.visible) continue
            val box = node.bounds
            if (box.right <= box.left || box.bottom <= box.top) continue
            val normalized = normalize(box, stageWidth, stageHeight)
            if (normalized.right <= normalized.left || normalized.bottom <= normalized.top) continue
            if (node.password) {
                regions.add(RedactionRegion(normalized, SensitiveKind.PASSWORD))
                continue
            }
            val sensitive =
                listOfNotNull(node.text, node.contentDescription, node.hintText).any { text ->
                    text.contains(PRE_REDACTED) || findIn(text).isNotEmpty()
                }
            if (!sensitive) continue
            // 命中敏感文字的控件一律遮盖。漏遮会把个人信息原样发给模型，
            // 比多遮一块画面更严重。
            regions.add(RedactionRegion(normalized, SensitiveKind.PHONE))
        }
        return mergeOverlapping(regions)
    }

    private fun normalize(
        box: IntRect,
        stageWidth: Int,
        stageHeight: Int,
    ): IntRect =
        IntRect(
            left = (box.left.coerceIn(0, stageWidth).toLong() * 1000 / stageWidth).toInt(),
            top = (box.top.coerceIn(0, stageHeight).toLong() * 1000 / stageHeight).toInt(),
            right = (box.right.coerceIn(0, stageWidth).toLong() * 1000 / stageWidth).toInt(),
            bottom = (box.bottom.coerceIn(0, stageHeight).toLong() * 1000 / stageHeight).toInt(),
        )

    /** 把互相重叠的矩形合成一个，避免同一处被重复计数。 */
    private fun mergeOverlapping(regions: List<RedactionRegion>): List<RedactionRegion> {
        val merged = ArrayList<RedactionRegion>()
        for (region in regions) {
            val index = merged.indexOfFirst { it.bounds.intersects(region.bounds) }
            if (index < 0) {
                merged.add(region)
            } else {
                val existing = merged[index]
                merged[index] =
                    existing.copy(
                        bounds =
                            IntRect(
                                minOf(existing.bounds.left, region.bounds.left),
                                minOf(existing.bounds.top, region.bounds.top),
                                maxOf(existing.bounds.right, region.bounds.right),
                                maxOf(existing.bounds.bottom, region.bounds.bottom),
                            ),
                    )
            }
        }
        return merged
    }

    private fun IntRect.width(): Int = right - left

    private fun IntRect.height(): Int = bottom - top

    private fun IntRect.intersects(other: IntRect): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    private fun IntRange.intersects(other: IntRange): Boolean = first <= other.last && other.first <= last
}
