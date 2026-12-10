package xyz.her3.enco.core.api

import kotlinx.serialization.Serializable

@Serializable
data class Screenshot(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val mimeType: String = "image/png",
    /** 发给模型之前，在这张截图上遮盖的敏感内容处数。 */
    val redactedCount: Int = 0,
    /**
     * 这份截图上被遮盖的区域，坐标是 0–1000 的归一化坐标。
     * 同一个画面被重复观察时区域相同，用来避免重复计数。
     */
    val redactedRegions: List<IntRect> = emptyList(),
)
