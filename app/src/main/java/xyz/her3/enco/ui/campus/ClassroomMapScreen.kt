package xyz.her3.enco.ui.campus

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import xyz.her3.enco.R
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.chat.ChatIconButton
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
internal fun ClassroomMapScreen(
    title: String,
    course: CampusCardContent.Course,
    onBack: () -> Unit,
    onDetails: () -> Unit,
) {
    val room = classroomCode(course.room) ?: course.room.trim()
    val day =
        if (course.date != null) {
            LocalDate.parse(course.date).format(DateTimeFormatter.ofPattern(stringResource(R.string.campus_card_date_format)))
        } else {
            stringArrayResource(R.array.campus_days).getOrNull(course.weekday - 1).orEmpty()
        }
    val time =
        when {
            course.start.isBlank() -> stringResource(R.string.schedule_period_unset)
            course.end.isBlank() -> stringResource(R.string.campus_course_banner_starts, course.start)
            else -> stringResource(R.string.schedule_clock_range, course.start, course.end)
        }
    val url =
        Uri
            .parse("https://$MAP_HOST/classroom/index.html")
            .buildUpon()
            .appendQueryParameter("room", room)
            .appendQueryParameter("school", stringResource(R.string.campus_gate_name))
            .appendQueryParameter("motto", stringResource(R.string.campus_gate_motto))
            .build()
            .toString()
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ChatIconButton(ControlSymbol.BACK, R.string.schedule_location_back, floating = false, onClick = onBack)
            CourseBanner(
                title = title,
                information = listOf(day, time, room).filter(String::isNotBlank).joinToString(" · "),
                openLabel = stringResource(R.string.schedule_location_details),
                modifier = Modifier.weight(1f),
                onClick = onDetails,
            )
        }
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webViewClient = ClassroomWebClient(context.applicationContext)
                    loadUrl(url)
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            update = { view -> if (view.url != url && view.originalUrl != url) view.loadUrl(url) },
            onRelease = { view ->
                view.stopLoading()
                view.destroy()
            },
        )
    }
}

private const val MAP_HOST = "enco-map.invalid"

private class ClassroomWebClient(
    private val context: Context,
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean = true

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest,
    ): WebResourceResponse {
        val url = request.url
        if (url.scheme == "https" && url.host == MAP_HOST && request.method == "GET") {
            when (url.path) {
                "/classroom/index.html" -> return asset("classroom/index.html", "text/html")
                "/classroom/map.css" -> return asset("classroom/map.css", "text/css")
                "/classroom/map.js" -> return asset("classroom/map.js", "text/javascript")
                "/classroom/ground.jpg" -> return asset("classroom/ground.jpg", "image/jpeg")
                "/classroom/ground-sat.jpg" -> return asset("classroom/ground-sat.jpg", "image/jpeg")
                "/classroom-map.json" -> return asset("classroom-map.json", "application/json")
            }
        }
        return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(byteArrayOf()))
    }

    private fun asset(
        path: String,
        mime: String,
    ): WebResourceResponse = WebResourceResponse(mime, "UTF-8", context.assets.open(path))
}
