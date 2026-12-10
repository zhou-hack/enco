package xyz.her3.enco.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.compose.Markdown
import com.mikepenz.markdown.model.DefaultMarkdownColors
import com.mikepenz.markdown.model.DefaultMarkdownTypography
import com.mikepenz.markdown.model.markdownDimens
import com.mikepenz.markdown.model.markdownPadding

/**
 * 对话消息的正文。电脑的回复常带加粗、列表和代码，按 Markdown 渲染；
 * 配色和字号与普通文字保持一致。
 */
@Composable
internal fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color,
) {
    val colors = LocalEncoColors.current
    val body = TextStyle(color = color, fontSize = 15.sp, lineHeight = 24.sp)
    val inlineCodeColor = if (color == colors.muted) colors.muted else colors.text
    // 代码块用独立的深色底框，和普通正文区分开
    val codeBackground = if (isSystemInDarkTheme()) Color(0xFF15171C) else Color(0xFFF1EFE9)
    Markdown(
        content = remember(text) { keepLineBreaks(text) },
        modifier = modifier,
        colors =
            DefaultMarkdownColors(
                text = color,
                codeBackground = codeBackground,
                inlineCodeBackground = colors.inset,
                highlightText = color,
                highlightBackground = colors.accentTint,
                dividerColor = colors.line,
                tableBackground = colors.inset,
            ),
        dimens = markdownDimens(codeBackgroundCornerSize = 12.dp),
        // 段落之间、列表项之间和代码块周围留出宽松的间距
        padding =
            markdownPadding(
                block = 14.dp,
                list = 6.dp,
                listItemTop = 5.dp,
                listItemBottom = 5.dp,
                codeBlock = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            ),
        typography =
            DefaultMarkdownTypography(
                text = body,
                paragraph = body,
                h1 = body.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp),
                h2 = body.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold, lineHeight = 25.sp),
                h3 = body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp),
                h4 = body.copy(fontWeight = FontWeight.SemiBold),
                h5 = body.copy(fontWeight = FontWeight.SemiBold),
                h6 = body.copy(fontWeight = FontWeight.SemiBold),
                bullet = body,
                ordered = body,
                list = body,
                quote = body.copy(color = inlineCodeColor),
                code = body.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                inlineCode = body.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                table = body,
                textLink = TextLinkStyles(style = SpanStyle(color = colors.accent, fontSize = 15.sp)),
            ),
    )
}

/**
 * 模型的回复常在每项内容后面只换一行。Markdown 的标准规则会把这种单换行合并成同一段，
 * 一列内容就挤到了一行里。这里在段落内的单换行处补上强制换行，让每项各占一行。
 * 代码块里的换行保持原样。
 */
internal fun keepLineBreaks(text: String): String {
    val lines = text.split("\n")
    val result = StringBuilder()
    var inCodeBlock = false
    for (index in lines.indices) {
        val line = lines[index]
        val isFence = line.trimStart().startsWith("```")
        result.append(line)
        if (index < lines.lastIndex) {
            val nextLine = lines[index + 1]
            val paragraphBreak =
                !inCodeBlock && !isFence && line.isNotBlank() && nextLine.isNotBlank() && !nextLine.trimStart().startsWith("```")
            result.append(if (paragraphBreak) "  \n" else "\n")
        }
        if (isFence) inCodeBlock = !inCodeBlock
    }
    return result.toString()
}
