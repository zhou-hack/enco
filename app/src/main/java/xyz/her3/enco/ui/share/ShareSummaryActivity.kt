package xyz.her3.enco.ui.share

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import xyz.her3.enco.R
import xyz.her3.enco.core.agent.SharedContentSummarizer
import xyz.her3.enco.device.share.SharedFile
import xyz.her3.enco.device.share.SharedInput
import xyz.her3.enco.ui.ControlSymbol
import xyz.her3.enco.ui.PreviewAction
import xyz.her3.enco.ui.PreviewPanel
import xyz.her3.enco.ui.theme.EncoText
import xyz.her3.enco.ui.theme.EncoTheme

class ShareSummaryActivity : ComponentActivity() {
    private val summary by viewModels<ShareSummaryViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        summary.startIfNeeded(intent.shareRequest())
        enableEdgeToEdge()
        setContent {
            EncoTheme {
                val state by summary.state.collectAsState()
                Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier.matchParentSize().pointerInput(Unit) {
                            detectTapGestures(onTap = { finish() })
                        },
                    )
                    Box(
                        Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp, vertical = 12.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        PreviewPanel(
                            R.string.share_summary_title,
                            ControlSymbol.PLAN,
                            Modifier.widthIn(max = 440.dp).fillMaxWidth().heightIn(max = 420.dp),
                        ) {
                            when (val current = state) {
                                ShareSummaryState.Loading -> {
                                    EncoText(stringResource(R.string.share_summary_working))
                                }

                                is ShareSummaryState.Notice -> {
                                    EncoText(stringResource(current.message))
                                }

                                is ShareSummaryState.Ready -> {
                                    EncoText(current.summary.title, size = 20.sp, weight = FontWeight.Bold)
                                    current.summary.points.forEachIndexed { index, point ->
                                        EncoText(stringResource(R.string.share_summary_point, index + 1, point), size = 14.sp)
                                    }
                                    if (current.partial) EncoText(stringResource(R.string.share_summary_partial), size = 13.sp)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                PreviewAction(
                                    if (state ==
                                        ShareSummaryState.Loading
                                    ) {
                                        R.string.schedule_cancel
                                    } else {
                                        R.string.screenshot_schedule_close
                                    },
                                    onClick = ::finish,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        summary.start(intent.shareRequest())
    }

    private fun Intent.shareRequest(): ShareRequest? {
        val attachment =
            when (action) {
                Intent.ACTION_VIEW -> {
                    data
                }

                Intent.ACTION_SEND -> {
                    IntentCompat.getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java)
                        ?: clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                }

                else -> {
                    null
                }
            }
        if (attachment != null) return ShareRequest.File(SharedFile(attachment, type))
        if (action != Intent.ACTION_SEND || type !in setOf("text/plain", "text/html")) return null
        val text =
            (getCharSequenceExtra(Intent.EXTRA_TEXT) ?: clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text)
                ?.take(SharedContentSummarizer.BODY_LIMIT)
                ?.toString()
                .orEmpty()
        val html =
            getStringExtra(Intent.EXTRA_HTML_TEXT)
                ?.take(120_000)
                .orEmpty()
                .ifBlank { if (type == "text/html" && text.trimStart().startsWith('<')) text else "" }
        if (text.isBlank() && html.isBlank()) return null
        return ShareRequest.Text(SharedInput(getStringExtra(Intent.EXTRA_SUBJECT)?.take(200).orEmpty(), text, html))
    }
}
