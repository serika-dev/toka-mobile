import Foundation

/// Answers from Toka's API. Everything that may be missing has a default, so a
/// field the server drops or adds never breaks an app that's already installed.

@propertyWrapper
public struct Default<Value: Codable & Equatable & DefaultValue>: Codable, Equatable {
    public var wrappedValue: Value
    public init(wrappedValue: Value) { self.wrappedValue = wrappedValue }
    public init(from decoder: Decoder) throws {
        let box = try decoder.singleValueContainer()
        wrappedValue = box.decodeNil() ? .defaultValue : ((try? box.decode(Value.self)) ?? .defaultValue)
    }
    public func encode(to encoder: Encoder) throws {
        var box = encoder.singleValueContainer()
        try box.encode(wrappedValue)
    }
}

public protocol DefaultValue { static var defaultValue: Self { get } }
extension String: DefaultValue { public static var defaultValue: String { "" } }
extension Int: DefaultValue { public static var defaultValue: Int { 0 } }
extension Bool: DefaultValue { public static var defaultValue: Bool { false } }
extension Array: DefaultValue { public static var defaultValue: [Element] { [] } }

public extension KeyedDecodingContainer {
    func decode<T>(_ type: Default<T>.Type, forKey key: Key) throws -> Default<T> {
        try decodeIfPresent(type, forKey: key) ?? Default(wrappedValue: T.defaultValue)
    }
}

/// The organisation someone is part of: its logo shows behind their name.
public struct Org: Codable, Equatable {
    @Default public var name: String
    @Default public var username: String
    public var avatar: String?
}

public struct PublicUser: Codable, Equatable, Identifiable {
    @Default public var id: String
    @Default public var name: String
    @Default public var username: String
    public var avatar: String?
    @Default public var isVerified: Bool
    public var verifiedAs: String?
    @Default public var isAssistant: Bool
    @Default public var isBot: Bool
    public var org: Org?
    /// Only people who follow them see their posts.
    @Default public var isPrivate: Bool

    enum CodingKeys: String, CodingKey { case id = "_id", name, username, avatar, isVerified, verifiedAs, isAssistant, isBot, org, isPrivate }

    public init(id: String = "", name: String = "", username: String = "", avatar: String? = nil, isVerified: Bool = false, verifiedAs: String? = nil, isAssistant: Bool = false, isBot: Bool = false) {
        self.id = id; self.name = name; self.username = username; self.avatar = avatar
        self.isVerified = isVerified; self.verifiedAs = verifiedAs; self.isAssistant = isAssistant; self.isBot = isBot; isPrivate = false
    }
}

/// What an upload answers. Its id is called `id` here, and `_id` once it's in a post.
public struct Uploaded: Codable {
    public struct File: Codable, Equatable { public let id: String; @Default public var url: String }
    public let media: [File]
}

public struct Media: Codable, Equatable, Identifiable {
    @Default public var id: String
    @Default public var url: String
    @Default public var mimeType: String
    public var isVideo: Bool { mimeType.hasPrefix("video/") }

    enum CodingKeys: String, CodingKey { case id = "_id", url, mimeType }
    public init(id: String = "", url: String, mimeType: String = "image/*") { self.id = id; self.url = url; self.mimeType = mimeType }
}

public struct CustomEmoji: Codable, Equatable, Identifiable, Hashable {
    @Default public var id: String
    @Default public var name: String
    @Default public var url: String
    @Default public var animated: Bool
    /// How SerikaCord writes it.
    public var token: String { "<\(animated ? "a" : ""):\(name):\(id)>" }

    public init(id: String, name: String, url: String = "", animated: Bool = false) { self.id = id; self.name = name; self.url = url; self.animated = animated }
    public func hash(into hasher: inout Hasher) { hasher.combine(id) }
}

public struct EmojiGroup: Codable, Equatable, Identifiable {
    @Default public var id: String
    @Default public var name: String
    public var icon: String?
    @Default public var emojis: [CustomEmoji]
}
public struct EmojiGroups: Codable { @Default public var groups: [EmojiGroup] }

public struct Poll: Codable, Equatable {
    @Default public var options: [String]
    @Default public var voteCounts: [Int]
    @Default public var totalVotes: Int
    @Default public var endsAt: String
    @Default public var isExpired: Bool
    public var userVote: Int?

    public func voting(_ option: Int) -> Poll {
        var p = self
        p.userVote = option
        p.totalVotes += 1
        if p.voteCounts.indices.contains(option) { p.voteCounts[option] += 1 }
        return p
    }
}

/// A post inside a post, without making the type endless.
public final class Boxed<T: Codable & Equatable>: Codable, Equatable {
    public let value: T
    public init(_ value: T) { self.value = value }
    public init(from decoder: Decoder) throws { value = try T(from: decoder) }
    public func encode(to encoder: Encoder) throws { try value.encode(to: encoder) }
    public static func == (a: Boxed, b: Boxed) -> Bool { a.value == b.value }
}

public struct Post: Codable, Equatable, Identifiable {
    public var id: String
    @Default public var kind: String
    public var user: PublicUser
    @Default public var content: String
    @Default public var customEmojis: [CustomEmoji]
    @Default public var createdAt: String
    @Default public var isEdited: Bool
    @Default public var likesCount: Int
    @Default public var retweetsCount: Int
    @Default public var repliesCount: Int
    @Default public var quotesCount: Int
    @Default public var isLiked: Bool
    @Default public var isRetweeted: Bool
    @Default public var isBookmarked: Bool
    /// Its author keeps it on top of their profile.
    @Default public var pinned: Bool
    @Default public var mediaFiles: [Media]
    /// Pictures and videos it had that no longer exist.
    @Default public var mediaLost: Int
    public var gifUrl: String?
    @Default public var sensitive: Bool
    /// 18+ and not for this viewer: the server left everything out.
    @Default public var locked: Bool
    public var poll: Poll?
    public var quotedTweet: Boxed<Post>?
    @Default public var quotedTweetUnavailable: Bool
    public var tweetId: String?
    public var parentId: String?
    public var replyingTo: PublicUser?
    public var retweetedBy: PublicUser?
    /// Who can reply when that isn't everyone: `following` or `mentioned`. `canReply` is false when this viewer can't.
    public var replyAudience: String?
    public var canReply: Bool?

    enum CodingKeys: String, CodingKey {
        case id = "_id", kind, user, content, customEmojis, createdAt, isEdited, likesCount, retweetsCount, repliesCount, quotesCount
        case isLiked, isRetweeted, isBookmarked, pinned, mediaFiles, mediaLost, gifUrl, sensitive, locked, poll, quotedTweet, quotedTweetUnavailable
        case tweetId, parentId, replyingTo, retweetedBy, replyAudience, canReply
    }

    public var isReply: Bool { kind == "reply" }
    public var path: String { "/\(isReply ? "reply" : "tweet")/\(id)" }
    public var api: String { "/api/\(isReply ? "replies" : "tweets")/\(id)" }
}

public struct PostPage: Codable {
    @Default public var items: [Post]
    public var nextCursor: String?
    /// For you: when this order was made. Posts made later aren't in it.
    public var asOf: Double?
}
public struct TweetResponse: Codable { public var tweet: Post }
public struct ReplyResponse: Codable {
    public var reply: Post
    @Default public var thread: [Post]
}

/// What's new in `top`, the newest posts, for someone who has `known` on screen.
/// A list that isn't newest first says when it was put in order (`asOf`).
public func news(_ top: [Post], known: Set<String>, ranked: Bool, asOf: Double?) -> [Post] {
    if ranked {
        guard let asOf else { return [] }
        return top.filter { !known.contains($0.id) && parseTime($0.createdAt).timeIntervalSince1970 * 1000 > asOf }
    }
    guard let first = top.firstIndex(where: { known.contains($0.id) }) else { return top }
    return Array(top[..<first])
}

public struct Profile: Codable, Equatable, Identifiable {
    @Default public var id: String
    @Default public var name: String
    @Default public var username: String
    public var avatar: String?
    public var banner: String?
    @Default public var bio: String
    @Default public var isVerified: Bool
    public var verifiedAs: String?
    @Default public var isAssistant: Bool
    @Default public var isBot: Bool
    public var org: Org?
    @Default public var followersCount: Int
    @Default public var followingCount: Int
    @Default public var tweetsCount: Int
    @Default public var createdAt: String
    @Default public var isFollowing: Bool
    @Default public var isSelf: Bool
    @Default public var isBlocked: Bool
    @Default public var isMuted: Bool
    /// Nobody else can open their Likes tab.
    @Default public var likesPrivate: Bool
    /// Only people they let follow them see their posts.
    @Default public var isPrivate: Bool
    /// A private profile the viewer doesn't follow, and whether they asked to.
    @Default public var closed: Bool
    @Default public var requested: Bool
    @Default public var followsYou: Bool
    /// Who follows them isn't for the viewer to see.
    @Default public var followsHidden: Bool
    // Only on organisations: how many members, whether you're one, and whether they asked you.
    public var membersCount: Int?
    @Default public var isMember: Bool
    @Default public var orgInvite: Bool
    // Only on your own.
    public var email: String?
    public var isPremium: Bool?
    public var termsAccepted: Bool?
    public var legalUpdate: LegalUpdate?
    @Default public var followsPrivate: Bool
    @Default public var unlisted: Bool
    public var replyAudience: String?
    @Default public var followRequests: Int

    enum CodingKeys: String, CodingKey {
        case id = "_id", name, username, avatar, banner, bio, isVerified, verifiedAs, isAssistant, isBot, org, followersCount, followingCount, tweetsCount, membersCount, isMember, orgInvite
        case createdAt, isFollowing, isSelf, isBlocked, isMuted, likesPrivate, email, isPremium, termsAccepted, legalUpdate
        case isPrivate, closed, requested, followsYou, followsHidden, followsPrivate, unlisted, replyAudience, followRequests
    }
}
/// New terms or a new privacy policy, to confirm before going on.
public struct LegalUpdate: Codable, Equatable {
    @Default public var version: String
    @Default public var changes: [String]
}
public struct ProfileResponse: Codable { public var user: Profile }

public struct SearchUser: Codable, Equatable, Identifiable {
    @Default public var id: String
    @Default public var name: String
    @Default public var username: String
    public var avatar: String?
    @Default public var bio: String
    @Default public var isVerified: Bool
    public var verifiedAs: String?
    @Default public var isAssistant: Bool
    @Default public var isBot: Bool
    public var org: Org?
    @Default public var isFollowing: Bool
    /// They follow whoever is signed in.
    @Default public var followsYou: Bool
    @Default public var isPrivate: Bool

    enum CodingKeys: String, CodingKey { case id = "_id", name, username, avatar, bio, isVerified, verifiedAs, isAssistant, isBot, org, isFollowing, followsYou, isPrivate }
    public init(id: String, name: String, username: String, isAssistant: Bool = false) {
        self.id = id; self.name = name; self.username = username; self.isAssistant = isAssistant
        bio = ""; isVerified = false; isBot = false; isFollowing = false; followsYou = false; isPrivate = false
    }
}
/// One page of who follows someone, or whom they follow.
public struct PeoplePage: Codable {
    @Default public var items: [SearchUser]
    public var nextCursor: String?
    /// The list isn't for this viewer.
    @Default public var closed: Bool

    enum CodingKeys: String, CodingKey { case items, nextCursor, closed = "private" }
}

/// What came of following or unfollowing: a private profile is asked first.
public struct Followed: Codable {
    @Default public var isFollowing: Bool
    @Default public var requested: Bool
}

public struct RequestAnswer: Codable {
    @Default public var done: Bool
    @Default public var followRequests: Int
}
public struct SearchResponse: Codable {
    @Default public var items: [Post]
    @Default public var users: [SearchUser]
    /// When what was searched for is a trend.
    public var trend: TrendStory?
}

public struct Trend: Codable, Equatable, Identifiable {
    /// The topic; only a hashtag when it starts with one.
    @Default public var hashtag: String
    @Default public var count: Int
    /// What's going on, in one line by Serika's AI.
    @Default public var line: String
    @Default public var category: String
    @Default public var people: Int
    @Default public var faces: [TrendFace]
    public var picture: String?
    @Default public var isNew: Bool
    public var id: String { hashtag }
}
public struct TrendFace: Codable, Equatable {
    @Default public var username: String
    @Default public var name: String
    public var avatar: String?
}
public struct TrendStory: Codable, Equatable {
    @Default public var topic: String
    @Default public var line: String
    @Default public var category: String
}
public struct TrendingResponse: Codable { @Default public var trending: [Trend] }

public struct Notice: Codable, Equatable, Identifiable {
    @Default public var id: String
    @Default public var type: String
    @Default public var read: Bool
    @Default public var createdAt: String
    public var fromUser: PublicUser
    public var href: String?
    public var excerpt: String?
    /// The excerpt with emojis as tokens, and those emojis.
    public var content: String?
    @Default public var customEmojis: [CustomEmoji]
    enum CodingKeys: String, CodingKey { case id = "_id", type, read, createdAt, fromUser, href, excerpt, content, customEmojis }
}
public struct NoticePage: Codable {
    @Default public var items: [Notice]
    public var nextCursor: String?
    @Default public var unreadCount: Int
    @Default public var followRequests: Int
}

public struct Gif: Codable, Equatable, Identifiable {
    public struct Preview: Codable, Equatable { public var still: String?; public var webm: String?; public var mp4: String? }
    @Default public var id: String
    @Default public var title: String
    @Default public var url: String
    public var preview: Preview?
    @Default public var width: Int
    @Default public var height: Int
    public var shape: Double { min(max(Double(max(width, 1)) / Double(max(height, 1)), 0.55), 2.2) }
}
public struct GifPage: Codable {
    @Default public var gifs: [Gif]
    public var next: String?
}

public struct DmUser: Codable, Equatable, Identifiable {
    @Default public var id: String
    @Default public var username: String
    @Default public var name: String
    public var avatar: String?
    @Default public var isVerified: Bool
    public var tokaUsername: String?
}

public struct Conversation: Codable, Equatable, Identifiable {
    public struct Last: Codable, Equatable {
        @Default public var preview: String
        public var authorId: String?
        @Default public var createdAt: String
    }
    @Default public var kind: String
    @Default public var id: String
    @Default public var channelId: String
    @Default public var name: String
    public var avatar: String?
    @Default public var members: [DmUser]
    public var lastMessage: Last?
    @Default public var unread: Int
    @Default public var e2ee: Bool
    @Default public var webUrl: String
    /// Somebody new, who waits for a yes.
    @Default public var request: Bool
    /// Set when there's just one other person.
    public var other: DmUser? { members.count == 1 ? members[0] : nil }
}
public struct ConversationList: Codable {
    @Default public var me: String
    @Default public var conversations: [Conversation]
    @Default public var requests: [Conversation]
}

public struct Attachment: Codable, Equatable, Identifiable {
    @Default public var id: String
    @Default public var url: String
    @Default public var filename: String
    @Default public var contentType: String
    public var width: Int?
    public var height: Int?
}

/// A sealed message, as SerikaCord keeps it (Seal.swift opens and makes them).
public struct Envelope: Codable, Equatable {
    public struct Key: Codable, Equatable {
        public let r: String, iv: String, k: String
        public init(r: String, iv: String, k: String) { self.r = r; self.iv = iv; self.k = k }
    }
    public let v: Int, sd: String, epk: String, iv: String, ct: String, cm: String
    public var sig: String
    public let keys: [Key]
    public init(v: Int, sd: String, epk: String, iv: String, ct: String, cm: String, sig: String, keys: [Key]) {
        self.v = v; self.sd = sd; self.epk = epk; self.iv = iv; self.ct = ct; self.cm = cm; self.sig = sig; self.keys = keys
    }
}

/// Something that may be odd: it's then empty, and what it's in still arrives.
public struct Maybe<T: Codable & Equatable>: Codable, Equatable {
    public var value: T?
    public init(_ value: T?) { self.value = value }
    public init(from decoder: Decoder) throws { value = try? T(from: decoder) }
    public func encode(to encoder: Encoder) throws { try value?.encode(to: encoder) }
}

public struct Message: Codable, Equatable, Identifiable {
    @Default public var id: String
    @Default public var channelId: String
    @Default public var content: String
    public var authorId: String?
    public var author: DmUser?
    @Default public var createdAt: String
    @Default public var edited: Bool
    @Default public var attachments: [Attachment]
    @Default public var emojis: [CustomEmoji]
    public var system: String?
    @Default public var encrypted: Bool
    public var envelope: Maybe<Envelope>?
    @Default public var pending: Bool
    @Default public var failed: Bool

    public init(id: String, content: String, authorId: String?, createdAt: String, emojis: [CustomEmoji], pending: Bool) {
        self.id = id; self.content = content; self.authorId = authorId; self.createdAt = createdAt
        self.emojis = emojis; self.pending = pending
        edited = false; attachments = []; encrypted = false; failed = false; channelId = ""
    }
}
/// A conversation with new or changed messages put in, oldest first.
public func merged(_ old: [Message], with fresh: [Message]) -> [Message] {
    var byId: [String: Message] = [:]
    for m in old + fresh { byId[m.id] = m }
    let dated: [(at: Date, message: Message)] = byId.values.map { (parseTime($0.createdAt), $0) }
    let sorted = dated.sorted { a, b in
        if a.at != b.at { return a.at < b.at }
        return a.message.id < b.message.id
    }
    return sorted.map(\.message)
}

public struct ThreadPage: Codable {
    @Default public var me: String
    public var channelId: String?
    @Default public var messages: [Message]
    @Default public var hasMore: Bool
    @Default public var e2ee: Bool
    public var conversation: Conversation?
}
public struct SentMessage: Codable { public var message: Message? }

public struct EmailPrefs: Codable, Equatable {
    @Default public var enabled: Bool
    @Default public var mentions: Bool
    @Default public var replies: Bool
    @Default public var follows: Bool
    @Default public var likes: Bool
    @Default public var retweets: Bool
}
public struct EmailPrefsBody: Codable { public var emailNotifications: EmailPrefs }

public struct ServerConfig: Codable {
    public var accountsUrl: String?
    public var adPlacementId: Int?
    @Default public var assistant: Bool
    public init() { assistant = false }
    public var accounts: String { accountsUrl ?? "https://accounts.serika.dev" }
}
public struct UnreadCount: Codable { @Default public var count: Int }

/// Can someone get SerikaCord messages, and at which address.
public struct Peer: Codable {
    @Default public var available: Bool
    public var recipientId: String?
}

/// Someone on the viewer's block or mute list, which is SerikaCord's.
public struct Related: Codable, Equatable, Identifiable {
    @Default public var cordId: String
    @Default public var name: String
    @Default public var cordUsername: String
    public var avatar: String?
    public var user: PublicUser?
    public var id: String { cordId }
}
public struct Relationships: Codable {
    @Default public var blocked: [Related]
    @Default public var muted: [Related]
    public var available: Bool?
}

public struct EmbedInfo: Codable { public var title: String?; public var author: String?; public var thumbnail: String? }

/// A Serika Ads native ad, as in src/lib/ads.ts on the website.
public struct Ad: Codable, Equatable, Identifiable {
    public struct Look: Codable, Equatable { public var buttonText: String? }
    static let home = "https://cdn.serika.dev"

    @Default public var id: Int
    @Default public var title: String
    public var description: String?
    public var imageUrl: String?
    @Default public var clickUrl: String
    @Default public var impressionPixel: String
    public var uiConfig: Look?

    public var host: String {
        guard let to = URLComponents(string: clickUrl)?.queryItems?.first(where: { $0.name == "redirect" })?.value, let host = URLComponents(string: to)?.host else { return "" }
        return host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
    }
    public var button: String {
        let text = String((uiConfig?.buttonText ?? "").prefix(30))
        return text.trimmingCharacters(in: .whitespaces).isEmpty ? "Learn more" : text
    }
    /// Clicks and views are only ever reported to Serika Ads itself.
    public var valid: Bool { id > 0 && !title.isEmpty && clickUrl.hasPrefix(Ad.home + "/") && impressionPixel.hasPrefix(Ad.home + "/") }
    public static func address(_ placement: Int) -> String { "\(home)/api/embed?placementId=\(placement)&type=native&format=json" }
}

/// After the 4th post, then every 12th, like the website.
public func isAdPosition(_ index: Int) -> Bool { index >= 3 && (index - 3) % 12 == 0 }
