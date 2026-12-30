package dev.serika.toka.data

import kotlinx.serialization.json.JsonElement
import androidx.compose.runtime.Immutable
import dev.serika.toka.BuildConfig
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant

/** Media stored before Toka had a CDN is served from the site itself, as a path. */
fun absolute(url: String?): String? = when {
    url.isNullOrBlank() -> null
    url.startsWith("/") -> BuildConfig.BASE_URL + url
    else -> url
}

/** A blurred stand-in from Serika's image service: tiny, so nothing in it can be made out. As in the website's lib/blur.ts. */
fun blurred(url: String): String? = absolute(url)?.let { "https://images.serika.chat/?url=${enc(it)}&w=64&blur=8&n=1&output=webp&q=50" }

fun parseTime(iso: String): Long = runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0L)

/** The organisation someone is part of: its logo shows behind their name. */
@Immutable
@Serializable
data class Org(val name: String = "", val username: String = "", val avatar: String? = null)

@Immutable
@Serializable
data class PublicUser(
    @SerialName("_id") val id: String = "",
    val name: String = "",
    val username: String = "",
    val avatar: String? = null,
    val isVerified: Boolean = false,
    val verifiedAs: String? = null,
    val isAssistant: Boolean = false,
    val isBot: Boolean = false,
    val org: Org? = null,
    /** Only people who follow them see their posts. */
    val isPrivate: Boolean = false,
)

@Immutable
@Serializable
data class Media(@SerialName("_id") val id: String = "", val url: String = "", val mimeType: String = "") {
    val isVideo get() = mimeType.startsWith("video/")
}

@Immutable
@Serializable
data class CustomEmoji(val id: String = "", val name: String = "", val url: String = "", val animated: Boolean = false) {
    val token get() = "<${if (animated) "a" else ""}:$name:$id>"
}

@Immutable
@Serializable
data class EmojiGroup(val id: String = "", val name: String = "", val icon: String? = null, val emojis: List<CustomEmoji> = emptyList())

@Serializable
data class EmojiGroups(val groups: List<EmojiGroup> = emptyList())

@Immutable
@Serializable
data class PollData(
    val options: List<String> = emptyList(),
    val voteCounts: List<Int> = emptyList(),
    val totalVotes: Int = 0,
    val endsAt: String = "",
    val isExpired: Boolean = false,
    val userVote: Int? = null,
)

@Immutable
@Serializable
data class Post(
    @SerialName("_id") val id: String,
    val kind: String = "tweet",
    val user: PublicUser = PublicUser(),
    val content: String = "",
    val customEmojis: List<CustomEmoji> = emptyList(),
    val createdAt: String = "",
    val isEdited: Boolean = false,
    val likesCount: Int = 0,
    val retweetsCount: Int = 0,
    val repliesCount: Int = 0,
    val quotesCount: Int = 0,
    val isLiked: Boolean = false,
    val isRetweeted: Boolean = false,
    val isBookmarked: Boolean = false,
    /** Its author keeps it on top of their profile. */
    val pinned: Boolean = false,
    val mediaFiles: List<Media> = emptyList(),
    /** Pictures and videos it had that no longer exist. */
    val mediaLost: Int = 0,
    val gifUrl: String? = null,
    val sensitive: Boolean = false,
    val poll: PollData? = null,
    val quotedTweet: Post? = null,
    val quotedTweetUnavailable: Boolean = false,
    val tweetId: String? = null,
    val parentId: String? = null,
    val replyingTo: PublicUser? = null,
    val retweetedBy: PublicUser? = null,
    /** Who can reply when that isn't everyone: `following` or `mentioned`. */
    val replyAudience: String? = null,
    val canReply: Boolean = true,
) {
    val isReply get() = kind == "reply"
    val path get() = "/${if (isReply) "reply" else "tweet"}/$id"
    val api get() = "/api/${if (isReply) "replies" else "tweets"}/$id"
}

@Serializable
data class PostPage(
    val items: List<Post> = emptyList(),
    val nextCursor: String? = null,
    /** For you: when this order was made. Posts made later aren't in it. */
    val asOf: Long? = null,
)

@Serializable
data class TweetResponse(val tweet: Post)

@Serializable
data class ReplyResponse(val reply: Post, val thread: List<Post> = emptyList(), val rootUnavailable: Boolean = false)

/**
 * What's new in [top], the newest posts, for someone who has [known] on screen.
 * A list that isn't newest first says when it was put in order ([asOf]).
 */
fun news(top: List<Post>, known: Set<String>, ranked: Boolean, asOf: Long?): List<Post> {
    if (ranked) return if (asOf == null) emptyList() else top.filter { it.id !in known && parseTime(it.createdAt) > asOf }
    val first = top.indexOfFirst { it.id in known }
    return if (first < 0) top else top.take(first)
}

@Immutable
@Serializable
data class Profile(
    @SerialName("_id") val id: String = "",
    val name: String = "",
    val username: String = "",
    val avatar: String? = null,
    val banner: String? = null,
    val bio: String = "",
    val isVerified: Boolean = false,
    val verifiedAs: String? = null,
    val isAssistant: Boolean = false,
    val isBot: Boolean = false,
    val org: Org? = null,
    val followersCount: Int = 0,
    val followingCount: Int = 0,
    val tweetsCount: Int = 0,
    val createdAt: String = "",
    val isFollowing: Boolean = false,
    val isSelf: Boolean = false,
    val isBlocked: Boolean = false,
    val isMuted: Boolean = false,
    /** Nobody else can open their Likes tab. */
    val likesPrivate: Boolean = false,
    /** Only people they let follow them see their posts. */
    val isPrivate: Boolean = false,
    /** A private profile the viewer doesn't follow, and whether they asked to. */
    val closed: Boolean = false,
    val requested: Boolean = false,
    val followsYou: Boolean = false,
    /** Who follows them isn't for the viewer to see. */
    val followsHidden: Boolean = false,
    // Only on organisations: how many members, whether you're one, and whether they asked you.
    val membersCount: Int? = null,
    val isMember: Boolean = false,
    val orgInvite: Boolean = false,
    // Only on your own.
    val email: String? = null,
    val isPremium: Boolean? = null,
    val termsAccepted: Boolean = true,
    val legalUpdate: LegalUpdate? = null,
    val isSuspended: Boolean = false,
    val followsPrivate: Boolean = false,
    val unlisted: Boolean = false,
    val replyAudience: String = "everyone",
    val followRequests: Int = 0,
)

/** New terms or a new privacy policy, to confirm before going on. */
@Immutable
@Serializable
data class LegalUpdate(val version: String, val changes: List<String> = emptyList())

@Serializable
data class ProfileResponse(val user: Profile)

@Immutable
@Serializable
data class SearchUser(
    @SerialName("_id") val id: String = "",
    val name: String = "",
    val username: String = "",
    val avatar: String? = null,
    val bio: String = "",
    val isVerified: Boolean = false,
    val verifiedAs: String? = null,
    val isAssistant: Boolean = false,
    val isBot: Boolean = false,
    val org: Org? = null,
    val followersCount: Int = 0,
    val isFollowing: Boolean = false,
    /** They follow whoever is signed in. */
    val followsYou: Boolean = false,
    val isPrivate: Boolean = false,
)

/** One page of who follows someone, or whom they follow. */
@Serializable
data class PeoplePage(val items: List<SearchUser> = emptyList(), val nextCursor: String? = null, @SerialName("private") val closed: Boolean = false)

/** What came of following or unfollowing: a private profile is asked first. */
@Serializable
data class Followed(val isFollowing: Boolean = false, val requested: Boolean = false, val followersCount: Int = 0)

@Serializable
data class RequestAnswer(val done: Boolean = false, val followRequests: Int = 0)

@Serializable
data class SearchResponse(val items: List<Post> = emptyList(), val users: List<SearchUser> = emptyList(), /** When what was searched for is a trend. */ val trend: TrendStory? = null)

@Immutable
@Serializable
data class Trend(
    /** The topic; only a hashtag when it starts with one. */
    val hashtag: String = "",
    val count: Int = 0,
    /** What's going on, in one line by Serika's AI. */
    val line: String = "",
    val category: String = "",
    val people: Int = 0,
    val faces: List<TrendFace> = emptyList(),
    val picture: String? = null,
    val isNew: Boolean = false,
)

@Immutable
@Serializable
data class TrendFace(val username: String = "", val name: String = "", val avatar: String? = null)

@Immutable
@Serializable
data class TrendStory(val topic: String = "", val line: String = "", val category: String = "")

@Serializable
data class TrendingResponse(val trending: List<Trend> = emptyList())

@Immutable
@Serializable
data class Notification(
    @SerialName("_id") val id: String = "",
    val type: String = "",
    val read: Boolean = true,
    val createdAt: String = "",
    val fromUser: PublicUser = PublicUser(),
    val href: String? = null,
    val excerpt: String? = null,
    /** The excerpt with emojis as tokens, and those emojis. */
    val content: String? = null,
    val customEmojis: List<CustomEmoji> = emptyList(),
)

@Serializable
data class NotificationPage(val items: List<Notification> = emptyList(), val nextCursor: String? = null, val unreadCount: Int = 0, val followRequests: Int = 0)

@Serializable
data class Gif(val id: String = "", val title: String = "", val url: String = "", val preview: Preview = Preview(), val width: Int = 1, val height: Int = 1) {
    @Serializable
    data class Preview(val still: String? = null, val webm: String? = null, val mp4: String? = null)
}

@Serializable
data class GifPage(val gifs: List<Gif> = emptyList(), val next: String? = null)

@Immutable
@Serializable
data class DmUser(val id: String = "", val username: String = "", val name: String = "", val avatar: String? = null, val isVerified: Boolean = false, val tokaUsername: String? = null)

@Immutable
@Serializable
data class Conversation(
    val kind: String = "dm",
    val id: String = "",
    val channelId: String = "",
    val name: String = "",
    val avatar: String? = null,
    val members: List<DmUser> = emptyList(),
    val lastMessage: Last? = null,
    val updatedAt: String = "",
    val unread: Int = 0,
    val e2ee: Boolean = false,
    val webUrl: String = "",
    /** Somebody new, who waits for a yes. */
    val request: Boolean = false,
) {
    @Immutable
    @Serializable
    data class Last(val id: String = "", val preview: String = "", val authorId: String? = null, val createdAt: String = "", val encrypted: Boolean = false)
}

@Serializable
data class ConversationList(val me: String = "", val webUrl: String = "", val conversations: List<Conversation> = emptyList(), val requests: List<Conversation> = emptyList())

@Immutable
@Serializable
data class Attachment(val id: String = "", val url: String = "", val filename: String = "", val contentType: String = "", val width: Int? = null, val height: Int? = null)

@Immutable
@Serializable
data class Message(
    val id: String = "",
    val channelId: String = "",
    val content: String = "",
    val authorId: String? = null,
    val author: DmUser? = null,
    val createdAt: String = "",
    val edited: Boolean = false,
    val attachments: List<Attachment> = emptyList(),
    val emojis: List<CustomEmoji> = emptyList(),
    val system: String? = null,
    val encrypted: Boolean = false,
    /** What's inside, sealed (Seal.kt). */
    val envelope: JsonElement? = null,
    val pending: Boolean = false,
    val failed: Boolean = false,
)

@Serializable
data class ThreadPage(
    val me: String = "",
    val channelId: String? = null,
    val messages: List<Message> = emptyList(),
    val hasMore: Boolean = false,
    val e2ee: Boolean = false,
    val conversation: Conversation? = null,
)

@Serializable
data class EmailPrefs(
    val enabled: Boolean = false,
    val mentions: Boolean = false,
    val replies: Boolean = false,
    val follows: Boolean = false,
    val likes: Boolean = false,
    val retweets: Boolean = false,
)

@Serializable
data class EmailPrefsBody(val emailNotifications: EmailPrefs = EmailPrefs())

@Serializable
data class ServerConfig(val accountsUrl: String = "https://accounts.serika.dev", val adPlacementId: Int? = null, val assistant: Boolean = false)

@Serializable
data class UnreadCount(val count: Int = 0)

/** Can someone get SerikaCord messages, and at which address. */
@Serializable
data class Peer(val available: Boolean = false, val recipientId: String? = null, val reason: String? = null)

/** Someone on the viewer's block or mute list, which is SerikaCord's. */
@Immutable
@Serializable
data class Related(val cordId: String = "", val name: String = "", val cordUsername: String = "", val avatar: String? = null, val user: PublicUser? = null)

@Serializable
data class Relationships(val blocked: List<Related> = emptyList(), val muted: List<Related> = emptyList(), val available: Boolean = true)

@Immutable
@Serializable
data class EmbedInfo(val title: String? = null, val author: String? = null, val thumbnail: String? = null)
