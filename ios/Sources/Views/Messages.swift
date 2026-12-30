import SwiftUI

/// The viewer's SerikaCord chats.
struct MessagesView: View {
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @Environment(\.scenePhase) private var phase
    @State private var data = Self.memory
    @State private var error: String?
    @State private var query = ""
    /// 0: your own chats. 1: people who wrote first and wait for a yes.
    @State private var which = 0
    @State private var slide = Slide()
    @MainActor static var memory: ConversationList?

    var body: some View {
        let active = nav.tab == .messages && phase == .active
        ScrollViewReader { reader in
            ScrollView {
                LazyVStack(spacing: 0) {
                    BigTitle(text: "Messages", subtitle: "In sync with SerikaCord").id("top")
                    if let data { Segments(titles: ["Chats", data.requests.isEmpty ? "Requests" : "Requests (\(data.requests.count))"], at: $which).padding(.horizontal, 16).padding(.bottom, 10); Group { chats(which == 1 ? data.requests : data.conversations) }.slides(slide) } else if let error { Failed(message: error) { Task { await load() } } } else { Skeletons() }
                    Color.clear.frame(height: tabRoom)
                }
            }
            .refreshable { await load() }.scrollDismissesKeyboard(.immediately).onChange(of: nav.again) { if nav.tab == .messages { withAnimation(Move.page) { reader.scrollTo("top") } } }
        }
        .overlay(alignment: .top) { TopShade(height: 8) }.swipes($which, count: data == nil ? 1 : 2, slide).onChange(of: which) { query = "" }
        .task(id: active) {
            while active, !Task.isCancelled {
                await load()
                try? await Task.sleep(for: .seconds(20))
            }
        }
    }
    @ViewBuilder private func chats(_ all: [Conversation]) -> some View {
        let word = query.trimmingCharacters(in: .whitespaces), q = word.hasPrefix("@") ? String(word.dropFirst()) : word
        let shown = q.isEmpty ? all : all.filter { c in c.name.localizedCaseInsensitiveContains(q) || c.members.contains { $0.username.localizedCaseInsensitiveContains(q) || $0.tokaUsername?.localizedCaseInsensitiveContains(q) == true } }
        if all.isEmpty, which == 1 { Empty(icon: "envelope", title: "No requests", text: "When somebody you aren’t friends with writes to you, it shows up here first.") }
        else if all.isEmpty { Empty(icon: "envelope", title: "No conversations yet", text: "Tap the pencil to write to someone. It shows up in SerikaCord too.") } else {
            SearchField(text: $query, prompt: "Search").padding(.horizontal, 16).padding(.bottom, 8)
            // The people you talk to most recently, one tap away.
            if which == 0, q.isEmpty, all.count > 4 {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 4) {
                        ForEach(all.filter { $0.kind == "dm" }.prefix(10)) { c in
                            Button { nav.go(.conversation(kind: c.kind, id: c.id)) } label: {
                                VStack(spacing: 5) {
                                    Avatar(c.avatar, c.name, 58).overlay(alignment: .topTrailing) { if c.unread > 0 { Circle().fill(C.accentBright).frame(width: 11, height: 11).padding(3).background(C.bg, in: Circle()) } }
                                    Text(c.name).font(T.small).foregroundStyle(C.muted).lineLimit(1)
                                }
                                .frame(width: 76).padding(.vertical, 6)
                            }
                            .buttonStyle(Press())
                        }
                    }
                    .padding(.horizontal, 12)
                }
            }
            if shown.isEmpty { Empty(icon: "magnifyingglass", title: "Nobody found", text: "No chat matches “\(word)”.") }
            ForEach(shown, id: \.channelId) { c in ConversationRow(c: c, me: data?.me).onTapGesture { nav.go(.conversation(kind: c.kind, id: c.id)) } }
        }
    }
    private func load() async {
        do {
            let r: ConversationList = try await store.api.get("/api/messages")
            data = r
            Self.memory = r
            store.unreadMessages = r.conversations.reduce(r.requests.count) { $0 + $1.unread }
            error = nil
        } catch { if !error.isCancelled { self.error = error.friendly() } }
    }
}

private struct ConversationRow: View {
    let c: Conversation, me: String?
    var body: some View {
        HStack(spacing: 13) {
            Avatar(c.avatar, c.name, 52)
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 4) {
                    Text(c.name).font(T.name).foregroundStyle(C.text).lineLimit(1)
                    if c.other?.isVerified == true { VerifiedBadge(kind: nil, size: 15) }
                    if c.e2ee { Image(systemName: "lock.fill").font(.system(size: 11)).foregroundStyle(C.accentBright).accessibilityLabel("Encrypted") }
                    if let l = c.lastMessage { Text("· \(shortTime(l.createdAt))").font(T.small).foregroundStyle(C.muted).fixedSize() }
                }
                Text(c.lastMessage.map { ($0.authorId == me ? "You: " : "") + $0.preview } ?? "No messages yet").font(T.body).foregroundStyle(c.unread > 0 ? C.text : C.muted).lineLimit(1)
            }
            Spacer(minLength: 0)
            if c.unread > 0 { Text(c.unread > 99 ? "99+" : "\(c.unread)").font(T.smallBold).foregroundStyle(.white).padding(.horizontal, 8).padding(.vertical, 2).background(C.accent, in: Capsule()) }
        }
        .padding(.horizontal, 16).padding(.vertical, 11).contentShape(Rectangle()).accessibilityElement(children: .combine).accessibilityAddTraits(.isButton)
    }
}

/// Instead of the message field, while somebody new waits for a yes. Counts in SerikaCord too.
private struct RequestBar: View {
    let c: Conversation, accepted: () -> Void
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var busy = false
    @State private var ask = false
    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text("\(c.name) wants to message you").font(T.name).foregroundStyle(C.text)
            Text("Accept to write back, or ignore to hide this chat. They won’t be told either way.").font(T.small).foregroundStyle(C.muted).fixedSize(horizontal: false, vertical: true)
            HStack(spacing: 8) {
                Btn("Accept", wide: true) { store.mayWrite { answer("accept") } }
                Btn("Ignore", look: .outline, wide: true) { answer("ignore") }
                Btn("Block", look: .outline, wide: true) { ask = true }
            }
            .padding(.top, 11).disabled(busy)
        }
        .padding(16)
        .confirmationDialog("Block \(c.name)?", isPresented: $ask, titleVisibility: .visible) { Button("Block", role: .destructive) { answer("block") } } message: { Text("They can’t message you and you won’t see their posts. Blocks are shared with SerikaCord.") }
    }
    private func answer(_ action: String) {
        guard !busy else { return }
        busy = true
        Task {
            do {
                if action == "block" { try await store.api.call("POST", "/api/relationships/\(enc(c.id))/block") }
                try await store.api.call("POST", "/api/messages/requests/\(enc(c.channelId))", ["action": action == "accept" ? "accept" : "ignore"])
                MessagesView.memory?.requests.removeAll { $0.channelId == c.channelId }
                if action == "accept" { accepted() } else { store.say(action == "block" ? "Blocked \(c.name)" : "Request ignored"); nav.back() }
            } catch { store.say(error.friendly()) }
            busy = false
        }
    }
}

struct ConversationView: View {
    let kind: String, id: String
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @Environment(\.scenePhase) private var phase
    @State private var page: ThreadPage?
    @State private var messages: [Message] = []
    @State private var error: String?
    @State private var older = false
    @State private var typing: [String: (name: String, at: Date)] = [:]
    @State private var writing = Writing()
    @State private var said = Date.distantPast
    @State private var sheet: String?
    @State private var reporting: Message?
    @State private var live: Live?
    @State private var atBottom = true
    /// Encrypted messages that have been looked at, by `seal`.
    @State private var opened: [String: E2ee.Opened] = [:]
    /// How to send here; nil until that's certain.
    @State private var mode: E2ee.Mode?
    @State private var changed: [String: String] = [:]
    @State private var looked = 0
    private var chat: E2ee.Chat { .init(kind: kind, id: id) }
    private struct Look: Equatable { let phase: E2ee.Phase, on: Bool, there: Bool, channel: String?, n: Int }
    private struct Read: Equatable { let ready: Bool, channel: String?, seals: [String], n: Int }
    @MainActor private static var memory: [String: ThreadPage] = [:]
    private var base: String { "/api/messages/\(kind)/\(id)" }

    var body: some View {
        let known = MessagesView.memory.map { $0.conversations + $0.requests } ?? []
        let with = page?.conversation ?? known.first { $0.kind == kind && $0.id == id }
        let who = typing.values.map(\.name).first
        Page(title: with?.name ?? "Conversation", subtitle: who.map { "\($0) is typing…" } ?? with?.other.map { "@\($0.username)" } ?? with.map { "\($0.members.count + 1) people" }) {
            if let name = with?.other?.tokaUsername { GlassButton(icon: "person", label: "Profile") { nav.profile(name) } }
        } content: {
            Group {
                if let error { Failed(message: error) { Task { await load() } }.frame(maxHeight: .infinity, alignment: .top) }
                else if page == nil { Spinner().frame(maxHeight: .infinity) } else { list }
            }
            .safeAreaInset(edge: .bottom, spacing: 0) { if let with, with.request { RequestBar(c: with) { withAnimation(Move.page) { page?.conversation?.request = false } } } else { foot(with) } }
        }
        .task { if page == nil, let known = Self.memory[base] { page = known; messages = known.messages }; await load(); await store.loadEmojis() }
        .task(id: phase) {
            live?.stop()
            guard phase == .active else { return }
            let l = Live(store.api, "\(base)/stream", onOpen: { Task { await load() } }, onEvent: receive)
            live = l
            l.start()
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1))
                if typing.values.contains(where: { Date().timeIntervalSince($0.at) > 4.5 }) { typing = typing.filter { Date().timeIntervalSince($0.value.at) <= 4.5 } }
            }
            l.stop()
        }
        // The newest one has been seen.
        .task(id: Seen(id: messages.last { !$0.pending && !$0.failed }?.id, bottom: atBottom && phase == .active)) {
            guard atBottom, phase == .active, let last = messages.last(where: { !$0.pending && !$0.failed }), let channel = page?.channelId else { return }
            try? await Task.sleep(for: .milliseconds(500))
            if !Task.isCancelled { _ = try? await store.api.call("POST", "/api/messages/read", ["channelId": channel, "messageId": last.id]) }
        }
        .task(id: page?.me) { if let me = page?.me { store.e2ee.start(me) } }
        .task(id: Look(phase: store.e2ee.phase, on: page?.e2ee == true || with?.e2ee == true, there: page != nil, channel: page?.channelId, n: looked)) {
            guard page != nil else { return }
            let m = await store.e2ee.mode(chat, page?.channelId, serverSays: page?.e2ee == true || with?.e2ee == true)
            if Task.isCancelled { return }
            mode = m
            if m == .encrypt, let c = page?.channelId { changed = await store.e2ee.changed(c) } else { changed = [:] }
        }
        .task(id: Read(ready: store.e2ee.phase == .ready, channel: page?.channelId, seals: messages.filter(\.encrypted).map(seal), n: looked)) {
            guard store.e2ee.phase == .ready, let channel = page?.channelId else { opened = [:]; return }
            // The newest first: that's what is on screen.
            for m in messages.reversed() where m.encrypted && opened[seal(m)]?.later != false {
                let o = await store.e2ee.open(m, channel, chat)
                if Task.isCancelled { return }
                opened[seal(m)] = o
            }
        }
        .onAppear { Push.reading = "/messages/\(kind)/\(id)" }
        .onChange(of: page?.channelId, initial: true) { if let c = page?.channelId { Push.seen(c) } }
        .onDisappear { if Push.reading == "/messages/\(kind)/\(id)" { Push.reading = nil }; live?.stop(); OpenedFiles.clear(); Task { await store.loadUnread() } }
        .sheet(isPresented: Binding { sheet != nil } set: { if !$0 { sheet = nil } }) {
            Group {
                // As in SerikaCord: a picked GIF goes out at once, and the draft stays.
                if sheet == "gif" { GifSheet { g in store.mayWrite { send(g.url) } } } else { EmojiSheet { writing.insert($0) } }
            }
            .environment(store)
        }
        .sheet(item: $reporting) { m in ReportSheet(kind: "message", id: m.id, username: m.author?.tokaUsername ?? m.author?.username, excerpt: String(plain(m.content).prefix(500))).environment(store) }
    }
    private struct Seen: Equatable { let id: String?, bottom: Bool }

    private var list: some View {
        ScrollViewReader { reader in
            ScrollView {
                LazyVStack(spacing: 0) {
                    if older { Spinner() } else if page?.hasMore == true { Color.clear.frame(height: 1).onAppear { Task { await more() } } }
                    if messages.isEmpty { Empty(icon: "envelope", title: "Say hi", text: "This is the start of your conversation.") }
                    ForEach(Array(messages.enumerated()), id: \.element.id) { i, raw in
                        let inside = raw.encrypted ? opened[seal(raw)] : nil, m = shown(raw, inside)
                        Bubble(m: m, inside: inside, closed: store.e2ee.phase != .ready, mine: m.authorId == page?.me, group: kind == "group", above: i > 0 ? messages[i - 1] : nil, below: i + 1 < messages.count ? messages[i + 1] : nil, report: { reporting = m }) {
                            messages.removeAll { $0.id == m.id }
                            send(m.content)
                        }
                        .id(m.id).transition(.move(edge: .bottom).combined(with: .opacity))
                    }
                    Color.clear.frame(height: 6).id("end").onAppear { atBottom = true }.onDisappear { atBottom = false }
                }
                .padding(.horizontal, 12)
            }
            .defaultScrollAnchor(.bottom).scrollDismissesKeyboard(.interactively)
            .onChange(of: messages.last?.id) { if atBottom || messages.last?.authorId == page?.me { withAnimation(Move.page) { reader.scrollTo("end", anchor: .bottom) } } }
            .onChange(of: writing.focused) { if writing.focused, atBottom { Task { try? await Task.sleep(for: .milliseconds(280)); withAnimation(Move.page) { reader.scrollTo("end", anchor: .bottom) } } } }
        }
    }
    /// Changes with an edit, so an edited message is opened again.
    private func seal(_ m: Message) -> String { m.id + (m.envelope?.value?.sig ?? "") }
    /// With what's inside in its place, once it's open.
    private func shown(_ m: Message, _ o: E2ee.Opened?) -> Message {
        guard let p = o?.payload else { return m }
        var out = m
        out.content = p.content
        out.encrypted = false
        out.attachments = []
        // Sealed text only has the emojis' names; the pictures come from the viewer's own list.
        out.emojis = (store.emojiGroups ?? []).flatMap(\.emojis).filter { p.content.contains($0.token) }
        return out
    }
    @ViewBuilder private func foot(_ c: Conversation?) -> some View {
        let web = c.flatMap { $0.webUrl.isEmpty ? nil : $0.webUrl } ?? "https://serika.chat"
        if page?.e2ee == true || c?.e2ee == true || mode == .encrypt, store.e2ee.phase != .ready { UnlockPanel(webUrl: web) }
        else if mode == .refuse { KeyWarning(text: "SerikaCord says this chat is no longer encrypted, but nobody in it signed for that, so sending is paused.", action: "Open in SerikaCord") { nav.web(web) } }
        else {
            VStack(spacing: 0) {
                if mode == .encrypt {
                    if changed.isEmpty { EncryptedLine() } else {
                        let names = changed.keys.map { id in c?.members.first { $0.id.lowercased() == id }?.name ?? "Someone" }.joined(separator: ", ")
                        KeyWarning(text: "\(names)’s security code changed (a new device setup or an encryption reset). Sending waits until you accept it. To be sure, compare safety numbers in SerikaCord.", action: "Accept new code") { store.e2ee.accept(changed); opened = [:]; changed = [:]; looked += 1 }
                    }
                }
                bar(c)
            }
        }
    }
    private func bar(_ c: Conversation?) -> some View {
        let text = store.emojiNames.toTokens(writing.text.trimmingCharacters(in: .whitespacesAndNewlines))
        return HStack(alignment: .bottom, spacing: 6) {
            HStack(alignment: .bottom, spacing: 0) {
                EmojiTextView(writing: writing, names: store.emojiNames, maxHeight: 132) {
                    if !writing.text.isEmpty, Date().timeIntervalSince(said) > 3.5 { said = Date(); Task { _ = try? await store.api.call("POST", "\(base)/typing") } }
                }
                .overlay(alignment: .topLeading) { if writing.text.isEmpty { Text("Message \(c?.name ?? "")").font(T.body).foregroundStyle(C.faint).lineLimit(1).allowsHitTesting(false) } }.padding(.vertical, 13)
                if writing.text.isEmpty { Button { sheet = "gif" } label: { Text("GIF").font(T.tiny).foregroundStyle(C.muted).padding(.horizontal, 4).overlay { RoundedRectangle(cornerRadius: 5).strokeBorder(C.muted, lineWidth: 1.6) }.frame(width: 40, height: 46) } }
                IconButton(icon: "face.smiling", label: "SerikaCord emojis", tint: C.muted) { sheet = "emoji" }
            }
            .padding(.leading, 18).padding(.trailing, 2).frame(minHeight: 46).glass(RoundedRectangle(cornerRadius: 23, style: .continuous))
            Button { store.mayWrite { writing.clear(); send(text) } } label: { Image(systemName: "arrow.up").font(.system(size: 18, weight: .bold)).foregroundStyle(text.isEmpty ? C.faint : .white).frame(width: 46, height: 46).glass(Circle(), tint: text.isEmpty ? C.panel : C.accent, strength: text.isEmpty ? 0.42 : 0.9, interactive: true) }
                .buttonStyle(Press(scale: 0.8)).disabled(text.isEmpty || page == nil || mode == nil || !changed.isEmpty || text.utf16.count > 4000).accessibilityLabel("Send").animation(Move.lively, value: text.isEmpty)
        }
        .padding(.horizontal, 10).padding(.vertical, 6)
    }

    private func merge(_ fresh: [Message]) {
        let next = merged(messages, with: fresh)
        withAnimation(messages.isEmpty ? nil : Move.page) { messages = next }
        guard var p = page else { return }
        let sent = next.filter { !$0.pending && !$0.failed }
        p.messages = Array(sent.suffix(50))
        Self.memory[base] = p
    }
    private func load() async {
        do {
            let p: ThreadPage = try await store.api.get(base)
            page = p
            merge(p.messages)
            error = nil
        } catch { if page == nil, !error.isCancelled { self.error = error.friendly() } }
    }
    private func more() async {
        guard let first = messages.first(where: { !$0.pending }), !older, page?.hasMore == true else { return }
        older = true
        if let r: ThreadPage = try? await store.api.get("\(base)?before=\(first.id)") { page?.hasMore = r.hasMore; merge(r.messages) }
        older = false
    }
    /// As it's sent: sealed for the people in this chat, or plain.
    private func deliver(_ text: String) async throws -> Message? {
        if mode == .plain { let r: SentMessage = try await store.api.send("POST", base, ["content": text]); return r.message }
        guard mode == .encrypt else { throw ApiError(status: 0, message: "Not sent. Checking the encryption of this chat.") }
        guard let channel = page?.channelId else { throw ApiError(status: 0, message: "Start this encrypted chat in SerikaCord, then continue here.") }
        let people = page?.conversation?.members.map(\.id) ?? []
        func sealed(_ fresh: Bool) async throws -> Message? {
            let s = try await store.e2ee.seal(text, channel, chat, shown: people, fresh: fresh)
            let r: SentMessage = try await store.api.send("POST", base, ["e2ee": try JSONSerialization.jsonObject(with: JSONEncoder().encode(s.envelope)), "e2eeKeys": s.version])
            return r.message
        }
        do { return try await sealed(false) } catch let e as ApiError where e.code == "e2ee_keys_changed" {
            // Somebody has a new phone since we last looked: once more, for that one too.
            return try await sealed(true)
        }
    }
    private func send(_ text: String) {
        let temp = Message(id: "tmp-\(UUID().uuidString)", content: text, authorId: page?.me, createdAt: isoNow(), emojis: (store.emojiGroups ?? []).flatMap(\.emojis).filter { text.contains($0.token) }, pending: true)
        withAnimation(Move.page) { messages.append(temp) }
        Task {
            do {
                let m = try await deliver(text)
                messages.removeAll { $0.id == temp.id }
                if let m { merge([m]) }
            } catch {
                if let i = messages.firstIndex(where: { $0.id == temp.id }) { messages[i].pending = false; messages[i].failed = true }
                store.say(error.friendly("Not sent"))
                if (error as? ApiError)?.code == "E2EE" { page?.e2ee = true } else if (error as? ApiError)?.code == "e2ee_device_inactive" { store.e2ee.again() }
                looked += 1
            }
        }
    }
    private func receive(_ e: [String: Any]) {
        let which = e["messageId"] as? String
        switch e["type"] as? String {
        case "message":
            guard let raw = e["message"], let d = try? JSONSerialization.data(withJSONObject: raw), let m = try? JSONDecoder().decode(Message.self, from: d) else { return }
            if let a = m.authorId { typing[a] = nil }
            // Our own message may arrive here before the answer to sending it.
            let said = store.e2ee.mine(m.envelope?.value) ?? m.content
            if m.authorId == page?.me, let i = messages.firstIndex(where: { $0.pending && $0.content == said }) { messages.remove(at: i) }
            merge([m])
        case "edit": if let i = messages.firstIndex(where: { $0.id == which }) { messages[i].content = e["content"] as? String ?? ""; messages[i].edited = true; messages[i].encrypted = e["encrypted"] as? Bool ?? false
            messages[i].envelope = e["envelope"].flatMap { try? JSONSerialization.data(withJSONObject: $0) }.flatMap { try? JSONDecoder().decode(Maybe<Envelope>.self, from: $0) } }
        case "e2ee": let on = e["on"] as? Bool ?? false; page?.e2ee = on; page?.conversation?.e2ee = on
        case "delete": withAnimation { messages.removeAll { $0.id == which } }
        case "typing": typing[e["userId"] as? String ?? ""] = (e["name"] as? String ?? "Someone", Date())
        default: break
        }
    }
}

private struct Bubble: View {
    let m: Message, inside: E2ee.Opened?, closed: Bool, mine: Bool, group: Bool, above: Message?, below: Message?
    let report: () -> Void, retry: () -> Void
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav

    private func together(_ a: Message?) -> Bool { a.map { $0.system == nil && $0.authorId == m.authorId && abs(parseTime($0.createdAt).timeIntervalSince(parseTime(m.createdAt))) < 300 } ?? false }

    var body: some View {
        if let s = m.system { Text(s).font(T.small).foregroundStyle(C.muted).multilineTextAlignment(.center).frame(maxWidth: .infinity).padding(.vertical, 10) } else {
            let starts = !together(above), ends = !together(below), pictures = linkedImages(m.content)
            let text = m.encrypted ? "" : withoutLinks(m.content, pictures)
            HStack(alignment: .bottom, spacing: 8) {
                if mine { Spacer(minLength: 56) } else if group { ZStack { if ends { Avatar(m.author?.avatar, m.author?.name ?? "", 30) } }.frame(width: 30) }
                VStack(alignment: mine ? .trailing : .leading, spacing: 3) {
                    if group, !mine, starts { Text(m.author?.name ?? "").font(T.small).foregroundStyle(C.muted).padding(.leading, 12) }
                    if m.encrypted {
                        HStack(spacing: 8) { Image(systemName: "lock.fill").font(.system(size: 11)); Text(closed ? "Encrypted message" : inside?.why ?? "Decrypting…").font(T.body).italic() }
                            .foregroundStyle(mine ? .white.opacity(0.85) : C.muted).padding(.horizontal, 14).padding(.vertical, 9).background(mine ? C.accent.opacity(0.45) : C.raised, in: shape(starts, ends))
                    }
                    if emojiOnly(text) > 0, !m.failed { RichText(text, emojis: m.emojis).padding(.horizontal, 4).modifier(menu) }
                    else if !text.isEmpty {
                        RichText(text, emojis: m.emojis, color: mine ? .white : C.text, link: mine ? Color(0xE4DBFF) : C.accentBright).padding(.horizontal, 14).padding(.vertical, 9)
                            .background(m.failed ? Color(0x4C1D24) : mine ? C.accent.opacity(m.pending ? 0.6 : 1) : C.raised, in: shape(starts, ends)).contentShape(.contextMenuPreview, shape(starts, ends)).modifier(menu)
                            .onTapGesture { if m.failed { retry() } }
                    }
                    ForEach(pictures, id: \.self) { GifView(url: $0, badge: false).frame(maxWidth: 260) }
                    if !m.encrypted, let v = findVideo(m.content) { VideoCard(video: v).frame(width: 270) }
                    ForEach(inside?.payload?.files ?? []) { EncryptedFile(file: $0) }
                    if let s = inside?.payload?.sticker { Text("Sticker: \(s)").font(T.small).foregroundStyle(C.muted).padding(.horizontal, 6) }
                    ForEach(m.encrypted ? [] : m.attachments) { a in
                        if a.contentType.hasPrefix("image/") {
                            let ratio = CGFloat(a.width ?? 4) / CGFloat(max(a.height ?? 3, 1))
                            Color.clear.overlay { RemoteImage(absolute(a.url), side: 300) }.aspectRatio(min(max(ratio, 0.6), 2), contentMode: .fit).frame(maxWidth: 260).background(C.raised).clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous)).onTapGesture { nav.viewer = Viewing(urls: [a.url], at: 0) }.accessibilityLabel(a.filename)
                        } else { Button { nav.web(a.url) } label: { Label(a.filename, systemImage: "paperclip").font(T.body).foregroundStyle(C.accentBright).lineLimit(1).padding(.horizontal, 14).padding(.vertical, 9).background(C.raised, in: shape(true, true)) } }
                    }
                    if m.failed { Text("Not sent. Tap to try again.").font(T.small).foregroundStyle(C.danger).padding(.horizontal, 6) }
                    else if ends { Text((m.pending ? "Sending…" : clock(m.createdAt)) + (m.edited ? " · edited" : "")).font(.system(size: 11)).foregroundStyle(C.faint).padding(.horizontal, 6) }
                }
                if !mine { Spacer(minLength: 56) }
            }
            .padding(.top, starts ? 10 : 2)
        }
    }
    private func shape(_ starts: Bool, _ ends: Bool) -> UnevenRoundedRectangle {
        UnevenRoundedRectangle(topLeadingRadius: mine || starts ? 20 : 6, bottomLeadingRadius: mine || ends ? 20 : 6, bottomTrailingRadius: !mine || ends ? 20 : 6, topTrailingRadius: !mine || starts ? 20 : 6, style: .continuous)
    }
    private var menu: HoldMenu { HoldMenu(on: !m.pending && !m.failed, mine: mine, copy: { UIPasteboard.general.string = plain(m.content); store.say("Copied") }, report: report) }
    private struct HoldMenu: ViewModifier {
        let on: Bool, mine: Bool, copy: () -> Void, report: () -> Void
        func body(content: Content) -> some View {
            if on { content.contextMenu { Button("Copy", systemImage: "doc.on.doc", action: copy); if !mine { Button("Report message", systemImage: "flag", role: .destructive, action: report) } } } else { content }
        }
    }
}

/// Pick who to write to: recent chats first, or anyone on Toka by name.
struct NewMessageSheet: View {
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var found: [Someone]?
    @State private var problem: String?
    @State private var opening: String?
    @FocusState private var typing: Bool
    private struct Someone: Identifiable { let id: String, name: String, handle: String, avatar: String?; var chat: Route?; var username: String?; var verified = false; var kind: String? }

    var body: some View {
        let word = query.trimmingCharacters(in: .whitespaces)
        let recent = (MessagesView.memory?.conversations ?? []).prefix(12).map { c in Someone(id: c.channelId, name: c.name, handle: c.other.map { "@\($0.tokaUsername ?? $0.username)" } ?? "\(c.members.count + 1) people", avatar: c.avatar, chat: .conversation(kind: c.kind, id: c.id)) }
        VStack(alignment: .leading, spacing: 12) {
            Text("New message").font(T.title).foregroundStyle(C.text).padding(.horizontal, 20).padding(.top, 24)
            SearchField(text: $query, prompt: "Name or @username").focused($typing).padding(.horizontal, 14)
            if let problem { Text(problem).font(T.small).foregroundStyle(C.warn).padding(.horizontal, 20) }
            ScrollView {
                if let people = found ?? (word.isEmpty ? recent : nil) {
                    if people.isEmpty { Empty(icon: "person.2", title: word.isEmpty ? "Who’s it for?" : "Nobody found", text: word.isEmpty ? "Search for anyone on Toka." : "Try another name.") }
                    ForEach(people) { p in
                        Button { open(p) } label: {
                            HStack(spacing: 12) {
                                Avatar(p.avatar, p.name, 46)
                                VStack(alignment: .leading, spacing: 1) { HStack(spacing: 4) { Text(p.name).font(T.name).foregroundStyle(C.text).lineLimit(1); if p.verified { VerifiedBadge(kind: p.kind) } }; Text(p.handle).font(T.small).foregroundStyle(C.muted) }
                                Spacer()
                                if opening == p.id { ProgressView().tint(C.accentBright) }
                            }
                            .padding(.horizontal, 20).padding(.vertical, 9).contentShape(Rectangle())
                        }
                        .buttonStyle(Press(scale: 0.98))
                    }
                } else if problem == nil { Spinner() }
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .presentationDetents([.large]).presentationDragIndicator(.visible).modifier(SheetLook()).task { try? await Task.sleep(for: .milliseconds(350)); typing = true }
        .task(id: word) {
            problem = nil
            let q = word.hasPrefix("@") ? String(word.dropFirst()) : word
            guard !q.isEmpty else { found = nil; return }
            if found != nil { try? await Task.sleep(for: .milliseconds(180)) }
            if Task.isCancelled { return }
            do {
                let r: SearchResponse = try await store.api.get("/api/search?type=users&q=\(enc(q))")
                found = r.users.filter { $0.id != store.me?.id && !$0.isAssistant && !$0.isBot }.map { Someone(id: $0.id, name: $0.name, handle: "@\($0.username)", avatar: $0.avatar, username: $0.username, verified: $0.isVerified, kind: $0.verifiedAs) }
            } catch { if !error.isCancelled { problem = error.friendly() } }
        }
    }
    private func open(_ p: Someone) {
        guard opening == nil else { return }
        if let chat = p.chat { dismiss(); return nav.go(chat) }
        opening = p.id
        Task {
            do {
                let peer: Peer = try await store.api.get("/api/messages/peer?username=\(enc(p.username ?? ""))")
                if peer.available, let id = peer.recipientId { dismiss(); nav.go(.conversation(kind: "dm", id: id)) } else { problem = "\(p.handle) isn’t on SerikaCord yet, so they can’t get messages." }
            } catch { problem = error.friendly() }
            opening = nil
        }
    }
}
