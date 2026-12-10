package xyz.her3.enco.core.privacy

import xyz.her3.enco.core.api.IntRect

/**
 * 统计一次手机任务里遮盖了多少处敏感内容。
 *
 * 任务执行时，同一个画面会被观察多次：每一步之前、动作之后为了确认结果还会再观察几次，
 * 虚拟屏为了更新预览画面也会重新截图。每份截图都带着同样的遮盖区域，
 * 直接相加会让同一个手机号被算好几次。
 *
 * 这里把「遮盖区域和上一次计数的观察完全相同」的观察视为同一个画面，不重复计数。
 * 画面变化后区域不同，才会重新计。
 */
class RedactionTally {
    private var lastRegions: List<IntRect>? = null

    /** 一共遮盖的处数。 */
    var total: Int = 0
        private set

    /**
     * 记录一次观察。[regions] 是这份截图上被遮盖的区域，坐标是 0–1000 的归一化坐标。
     *
     * @return 记录之后的累计数；这次的区域和上一次计数的观察相同，或者没有遮盖时，返回 null。
     */
    fun record(regions: List<IntRect>): Int? {
        if (regions.isEmpty()) return null
        if (regions == lastRegions) return null
        lastRegions = regions
        total += regions.size
        return total
    }

    /** 清空，开始一次新的任务。 */
    fun reset() {
        lastRegions = null
        total = 0
    }
}
