package dev.serika.toka.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

val EMOJI_TOKEN = Regex("<a?:([A-Za-z0-9_-]{1,32}):([0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}|\\d{15,21})>")

/** SerikaCord emoji as `:name:`, for places that only show text. */
fun plain(text: String): String = if (':' in text) EMOJI_TOKEN.replace(text) { ":${it.groupValues[1]}:" } else text

const val MAX_POST = 280

/** Length as people see it: every emoji counts once. */
fun visibleLength(text: String): Int = EMOJI_TOKEN.replace(text, "*").let { it.codePointCount(0, it.length) }

/** A `:name:`. A token that's there already (pasted, say) is matched too, without a name, so it stays as it is. */
private val ALIAS = Regex("<a?:[\\w-]{1,32}:[\\da-fA-F-]{15,36}>|:([A-Za-z0-9_-]{1,32}(?:~\\d+)?):")

/** The characters that stand for emojis in a draft. */
private const val FIRST_CHAR = 0xE000
private const val LAST_CHAR = 0xEFFF
val Char.isDraftEmoji get() = code in FIRST_CHAR..LAST_CHAR

/**
 * SerikaCord emojis while you write. Each one in a draft is a single private-use
 * character: [dev.serika.toka.ui.EmojiField] leaves a gap for it and draws the
 * picture there. It can also be typed as `:name:`, and becomes SerikaCord's token
 * when it's sent. As on the website, src/lib/cord-emojis.ts.
 */
class EmojiDrafts {
    private val byAlias = HashMap<String, CustomEmoji>()
    private val aliasById = HashMap<String, String>()
    private val byChar = ArrayList<CustomEmoji>()
    private val charById = HashMap<String, Char>()

    fun learn(groups: List<EmojiGroup>) {
        for (g in groups) g.emojis.forEach(::alias)
    }

    /** `name`, or `name~1` when another emoji already has that name. */
    fun alias(emoji: CustomEmoji): String = aliasById.getOrPut(emoji.id) {
        var name = emoji.name
        var n = 1
        while (name in byAlias) name = "${emoji.name}~${n++}"
        byAlias[name] = emoji
        name
    }

    /** What stands for this emoji in a draft. */
    fun char(emoji: CustomEmoji): String {
        alias(emoji)
        charById[emoji.id]?.let { return it.toString() }
        if (FIRST_CHAR + byChar.size > LAST_CHAR) return ":${alias(emoji)}:"
        val c = (FIRST_CHAR + byChar.size).toChar()
        byChar += emoji
        charById[emoji.id] = c
        return c.toString()
    }

    fun emoji(c: Char): CustomEmoji? = byChar.getOrNull(c.code - FIRST_CHAR)

    /** Text as typed or pasted, with every known `:name:` as its emoji. */
    fun toDraft(text: String): String = swap(text, ::char)

    /** A draft with its emojis as `:name:`, for the clipboard and for keeping it while the app is closed. */
    fun toText(draft: String): String = if (draft.none { it.isDraftEmoji }) draft else buildString { for (c in draft) if (c.isDraftEmoji) emoji(c)?.let { append(":${alias(it)}:") } else append(c) }

    /** A draft as it's sent. */
    fun toTokens(draft: String): String {
        val text = swap(draft) { it.token }
        return if (text.none { it.isDraftEmoji }) text else buildString { for (c in text) if (c.isDraftEmoji) emoji(c)?.let { append(it.token) } else append(c) }
    }

    /** Something that was sent, back as a draft. `own`: the emojis that came with it. */
    fun fromTokens(content: String, own: List<CustomEmoji>): String =
        EMOJI_TOKEN.replace(content) { m -> own.find { it.id == m.groupValues[2] }?.let(::char) ?: ":${m.groupValues[1]}:" }

    private inline fun swap(text: String, by: (CustomEmoji) -> String): String {
        if (byAlias.isEmpty() || ':' !in text) return text
        val out = StringBuilder()
        var from = 0
        var last = 0
        while (true) {
            val m = ALIAS.find(text, from) ?: break
            if (m.groupValues[1].isEmpty()) {
                from = m.range.last + 1
                continue
            }
            val emoji = byAlias[m.groupValues[1]]
            // "10:30:45" is a time, even if some server has an emoji called 30.
            val number = m.groupValues[1].all(Char::isDigit) &&
                (text.getOrNull(m.range.first - 1)?.isDigit() == true || text.getOrNull(m.range.last + 1)?.isDigit() == true)
            if (emoji == null || number) {
                from = m.range.first + 1 // the closing colon may open the next one
                continue
            }
            out.append(text, last, m.range.first).append(by(emoji))
            last = m.range.last + 1
            from = last
        }
        return out.append(text, last, text.length).toString()
    }
}

/** How many emojis a text is made of when it's nothing else (up to 12), or 0. Those are shown big. */
fun emojiOnly(text: String): Int {
    if (text.length > 1_200) return 0
    val custom = EMOJI_TOKEN.findAll(text).count()
    val rest = EMOJI_TOKEN.replace(text, "").filterNot(Char::isWhitespace)
    if (rest.isEmpty()) return if (custom <= 12) custom else 0
    if (rest.length > 80) return 0
    var n = 0
    var i = 0
    var joined = false
    while (i < rest.length) {
        val c = rest.codePointAt(i)
        i += Character.charCount(c)
        when {
            c == 0x200D -> joined = true
            c == 0xFE0F || c in 0x1F3FB..0x1F3FF -> Unit
            c in 0x1F1E6..0x1F1FF -> { n++; if (i < rest.length && rest.codePointAt(i) in 0x1F1E6..0x1F1FF) i += 2 }
            c in 0x1F000..0x1FAFF || c in 0x2600..0x27BF || c in 0x2B00..0x2BFF || c in 0x2300..0x23FF -> { if (!joined) n++; joined = false }
            else -> return 0
        }
    }
    return if (custom + n <= 12) custom + n else 0
}

/** "now", "4m", "3h", "2d", then a date. */
fun shortTime(iso: String, now: Long = System.currentTimeMillis()): String {
    val at = parseTime(iso)
    val s = ((now - at) / 1000).coerceAtLeast(0)
    return when {
        s < 45 -> "now"
        s < 3600 -> "${s / 60}m"
        s < 86400 -> "${s / 3600}h"
        s < 7 * 86400 -> "${s / 86400}d"
        else -> {
            val zone = ZoneId.systemDefault()
            val date = Instant.ofEpochMilli(at).atZone(zone)
            val sameYear = date.year == Instant.ofEpochMilli(now).atZone(zone).year
            DateTimeFormatter.ofPattern(if (sameYear) "d MMM" else "d MMM yyyy", Locale.getDefault()).format(date)
        }
    }
}

fun fullTime(iso: String): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(parseTime(iso)))

fun clock(iso: String): String = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(parseTime(iso)))

fun monthYear(iso: String): String = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(parseTime(iso)))

fun compact(n: Int): String = when {
    n < 1000 -> "$n"
    n < 1_000_000 -> trim(n / 1000.0) + "K"
    else -> trim(n / 1_000_000.0) + "M"
}

private fun trim(v: Double): String {
    val cut = (v * 10).toInt() / 10.0
    return if (v >= 100 || cut == cut.toInt().toDouble()) "${cut.toInt()}" else "$cut"
}

fun timeLeft(iso: String, now: Long = System.currentTimeMillis()): String {
    val m = ((parseTime(iso) - now) / 60_000).coerceAtLeast(0)
    return when {
        m < 1 -> "ending now"
        m < 60 -> "${m}m left"
        m < 1440 -> "${m / 60}h left"
        else -> "${m / 1440}d left"
    }
}

private val SERIKA_GIF = Regex("^https://cdn\\.ado\\.wtf/gifs/([\\w-]{1,64})/([\\w-]{1,64})\\.gif$")

/** The small video Serika GIFs keeps next to each of its GIFs. */
fun gifVideo(url: String): String? = if (SERIKA_GIF.matches(url)) url.removeSuffix(".gif") + ".mp4" else null

/** The still first frame Serika GIFs keeps next to each of its GIFs. */
fun gifStill(url: String): String? = SERIKA_GIF.find(url)?.let { "https://cdn.ado.wtf/thumbnails/${it.groupValues[1]}/${it.groupValues[2]}.webp" }

private val MENTIONING = Regex("(?:^|\\s)@([a-zA-Z0-9_]{1,30})$")

/** The name being typed after an @ at the cursor, and where that @ is. */
fun mentionAt(text: String, cursor: Int): Pair<Int, String>? =
    MENTIONING.find(text.take(cursor))?.let { m -> m.groups[1]!!.let { it.range.first - 1 to it.value } }

/** Best guesses first: names that start with it, @serika before others, and nobody twice. */
fun rankMentions(found: List<SearchUser>, typed: String): List<SearchUser> =
    found.distinctBy { it.id }.sortedByDescending { (if (it.username.startsWith(typed, true)) 2 else 0) + (if (it.isAssistant) 1 else 0) }.take(6)

/** What's shown in colour in a draft: mentions, hashtags and links. */
val DRAFT_LINKS = Regex("(?<![\\w@#/])[@#][A-Za-z0-9_]{1,32}|https?://\\S+")
