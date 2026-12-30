import Foundation
import Observation

/// One post, wherever it's shown. Each has its own box, so a like redraws that
/// post and not every list on screen.
@Observable
final class PostBox: Identifiable {
    let id: String
    var post: Post?
    init(_ post: Post) { id = post.id; self.post = post }
}

/// A cursor-paged list of posts. It holds ids only: the posts live in the store,
/// so a like in one place shows everywhere at once. Lists outlive their screens,
/// which is why going back or switching tabs is instant.
@MainActor @Observable
final class PostList {
    @ObservationIgnored private unowned let store: Store
    @ObservationIgnored let url: String
    @ObservationIgnored private let file: String?
    @ObservationIgnored private let newsUrl: String?

    private(set) var ids: [String] = []
    private(set) var refreshing = false
    private(set) var loadingMore = false
    private(set) var error: String?
    /// Whether the server has answered at least once (until then an empty list means "loading").
    private(set) var loaded = false
    private(set) var ended = false
    /// New posts waiting above the list; `showNewer` puts them in, so nothing moves while you read.
    private(set) var newer: [String] = []
    /// Goes up when there may be something new. Whoever shows the list then calls `look`.
    private(set) var nudges = 0
    private(set) var repostedBy: [String: PublicUser] = [:]

    @ObservationIgnored private var cursor: String?
    @ObservationIgnored private var refreshedAt = Date.distantPast
    @ObservationIgnored private var asOf: Double?
    @ObservationIgnored private var looked = 0

    init(_ store: Store, _ url: String, file: String? = nil, newsUrl: String? = nil) {
        self.store = store
        self.url = url
        self.file = file
        self.newsUrl = newsUrl
    }

    /// Somebody's own posts: the pinned one is on top, and says so.
    var pins: Bool { url.hasPrefix("/api/users/") && url.hasSuffix("/tweets") }

    func nudge() { nudges += 1 }

    func restore() {
        guard ids.isEmpty, let file, let page: PostPage = store.disk.read(file) else { return }
        show(page.items)
        cursor = page.nextCursor
        asOf = page.asOf
    }

    private func show(_ items: [Post]) {
        take(items)
        var seen = Set<String>()
        ids = items.map(\.id).filter { seen.insert($0).inserted }
        newer = []
    }

    private func take(_ items: [Post]) {
        store.put(items)
        for p in items { if let by = p.retweetedBy { repostedBy[p.id] = by } }
    }

    private func page(_ from: String?, at: String? = nil) -> String {
        let at = at ?? url
        return at + (at.contains("?") ? "&" : "?") + "limit=20" + (from.map { "&cursor=\(enc($0))" } ?? "")
    }

    func refresh() async {
        guard !refreshing else { return }
        refreshing = true
        error = nil
        do {
            looked = nudges
            let answer: PostPage = try await store.api.get(page(nil))
            show(answer.items)
            cursor = answer.nextCursor
            asOf = answer.asOf
            ended = answer.nextCursor == nil
            loaded = true
            refreshedAt = Date()
            if let file { store.disk.write(file, answer) }
        } catch { if !error.isCancelled { self.error = error.friendly("Could not load posts") } }
        refreshing = false
        // A page can come back empty (its posts were deleted) with more behind it.
        if ids.isEmpty, loaded, !ended, error == nil { await more() }
    }

    /// Look for new posts, without touching what's on screen.
    func look() async {
        guard looked != nudges, loaded, !refreshing else { return }
        let at = nudges
        if ids.isEmpty { return await refresh() }
        guard let top: PostPage = try? await store.api.get(page(nil, at: newsUrl ?? url)) else { return }
        looked = at
        if refreshing { return }
        store.put(top.items)
        let found = news(top.items, known: Set(ids), ranked: newsUrl != nil, asOf: asOf)
        newer = found.map(\.id)
        // Sent from your other device: no need to announce that.
        if found.allSatisfy({ $0.user.id == store.me?.id }) { await showNewer() }
    }

    /// Put the new posts on top. After a long time away that would leave a gap, so then the list starts over.
    func showNewer() async {
        if newer.count >= 15 { return await refresh() }
        ids = newer + ids.filter { !newer.contains($0) }
        newer = []
    }

    func refreshIfStale(_ age: TimeInterval = 60) async { if Date().timeIntervalSince(refreshedAt) > age { await refresh() } }

    func more() async {
        guard let from = cursor, !loadingMore, !refreshing, !ended else { return }
        loadingMore = true
        error = nil
        var again = false
        do {
            let answer: PostPage = try await store.api.get(page(from))
            take(answer.items)
            var known = Set(ids)
            let fresh = answer.items.map(\.id).filter { known.insert($0).inserted }
            ids += fresh
            cursor = answer.nextCursor
            ended = answer.nextCursor == nil
            again = fresh.isEmpty && !ended
        } catch { if !error.isCancelled { self.error = error.friendly("Could not load more") } }
        loadingMore = false
        if again { await more() }
    }

    func prepend(_ id: String) { ids = [id] + ids.filter { $0 != id } }
    func append(_ id: String) { ids = ids.filter { $0 != id } + [id] }
    func remove(_ matches: (String) -> Bool) {
        if newer.contains(where: matches) { newer.removeAll(where: matches) }
        if ids.contains(where: matches) { ids.removeAll(where: matches) }
    }
}

/// Everything the app knows, for as long as it's running.
@MainActor @Observable
final class Store {
    @ObservationIgnored let api = Api()
    @ObservationIgnored let disk = DiskCache()
    /// Encrypted chats.
    @ObservationIgnored private(set) var e2ee: E2ee!
    @ObservationIgnored private var boxes: [String: PostBox] = [:]
    @ObservationIgnored private var lists: [String: PostList] = [:]
    @ObservationIgnored private(set) var forYou: PostList!
    @ObservationIgnored private(set) var following: PostList!
    @ObservationIgnored private(set) var latest: PostList!
    @ObservationIgnored private(set) var live: LiveToka!
    @ObservationIgnored let emojiNames = EmojiNames()
    var feeds: [PostList] { [forYou, following, latest] }

    var profiles: [String: Profile] = [:]
    private(set) var me: Profile?
    private(set) var signedIn = false
    /// Looking around without an account.
    private(set) var guest = UserDefaults.standard.bool(forKey: "guest")
    /// Show the sign-in screen, because a guest tried something that needs an account.
    var asking = false
    var unreadNotices = 0
    var unreadMessages = 0
    /// Goes up with every new notification, for the list of them.
    private(set) var noticed = 0
    private(set) var config = ServerConfig()
    private(set) var emojiGroups: [EmojiGroup]?
    /// A short message at the top of the screen.
    var notice: String?
    /// What to go on with once the terms are accepted.
    var terms: (() -> Void)?

    /// Runs before the session ends, while calls still work (forgets this phone for push).
    @ObservationIgnored var beforeSignOut: () async -> Void = {}

    init() {
        latest = list("/api/tweets?feed=latest")
        // In an order of its own (the server's for-you.ts), so its news comes from Latest.
        forYou = list("/api/tweets?feed=all", file: "feed-all.json", newsUrl: latest.url)
        following = list("/api/tweets?feed=following", file: "feed-following.json")
        live = LiveToka(self)
        e2ee = E2ee(self)
        signedIn = api.signedIn
        // The Keychain outlives the app: keys from before it was removed go.
        if signedIn { OpenedFiles.clear() } else { e2ee.forget() }
        api.onSignedOut = { [weak self] in Task { @MainActor in self?.signedOut() } }
        // What was on screen last time.
        if signedIn { me = disk.read("me.json") }
        if signedIn || guest { forYou.restore() }
    }

    func list(_ url: String, file: String? = nil, newsUrl: String? = nil) -> PostList {
        if let l = lists[url] { return l }
        let l = PostList(self, url, file: file, newsUrl: newsUrl)
        lists[url] = l
        return l
    }

    func box(_ id: String) -> PostBox? { boxes[id] }
    func post(_ id: String) -> Post? { boxes[id]?.post }
    func put(_ items: [Post]) {
        for p in items { if let b = boxes[p.id] { if b.post != p { b.post = p } } else { boxes[p.id] = PostBox(p) } }
    }
    private func edit(_ id: String, _ change: (inout Post) -> Void) {
        guard let b = boxes[id], var p = b.post else { return }
        change(&p)
        b.post = p
    }

    func say(_ message: String) { notice = message }

    // MARK: Who's here

    func lookAround(_ on: Bool = true) {
        guest = on
        asking = false
        UserDefaults.standard.set(on, forKey: "guest")
    }
    /// True when signed in; otherwise it offers to.
    func mayAct() -> Bool {
        if !signedIn { asking = true }
        return signedIn
    }
    /// Writing needs the terms accepted once (the App Store asks for it before the first post).
    func mayWrite(_ then: @escaping () -> Void) {
        guard mayAct() else { return }
        if me?.termsAccepted == false { terms = then } else { then() }
    }
    /// Your own place in an organisation: accept, decline or leave.
    func membership(_ org: String, _ action: String) async throws {
        let r: ProfileResponse = try await api.send("POST", "/api/users/\(enc(org))/membership", ["action": action])
        profiles[r.user.username.lowercased()] = r.user
        if action != "decline" { await loadMe() }
    }
    /// One of your choices about who sees and answers what.
    func privacy(_ field: String, _ value: Any, _ change: (inout Profile) -> Void) async throws {
        guard let before = me else { return }
        var p = before
        change(&p)
        updateMe(p)
        do { try await api.call("PUT", "/api/profile/privacy", [field: value]) } catch { updateMe(before); throw error }
    }
    /// Someone who follows you doesn't any more. They aren't told.
    func removeFollower(_ username: String) async throws {
        try await api.call("DELETE", "/api/users/\(enc(username))/follower")
        if var p = profiles[username.lowercased()] { p.followsYou = false; p.followingCount = max(p.followingCount - 1, 0); profiles[username.lowercased()] = p }
        if var p = me { p.followersCount = max(p.followersCount - 1, 0); updateMe(p) }
    }
    /// Who can reply to a post that's already there.
    func audience(_ id: String, _ who: String) {
        let before = post(id)?.replyAudience
        optimistic(id, { $0.replyAudience = who == "everyone" ? nil : who }, undo: { $0.replyAudience = before }) { _ in
            try await self.api.call("PUT", "/api/tweets/\(id)/audience", ["replyAudience": who])
            self.say("Changed who can reply")
        }
    }
    /// The question about new terms stays until the server knows the answer.
    func confirmLegal(_ update: LegalUpdate) async throws {
        do { try await api.call("POST", "/api/profile/terms", ["version": update.version]) } catch {
            // Changed again in the meantime: show the newest.
            if (error as? ApiError)?.code == "LEGAL_CHANGED" { await loadMe() }
            throw error
        }
        guard var p = me else { return }
        p.legalUpdate = nil
        p.termsAccepted = true
        updateMe(p)
    }
    func acceptTerms() {
        let next = terms
        terms = nil
        me?.termsAccepted = true
        Task { do { try await api.call("POST", "/api/profile/terms") } catch { me?.termsAccepted = false } }
        next?()
    }

    func loadMe() async {
        guard signedIn, let r: ProfileResponse = try? await api.get("/api/profile") else { return }
        updateMe(r.user)
    }
    func updateMe(_ p: Profile) {
        me = p
        profiles[p.username.lowercased()] = p
        disk.write("me.json", p)
    }
    func loadConfig() async { if let c: ServerConfig = try? await api.get("/api/config") { config = c } }
    func loadUnread() async {
        guard signedIn else { return }
        if let r: NoticePage = try? await api.get("/api/notifications?countOnly=1") { unreadNotices = r.unreadCount }
        if let r: UnreadCount = try? await api.get("/api/messages/unread") { unreadMessages = r.count }
    }
    func loadEmojis() async {
        guard emojiGroups == nil, signedIn, let r: EmojiGroups = try? await api.get("/api/emojis") else { return }
        emojiNames.learn(r.groups)
        emojiGroups = r.groups
    }

    func signIn(email: String, password: String, code: String) async throws {
        try await api.call("POST", "/api/auth/login", ["email": email.trimmingCharacters(in: .whitespaces), "password": password, "twoFactorCode": code.isEmpty ? nil : code])
        signedIn = true
        lookAround(false)
        Task { await forYou.refresh() }
        await loadMe()
    }
    func signOut() async {
        await beforeSignOut()
        await e2ee.revoke()
        _ = try? await api.call("POST", "/api/auth/logout")
        signedOut()
    }
    private func signedOut() {
        live.stop()
        api.forgetSession()
        disk.clear()
        e2ee.forget()
        boxes = [:]
        profiles = [:]
        for l in lists.values { l.remove { _ in true } }
        lists = lists.filter { l in feeds.contains { $0.url == l.key } }
        me = nil
        emojiGroups = nil
        unreadNotices = 0
        unreadMessages = 0
        signedIn = false
    }
    /// Erase the Toka profile and everything in it; this phone is signed out with it.
    func deleteProfile(_ username: String) async throws {
        await beforeSignOut()
        await e2ee.revoke()
        try await api.call("DELETE", "/api/profile", ["confirm": username])
        signedOut()
    }

    // MARK: Things people do

    /// Show the change now, tell the server after, and undo it if that fails.
    private func optimistic(_ id: String, _ change: (inout Post) -> Void, undo: @escaping (inout Post) -> Void, _ request: @escaping (Post) async throws -> Void) {
        guard let post = post(id) else { return }
        edit(id, change)
        Task {
            do { try await request(post) } catch {
                edit(id, undo)
                say(error.friendly())
            }
        }
    }

    func like(_ id: String) {
        guard mayAct(), let on = post(id).map({ !$0.isLiked }) else { return }
        let set = { (active: Bool) in { (p: inout Post) in if p.isLiked != active { p.isLiked = active; p.likesCount = max(p.likesCount + (active ? 1 : -1), 0) } } }
        optimistic(id, set(on), undo: set(!on)) { try await self.api.call("POST", "\($0.api)/like", ["active": on]) }
    }
    func repost(_ id: String) {
        guard mayAct(), let on = post(id).map({ !$0.isRetweeted }) else { return }
        let set = { (active: Bool) in { (p: inout Post) in if p.isRetweeted != active { p.isRetweeted = active; p.retweetsCount = max(p.retweetsCount + (active ? 1 : -1), 0) } } }
        optimistic(id, set(on), undo: set(!on)) { try await self.api.call("POST", "\($0.api)/retweet", ["active": on]) }
    }
    func bookmark(_ id: String) {
        guard mayAct(), let on = post(id).map({ !$0.isBookmarked }) else { return }
        optimistic(id, { $0.isBookmarked = on }, undo: { $0.isBookmarked = !on }) { _ in
            try await self.api.call("POST", "/api/bookmarks", ["tweetId": id, "active": on])
            self.say(on ? "Added to bookmarks" : "Removed from bookmarks")
        }
    }
    func vote(_ id: String, _ option: Int) {
        guard mayAct(), let before = post(id)?.poll else { return }
        optimistic(id, { $0.poll = before.voting(option) }, undo: { $0.poll = before }) { try await self.api.call("POST", "\($0.api)/vote", ["optionIndex": option]) }
    }
    func follow(_ username: String, _ on: Bool) {
        guard mayAct() else { return }
        let key = username.lowercased(), before = profiles[key]
        // A private profile is asked first.
        let asks = on && before?.isPrivate == true && before?.isFollowing != true
        let set = { (active: Bool, asked: Bool) in
            guard var p = self.profiles[key] else { return }
            p.followersCount = max(p.followersCount + (active ? 1 : 0) - (p.isFollowing ? 1 : 0), 0)
            p.isFollowing = active
            p.requested = asked
            self.profiles[key] = p
        }
        set(on && !asks, asks)
        Task {
            do {
                let now: Followed = try await api.send("POST", "/api/users/\(enc(username))/follow", ["active": on])
                set(now.isFollowing, now.requested)
                if now.requested { say("Asked to follow @\(username)") }
                if before?.isPrivate == true, before?.isFollowing == true, !now.isFollowing { await left(username) }
            } catch {
                set(before?.isFollowing ?? !on, before?.requested ?? false)
                say(error.friendly())
            }
        }
    }
    /// Everything on somebody's profile, once more.
    func reopen(_ username: String) async {
        let base = "/api/users/\(enc(username))/"
        for l in lists.values where l.url.hasPrefix(base) { await l.refresh() }
    }
    /// No longer following a private profile: its posts go.
    private func left(_ username: String) async {
        let key = username.lowercased(), theirs = Set(boxes.values.compactMap(\.post).filter { $0.user.username.lowercased() == key }.map(\.id))
        for l in lists.values { l.remove(theirs.contains) }
        if let r: ProfileResponse = try? await api.get("/api/users/\(enc(username))") { profiles[key] = r.user }
    }
    /// Keep one of your posts on top of your profile, in the place of the one before, or stop that.
    func pin(_ id: String) async throws {
        guard let me, let on = post(id).map({ !$0.pinned }) else { return }
        try await api.call("POST", "/api/tweets/\(id)/pin", ["active": on])
        for (key, b) in boxes where b.post?.user.id == me.id && b.post?.pinned != (on && key == id) { edit(key) { $0.pinned = on && key == id } }
        say(on ? "Pinned to your profile" : "Unpinned")
        await lists["/api/users/\(enc(me.username))/tweets"]?.refresh()
    }
    func delete(_ id: String) async throws {
        guard let p = post(id) else { return }
        try await api.call("DELETE", "\(p.api)/delete")
        gone(id)
        say("Post deleted")
    }
    func report(kind: String, id: String, reason: String, username: String? = nil, excerpt: String? = nil) async throws {
        try await api.call("POST", "/api/report", ["kind": kind, "id": id, "reason": reason, "username": username, "excerpt": excerpt])
        say("Report sent. Thank you.")
    }
    /// Block or mute: their posts leave the feeds straight away.
    func relate(_ username: String, _ kind: String, _ on: Bool) async throws {
        try await api.call(on ? "POST" : "DELETE", "/api/users/\(enc(username))/\(kind)")
        let key = username.lowercased(), block = kind == "block"
        if var p = profiles[key] {
            if block { p.isBlocked = on; if on { p.isFollowing = false } } else { p.isMuted = on }
            profiles[key] = p
        }
        if on {
            let theirs = Set(boxes.values.compactMap(\.post).filter { $0.user.username.lowercased() == key }.map(\.id))
            for l in block ? Array(lists.values) : feeds { l.remove(theirs.contains) }
        }
        say("\(block ? on ? "Blocked" : "Unblocked" : on ? "Muted" : "Unmuted") @\(username)")
    }
    /// Runs something that may fail, and says so when it does.
    func attempt(_ work: @escaping () async throws -> Void) { Task { do { try await work() } catch { say(error.friendly()) } } }

    /// A post the viewer just sent: put it where they'd look for it.
    func created(_ p: Post) {
        put([p])
        if !p.isReply {
            feeds.forEach { $0.prepend(p.id) }
            if let me { lists["/api/users/\(enc(me.username))/tweets"]?.prepend(p.id) }
            return
        }
        guard let parent = p.parentId ?? p.tweetId else { return }
        // The server sends the new total itself; adding one as well would count it twice.
        if !live.on { edit(parent) { $0.repliesCount += 1 } }
        lists["/api/\(p.parentId != nil ? "replies" : "tweets")/\(parent)/replies"]?.append(p.id)
    }

    // MARK: What others do (Live.swift)

    /// New totals for a post, from the server.
    func counted(_ id: String, likes: Int?, retweets: Int?, replies: Int?) {
        edit(id) { p in
            if let likes { p.likesCount = likes }
            if let retweets { p.retweetsCount = retweets }
            if let replies { p.repliesCount = replies }
        }
    }
    /// Take a post off every list.
    func gone(_ id: String) {
        for l in lists.values { l.remove { $0 == id } }
        boxes[id]?.post = nil
        boxes[id] = nil
    }
    /// Read one post again. False when it can't be seen (any more).
    @discardableResult
    func fetch(_ id: String, reply: Bool) async -> Bool {
        if reply { if let r: ReplyResponse = try? await api.get("/api/replies/\(id)") { put([r.reply]); return true } }
        else if let r: TweetResponse = try? await api.get("/api/tweets/\(id)") { put([r.tweet]); return true }
        return false
    }
    /// Replies on screen right now, by address.
    @ObservationIgnored private var open: [String: Int] = [:]
    func watchReplies(_ list: PostList, _ on: Bool) {
        let n = (open[list.url] ?? 0) + (on ? 1 : -1)
        open[list.url] = n > 0 ? n : nil
    }
    /// Somebody replied: show it if that's the conversation being read.
    func replied(_ id: String, tweetId: String, parentId: String?) {
        let url = parentId.map { "/api/replies/\($0)/replies" } ?? "/api/tweets/\(tweetId)/replies"
        guard open[url] != nil else { return }
        Task { if await fetch(id, reply: true) { lists[url]?.append(id) } }
    }
    func notified() {
        noticed += 1
        // How many ask to follow comes with it.
        Task { await loadUnread(); if me?.isPrivate == true { await loadMe() } }
    }

    // MARK: Ads

    @ObservationIgnored private var slots: [String: Ad?] = [:]
    @ObservationIgnored private var seen = Set<String>()
    /// Serika+ members never load an ad; nor does anyone signed in until we know whether they are one.
    var placement: Int? { !signedIn || me?.isPremium == false ? config.adPlacementId : nil }

    /// Ads by slot for as long as the app runs, so scrolling back shows (and counts) the same one.
    func ad(_ slot: String) async -> Ad? {
        guard let placement else { return nil }
        if let known = slots[slot] { return known }
        let ad: Ad? = try? await api.get(Ad.address(placement))
        slots[slot] = .some(ad?.valid == true ? ad : nil)
        return ad?.valid == true ? ad : nil
    }
    /// Counted once per slot, after a second on screen.
    func viewed(_ slot: String, _ ad: Ad) {
        if seen.insert(slot).inserted { Task { _ = try? await api.call("GET", ad.impressionPixel) } }
    }

    // MARK: GIFs

    struct GifsSeen { var gifs: [Gif]; var next: String?; var at = Date() }
    /// GIF lists seen since the app started: `trending`, `favorites`, or `q:` and what's searched for.
    @ObservationIgnored private(set) var gifs: [String: GifsSeen] = [:]

    func loadGifs(_ key: String, after: GifsSeen? = nil) async throws -> GifsSeen {
        let base = key == "trending" ? "/api/gifs/trending?" : key == "favorites" ? "/api/gifs/favorites?" : "/api/gifs/search?q=\(enc(String(key.dropFirst(2))))&"
        let page: GifPage = try await api.get(base + (after?.next.map { "cursor=\(enc($0))" } ?? ""))
        var known = Set<String>()
        let all = ((after?.gifs ?? []) + page.gifs).filter { known.insert($0.id).inserted }
        let now = GifsSeen(gifs: all, next: page.next)
        if gifs.count > 40 { gifs = gifs.filter { ["trending", "favorites"].contains($0.key) } }
        gifs[key] = now
        return now
    }
    func star(_ gif: Gif, _ on: Bool) async throws {
        if on { try await api.call("POST", "/api/gifs/favorites", ["id": gif.id]) } else { try await api.call("DELETE", "/api/gifs/favorites?id=\(enc(gif.id))") }
        gifs["favorites"] = nil
    }
}
