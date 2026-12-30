package dev.serika.toka.data

import androidx.compose.runtime.Immutable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A video link that plays in the app. The same places and rules as the website's src/lib/embeds.ts. */
@Immutable
data class VideoEmbed(val provider: String, val label: String, val id: String, val page: String, val player: String, val thumbnail: String? = null, val vertical: Boolean = false, val live: Boolean = false)

private val LINK = Regex("https?://[^\\s<>\"]+[^\\s<>\".,:;!?'\")\\]]", RegexOption.IGNORE_CASE)
private val YT_ID = Regex("[\\w-]{11}")
private val SERIKA_ID = Regex("[\\w-]{4,64}")
private val NAME = Regex("\\w{3,25}")
private val TWITCH_PAGES = setOf("directory", "videos", "settings", "subscriptions", "inventory", "wallet", "drops", "search", "downloads", "jobs", "p", "turbo", "login", "signup", "friends", "messages", "payments", "prime", "store", "broadcast", "moderator", "u", "team")
private val KICK_PAGES = setOf("browse", "categories", "following", "search", "dashboard", "login", "signup", "video")

/** "90", "1m30s", "1:30" as seconds. */
private fun seconds(raw: String?): Int? {
    val v = raw?.trim()?.lowercase()?.ifEmpty { null } ?: return null
    val total = when {
        v.all(Char::isDigit) -> v.toLongOrNull()
        Regex("(\\d+h)?(\\d+m)?(\\d+s)?").matches(v) -> Regex("(\\d+)([hms])").findAll(v).sumOf { it.groupValues[1].toLong() * when (it.groupValues[2]) { "h" -> 3600L; "m" -> 60L; else -> 1L } }
        Regex("\\d{1,2}(:\\d{1,2}){1,2}").matches(v) -> v.split(':').fold(0L) { a, p -> a * 60 + p.toLong() }
        else -> null
    }
    return total?.takeIf { it in 1 until 7 * 86_400 }?.toInt()
}

fun findVideo(text: String): VideoEmbed? = if ("http" !in text) null else LINK.findAll(text).firstNotNullOfOrNull { parseVideo(it.value) }

/** Players are built from checked ids only, never from the link itself. */
fun parseVideo(link: String): VideoEmbed? {
    val url = link.toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.port !in listOf(80, 443)) return null
    val host = url.host.removePrefix("www.").removePrefix("m.")
    val path = url.pathSegments.filter { it.isNotEmpty() }
    fun part(i: Int) = path.getOrNull(i)
    fun q(name: String) = url.queryParameter(name)
    val site = "toka.serika.dev"
    when (host) {
        "video.serika.dev", "serika.video", "serika.app" -> {
            fun make(id: String, page: String, player: String, short: Boolean = false, live: Boolean = false) =
                VideoEmbed("serika", "Serika Video", id, "https://video.serika.dev/$page", "https://video.serika.dev/embed/$player", if (live) null else "https://f003.backblazeb2.com/file/serika-app-media/thumbnails/$id.jpg", short, live)
            val t = seconds(q("t"))
            val id = part(1)
            if (part(0) == "watch" && id == "live") return part(2)?.takeIf(SERIKA_ID::matches)?.let { make(it, "watch/live/$it", "live/$it", live = true) }
            if ((part(0) == "watch" || part(0) == "embed") && id != null && SERIKA_ID.matches(id)) return make(id, "watch/$id" + (t?.let { "?t=$it" } ?: ""), id + (t?.let { "?t=$it" } ?: ""))
            if (part(0) == "shorts") return q("v")?.takeIf(SERIKA_ID::matches)?.let { make(it, "shorts?v=$it", it, short = true) }
        }
        "youtube.com", "music.youtube.com", "youtu.be", "youtube-nocookie.com" -> {
            val id = when {
                host == "youtu.be" -> part(0)
                part(0) == "watch" -> q("v")
                part(0) in setOf("shorts", "live", "embed", "v") -> part(1)
                else -> null
            }?.takeIf(YT_ID::matches) ?: return null
            val short = part(0) == "shorts"
            val start = seconds(q("t") ?: q("start"))
            return VideoEmbed(
                "youtube", "YouTube", id, if (short) "https://www.youtube.com/shorts/$id" else "https://www.youtube.com/watch?v=$id" + (start?.let { "&t=${it}s" } ?: ""),
                "https://www.youtube-nocookie.com/embed/$id?autoplay=1&rel=0&playsinline=1" + (start?.let { "&start=$it" } ?: ""), "https://i.ytimg.com/vi/$id/hqdefault.jpg", short, part(0) == "live",
            )
        }
        "vimeo.com", "player.vimeo.com" -> path.firstOrNull { Regex("\\d{5,12}").matches(it) }?.let { id ->
            val hash = (q("h") ?: path.getOrNull(path.indexOf(id) + 1))?.takeIf(Regex("[0-9a-fA-F]{6,20}")::matches)
            return VideoEmbed("vimeo", "Vimeo", id, "https://vimeo.com/$id" + (hash?.let { "/$it" } ?: ""), "https://player.vimeo.com/video/$id?autoplay=1&dnt=1" + (hash?.let { "&h=$it" } ?: ""))
        }
        "twitch.tv", "clips.twitch.tv" -> {
            val clip = (if (host == "clips.twitch.tv") part(0) else if (part(1) == "clip") part(2) else null)?.takeIf(Regex("[\\w-]{3,100}")::matches)
            if (clip != null) return VideoEmbed("twitch", "Twitch", clip, "https://clips.twitch.tv/$clip", "https://clips.twitch.tv/embed?clip=$clip&parent=$site&autoplay=true")
            val vod = part(1)?.takeIf { part(0) == "videos" && Regex("\\d{5,15}").matches(it) }
            if (vod != null) return VideoEmbed("twitch", "Twitch", vod, "https://www.twitch.tv/videos/$vod", "https://player.twitch.tv/?video=v$vod&parent=$site&autoplay=true")
            val name = part(0)?.lowercase()?.takeIf { path.size == 1 && NAME.matches(it) && it !in TWITCH_PAGES } ?: return null
            return VideoEmbed("twitch", "Twitch", name, "https://www.twitch.tv/$name", "https://player.twitch.tv/?channel=$name&parent=$site&autoplay=true", live = true)
        }
        "tiktok.com" -> path.getOrNull(path.indexOf("video") + 1)?.takeIf { "video" in path && Regex("\\d{8,25}").matches(it) }?.let { id ->
            val who = part(0)?.takeIf(Regex("@[\\w.]{1,40}")::matches) ?: "@"
            return VideoEmbed("tiktok", "TikTok", id, "https://www.tiktok.com/$who/video/$id", "https://www.tiktok.com/player/v1/$id?autoplay=1&rel=0", vertical = true)
        }
        "streamable.com" -> (if (part(0) in setOf("e", "o")) part(1) else part(0))?.takeIf(Regex("[a-zA-Z0-9]{3,12}")::matches)?.let {
            return VideoEmbed("streamable", "Streamable", it, "https://streamable.com/$it", "https://streamable.com/e/$it?autoplay=1")
        }
        "dailymotion.com", "dai.ly" -> (if (host == "dai.ly") part(0) else if (part(0) == "video") part(1)?.substringBefore('_') else null)?.takeIf(Regex("x[a-zA-Z0-9]{4,12}")::matches)?.let {
            return VideoEmbed("dailymotion", "Dailymotion", it, "https://www.dailymotion.com/video/$it", "https://www.dailymotion.com/embed/video/$it?autoplay=1", "https://www.dailymotion.com/thumbnail/video/$it")
        }
        "kick.com" -> part(0)?.lowercase()?.takeIf { path.size == 1 && Regex("[\\w-]{3,25}").matches(it) && it !in KICK_PAGES }?.let {
            return VideoEmbed("kick", "Kick", it, "https://kick.com/$it", "https://player.kick.com/$it?autoplay=true", live = true)
        }
    }
    return null
}
