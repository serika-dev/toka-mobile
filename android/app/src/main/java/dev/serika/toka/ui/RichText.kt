package dev.serika.toka.ui

import dev.serika.toka.data.findVideo
import dev.serika.toka.data.emojiOnly
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em
import coil3.compose.AsyncImage
import dev.serika.toka.data.CustomEmoji
import dev.serika.toka.data.EMOJI_TOKEN

private val URL = Regex("https?://[^\\s<>\"]+[^\\s<>\".,:;!?'\")\\]]", RegexOption.IGNORE_CASE)

// Same rules as the website's RichText.tsx: emoji, links, @people, #tags, **bold**, ~~strike~~, *italic*.
private val TOKEN = Regex(
    EMOJI_TOKEN.pattern + "|(" + URL.pattern + ")|(?<![\\w@#&])([@#])([A-Za-z0-9_]{1,50})|\\*\\*([^*\\n]+?)\\*\\*|~~([^~\\n]+?)~~|(?<![*\\w])\\*([^*\\n]+?)\\*(?![*\\w])",
    RegexOption.IGNORE_CASE,
)

private fun AnnotatedString.Builder.picture(emoji: CustomEmoji, inline: MutableMap<String, InlineTextContent>) {
    inline.getOrPut(emoji.id) {
        InlineTextContent(Placeholder(1.45.em, 1.35.em, PlaceholderVerticalAlign.TextCenter)) {
            AsyncImage(emoji.url, ":${emoji.name}:", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
    appendInlineContent(emoji.id, ":${emoji.name}:")
}

private fun AnnotatedString.Builder.rich(text: String, emojis: List<CustomEmoji>, link: Color, nav: Nav, inline: MutableMap<String, InlineTextContent>) {
    val styles = TextLinkStyles(SpanStyle(color = link))
    var last = 0
    for (m in TOKEN.findAll(text)) {
        append(text, last, m.range.first)
        last = m.range.last + 1
        val g = m.groups
        when {
            g[2] != null -> {
                val emoji = emojis.find { it.id.equals(g[2]!!.value, true) }
                if (emoji == null) append(":${g[1]!!.value}:") else picture(emoji, inline)
            }
            g[3] != null -> {
                val url = g[3]!!.value
                val shown = url.replace(Regex("^https?://(www\\.)?", RegexOption.IGNORE_CASE), "").let { if (it.length > 42) it.take(40) + "…" else it }
                pushLink(LinkAnnotation.Clickable("url", styles) { nav.link(url) })
                append(shown)
                pop()
            }
            g[4] != null -> {
                val word = g[5]!!.value
                val at = g[4]!!.value == "@"
                pushLink(LinkAnnotation.Clickable("tag", styles) { if (at) nav.profile(word) else nav.search("#$word") })
                append(m.value)
                pop()
            }
            else -> {
                val style = when {
                    g[6] != null -> SpanStyle(fontWeight = FontWeight(600))
                    g[7] != null -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                    else -> SpanStyle(fontStyle = FontStyle.Italic)
                }
                pushStyle(style)
                rich((g[6] ?: g[7] ?: g[8])!!.value, emojis, link, nav, inline)
                pop()
            }
        }
    }
    append(text, last, text.length)
}

@Composable
fun RichText(
    content: String,
    modifier: Modifier = Modifier,
    emojis: List<CustomEmoji> = emptyList(),
    style: TextStyle = T.body,
    color: Color = Color.Unspecified,
    link: Color = C.accentBright,
    maxLines: Int = Int.MAX_VALUE,
) {
    val nav = LocalNav.current
    // Nothing but emojis: big ones.
    val alone = remember(content) { emojiOnly(content) }
    val type = if (alone == 0) style else style.copy(fontSize = (if (alone <= 3) 40 else 28).sp, lineHeight = (if (alone <= 3) 54 else 40).sp)
    val (text, inline) = remember(content, emojis, link) {
        val inline = HashMap<String, InlineTextContent>()
        buildAnnotatedString { rich(content, emojis, link, nav, inline) } to inline
    }
    Text(text, modifier, color, style = type, inlineContent = inline, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** Links that show as a picture under the post instead of as text (same hosts as the website). */
private val MEDIA_HOST = Regex("^(?:[a-z0-9-]+\\.)*(?:ado\\.wtf|ado\\.ink|serika\\.dev|serika\\.chat)$|^cdn\\.serika\\.art$|^f003\\.backblazeb2\\.com$|^(?:media\\d{0,2}|c)\\.tenor\\.com$|^(?:media\\d{0,2}|i)\\.giphy\\.com$")
private val IMAGE = Regex("\\.(gif|png|jpe?g|webp|avif)$", RegexOption.IGNORE_CASE)

fun linkedImages(content: String): List<String> {
    if ("http" !in content) return emptyList()
    return URL.findAll(content).map { it.value.replaceFirst(Regex("^http://"), "https://") }.filter { url ->
        val rest = url.removePrefix("https://")
        MEDIA_HOST.matches(rest.substringBefore('/').lowercase()) && IMAGE.containsMatchIn(rest.substringBefore('?').substringBefore('#'))
    }.distinct().take(4).toList()
}

/** The text without those links, when showing the picture makes them redundant. */
fun withoutLinks(content: String, urls: List<String>): String =
    if (urls.isEmpty()) content else URL.replace(content) { if (it.value.replaceFirst(Regex("^http://"), "https://") in urls) "" else it.value }.trim()

/** A post that ends in the link of the video under it doesn't need to show the link too. */
fun withoutVideoLink(content: String): String {
    val last = URL.findAll(content).lastOrNull()?.takeIf { content.substring(it.range.last + 1).isBlank() } ?: return content
    return if (findVideo(content)?.let { it == dev.serika.toka.data.parseVideo(last.value) } == true) content.take(last.range.first).trimEnd() else content
}

/** One line of text with its emojis: excerpts, where links and mentions aren't pressed. */
@Composable
fun EmojiLine(content: String, emojis: List<CustomEmoji>, modifier: Modifier = Modifier, style: TextStyle = T.body, color: Color = Color.Unspecified, maxLines: Int = 1) {
    val (text, inline) = remember(content, emojis) {
        val inline = HashMap<String, InlineTextContent>()
        buildAnnotatedString {
            var last = 0
            for (m in EMOJI_TOKEN.findAll(content)) {
                append(content, last, m.range.first)
                last = m.range.last + 1
                val emoji = emojis.find { it.id.equals(m.groupValues[2], true) }
                if (emoji == null) append(":${m.groupValues[1]}:") else picture(emoji, inline)
            }
            append(content, last, content.length)
        } to inline
    }
    Text(text, modifier, color, style = style, inlineContent = inline, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}
