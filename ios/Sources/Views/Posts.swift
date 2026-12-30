import SwiftUI

/// One post in a list. Reads its own box, so it's always current.
struct PostRow: View {
    let id: String
    var repostedBy: PublicUser?
    var showPinned = false
    /// Joined to the reply below it by a line.
    var line = false
    var inThread = false
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav

    var body: some View {
        if let box = store.box(id), let post = box.post {
            let open = { nav.go(.post(kind: post.isReply ? "reply" : "tweet", id: post.id)) }
            VStack(alignment: .leading, spacing: 6) {
                if showPinned, post.pinned { Label("Pinned", systemImage: "pin.fill").font(T.smallBold).foregroundStyle(C.muted).padding(.leading, 34) }
                if let by = repostedBy {
                    Label("\(by.id == store.me?.id ? "You" : by.name) reposted", systemImage: "arrow.2.squarepath").font(T.smallBold).foregroundStyle(C.muted).padding(.leading, 34)
                }
                HStack(alignment: .top, spacing: 12) {
                    Avatar(post.user.avatar, post.user.name).onTapGesture { nav.profile(post.user.username) }
                    VStack(alignment: .leading, spacing: 0) {
                        HStack(spacing: 0) { Byline(post: post); PostMenu(post: post) }
                        if post.isReply, let to = post.replyingTo, !inThread { Text("Replying to @\(to.username)").font(T.small).foregroundStyle(C.muted).padding(.bottom, 2) }
                        // Its own tap: a touch near a button would otherwise go to that button.
                        PostBody(post: post).contentShape(Rectangle()).onTapGesture(perform: open)
                        Actions(post: post)
                    }
                }
                .background(alignment: .topLeading) { if line { Rectangle().fill(C.lineStrong).frame(width: 2).padding(.top, 50).padding(.leading, 20) } }
            }
            .padding(.horizontal, 16).padding(.top, 12).contentShape(Rectangle())
            .onTapGesture(perform: open)
            .overlay(alignment: .bottom) { if !line { Hairline() } }
        }
    }
}

/// Name, badge, handle and time on one line. The time always fits; the handle gives way first, then the name.
struct Byline: View {
    let post: Post
    var body: some View {
        HStack(spacing: 4) {
            Text(post.user.name).font(T.name).foregroundStyle(C.text).layoutPriority(1)
            Marks(verified: post.user.isVerified, kind: post.user.verifiedAs, ai: post.user.isAssistant, bot: post.user.isBot, org: post.user.org, closed: post.user.isPrivate)
            Text("@\(post.user.username)").font(T.small).foregroundStyle(C.muted)
            Text("· \(shortTime(post.createdAt))\(post.isEdited ? " · edited" : "")").font(T.small).foregroundStyle(C.muted).fixedSize()
            Spacer(minLength: 0)
        }
        .lineLimit(1)
    }
}

/// Text, pictures, poll and quoted post.
struct PostBody: View {
    let post: Post
    var large = false, nested = false

    var body: some View {
        let bare = post.mediaFiles.isEmpty && post.gifUrl == nil
        let linked = bare ? linkedImages(post.content) : []
        let cut = withoutLinks(post.content, linked)
        let text = bare && linked.isEmpty ? withoutVideoLink(cut) : cut
        VStack(alignment: .leading, spacing: 10) {
            if !text.isEmpty { RichText(text, emojis: post.customEmojis, font: large ? T.large : T.body, size: large ? 18 : 15).lineLimit(nested ? 6 : nil).padding(.top, large ? 12 : 1) }
            if !post.mediaFiles.isEmpty { Covered(on: post.sensitive, pictures: post.mediaFiles.filter { !$0.isVideo }.map(\.url)) { MediaGrid(items: post.mediaFiles) } }
            else if let gif = post.gifUrl { Covered(on: post.sensitive, pictures: [gif]) { GifView(url: gif) } }
            else if linked.count == 1 { Covered(on: post.sensitive, pictures: linked) { GifView(url: linked[0], badge: linked[0].lowercased().contains(".gif")) } }
            else if !linked.isEmpty { Covered(on: post.sensitive, pictures: linked) { MediaGrid(items: linked.map { Media(url: $0) }) } }
            else if bare, let video = findVideo(post.content) { VideoCard(video: video) }
            if large, post.mediaLost > 0 { note(post.mediaLost == 1 ? "A picture or video in this post no longer exists." : "The pictures and videos in this post no longer exist.") }
            if !nested {
                if let poll = post.poll { PollView(id: post.id, poll: poll) }
                if let quote = post.quotedTweet?.value { QuoteCard(post: quote) } else if post.quotedTweetUnavailable { note("This post is unavailable.") }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    private func note(_ s: String) -> some View { Text(s).font(T.small).foregroundStyle(C.muted).frame(maxWidth: .infinity, alignment: .leading).padding(14).overlay { Card().strokeBorder(C.line) } }
}

/// Sensitive pictures stay covered until they're asked for: a blurred stand-in shows, and the real one isn't even loaded.
private struct Covered<Content: View>: View {
    let on: Bool
    let pictures: [String]
    @ViewBuilder let content: () -> Content
    @State private var shown = false
    var body: some View {
        if shown || !on { content() } else {
            Button { withAnimation { shown = true } } label: {
                ZStack {
                    HStack(spacing: 2) { ForEach(Array(pictures.prefix(4).enumerated()), id: \.offset) { _, url in Color.clear.overlay { RemoteImage(blurred(url), side: 220, moves: false) }.clipped() } }
                    C.bg.opacity(0.5)
                    VStack(spacing: 8) { Image(systemName: "eye.slash").font(.system(size: 22)); Text("Sensitive (18+). Tap to show.").font(T.button) }.foregroundStyle(C.text)
                }
                .frame(maxWidth: .infinity).frame(height: 220).background(C.raised).clipShape(Card())
            }
            .buttonStyle(.plain)
        }
    }
}

struct MediaGrid: View {
    let items: [Media]
    @Environment(Nav.self) private var nav
    @State private var shape: CGFloat = 1.33

    init(items: [Media]) {
        self.items = Array(items.prefix(4))
        _shape = State(initialValue: Self.fit(items.first.flatMap { absolute($0.url) }.flatMap { ImageStore.shared.shape($0.absoluteString) } ?? 1.33))
    }
    private static func fit(_ v: CGFloat) -> CGFloat { min(max(v, 0.5), 3) }
    private func learn(_ s: CGSize) { if s.height > 0, abs(Self.fit(s.width / s.height) - shape) > 0.01 { withAnimation(.easeOut(duration: 0.26)) { shape = Self.fit(s.width / s.height) } } }

    var body: some View {
        if items.count == 1 { tile(0, size: learn).aspectRatio(shape, contentMode: .fit).clipShape(Card()) } else {
            HStack(spacing: 2) {
                column(items.count == 4 ? [0, 2] : [0])
                column(items.count == 2 ? [1] : items.count == 3 ? [1, 2] : [1, 3])
            }
            .aspectRatio(1.5, contentMode: .fit).clipShape(Card())
        }
    }
    private func column(_ of: [Int]) -> some View { VStack(spacing: 2) { ForEach(of, id: \.self) { tile($0) } } }

    @ViewBuilder private func tile(_ i: Int, size: @escaping (CGSize) -> Void = { _ in }) -> some View {
        let item = items[i]
        if item.isVideo { InlineVideo(url: absolute(item.url), onSize: size) } else {
            Color.clear.overlay { RemoteImage(absolute(item.url), side: 480, onSize: size) }.background(C.raised).clipped().contentShape(Rectangle())
                .onTapGesture {
                    let pictures = items.filter { !$0.isVideo }.map(\.url)
                    nav.viewer = Viewing(urls: pictures, at: pictures.firstIndex(of: item.url) ?? 0)
                }
                .accessibilityLabel("Picture").accessibilityAddTraits(.isButton)
        }
    }
}

/// A GIF: its still frame straight away, moving once it's loaded.
struct GifView: View {
    let url: String
    var badge = true
    @Environment(Nav.self) private var nav
    @State private var shape: CGFloat

    init(url: String, badge: Bool = true) {
        self.url = url
        self.badge = badge
        _shape = State(initialValue: min(max(ImageStore.shared.shape(url) ?? 1.4, 0.5), 3))
    }
    var body: some View {
        GifMotion(url: url) { s in
            guard s.height > 0 else { return }
            ImageStore.shared.learn(url, s)
            let real = min(max(s.width / s.height, 0.5), 3)
            if abs(real - shape) > 0.01 { withAnimation(.easeOut(duration: 0.26)) { shape = real } }
        }
        .aspectRatio(shape, contentMode: .fit).frame(maxHeight: 520, alignment: .leading).background(C.raised).clipShape(Card())
        .overlay(alignment: .bottomLeading) { if badge { Text("GIF").font(T.tiny).foregroundStyle(.white).padding(.horizontal, 6).padding(.vertical, 2).background(.black.opacity(0.7), in: RoundedRectangle(cornerRadius: 6)).padding(10) } }
        .contentShape(Rectangle()).onTapGesture { nav.viewer = Viewing(urls: [url], at: 0) }.accessibilityLabel("GIF")
    }
}

struct QuoteCard: View {
    let post: Post
    var opens = true
    @Environment(Nav.self) private var nav
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 8) { Avatar(post.user.avatar, post.user.name, 22); Byline(post: post) }
            PostBody(post: post, nested: true)
        }
        .padding(12).overlay { Card().strokeBorder(C.line) }.contentShape(Rectangle())
        .onTapGesture { if opens { nav.go(.post(kind: post.isReply ? "reply" : "tweet", id: post.id)) } }
    }
}

private struct PollView: View {
    let id: String, poll: Poll
    @Environment(Store.self) private var store
    var body: some View {
        let results = poll.userVote != nil || poll.isExpired, most = poll.voteCounts.max() ?? 0
        VStack(alignment: .leading, spacing: 8) {
            ForEach(Array(poll.options.enumerated()), id: \.offset) { i, option in
                let votes = poll.voteCounts.indices.contains(i) ? poll.voteCounts[i] : 0
                let share = poll.totalVotes > 0 ? Double(votes) / Double(poll.totalVotes) : 0, lead = results && votes > 0 && votes == most
                Button { Haptic.tap(); withAnimation(Move.page) { store.vote(id, i) } } label: {
                    HStack {
                        Text(option + (poll.userVote == i ? "  ✓" : "")).font(lead ? T.name : T.body).foregroundStyle(results ? C.text : C.accentBright)
                        if results { Spacer(); Text("\(Int(share * 100))%").font(T.small).foregroundStyle(C.muted) }
                    }
                    .frame(maxWidth: .infinity).padding(.horizontal, 14).padding(.vertical, 11)
                    .background(alignment: .leading) { GeometryReader { g in Rectangle().fill(lead ? C.accentSoft : C.line).frame(width: results ? g.size.width * share : 0) } }
                    .clipShape(RoundedRectangle(cornerRadius: 12)).overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(results ? C.line : C.accent.opacity(0.45)) }
                }
                .buttonStyle(Press(scale: 0.98)).disabled(results)
            }
            Text("\(poll.totalVotes) \(poll.totalVotes == 1 ? "vote" : "votes") · \(poll.isExpired ? "final results" : timeLeft(poll.endsAt))").font(T.small).foregroundStyle(C.muted)
        }
    }
}

// MARK: - Actions

struct Actions: View {
    let post: Post
    var large = false
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    var body: some View {
        HStack(spacing: large ? 14 : 8) {
            Action(icon: post.isLiked ? "heart.fill" : "heart", label: post.isLiked ? "Unlike" : "Like", count: large ? 0 : post.likesCount, on: post.isLiked, tone: C.like) { store.like(post.id) }
            Action(icon: "bubble.left", label: "Reply", count: large ? 0 : post.repliesCount) { if post.canReply == false { store.say(audienceNote(post)) } else { nav.compose(replyTo: post.id, store) } }.opacity(post.canReply == false ? 0.42 : 1)
            // Posts of a private profile stay there. Taking a repost back always works.
            let open = !post.user.isPrivate || post.user.id == store.me?.id
            Menu {
                Button(post.isRetweeted ? "Undo repost" : "Repost", systemImage: "arrow.2.squarepath") { store.repost(post.id) }
                if !post.isReply, open { Button("Quote", systemImage: "quote.bubble") { nav.compose(quote: post.id, store) } }
            } label: { ActionLabel(icon: "arrow.2.squarepath", count: large ? 0 : post.retweetsCount, on: post.isRetweeted, tone: C.repost) }
                .accessibilityLabel("Repost").disabled(!open && !post.isRetweeted).opacity(open || post.isRetweeted ? 1 : 0.42)
            Spacer(minLength: 0)
            Action(icon: post.isBookmarked ? "bookmark.fill" : "bookmark", label: "Bookmark", on: post.isBookmarked, tone: C.accentBright) { store.bookmark(post.id) }
            if let url = URL(string: Api.base + post.path) { ShareLink(item: url) { ActionLabel(icon: "square.and.arrow.up") }.accessibilityLabel("Share") }
        }
        .padding(.leading, -9).padding(.top, 3).padding(.bottom, 4)
    }
}

private struct ActionLabel: View {
    let icon: String
    var count = 0, on = false, tone = C.muted
    var body: some View {
        HStack(spacing: 6) {
            Image(systemName: icon).font(.system(size: 17)).contentTransition(.symbolEffect(.replace)).symbolEffect(.bounce, value: on)
            if count > 0 { Text(compact(count)).font(T.small).contentTransition(.numericText(value: Double(count))) }
        }
        .foregroundStyle(on ? tone : C.muted).padding(.horizontal, 9).frame(height: 38).contentShape(Rectangle()).animation(Move.lively, value: count)
    }
}

private struct Action: View {
    let icon: String, label: String
    var count = 0, on = false, tone = C.muted
    let run: () -> Void
    @State private var burst = 1.0
    var body: some View {
        Button {
            if tone != C.muted { Haptic.tap(); if !on { burst = 0; withAnimation(.easeOut(duration: 0.56)) { burst = 1 } } }
            run()
        } label: { ActionLabel(icon: icon, count: count, on: on, tone: tone).background(alignment: .leading) { Sparks(t: burst, tone: tone).frame(width: 36, height: 36) } }
            .buttonStyle(Press(scale: 0.86)).accessibilityLabel(count > 0 ? "\(label), \(count)" : label)
    }
}

/// A ring and a few dots flying out as something is liked.
private struct Sparks: View, Animatable {
    var t: Double
    let tone: Color
    var animatableData: Double { get { t } set { t = newValue } }
    var body: some View {
        Canvas { c, size in
            guard t < 1 else { return }
            let fade = 1 - t, mid = CGPoint(x: size.width / 2, y: size.height / 2), r = 7 + 14 * t
            c.stroke(Path(ellipseIn: CGRect(x: mid.x - r, y: mid.y - r, width: r * 2, height: r * 2)), with: .color(tone.opacity(0.5 * fade)), lineWidth: 3 * fade)
            for i in 0..<8 {
                let a = (Double(i) * 45 + 14) * .pi / 180, far = 9 + (i % 2 == 0 ? 16.0 : 11) * t, d = 2.2 * fade
                c.fill(Path(ellipseIn: CGRect(x: mid.x + cos(a) * far - d, y: mid.y + sin(a) * far - d, width: d * 2, height: d * 2)), with: .color(i % 2 == 0 ? tone : C.accentBright))
            }
        }
        .allowsHitTesting(false)
    }
}

/// The big version at the top of its own page.
struct PostDetail: View {
    let post: Post
    @Environment(Nav.self) private var nav
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 12) {
                HStack(spacing: 12) {
                    Avatar(post.user.avatar, post.user.name, 46)
                    VStack(alignment: .leading, spacing: 1) {
                        HStack(spacing: 4) { Text(post.user.name).font(T.name).foregroundStyle(C.text).lineLimit(1); Marks(verified: post.user.isVerified, kind: post.user.verifiedAs, ai: post.user.isAssistant, bot: post.user.isBot, org: post.user.org, size: 17, closed: post.user.isPrivate) }
                        Text("@\(post.user.username)").font(T.small).foregroundStyle(C.muted)
                    }
                }
                .contentShape(Rectangle()).onTapGesture { nav.profile(post.user.username) }
                Spacer(minLength: 0)
                PostMenu(post: post)
            }
            PostBody(post: post, large: true).textSelection(.enabled)
            Text(fullTime(post.createdAt) + (post.isEdited ? " · edited" : "")).font(T.small).foregroundStyle(C.muted).padding(.vertical, 14)
            let counts = [(post.retweetsCount, "repost"), (post.quotesCount, "quote"), (post.likesCount, "like")].filter { $0.0 > 0 }
            if !counts.isEmpty {
                Hairline()
                HStack(spacing: 18) { ForEach(counts, id: \.1) { n, word in Text(compact(n)).font(T.name).foregroundStyle(C.text) + Text(" \(word)\(n == 1 ? "" : "s")").font(T.body).foregroundStyle(C.muted) } }.padding(.vertical, 12)
            }
            Hairline()
            Actions(post: post, large: true)
        }
        .padding(.horizontal, 16).padding(.top, 12).overlay(alignment: .bottom) { Hairline() }
    }
}

struct PostMenu: View {
    let post: Post
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var ask: Ask?
    private enum Ask: Identifiable { case delete, block, report, audience; var id: Self { self } }

    var body: some View {
        let who = post.user.username
        Menu {
            if let url = URL(string: Api.base + post.path) { ShareLink(item: url) { Label("Share", systemImage: "square.and.arrow.up") } }
            if !post.content.isEmpty { Button("Copy text", systemImage: "doc.on.doc") { UIPasteboard.general.string = plain(post.content); store.say("Copied") } }
            if store.me?.id == post.user.id {
                if !post.isReply { Button(post.pinned ? "Unpin from your profile" : "Pin to your profile", systemImage: post.pinned ? "pin.slash" : "pin") { store.attempt { try await store.pin(post.id) } } }
                if !post.isReply { Button("Change who can reply", systemImage: "bubble.left") { ask = .audience } }
                Button("Edit", systemImage: "pencil") { nav.compose(edit: post.id, store) }
                Button("Delete", systemImage: "trash", role: .destructive) { ask = .delete }
            } else if store.signedIn {
                Button("Mute @\(who)", systemImage: "speaker.slash") { store.attempt { try await store.relate(who, "mute", true) } }
                Button(post.isReply ? "Report reply" : "Report post", systemImage: "flag") { ask = .report }
                Button("Block @\(who)", systemImage: "nosign", role: .destructive) { ask = .block }
            }
        } label: { Image(systemName: "ellipsis").font(.system(size: 15)).foregroundStyle(C.muted).frame(width: 36, height: 28).contentShape(Rectangle()) }
            .accessibilityLabel("More")
            .confirmationDialog("Delete post?", isPresented: on(.delete), titleVisibility: .visible) { Button("Delete", role: .destructive) { store.attempt { try await store.delete(post.id) } } } message: { Text("It and the replies under it are gone for good.") }
            .confirmationDialog("Block @\(who)?", isPresented: on(.block), titleVisibility: .visible) { Button("Block", role: .destructive) { store.attempt { try await store.relate(who, "block", true) } } } message: { Text("They can’t message you and you won’t see their posts. Blocks are shared with SerikaCord.") }
            .sheet(isPresented: on(.report)) { ReportSheet(kind: post.isReply ? "reply" : "tweet", id: post.id).environment(store) }
            .confirmationDialog("Who can reply?", isPresented: on(.audience), titleVisibility: .visible) { AudienceChoices(now: post.replyAudience ?? "everyone", isPrivate: post.user.isPrivate) { store.audience(post.id, $0) } } message: { Text("Replies that are already there stay. People you mention in the post can always reply.") }
    }
    private func on(_ a: Ask) -> Binding<Bool> { Binding { ask == a } set: { if !$0, ask == a { ask = nil } } }
}

/// Report a post (`tweet`), a `reply`, a `user` by name, or a `message` with who wrote it and what it says.
struct ReportSheet: View {
    let kind: String, id: String
    var username: String?, excerpt: String?
    @Environment(Store.self) private var store
    @Environment(\.dismiss) private var dismiss
    private static let reasons = [("spam", "Spam"), ("harassment", "Harassment"), ("hate_speech", "Hateful content"), ("violence", "Violence"), ("adult_content", "Unmarked adult content"), ("child_safety", "Child safety"), ("misinformation", "Misinformation"), ("other", "Something else")]
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Text("What’s wrong with this \(kind == "user" ? "account" : kind == "tweet" ? "post" : kind)?").font(T.title).foregroundStyle(C.text)
                Text("Our moderators look at every report. Nobody sees that it was you.").font(T.small).foregroundStyle(C.muted).padding(.top, 6).padding(.bottom, 10)
                ForEach(Self.reasons, id: \.0) { reason, label in
                    Button { dismiss(); store.attempt { try await store.report(kind: kind, id: id, reason: reason, username: username, excerpt: excerpt) } } label: { Text(label).font(T.body).foregroundStyle(C.text).frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 13).contentShape(Rectangle()) }.buttonStyle(Press(scale: 0.98))
                }
            }
            .padding(24)
        }
        .presentationDetents([.medium, .large]).presentationDragIndicator(.visible).modifier(SheetLook())
    }
}

/// Who can reply, as a choice. A private profile's "everyone" is its followers.
func audienceName(_ who: String, _ isPrivate: Bool) -> String { who == "following" ? "People you follow" : who == "mentioned" ? "Only people you mention" : isPrivate ? "All your followers" : "Everyone" }

/// Under a post not everyone can answer. A reply follows the post on top, which may be somebody else's.
func audienceNote(_ p: Post) -> String {
    let who = p.isReply ? "the author of the first post" : "@\(p.user.username)"
    return p.replyAudience == "mentioned" ? "Only people \(who) mentioned can reply" : "Only people \(who) follows or mentioned can reply"
}

/// The three choices, for in a dialog. The one it is now has a check.
struct AudienceChoices: View {
    let now: String, isPrivate: Bool, pick: (String) -> Void
    var body: some View {
        ForEach(["everyone", "following", "mentioned"], id: \.self) { who in
            Button(audienceName(who, isPrivate) + (who == now ? "  ✓" : "")) { if who != now { pick(who) } }
        }
        Button("Cancel", role: .cancel) {}
    }
}
