package dev.serika.toka.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntOffset
import coil3.compose.AsyncImage
import dev.serika.toka.R
import dev.serika.toka.data.DRAFT_LINKS
import dev.serika.toka.data.EmojiDrafts
import dev.serika.toka.data.isDraftEmoji
import kotlin.math.roundToInt

/** One empty glyph, 1.35em wide (scripts/make-emoji-font.py). */
private val space = FontFamily(Font(R.font.emoji_space))

/** Shows every emoji character as that empty glyph, and mentions, tags and links in colour. Same length, so the cursor needs no translating. */
private val gaps = VisualTransformation { text ->
    if (text.none { it.isDraftEmoji || it == '@' || it == '#' || it == ':' }) TransformedText(text, OffsetMapping.Identity) else TransformedText(
        buildAnnotatedString {
            append(text.map { if (it.isDraftEmoji) '\uE000' else it }.joinToString(""))
            text.forEachIndexed { i, c -> if (c.isDraftEmoji) addStyle(SpanStyle(fontFamily = space), i, i + 1) }
            for (m in DRAFT_LINKS.findAll(text)) addStyle(SpanStyle(color = C.accentBright), m.range.first, m.range.last + 1)
        },
        OffsetMapping.Identity,
    )
}

/** Keeps a draft while the app is away, with its emojis by name: their characters only mean something while it runs. */
fun draftSaver(drafts: EmojiDrafts) = Saver<TextFieldValue, String>({ drafts.toText(it.text) }, { t -> drafts.toDraft(t).let { TextFieldValue(it, TextRange(it.length)) } })

/** Puts text (an emoji, say) where the cursor is. */
fun TextFieldValue.insert(s: String) = TextFieldValue(text.replaceRange(selection.min, selection.max, s), TextRange(selection.min + s.length))

/**
 * A text field that shows SerikaCord emojis as pictures while you write. Each is
 * one character, so the keyboard, cursor and backspace treat it like any letter.
 */
@Composable
fun EmojiField(
    value: TextFieldValue,
    onValue: (TextFieldValue) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    style: TextStyle = T.body,
    frame: @Composable (@Composable () -> Unit) -> Unit = { it() },
) {
    val store = LocalStore.current
    val density = LocalDensity.current
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }

    fun change(v: TextFieldValue) {
        if (':' !in v.text) return onValue(v)
        store.scopeEmojis()
        val next = store.drafts.toDraft(v.text)
        onValue(if (next == v.text) v else TextFieldValue(next, TextRange(store.drafts.toDraft(v.text.take(v.selection.end)).length)))
    }
    // Names typed before the emojis were there.
    LaunchedEffect(store.emojiGroups) { if (':' in value.text) change(value) }

    BasicTextField(
        value, ::change, modifier, textStyle = style, cursorBrush = SolidColor(C.accentBright), visualTransformation = gaps, onTextLayout = { layout = it },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        decorationBox = { inner ->
            frame {
                Box {
                    if (value.text.isEmpty()) Placeholder(placeholder, style)
                    inner()
                    val l = layout
                    if (l != null && l.layoutInput.text.length == value.text.length) value.text.forEachIndexed { i, c ->
                        val emoji = if (c.isDraftEmoji) store.drafts.emoji(c) else null
                        if (emoji != null) {
                            val at = l.getBoundingBox(i)
                            val side = with(density) { style.fontSize.toPx() * 1.3f }
                            AsyncImage(
                                emoji.url, emoji.name,
                                Modifier.offset { IntOffset((at.left + (at.width - side) / 2).roundToInt(), (at.center.y - side / 2).roundToInt()) }.size(with(density) { side.toDp() }),
                                contentScale = ContentScale.Fit,
                            )
                        }
                    }
                }
            }
        },
    )
}
