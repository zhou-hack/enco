package xyz.her3.enco.ui.campus

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import xyz.her3.enco.core.campus.CampusCard
import xyz.her3.enco.core.campus.CampusCardContent

internal data class CampusCardPalette(
    val surface: Color,
    val ink: Color,
    val outline: Color,
) {
    val tint: Color get() = ink.copy(alpha = .12f)
}

private fun lightPalette(
    surface: Color,
    ink: Color,
): CampusCardPalette = CampusCardPalette(surface, ink, ink.copy(alpha = .19f).compositeOver(surface))

private fun darkPalette(
    surface: Color,
    ink: Color,
): CampusCardPalette = CampusCardPalette(surface, ink, Color.Black.copy(alpha = .31f).compositeOver(surface))

internal enum class CampusCardTone(
    private val light: CampusCardPalette,
    private val dark: CampusCardPalette,
) {
    SCHEDULE(
        lightPalette(Color(0xFFFFF1D7), Color(0xFF784700)),
        darkPalette(Color(0xFF3D3021), Color(0xFFFFD18A)),
    ),
    INBOX(
        lightPalette(Color(0xFFF1E8FA), Color(0xFF653991)),
        darkPalette(Color(0xFF342843), Color(0xFFDBC2FF)),
    ),
    TASK(
        lightPalette(Color(0xFFDFF3EC), Color(0xFF176454)),
        darkPalette(Color(0xFF1F3B36), Color(0xFF9DE3CD)),
    ),
    COURSE(
        lightPalette(Color(0xFFE2EEFF), Color(0xFF284F91)),
        darkPalette(Color(0xFF24364F), Color(0xFFB6D2FF)),
    ),
    DATA(
        lightPalette(Color(0xFFE9E8FF), Color(0xFF4B438F)),
        darkPalette(Color(0xFF30304D), Color(0xFFCDCBFF)),
    ),
    TIMELINE(
        lightPalette(Color(0xFFFBE3E2), Color(0xFF8E3D49)),
        darkPalette(Color(0xFF482C32), Color(0xFFFFBCC5)),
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
            is CampusCardContent.Parcel -> CampusCardTone.INBOX
            is CampusCardContent.Timeline -> CampusCardTone.TIMELINE
            null -> if (date == null) CampusCardTone.INBOX else CampusCardTone.TASK
        }
