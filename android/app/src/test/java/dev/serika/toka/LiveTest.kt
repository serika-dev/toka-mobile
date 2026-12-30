package dev.serika.toka

import dev.serika.toka.data.DRAFT_LINKS
import dev.serika.toka.data.Post
import dev.serika.toka.data.PostPage
import dev.serika.toka.data.json
import dev.serika.toka.data.SearchUser
import dev.serika.toka.data.mentionAt
import dev.serika.toka.data.news
import dev.serika.toka.data.parseTime
import dev.serika.toka.data.rankMentions
import dev.serika.toka.data.retryAfter
import dev.serika.toka.ui.left
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTest {
    private fun post(id: String, minute: Int) = Post(id, createdAt = "2026-12-29T12:%02d:00.000Z".format(minute))
    private val at = parseTime("2026-12-29T12:10:00.000Z")

    @Test
    fun newestFirst() {
        val top = listOf(post("d", 13), post("c", 12), post("b", 11), post("a", 10))
        assertEquals(listOf("d", "c"), news(top, setOf("b", "a"), ranked = false, asOf = null).map { it.id })
        assertTrue(news(top, setOf("d"), ranked = false, asOf = null).isEmpty())
        // A post further down that isn't on screen is a gap, not news.
        assertEquals(listOf("d"), news(top, setOf("c", "a"), ranked = false, asOf = null).map { it.id })
        // Nothing in common any more: all of it is new.
        assertEquals(4, news(top, setOf("x"), ranked = false, asOf = null).size)
    }

    @Test
    fun forYou() {
        val top = listOf(post("d", 13), post("c", 10), post("b", 9))
        // Only what was made after the order was; older ones simply rank lower.
        assertEquals(listOf("d"), news(top, setOf("x"), ranked = true, asOf = at).map { it.id })
        assertTrue(news(top, setOf("d"), ranked = true, asOf = at).isEmpty())
        assertTrue(news(top, setOf("x"), ranked = true, asOf = null).isEmpty())
    }

    @Test
    fun pages() {
        assertEquals(1798545600000L, json.decodeFromString<PostPage>("""{"items":[],"nextCursor":"r1_20","asOf":1798545600000}""").asOf)
        assertEquals(null, json.decodeFromString<PostPage>("""{"items":[],"nextCursor":null}""").asOf)
    }

    @Test
    fun reconnecting() {
        assertEquals(listOf(3_000L, 6_000L, 12_000L, 24_000L, 40_000L, 40_000L), (0..5).map(::retryAfter))
        assertEquals(40_000L, retryAfter(1_000))
    }

    @Test
    fun mentions() {
        assertEquals(3 to "ser", mentionAt("hi @ser", 7))
        assertEquals(0 to "s", mentionAt("@s and more", 2))
        assertEquals(null, mentionAt("hi @", 4))
        assertEquals(null, mentionAt("mail@ser", 8))
        assertEquals(null, mentionAt("@serika done", 12))
        val people = listOf(SearchUser("1", "Has ser in it", "bob"), SearchUser("2", "Sera", "sera"), SearchUser("3", "Serika", "serika", isAssistant = true), SearchUser("2", "Sera", "sera"))
        assertEquals(listOf("serika", "sera", "bob"), rankMentions(people, "ser").map { it.username })
    }

    @Test
    fun coloured() {
        assertEquals(listOf("@serika", "#place", "https://x.test/a"), DRAFT_LINKS.findAll("hey @serika see #place at https://x.test/a, me@mail.test").map { it.value.trimEnd(',') }.toList())
    }

    @Test
    fun timeLeft() {
        assertEquals(listOf("0:00", "0:09", "1:05"), listOf(-5, 9_400, 65_000).map(::left))
    }
}
