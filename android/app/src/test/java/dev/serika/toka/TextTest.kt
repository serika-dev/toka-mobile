package dev.serika.toka

import dev.serika.toka.data.Ad
import dev.serika.toka.data.CustomEmoji
import dev.serika.toka.data.EmojiDrafts
import dev.serika.toka.data.emojiOnly
import dev.serika.toka.data.findVideo
import dev.serika.toka.data.parseVideo
import dev.serika.toka.ui.withoutVideoLink
import dev.serika.toka.data.EmojiGroup
import dev.serika.toka.data.NotificationPage
import dev.serika.toka.data.PostPage
import dev.serika.toka.data.UnreadCount
import dev.serika.toka.data.compact
import dev.serika.toka.data.gifStill
import dev.serika.toka.data.isAdPosition
import dev.serika.toka.data.json
import dev.serika.toka.data.plain
import dev.serika.toka.data.shortTime
import dev.serika.toka.data.visibleLength
import dev.serika.toka.ui.linkedImages
import dev.serika.toka.ui.withoutLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class TextTest {
    private fun emoji(n: Int, name: String, animated: Boolean = false) = CustomEmoji("00000000-0000-4000-8000-${"$n".padStart(12, '0')}", name, "https://cdn.serika.chat/$n.webp", animated)

    @Test
    fun emojiCountOnceAndReadAsNames() {
        val text = "hi ${emoji(1, "miku-wave").token}!"
        assertEquals("hi :miku-wave:!", plain(text))
        assertEquals(5, visibleLength(text))
        assertEquals(2, visibleLength("😀a"))
    }

    @Test
    fun aliasesRoundTripWithDuplicatesAndTimes() {
        val (a, b, n) = Triple(emoji(2, "pepe"), emoji(3, "pepe", true), emoji(4, "30"))
        val drafts = EmojiDrafts().apply { learn(listOf(EmojiGroup("1", "S", emojis = listOf(a, b, n)))) }
        val typed = "x:pepe::pepe~1: :unknown:pepe:"
        val draft = drafts.toDraft(typed)
        assertEquals("x${drafts.char(a)}${drafts.char(b)} :unknown${drafts.char(a)}", draft)
        assertEquals(1, drafts.char(a).length)
        val sent = drafts.toTokens(draft)
        assertEquals("x${a.token}${b.token} :unknown${a.token}", sent)
        assertEquals(sent, drafts.toTokens(typed))
        assertEquals(typed, drafts.toText(draft))
        assertEquals(draft, drafts.fromTokens(sent, listOf(a, b)))
        assertEquals("sending twice changes nothing", sent, drafts.toTokens(sent))
        assertEquals("at 10:30:45", drafts.toDraft("at 10:30:45"))
        assertEquals("ab", drafts.toTokens("a\uEFFFb"))
    }

    @Test
    fun onlyKnownHostsShowPictures() {
        val gif = "https://cdn.ado.wtf/gifs/luna/wave.gif"
        assertEquals(listOf(gif), linkedImages("look $gif"))
        assertEquals("look", withoutLinks("look $gif", listOf(gif)))
        assertTrue(linkedImages("https://evil.example/a.gif https://cdn.ado.wtf.evil.example/a.gif https://ado.wtf/page").isEmpty())
        assertEquals("https://cdn.ado.wtf/thumbnails/luna/wave.webp", gifStill(gif))
        assertNull(gifStill("https://media.tenor.com/x/y.gif"))
    }

    @Test
    fun videoLinksBecomePlayersOfKnownSitesOnly() {
        val yt = findVideo("W song: https://youtu.be/89SmTcPCg8g?t=1m5s")!!
        assertEquals("https://www.youtube-nocookie.com/embed/89SmTcPCg8g?autoplay=1&rel=0&playsinline=1&start=65", yt.player)
        assertTrue(parseVideo("https://www.youtube.com/shorts/89SmTcPCg8g")!!.vertical)
        for (host in listOf("video.serika.dev", "www.serika.video", "serika.app")) assertEquals("https://video.serika.dev/embed/frUPbcM_2H_", parseVideo("https://$host/watch/frUPbcM_2H_")!!.player)
        val live = parseVideo("https://serika.video/watch/live/li2kUYuTVfhI57NmWDSGOPWF")!!
        assertEquals("https://video.serika.dev/embed/live/li2kUYuTVfhI57NmWDSGOPWF", live.player)
        assertTrue(live.live)
        assertEquals("https://vimeo.com/123456789", parseVideo("https://player.vimeo.com/video/123456789")!!.page)
        assertEquals("https://www.tiktok.com/player/v1/7300000000000000000?autoplay=1&rel=0", parseVideo("https://www.tiktok.com/@a.b/video/7300000000000000000")!!.player)
        assertEquals("ninja", parseVideo("https://www.twitch.tv/Ninja")!!.id)
        for (bad in listOf("https://video.serika.dev.evil.example/watch/abc123", "https://youtube.com.evil.example/watch?v=89SmTcPCg8g", "https://user@youtu.be/89SmTcPCg8g", "https://www.twitch.tv/directory", "https://youtu.be/x\"onload=1", "https://toka.serika.dev/tweet/1")) assertNull(bad, parseVideo(bad))
        assertEquals("W song:", withoutVideoLink("W song: https://youtu.be/89SmTcPCg8g"))
        assertEquals("https://youtu.be/89SmTcPCg8g is great", withoutVideoLink("https://youtu.be/89SmTcPCg8g is great"))
    }

    @Test
    fun postsOfOnlyEmojiAreCounted() {
        val e = emoji(2, "pepe").token
        assertEquals(2, emojiOnly("$e $e"))
        assertEquals(2, emojiOnly("\uD83D\uDE2D❤️"))
        assertEquals(1, emojiOnly("\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"))
        assertEquals(1, emojiOnly("\uD83C\uDDF3\uD83C\uDDF1"))
        for (t in listOf("", "ok $e", "123", "\uD83D\uDE2D".repeat(13))) assertEquals(t, 0, emojiOnly(t))
    }

    @Test
    fun timesAndCounts() {
        val now = Instant.parse("2026-12-29T12:00:00Z").toEpochMilli()
        assertEquals("now", shortTime("2026-12-29T11:59:40.000Z", now))
        assertEquals("4m", shortTime("2026-12-29T11:55:50.000Z", now))
        assertEquals("2d", shortTime("2026-12-27T11:00:00.000Z", now))
        assertEquals(listOf("999", "1K", "1.2K", "12.5K", "120K", "3.4M"), listOf(999, 1000, 1250, 12_540, 120_400, 3_400_000).map(::compact))
        assertEquals(listOf(3, 15, 27), (0..30).filter(::isAdPosition))
    }

    @Test
    fun trendsWithAndWithoutAStory() {
        val all = json.decodeFromString<dev.serika.toka.data.TrendingResponse>("""{"trending":[{"hashtag":"The bridge is closed","count":7,"line":"Again.","category":"News","people":4,"faces":[{"username":"a","name":"A"}],"picture":"https://x.test/a.webp","isNew":true,"later":1},{"hashtag":"#Ado","count":2}]}""").trending
        assertEquals(listOf("Again.", ""), all.map { it.line })
        assertEquals("A", all[0].faces.single().name)
        assertTrue(all[1].picture == null && all[1].faces.isEmpty() && !all[1].isNew)
        assertEquals("News", json.decodeFromString<dev.serika.toka.data.SearchResponse>("""{"items":[],"users":[],"trend":{"topic":"t","line":"l","category":"News"}}""").trend?.category)
    }

    @Test
    fun answersParseEvenWithNewOrMissingFields() {
        val page = json.decodeFromString<PostPage>("""{"items":[{"_id":"a","kind":"tweet","user":{"_id":"u","name":"L","username":"l"},"content":"x","poll":null,"brandNew":{"a":1},"quotedTweet":null}],"tweets":[],"nextCursor":null}""")
        assertEquals("/tweet/a", page.items.single().path)
        assertEquals(3, json.decodeFromString<UnreadCount>("""{"count":3,"available":true}""").count)
        assertEquals(7, json.decodeFromString<NotificationPage>("""{"unreadCount":7}""").unreadCount)
    }

    @Test
    fun adsOnlyReportToSerikaAds() {
        val ad = Ad(7, "T", null, null, "https://cdn.serika.dev/api/track?redirect=https%3A%2F%2Fwww.dating.serika.dev%2F", "https://cdn.serika.dev/api/track?x")
        assertTrue(ad.valid)
        assertEquals("dating.serika.dev", ad.host)
        assertFalse(ad.copy(impressionPixel = "https://evil.example/x").valid)
        assertFalse(ad.copy(clickUrl = "https://cdn.serika.dev.evil.example/").valid)
    }
}
