import SwiftUI

struct HomeView: View {
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var at = 0
    /// Goes up to send a list back to its top.
    @State private var tops = [0, 0, 0]

    var body: some View {
        GeometryReader { g in page(lead: g.safeAreaInsets.top + 56) }
    }

    private func page(lead: CGFloat) -> some View {
        let list = store.feeds[at]
        return TabView(selection: $at) {
            ForEach(0..<3, id: \.self) { i in
                Group {
                    if i == 1, !store.signedIn {
                        Empty(icon: "person.2", title: "People you follow", text: "Sign in to follow people and see their posts here.") { Btn("Sign in") { store.asking = true } }.padding(.top, lead).frame(maxHeight: .infinity, alignment: .top)
                    } else {
                        Feed(list: store.feeds[i], ads: true, lead: lead, top: tops[i]) {
                            if i == 1 { Empty(icon: "person.2", title: "It’s quiet here", text: "Posts from people you follow show up here.") { Btn("Find people") { nav.tab = .explore } } }
                            else { Empty(icon: "sparkles", title: "Nothing here yet", text: "Be the first to post something.") { Btn("Write a post") { nav.compose(store) } } }
                        }
                    }
                }
                .tag(i)
            }
        }
        .tabViewStyle(.page(indexDisplayMode: .never)).ignoresSafeArea()
        .overlay(alignment: .top) {
            HStack(spacing: 10) {
                Button { if store.me != nil { nav.select(.me) } else { store.asking = true } } label: {
                    Group { if let me = store.me { Avatar(me.avatar, me.name, 36) } else { Image("Logo").resizable().frame(width: 28, height: 28) } }.frame(width: 44, height: 44).glass(Circle(), interactive: true)
                }
                .buttonStyle(Press()).accessibilityLabel(store.me == nil ? "Sign in" : "Your profile")
                Segments(titles: ["For you", "Following", "Latest"], at: $at) { up() }
                GlassButton(icon: "gearshape", label: "Settings") { nav.go(.settings) }
            }
            .padding(.horizontal, 14).padding(.vertical, 6).background(alignment: .top) { TopShade(height: 74) }
        }
        .overlay(alignment: .top) { NewPosts(list: list) { Task { await list.showNewer(); tops[at] += 1 } }.padding(.top, 62) }
        // Something new in the list being looked at. Several posts at once are one look.
        .task(id: Look(at: at, nudges: list.nudges, loaded: list.loaded)) {
            try? await Task.sleep(for: .milliseconds(400))
            if !Task.isCancelled { await list.look() }
        }
        .onChange(of: nav.again) { if nav.tab == .home { up() } }
    }
    private struct Look: Equatable { let at: Int, nudges: Int, loaded: Bool }
    private func up() { tops[at] += 1 }
}

/// "3 new posts", with who wrote them. Nothing moves until you tap it.
private struct NewPosts: View {
    let list: PostList
    let show: () -> Void
    @Environment(Store.self) private var store
    var body: some View {
        ZStack {
            if !list.newer.isEmpty {
                let n = list.newer.count
                var seen = Set<String>()
                let people = list.newer.compactMap { store.post($0)?.user }.filter { seen.insert($0.id).inserted }.prefix(3)
                Button(action: show) {
                    HStack(spacing: 8) {
                        Image(systemName: "arrow.up").font(.system(size: 13, weight: .bold))
                        HStack(spacing: -7) { ForEach(Array(people)) { Avatar($0.avatar, $0.name, 24).overlay { Circle().strokeBorder(C.accent, lineWidth: 1.5) } } }
                        Text(n >= 15 ? "New posts" : n == 1 ? "1 new post" : "\(n) new posts").font(T.button)
                    }
                    .foregroundStyle(.white).padding(.leading, 12).padding(.trailing, 16).frame(height: 40).glass(tint: C.accent, strength: 0.85, interactive: true)
                }
                .buttonStyle(Press()).transition(.move(edge: .top).combined(with: .scale(scale: 0.7)).combined(with: .opacity))
            }
        }
        .animation(Move.lively, value: list.newer.isEmpty)
    }
}

/// A whole list of posts: cached ones at once, fresh ones when they arrive.
struct Feed<Header: View, Nothing: View>: View {
    let list: PostList
    var ads = false
    var room: CGFloat = tabRoom
    /// Room above the first post, for what floats there.
    var lead: CGFloat = 0
    /// A change sends it back to the top.
    var top = 0
    /// Moves the posts, not the header, while someone swipes to the list next to this one.
    var slide = Slide.none
    @ViewBuilder var header: () -> Header
    @ViewBuilder var nothing: () -> Nothing
    @State private var atTop = true

    var body: some View {
        ScrollViewReader { reader in
            ScrollView {
                LazyVStack(spacing: 0) {
                    Color.clear.frame(height: 0.5).id("top").onAppear { atTop = true }.onDisappear { atTop = false }
                    header()
                    Group {
                        if !list.ids.isEmpty {
                            ForEach(Array(list.ids.enumerated()), id: \.element) { i, id in
                                VStack(spacing: 0) {
                                    PostRow(id: id, repostedBy: list.repostedBy[id], showPinned: list.pins)
                                    if ads, isAdPosition(i) { AdSlot(slot: "\(list.url)#\(i)") }
                                }
                                // Ask for the next page well before the end, so scrolling never waits for it.
                                .onAppear { if i >= list.ids.count - 10 { Task { await list.more() } } }
                            }
                            if list.error != nil { Btn("Try again", look: .outline) { Task { if list.loaded { await list.more() } else { await list.refresh() } } }.padding(20) }
                            else if list.loadingMore { Spinner() }
                        } else if let e = list.error { Failed(message: e) { Task { await list.refresh() } } }
                        else if list.ended { nothing() }
                        else { Skeletons() }
                    }
                    .slides(slide)
                    Color.clear.frame(height: room)
                }
            }
            .contentMargins(.top, lead, for: .scrollContent).contentMargins(.top, lead, for: .scrollIndicators)
            .refreshable { await list.refresh() }
            // Somewhere down the list it stays as it was; new posts are offered on top.
            .task(id: list.url) { if !list.loaded || atTop { await list.refreshIfStale() } }
            .onChange(of: top) {
                if atTop { Task { await list.refresh() } }
                withAnimation(Move.page) { reader.scrollTo("top", anchor: .top) }
            }
        }
    }
}
extension Feed where Header == EmptyView {
    init(list: PostList, ads: Bool = false, room: CGFloat = tabRoom, lead: CGFloat = 0, top: Int = 0, @ViewBuilder nothing: @escaping () -> Nothing) { self.init(list: list, ads: ads, room: room, lead: lead, top: top, slide: .none, header: { EmptyView() }, nothing: nothing) }
}

struct AdSlot: View {
    let slot: String
    @Environment(Store.self) private var store
    @State private var ad: Ad?
    @State private var hidden = false
    var body: some View {
        ZStack { if let ad, !hidden { AdRow(slot: slot, ad: ad) { withAnimation { hidden = true } } } }
            .task(id: store.placement) { ad = await store.ad(slot) }
    }
}

private struct AdRow: View {
    let slot: String, ad: Ad
    let hide: () -> Void
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var broken = false
    @State private var seen: Task<Void, Never>?

    var body: some View {
        let who = ad.host.isEmpty ? ad.title : ad.host
        HStack(alignment: .top, spacing: 12) {
            Text(who.prefix(1).uppercased()).font(T.name).foregroundStyle(C.accentBright).frame(width: 42, height: 42).background(C.accentSoft, in: Circle())
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 0) {
                    Text(who).font(T.name).foregroundStyle(C.text).lineLimit(1)
                    Text(" · Sponsored").font(T.small).foregroundStyle(C.muted).fixedSize()
                    Spacer(minLength: 0)
                    Menu {
                        Button("Hide this ad", systemImage: "eye.slash", action: hide)
                        Button("About Serika Ads", systemImage: "info.circle") { nav.web("https://ads.serika.dev") }
                    } label: { Image(systemName: "ellipsis").foregroundStyle(C.muted).frame(width: 34, height: 28).contentShape(Rectangle()) }.accessibilityLabel("Ad options")
                }
                Text(ad.title).font(T.name).foregroundStyle(C.text)
                if let d = ad.description, !d.isEmpty { Text(d).font(T.body).foregroundStyle(C.muted).lineLimit(3) }
                VStack(spacing: 0) {
                    if let image = ad.imageUrl, !broken { RemoteImage(URL(string: image), side: 400, mode: .fit) { _ in } onError: { broken = true }.frame(maxWidth: .infinity, minHeight: 120, maxHeight: 340).background(C.raised) }
                    HStack { Text(ad.host).font(T.small).foregroundStyle(C.muted).lineLimit(1); Spacer(); Text("\(ad.button) ↗").font(T.button).foregroundStyle(C.accentBright) }.padding(.horizontal, 14).padding(.vertical, 11)
                }
                .clipShape(Card()).overlay { Card().strokeBorder(C.line) }.padding(.top, 8)
            }
        }
        .padding(.horizontal, 16).padding(.vertical, 12).contentShape(Rectangle()).onTapGesture { nav.web(ad.clickUrl) }
        .overlay(alignment: .bottom) { Hairline() }
        // Counted (and billed) once half of it was on screen for a second.
        .onGeometryChange(for: Bool.self) { g in
            let f = g.frame(in: .global), screen = UIScreen.main.bounds
            return f.height > 0 && f.intersection(screen).height >= f.height / 2
        } action: { on in
            seen?.cancel()
            seen = on ? Task { try? await Task.sleep(for: .seconds(1)); if !Task.isCancelled { store.viewed(slot, ad) } } : nil
        }
        .onDisappear { seen?.cancel() }
    }
}

struct Hairline: View { var body: some View { Rectangle().fill(C.line).frame(height: 0.5).allowsHitTesting(false) } }
struct Card: InsettableShape {
    var inset: CGFloat = 0
    func path(in r: CGRect) -> Path { RoundedRectangle(cornerRadius: 20 - inset, style: .continuous).path(in: r.insetBy(dx: inset, dy: inset)) }
    func inset(by amount: CGFloat) -> Card { Card(inset: inset + amount) }
}
