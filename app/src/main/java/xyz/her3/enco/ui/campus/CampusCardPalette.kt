package xyz.her3.enco.ui.campus

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardContent

internal data class CampusCardPalette(
    val surface: Color,
    val ink: Color,
) {
    val tint: Color get() = ink.copy(alpha = .12f)
}

internal enum class CampusCardTone(
    private val light: CampusCardPalette,
    private val dark: CampusCardPalette,
) {
    SCHEDULE(
        CampusCardPalette(Color(0xFFFFF1D7), Color(0xFF784700)),
        CampusCardPalette(Color(0xFF3D3021), Color(0xFFFFD18A)),
    ),
    INBOX(
        CampusCardPalette(Color(0xFFF1E8FA), Color(0xFF653991)),
        CampusCardPalette(Color(0xFF342843), Color(0xFFDBC2FF)),
    ),
    TASK(
        CampusCardPalette(Color(0xFFDFF3EC), Color(0xFF176454)),
        CampusCardPalette(Color(0xFF1F3B36), Color(0xFF9DE3CD)),
    ),
    COURSE(
        CampusCardPalette(Color(0xFFE2EEFF), Color(0xFF284F91)),
        CampusCardPalette(Color(0xFF24364F), Color(0xFFB6D2FF)),
    ),
    DATA(
        CampusCardPalette(Color(0xFFE9E8FF), Color(0xFF4B438F)),
        CampusCardPalette(Color(0xFF30304D), Color(0xFFCDCBFF)),
    ),
    TIMELINE(
        CampusCardPalette(Color(0xFFFBE3E2), Color(0xFF8E3D49)),
        CampusCardPalette(Color(0xFF482C32), Color(0xFFFFBCC5)),
    ),
    ;

    @Composable
    fun palette(): CampusCardPalette = if (isSystemInDarkTheme()) dark else light
}

internal val CampusCard.tone: CampusCardTone
    get() =
        when (content) {
            CampusCardContent.Countdown, is CampusCardContent.CalendarEvent -> CampusCardTone.SCHEDULE
            is CampusCardContent.Checklist, is CampusCardContent.Goal -> CampusCardTone.TASK
            is CampusCardContent.Comparison, is CampusCardContent.BarChart -> CampusCardTone.DATA
            is CampusCardContent.Course -> CampusCardTone.COURSE
            is CampusCardContent.Timeline -> CampusCardTone.TIMELINE
            null -> if (date == null) CampusCardTone.INBOX else CampusCardTone.TASK
        }
