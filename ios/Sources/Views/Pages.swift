import SwiftUI

/// A post with what it answers above it and the replies below. Known posts show before anything loads.
struct ThreadView: View {
    let kind: String, id: String
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var above: [String] = []
    @State private var problem: String?
    @State private var missing = false
    @State private var closed = false
    @State private var known = false
    @State private var gaveUp = false
    private var api: String { "/api/\(kind == "reply" ? "replies" : "tweets")/\(id)" }

    var body: some View {
        let replies = store.list("\(api)/replies"), post = store.post(id)
        let waiting = !gaveUp && store.config.assistant && post.map(asksSerika) == true && !replies.ids.contains { store.post($0)?.user.isAssistant == true }
        Page(title: kind == "reply" ? "Thread" : "Post") {
            Group {
                // Gone from the server, or just deleted here.
                if closed { Empty(icon: "lock", title: "This post is private", text: "Only people who follow this profile can see its posts.").frame(maxHeight: .infinity, alignment: .top) }
                else if missing || (post == nil && known) { Empty(icon: "magnifyingglass", title: "This post isn’t available", text: "It may have been deleted, or it’s from someone you blocked.").frame(maxHeight: .infinity, alignment: .top) }
                else if let post {
                    ScrollViewReader { reader in
                        ScrollView {
                            LazyVStack(spacing: 0) {
                                ForEach(above, id: \.self) { PostRow(id: $0, line: true, inThread: true) }
                                PostDetail(post: post).id("post")
                                if waiting { SerikaWriting() }
                                ForEach(Array(replies.ids.enumerated()), id: \.element) { i, id in
                                    PostRow(id: id, inThread: true).transition(.opacity.combined(with: .move(edge: .top))).onAppear { if i >= replies.ids.count - 10 { Task { await replies.more() } } }
                                }
                                if let e = replies.error { Failed(message: e) { Task { await replies.refresh() } } }
                                else if replies.ids.isEmpty, replies.loaded, !waiting { Empty(icon: "bubble.left", title: "No replies yet", text: post.canReply == false ? "" : "Start the conversation.") }
                                else if replies.loadingMore || (replies.refreshing && replies.ids.isEmpty) { Spinner() }
                                Color.clear.frame(height: 30)
                            }
                            .animation(Move.page, value: replies.ids)
                        }
                        .refreshable { await load() }
                        // Open on the post itself, with what it answers just above.
                        .onChange(of: above.count) { if !above.isEmpty { reader.scrollTo("post", anchor: .top) } }
                    }
                    .safeAreaInset(edge: .bottom, spacing: 0) {
                        if post.canReply == false { Text(audienceNote(post)).font(T.small).foregroundStyle(C.muted).multilineTextAlignment(.center).frame(maxWidth: .infinity).padding(16).background(C.bg) } else { Button { nav.compose(replyTo: id, store) } label: {
                            HStack(spacing: 12) { if let me = store.me { Avatar(me.avatar, me.name, 36) }; Text("Reply to @\(post.user.username)").font(T.body).foregroundStyle(C.muted).lineLimit(1).padding(.leading, store.me == nil ? 10 : 0); Spacer() }
                                .padding(.horizontal, 9).frame(minHeight: 54).glass(interactive: true)
                        }
                        .buttonStyle(Press(scale: 0.98)).padding(.horizontal, 14).padding(.vertical, 6) }
                    }
                } else if let problem { Failed(message: problem) { Task { await load() } }.frame(maxHeight: .infinity, alignment: .top) }
                else { ScrollView { Skeletons(count: 3) } }
            }
        }
        .task { known = post != nil; await load() }
        // Replies by others show up as they're made.
        .onAppear { store.watchReplies(replies, true) }.onDisappear { store.watchReplies(replies, false) }
        // Someone just asked @serika something here: look for its answer until it's there.
        .task(id: waiting) {
            guard waiting else { return }
            for _ in 0..<24 {
                try? await Task.sleep(for: .seconds(2.5))
                if Task.isCancelled { return }
                await replies.refresh()
            }
            gaveUp = true
        }
    }

    private func load() async {
        problem = nil
        async let answers: Void = store.list("\(api)/replies").refresh()
        do {
            if kind == "reply" {
                let r: ReplyResponse = try await store.api.get(api)
                store.put(r.thread + [r.reply])
                above = r.thread.map(\.id)
            } else {
                let r: TweetResponse = try await store.api.get(api)
                store.put([r.tweet])
            }
            known = true
        } catch {
            if let e = error as? ApiError, [403, 404].contains(e.status) { closed = e.code == "PRIVATE"; missing = true } else if !error.isCancelled, store.post(id) == nil { problem = error.friendly() }
        }
        await answers
    }

    private static let asks = Pattern("(^|[^\\w@])@serika(?!\\w)", .caseInsensitive)
    private func asksSerika(_ p: Post) -> Bool { !p.user.isAssistant && !p.user.isBot && Date().timeIntervalSince(parseTime(p.createdAt)) < 60 && (Self.asks.first(in: p.content) != nil || p.replyingTo?.isAssistant == true) }
}

private struct SerikaWriting: View {
    var body: some View {
        HStack(spacing: 12) {
            Avatar("/serika.png", "Serika")
            Text("Serika is writing").font(T.body).foregroundStyle(C.muted)
            TimelineView(.animation) { t in
                HStack(spacing: 5) { ForEach(0..<3, id: \.self) { i in
                    let up = (sin(t.date.timeIntervalSinceReferenceDate * 6 - Double(i) * 0.9) + 1) / 2
                    Circle().fill(C.accentBright).frame(width: 6, height: 6).opacity(0.25 + 0.75 * up).offset(y: -3 * up)
                } }
            }
            Spacer()
        }
        .padding(16)
    }
}

// MARK: - Explore

/// Search as you type; trending until then. `initial` is set when opened from a hashtag.
struct ExploreView: View {
    let root: Bool
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var query: String
    @State private var at = 0
    @State private var slide = Slide()
    @State private var trends: [Trend]?
    @State private var found: SearchResponse?
    @State private var error: String?
    @FocusState private var typing: Bool
    @MainActor private static var memory: [Trend]?

    init(initial: String = "", root: Bool = true) { self.root = root; _query = State(initialValue: initial); _at = State(initialValue: initial.hasPrefix("@") ? 1 : 0) }

    var body: some View {
        let q = query.trimmingCharacters(in: .whitespaces)
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                if q.isEmpty { trending } else if let error { Failed(message: error) { Task { await search(q) } } }
                else if let found { Group { if at == 0 { posts(found, q) } else { people(found, q) } }.slides(slide) } else { Skeletons() }
                Color.clear.frame(height: tabRoom)
            }
        }
        .scrollDismissesKeyboard(.immediately).swipes($at, count: q.isEmpty || found == nil ? 1 : 2, slide)
        .safeAreaInset(edge: .top, spacing: 0) {
            VStack(spacing: 6) {
                HStack(spacing: 8) {
                    if !root { GlassButton(icon: "chevron.left", label: "Back") { nav.back() } }
                    SearchField(text: $query, prompt: "Search Toka", glassy: true).focused($typing)
                }
                if !q.isEmpty { Segments(titles: ["Posts", "People"], at: $at).transition(.opacity.combined(with: .move(edge: .top))) }
            }
            .padding(.horizontal, 14).padding(.vertical, 6).background(alignment: .top) { TopShade(height: q.isEmpty ? 74 : 124) }.animation(Move.page, value: q.isEmpty)
        }
        .background(C.bg)
        .task { trends = trends ?? Self.memory; if let r: TrendingResponse = try? await store.api.get("/api/trending") { trends = r.trending; Self.memory = r.trending } else if trends == nil { trends = [] } }
        .task(id: q) {
            guard !q.isEmpty else { found = nil; return }
            if found != nil { try? await Task.sleep(for: .milliseconds(220)) } // typing; the first search starts at once
            if !Task.isCancelled { await search(q) }
        }
        .onChange(of: nav.again) { if root, nav.tab == .explore { typing = true } }
    }

    private func search(_ q: String) async {
        error = nil
        do {
            let r: SearchResponse = try await store.api.get("/api/search?q=\(enc(q))")
            store.put(r.items)
            found = r
        } catch { if !error.isCancelled { self.error = error.friendly("Search failed") } }
    }

    @ViewBuilder private var trending: some View {
        Text("Trending this week").font(T.title).foregroundStyle(C.text).padding(16)
        if let trends {
            if trends.isEmpty { Empty(icon: "number", title: "No trends yet", text: "Start one with a #hashtag.") }
            ForEach(Array(trends.enumerated()), id: \.element.id) { i, t in
                Button { nav.go(.search(t.hashtag)) } label: {
                    HStack(spacing: 16) {
                        Text("\(i + 1)").font(T.heading).foregroundStyle(C.faint).frame(width: 24, alignment: .leading)
                        VStack(alignment: .leading, spacing: 1) { Text(t.hashtag).font(T.name).foregroundStyle(C.text).lineLimit(1); Text("\(compact(t.count)) \(t.count == 1 ? "post" : "posts")").font(T.small).foregroundStyle(C.muted) }
                        Spacer()
                        Image(systemName: "chart.line.uptrend.xyaxis").foregroundStyle(C.accentBright)
                    }
                    .padding(.horizontal, 16).padding(.vertical, 14).contentShape(Rectangle()).overlay(alignment: .bottom) { Hairline() }
                }
                .buttonStyle(Press(scale: 0.98))
            }
        } else { Spinner() }
    }
    @ViewBuilder private func posts(_ r: SearchResponse, _ q: String) -> some View {
        if r.items.isEmpty { Empty(icon: "magnifyingglass", title: "No posts found", text: "Nothing for “\(q)”.") }
        ForEach(Array(r.items.enumerated()), id: \.element.id) { i, p in PostRow(id: p.id); if isAdPosition(i) { AdSlot(slot: "search:\(q)#\(i)") } }
    }
    @ViewBuilder private func people(_ r: SearchResponse, _ q: String) -> some View {
        if r.users.isEmpty { Empty(icon: "person.2", title: "No people found", text: "Nobody matches “\(q)”.") }
        ForEach(r.users) { PersonRow(user: $0) }
    }
}

private struct PersonRow<End: View>: View {
    let user: SearchUser
    /// Instead of the follow button.
    var end: End?
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var following: Bool?
    @State private var asked: Bool?
    init(user: SearchUser) where End == EmptyView { self.user = user }
    init(user: SearchUser, @ViewBuilder end: () -> End) { self.user = user; self.end = end() }
    var body: some View {
        let known = store.profiles[user.username.lowercased()], on = following ?? known?.isFollowing ?? user.isFollowing, waits = asked ?? known?.requested ?? false
        HStack(spacing: 12) {
            Avatar(user.avatar, user.name, 46)
            VStack(alignment: .leading, spacing: 1) {
                HStack(spacing: 4) { Text(user.name).font(T.name).foregroundStyle(C.text).lineLimit(1); Marks(verified: user.isVerified, kind: user.verifiedAs, ai: user.isAssistant, bot: user.isBot, org: user.org, opens: false, closed: user.isPrivate) }
                Text(user.followsYou ? "@\(user.username) · Follows you" : "@\(user.username)").font(T.small).foregroundStyle(C.muted).lineLimit(1)
                if !user.bio.isEmpty { Text(user.bio).font(T.small).foregroundStyle(C.muted).lineLimit(1) }
            }
            Spacer(minLength: 0)
            if let end { end } else if store.me?.id != user.id {
                Btn(on ? "Following" : waits ? "Requested" : "Follow", look: on || waits ? .outline : .light) {
                    guard store.mayAct() else { return }
                    store.follow(user.username, !(on || waits))
                    if on || waits { following = false; asked = false } else if user.isPrivate { asked = true } else { following = true }
                }
            }
        }
        .padding(.horizontal, 16).padding(.vertical, 12).contentShape(Rectangle()).onTapGesture { nav.profile(user.username) }.overlay(alignment: .bottom) { Hairline() }
    }
}

/// Who is part of an organisation.
struct MembersView: View {
    let username: String
    var body: some View { Page(title: "Members", subtitle: "@\(username)") { PeopleOf(username: username, which: "members") } }
}

/// Who follows someone, and whom they follow.
struct FollowListsView: View {
    let username: String
    @State private var at: Int
    @State private var slide = Slide()
    init(username: String, which: String) { self.username = username; _at = State(initialValue: which == "following" ? 1 : 0) }
    var body: some View {
        let which = at == 1 ? "following" : "followers"
        Page(title: "@\(username)") {
            VStack(spacing: 0) {
                Picker("Followers or following", selection: $at) { Text("Followers").tag(0); Text("Following").tag(1) }.pickerStyle(.segmented).padding(.horizontal, 16).padding(.vertical, 8)
                PeopleOf(username: username, which: which).id(which).slides(slide)
            }
            .swipes($at, count: 2, slide)
        }
    }
}

private struct PeopleOf: View {
    let username: String, which: String
    @Environment(Store.self) private var store
    @State private var people: [SearchUser] = []
    @State private var next: String? = "0"
    @State private var busy = false
    @State private var problem: String?
    @State private var closed = false
    private var mine: Bool { which == "followers" && store.me?.username.lowercased() == username.lowercased() }
    var body: some View {
        ScrollView {
            LazyVStack(spacing: 0) {
                ForEach(Array(people.enumerated()), id: \.element.id) { i, u in row(u).onAppear { if i >= people.count - 8 { Task { await more() } } } }
                if closed { Empty(icon: "lock", title: "This list is private", text: "Only they decide who sees it.") }
                else if let problem { Failed(message: problem) { Task { await more() } } }
                else if next != nil { Spinner() }
                else if people.isEmpty { Empty(icon: "person.2", title: ["followers": "No followers yet", "members": "No members yet"][which] ?? "Not following anyone yet", text: "They show up here.") }
                Color.clear.frame(height: 30)
            }
        }
        .task { if people.isEmpty { await more() } }
    }
    @ViewBuilder private func row(_ u: SearchUser) -> some View {
        if mine {
            PersonRow(user: u) {
                Menu { Button("Remove follower", systemImage: "person.badge.minus", role: .destructive) { store.attempt { try await store.removeFollower(u.username); withAnimation { people.removeAll { $0.id == u.id } }; store.say("\(u.name) no longer follows you") } } } label: { Image(systemName: "ellipsis").font(.system(size: 16)).foregroundStyle(C.muted).frame(width: 44, height: 44).contentShape(Rectangle()) }
                    .accessibilityLabel("More about \(u.name)")
            }
        } else { PersonRow(user: u) }
    }
    private func more() async {
        guard !busy, next != nil else { return }
        busy = true
        problem = nil
        defer { busy = false }
        do {
            // A page can come back empty, when everyone on it is suspended or blocked.
            while let from = next {
                let page: PeoplePage = try await store.api.get("/api/users/\(enc(username))/\(which)?limit=30&cursor=\(from)")
                let known = Set(people.map(\.id))
                people += page.items.filter { !known.contains($0.id) }
                next = page.nextCursor
                closed = page.closed
                if !page.items.isEmpty { break }
            }
        } catch { if !error.isCancelled { problem = error.friendly() } }
    }
}

/// Who asks to follow your private profile.
struct FollowRequestsView: View {
    @Environment(Store.self) private var store
    @State private var people: [SearchUser] = []
    @State private var next: String? = "0"
    @State private var busy = false
    @State private var problem: String?
    var body: some View {
        Page(title: "Follow requests") {
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(Array(people.enumerated()), id: \.element.id) { i, u in
                        PersonRow(user: u) {
                            HStack(spacing: 8) {
                                GlassButton(icon: "xmark", label: "Decline \(u.name)") { answer(u, "decline") }
                                Btn("Accept") { answer(u, "accept") }.accessibilityLabel("Accept \(u.name)")
                            }
                        }
                        .onAppear { if i == people.count - 1 { Task { await more() } } }
                    }
                    if let problem { Failed(message: problem) { Task { await more() } } }
                    else if next != nil { Spinner() }
                    else if people.isEmpty { Empty(icon: "person.badge.plus", title: "No follow requests", text: store.me?.isPrivate == true ? "When someone asks to follow you, you decide here." : "Your profile is public, so people follow you without asking.") }
                    Color.clear.frame(height: 30)
                }
            }
        }
        .task { if people.isEmpty { await more() } }
    }
    private func more() async {
        guard !busy, let from = next else { return }
        busy = true
        problem = nil
        defer { busy = false }
        do {
            let page: PeoplePage = try await store.api.get("/api/profile/follow-requests?limit=30&cursor=\(from)")
            let known = Set(people.map(\.id))
            people += page.items.filter { !known.contains($0.id) }
            next = page.nextCursor
        } catch { if !error.isCancelled { problem = error.friendly() } }
    }
    private func answer(_ u: SearchUser, _ action: String) {
        guard let at = people.firstIndex(where: { $0.id == u.id }) else { return }
        withAnimation(Move.page) { _ = people.remove(at: at) }
        // The pages behind it move up by one.
        next = next.flatMap(Int.init).map { String(max($0 - 1, 0)) }
        Task {
            do {
                let r: RequestAnswer = try await store.api.send("POST", "/api/users/\(enc(u.username))/request", ["action": action])
                if var me = store.me { me.followRequests = r.followRequests; if r.done, action == "accept" { me.followersCount += 1 }; store.updateMe(me) }
            } catch { withAnimation { people.insert(u, at: min(at, people.count)) }; store.say(error.friendly()) }
        }
    }
}

// MARK: - Notifications

struct NoticesView: View {
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @Environment(\.scenePhase) private var phase
    @State private var items: [Notice]?
    @State private var cursor: String?
    @State private var error: String?
    @State private var busy = false

    var body: some View {
        let active = nav.tab == .notices && phase == .active
        ScrollViewReader { reader in
            ScrollView {
                LazyVStack(spacing: 0) {
                    BigTitle(text: "Notifications").id("top")
                    if let n = store.me?.followRequests, n > 0 {
                        Button { nav.go(.followRequests) } label: {
                            HStack(spacing: 14) {
                                Image(systemName: "person.badge.plus").font(.system(size: 18)).foregroundStyle(C.accentBright).frame(width: 42, height: 42).background(C.accentSoft, in: Circle())
                                VStack(alignment: .leading, spacing: 1) { Text("Follow requests").font(T.name).foregroundStyle(C.text); Text(n == 1 ? "1 person wants to follow you" : "\(n) people want to follow you").font(T.small).foregroundStyle(C.muted) }
                                Spacer()
                                Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(C.faint)
                            }
                            .padding(.horizontal, 16).padding(.vertical, 13).contentShape(Rectangle()).overlay(alignment: .bottom) { Hairline() }
                        }
                        .buttonStyle(Press(scale: 0.98))
                    }
                    if let items {
                        if items.isEmpty { Empty(icon: "bell", title: "Nothing yet", text: "Likes, replies, mentions and new followers show up here.") }
                        ForEach(Array(items.enumerated()), id: \.element.id) { i, n in
                            NoticeRow(n: n).onAppear { if i >= items.count - 8, cursor != nil { Task { await load(more: true) } } }
                        }
                        if busy, cursor != nil { Spinner() }
                    } else if let error { Failed(message: error) { Task { await load() } } } else { Skeletons() }
                    Color.clear.frame(height: tabRoom)
                }
            }
            .refreshable { await load() }.onChange(of: nav.again) { if nav.tab == .notices { withAnimation(Move.page) { reader.scrollTo("top") } } }
        }
        .overlay(alignment: .top) { TopShade(height: 8) }
        .onAppear { if items == nil, let p: NoticePage = store.disk.read("notifications.json") { items = p.items } }
        // Opening this marks everything as read. And again whenever a new one arrives while it's open.
        .task(id: Watch(active: active, n: store.noticed)) { if active { Push.clear(); await load() } }
    }
    private struct Watch: Equatable { let active: Bool, n: Int }

    private func load(more: Bool = false) async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        error = nil
        do {
            var page: NoticePage = try await store.api.get("/api/notifications?limit=30" + (more ? cursor.map { "&cursor=\(enc($0))" } ?? "" : ""))
            var known = Set<String>()
            items = ((more ? items ?? [] : []) + page.items).filter { known.insert($0.id).inserted }
            cursor = page.nextCursor
            guard !more else { return }
            if var me = store.me, me.followRequests != page.followRequests { me.followRequests = page.followRequests; store.updateMe(me) }
            let unread = page.unreadCount
            for i in page.items.indices { page.items[i].read = true }
            store.disk.write("notifications.json", page)
            if unread > 0 { store.unreadNotices = 0; _ = try? await store.api.call("PATCH", "/api/notifications") }
        } catch { if !error.isCancelled { self.error = error.friendly() } }
    }
}

private struct NoticeRow: View {
    let n: Notice
    @Environment(Nav.self) private var nav
    private var look: (icon: String, tone: Color, verb: String) {
        switch n.type {
        case "like": return ("heart.fill", C.like, "liked your post")
        case "retweet": return ("arrow.2.squarepath", C.repost, "reposted your post")
        case "quote": return ("quote.bubble.fill", C.repost, "quoted your post")
        case "reply": return ("bubble.left.fill", C.accentBright, "replied to you")
        case "follow": return ("person.badge.plus", C.accentBright, "followed you")
        case "follow_request": return ("person.badge.plus", C.accentBright, "wants to follow you")
        case "follow_accept": return ("person.fill.checkmark", C.accentBright, "accepted your follow request")
        case "org_invite": return ("person.2.fill", C.accentBright, "invited you to be part of them")
        default: return ("at", C.accentBright, "mentioned you")
        }
    }
    var body: some View {
        HStack(alignment: .top, spacing: 14) {
            // What happened, on the corner of who did it.
            Avatar(n.fromUser.avatar, n.fromUser.name).onTapGesture { nav.profile(n.fromUser.username) }
                .overlay(alignment: .bottomTrailing) { Image(systemName: look.icon).font(.system(size: 10, weight: .bold)).foregroundStyle(look.tone).frame(width: 20, height: 20).background(look.tone.opacity(0.2), in: Circle()).background(C.bg, in: Circle()).padding(2).background(C.bg, in: Circle()).offset(x: 6, y: 4) }
            VStack(alignment: .leading, spacing: 2) {
                Text(n.fromUser.name).font(T.name).foregroundStyle(C.text) + Text(" \(look.verb) · \(shortTime(n.createdAt))").font(T.body).foregroundStyle(C.muted)
                if let text = n.content ?? n.excerpt, !text.isEmpty { RichText(text, emojis: n.customEmojis, color: ["reply", "mention", "quote"].contains(n.type) ? C.text : C.muted).lineLimit(3).allowsHitTesting(false) }
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16).padding(.vertical, 13).background(n.read ? .clear : C.accent.opacity(0.07)).contentShape(Rectangle())
        .onTapGesture { nav.open(n.href ?? "/@\(n.fromUser.username)") }.overlay(alignment: .bottom) { Hairline() }.accessibilityElement(children: .combine).accessibilityAddTraits(.isButton)
    }
}

// MARK: - Profile

struct ProfileView: View {
    let username: String
    var root = false
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var picked = 0
    @State private var slide = Slide()
    @State private var top = 0
    @State private var problem: String?
    @State private var missing = false
    @State private var ask = false
    @State private var report = false
    private static let tabs = [("tweets", "Posts", "No posts yet"), ("replies", "Replies", "No replies yet"), ("media", "Media", "No photos or videos yet"), ("likes", "Likes", "No likes yet")]

    var body: some View {
        let p = store.profiles[username.lowercased()]
        // Private likes: that tab is only there for the person themself.
        // A private profile the viewer doesn't follow has none.
        let tabs = p?.closed == true ? Array(Self.tabs.prefix(1)) : p?.likesPrivate == true && p?.isSelf != true ? Array(Self.tabs.dropLast()) : Self.tabs
        let at = min(picked, tabs.count - 1)
        ZStack(alignment: .top) {
            if missing { Empty(icon: "person", title: "This account doesn’t exist", text: "We couldn’t find @\(username).").padding(.top, 80) }
            else if let p {
                Feed(list: store.list("/api/users/\(enc(p.username))/\(tabs[at].0)"), ads: !p.isSelf && !p.isBlocked, top: top, slide: slide) {
                    ProfileHeader(p: p)
                    if !p.closed { Segments(titles: tabs.map(\.1), at: $picked).padding(.horizontal, 14).padding(.bottom, 8) }
                    if at == 3, p.isSelf, p.likesPrivate { Label("Only you can see your likes", systemImage: "lock").font(T.small).foregroundStyle(C.muted).padding(.top, 4).padding(.bottom, 8).slides(slide) }
                } nothing: {
                    if p.closed { Empty(icon: "lock", title: "This profile is private", text: p.requested ? "You asked to follow @\(p.username). Their posts show up here once they accept." : "Follow @\(p.username) to see their posts. They decide who can.") }
                    else if p.isBlocked { Empty(icon: "nosign", title: "You blocked @\(p.username)", text: "Unblock them to see their posts.") } else { Empty(icon: "pencil.line", title: tabs[at].2) }
                }
                .id(p.username + "\(at)\(p.closed)").ignoresSafeArea(edges: .top)
            } else if let problem { Failed(message: problem) { Task { await load() } }.padding(.top, 80) }
            else { ScrollView { Skeletons() }.padding(.top, 60) }
            HStack(spacing: 8) {
                if !root { GlassButton(icon: "chevron.left", label: "Back") { nav.back() } }
                Spacer()
                if p?.isSelf == true {
                    GlassButton(icon: "bookmark", label: "Bookmarks") { nav.go(.bookmarks) }
                    GlassButton(icon: "gearshape", label: "Settings") { nav.go(.settings) }
                } else if let p { menu(p) }
            }
            .padding(.horizontal, 14).padding(.vertical, 6).background(alignment: .top) { TopShade(height: 56).opacity(0.7) }
        }
        .background(C.bg).swipes($picked, count: p == nil ? 1 : tabs.count, slide).task { await load() }.onChange(of: nav.again) { if root, nav.tab == .me { top += 1 } }
    }

    private func menu(_ p: Profile) -> some View {
        Menu {
            if let url = URL(string: "\(Api.base)/@\(p.username)") { ShareLink(item: url) { Label("Share profile", systemImage: "square.and.arrow.up") } }
            if store.signedIn {
                if p.followsYou { Button("Remove follower", systemImage: "person.badge.minus") { store.attempt { try await store.removeFollower(p.username); store.say("\(p.name) no longer follows you") } } }
                Button(p.isMuted ? "Unmute @\(p.username)" : "Mute @\(p.username)", systemImage: p.isMuted ? "speaker.wave.2" : "speaker.slash") { store.attempt { try await store.relate(p.username, "mute", !p.isMuted) } }
                if p.isBlocked { Button("Unblock @\(p.username)", systemImage: "checkmark.circle") { store.attempt { try await store.relate(p.username, "block", false) } } } else { Button("Block @\(p.username)", systemImage: "nosign", role: .destructive) { ask = true } }
                Button("Report @\(p.username)", systemImage: "flag", role: .destructive) { report = true }
                if p.isMember { Button("Leave \(p.name)", systemImage: "rectangle.portrait.and.arrow.right", role: .destructive) { store.attempt { try await store.membership(p.username, "leave"); store.say("You left \(p.name)") } } }
            }
        } label: { Image(systemName: "ellipsis").font(.system(size: 17, weight: .semibold)).foregroundStyle(C.text).frame(width: 44, height: 44).glass(Circle(), interactive: true) }
            .accessibilityLabel("More")
            .confirmationDialog("Block @\(p.username)?", isPresented: $ask, titleVisibility: .visible) { Button("Block", role: .destructive) { store.attempt { try await store.relate(p.username, "block", true) } } } message: { Text("They can’t message you and you won’t see their posts. Blocks are shared with SerikaCord.") }
            .sheet(isPresented: $report) { ReportSheet(kind: "user", id: p.username).environment(store) }
    }

    private func load() async {
        problem = nil
        do {
            let r: ProfileResponse = try await store.api.get("/api/users/\(enc(username))")
            var p = r.user
            // Keep what only /api/profile knows about yourself.
            if p.isSelf { p.email = store.me?.email; p.isPremium = store.me?.isPremium; p.termsAccepted = store.me?.termsAccepted }
            // Let in, or no longer: what was in the lists isn't what belongs there now.
            let before = store.profiles[username.lowercased()]?.closed
            store.profiles[username.lowercased()] = p
            if let before, before != p.closed { await store.reopen(p.username) }
        } catch { if (error as? ApiError)?.status == 404 { missing = true } else if !error.isCancelled { problem = error.friendly() } }
    }
}

let bannerFill = LinearGradient(colors: [Color(0x2A1B55), Color(0x16112A), Color(0x0D0D14)], startPoint: .topLeading, endPoint: .bottomTrailing)

/// On an organisation's profile, for someone it invited.
private struct OrgInvite: View {
    let p: Profile
    @Environment(Store.self) private var store
    @State private var busy = false
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("\(p.name) invited you").font(T.name).foregroundStyle(C.text)
            Text("If you accept, their logo shows behind your name everywhere on Toka, and you’re in their list of members. You can leave at any time.").font(T.small).foregroundStyle(C.muted).fixedSize(horizontal: false, vertical: true)
            HStack(spacing: 8) { Btn("Accept") { answer("accept") }; Btn("Decline", look: .outline) { answer("decline") } }.padding(.top, 6).disabled(busy)
        }
        .padding(16).frame(maxWidth: .infinity, alignment: .leading).background(C.accentSoft, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    }
    private func answer(_ action: String) {
        busy = true
        Task {
            do { try await store.membership(p.username, action); if action == "accept" { store.say("You’re part of \(p.name)") } } catch { store.say(error.friendly()) }
            busy = false
        }
    }
}

/// The picture up top, and a rounded page that slides over it with who it is.
private struct ProfileHeader: View {
    let p: Profile
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var leave = false
    private let high: CGFloat = 236

    var body: some View {
        ZStack(alignment: .top) {
            // Pulled down it grows; scrolled up it drifts slower than the page.
            GeometryReader { g in
                let y = g.frame(in: .global).minY
                ZStack { bannerFill; if let b = p.banner { RemoteImage(absolute(b), side: 900) } }
                    .frame(width: g.size.width, height: high + max(y, 0)).clipped().offset(y: y > 0 ? -y : -y * 0.5)
                    .onTapGesture { if let b = p.banner { nav.viewer = Viewing(urls: [b], at: 0) } }
            }
            .frame(height: high)
            VStack(spacing: 0) {
                HStack(spacing: 7) { Text(p.name).font(T.big).foregroundStyle(C.text).lineLimit(1).minimumScaleFactor(0.7); Marks(verified: p.isVerified, kind: p.verifiedAs, ai: p.isAssistant, bot: p.isBot, org: p.org, size: 22, closed: p.isPrivate) }
                Text(p.followsYou ? "@\(p.username) · Follows you" : "@\(p.username)").font(T.body).foregroundStyle(C.muted)
                if let org = p.org { Button { nav.profile(org.username) } label: { Text("Part of \(org.name)").font(T.small).foregroundStyle(C.text.opacity(0.8)) }.padding(.top, 4) }
                if p.orgInvite { OrgInvite(p: p).padding(.top, 16) }
                if p.isVerified, let what = VerifiedBadge.label(p.verifiedAs) { Text(what).font(T.small).foregroundStyle(C.text.opacity(0.8)).padding(.top, 4) }
                if !p.bio.isEmpty { RichText(p.bio).multilineTextAlignment(.center).padding(.top, 12) }
                HStack { stat(p.tweetsCount, p.tweetsCount == 1 ? "Post" : "Posts"); Button { if store.mayAct() { nav.go(.people(p.username, following: false)) } } label: { stat(p.followersCount, p.followersCount == 1 ? "Follower" : "Followers") }; Button { if store.mayAct() { nav.go(.people(p.username, following: true)) } } label: { stat(p.followingCount, "Following") } }.buttonStyle(Press(scale: 0.95)).allowsHitTesting(!p.followsHidden).padding(.top, 18)
                if let n = p.membersCount, n > 0 { Button { nav.go(.members(p.username)) } label: { Text(n == 1 ? "1 member" : "\(compact(n)) members").font(T.button).foregroundStyle(C.accentBright).padding(.vertical, 8).padding(.horizontal, 12) }.padding(.top, 8) }
                buttons.padding(.top, 18)
                Text("Joined \(monthYear(p.createdAt))").font(T.small).foregroundStyle(C.faint).padding(.top, 14)
            }
            .padding(.horizontal, 20).padding(.top, 62).padding(.bottom, 18).frame(maxWidth: .infinity)
            .background(C.bg, in: UnevenRoundedRectangle(topLeadingRadius: 34, topTrailingRadius: 34, style: .continuous)).padding(.top, high - 34)
            Avatar(p.avatar, p.name, 104).padding(5).background(C.bg, in: Circle()).padding(.top, high - 91).onTapGesture { if let a = p.avatar { nav.viewer = Viewing(urls: [a], at: 0) } }
        }
    }
    private func stat(_ n: Int, _ label: String) -> some View { VStack(spacing: 0) { Text(compact(n)).font(T.title).foregroundStyle(C.text).contentTransition(.numericText(value: Double(n))); Text(label).font(T.small).foregroundStyle(C.muted) }.frame(maxWidth: .infinity).accessibilityElement(children: .combine) }

    @ViewBuilder private var buttons: some View {
        HStack(spacing: 10) {
            if p.isSelf { Btn("Edit profile", look: .soft, tall: true, wide: true) { nav.go(.editProfile) } }
            else if p.isBlocked { Btn("Unblock", look: .outline, tall: true, wide: true) { store.attempt { try await store.relate(p.username, "block", false) } } }
            else {
                let on = p.isFollowing || p.requested
                Btn(p.isFollowing ? "Following" : p.requested ? "Requested" : "Follow", look: on ? .outline : .light, tall: true, wide: true) { Haptic.tap(); if p.isPrivate, p.isFollowing { leave = true } else { withAnimation(Move.lively) { store.follow(p.username, !on) } } }
                    .confirmationDialog("Unfollow @\(p.username)?", isPresented: $leave, titleVisibility: .visible) { Button("Unfollow", role: .destructive) { store.follow(p.username, false) } } message: { Text("This profile is private, so you have to ask again to see their posts.") }
                if p.isAssistant { Btn("Ask something", look: .soft, tall: true, wide: true, icon: "sparkles") { nav.compose(text: "@\(p.username) ", store) } }
                else if !p.isBot { Btn("Message", look: .soft, tall: true, wide: true, icon: "envelope") { if store.mayAct() { store.attempt { try await message() } } } }
            }
        }
    }
    private func message() async throws {
        let peer: Peer = try await store.api.get("/api/messages/peer?username=\(enc(p.username))")
        if peer.available, let id = peer.recipientId { nav.go(.conversation(kind: "dm", id: id)) } else { store.say("@\(p.username) isn’t on SerikaCord yet, so they can’t get messages") }
    }
}

struct BookmarksView: View {
    @Environment(Store.self) private var store
    var body: some View {
        Page(title: "Bookmarks", subtitle: "Only you can see these") { Feed(list: store.list("/api/bookmarks"), room: 40) { Empty(icon: "bookmark", title: "Save posts for later", text: "Bookmark a post and it shows up here.") } }
    }
}
