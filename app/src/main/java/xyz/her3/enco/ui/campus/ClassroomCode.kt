package xyz.her3.enco.ui.campus

import java.text.Normalizer
import java.util.Locale

private val classroomLabel = Regex("([A-Z][北南东西]?[1-9][0-9]{2})[\\p{sc=Han}.·]*(?:\\(本部教学楼\\))?")

internal fun classroomCode(value: String): String? = classroomLabel.matchEntire(classroomKey(value))?.groupValues?.get(1)

internal fun classroomKey(value: String): String =
    Normalizer
        .normalize(value, Normalizer.Form.NFKC)
        .uppercase(Locale.ROOT)
        .filterNot { it.isWhitespace() || it in "-‐‑–—−_" }
