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
)
