import SafariServices
import SwiftUI

/// Room scrolling content leaves for the floating tabs.
let tabRoom: CGFloat = 96

/// Everything: the tabs, what floats over them, and what covers them.
struct Shell: View {
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    /// Tabs are built on first visit and kept, so each remembers its place.
    @State private var visited: Set<Tab> = [.home]

    var body: some View {
        @Bindable var store = store
        @Bindable var nav = nav
        ZStack {
            C.bg.ignoresSafeArea()
            if (store.signedIn || store.guest) && !store.asking {
                ZStack(alignment: .bottom) {
                    ForEach(Tab.allCases) { tab in
                        if visited.contains(tab) || nav.tab == tab {
                            Stack(tab: tab).opacity(nav.tab == tab ? 1 : 0).allowsHitTesting(nav.tab == tab).accessibilityHidden(nav.tab != tab)
                        }
                    }
                    if !nav.deep { TabPill().transition(.move(edge: .bottom).combined(with: .opacity)) }
                }
                .animation(Move.page, value: nav.deep)
                // Out of reach while new terms are waiting for an answer, for VoiceOver too.
                .allowsHitTesting(store.me?.legalUpdate == nil).accessibilityHidden(store.me?.legalUpdate != nil)
                .transition(.opacity)
            } else { SignInView().transition(.opacity) }
            if let v = nav.viewer { Viewer(viewing: v) { nav.viewer = nil }.zIndex(5) }
            if store.signedIn, let update = store.me?.legalUpdate { LegalUpdateView(update: update).id(update.version).zIndex(6).transition(.opacity) }
        }
        .animation(.easeOut(duration: 0.25), value: store.signedIn || store.guest).animation(.easeOut(duration: 0.25), value: store.asking).animation(.easeOut(duration: 0.25), value: store.me?.legalUpdate)
        .overlay(alignment: .top) { Toast() }
        .onChange(of: nav.tab) { _, tab in visited.insert(tab) }
        .onChange(of: store.signedIn) { _, on in if !on { nav.paths = [:]; nav.tab = .home; visited = [.home] } }
        .fullScreenCover(item: $nav.draft) { ComposeView(draft: $0).environment(store).environment(nav) }
        .sheet(item: $nav.page) { Browser(url: $0.url).ignoresSafeArea() }
        .sheet(isPresented: $nav.newMessage) { NewMessageSheet().environment(store).environment(nav) }
        .sheet(isPresented: Binding { store.terms != nil } set: { if !$0 { store.terms = nil } }) { TermsSheet().environment(store).environment(nav) }
    }
}

/// One tab and the pages stacked on it.
private struct Stack: View {
    let tab: Tab
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav

    var body: some View {
        NavigationStack(path: nav.path(tab)) {
            Group {
                switch tab {
                case .home: HomeView()
                case .explore: ExploreView()
                case .notices: if store.signedIn { NoticesView() } else { need("bell", "Notifications", "Sign in to see who liked, answered or followed you.") }
                case .messages: if store.signedIn { MessagesView() } else { need("envelope", "Messages", "Sign in to see your SerikaCord chats here.") }
                case .me: if let me = store.me { ProfileView(username: me.username, root: true) } else if store.signedIn { Skeletons() } else { need("person", "Your profile", "Sign in with your Serika account to get one.") }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity).background(C.bg).toolbar(.hidden, for: .navigationBar)
            .navigationDestination(for: Route.self) { r in
                page(r).background(C.bg).background(SwipeBack()).toolbar(.hidden, for: .navigationBar)
            }
        }
    }

    private func need(_ icon: String, _ title: String, _ text: String) -> some View {
        Empty(icon: icon, title: title, text: text) { Btn("Sign in", tall: true) { store.asking = true } }
    }

    @ViewBuilder private func page(_ r: Route) -> some View {
        switch r {
        case .post(let kind, let id): ThreadView(kind: kind, id: id)
        case .profile(let name): ProfileView(username: name)
        case .search(let q): ExploreView(initial: q, root: false)
        case .conversation(let kind, let id): ConversationView(kind: kind, id: id)
        case .members(let name): MembersView(username: name)
        case .people(let name, let following): FollowListsView(username: name, which: following ? "following" : "followers")
        case .settings: SettingsView()
        case .bookmarks: BookmarksView()
        case .followRequests: FollowRequestsView()
        case .editProfile: EditProfileView()
        case .peopleLists: PeopleListsView()
        case .deleteProfile: DeleteProfileView()
        case .home, .notifications, .messages: Color.clear
        }
    }
}

/// The tabs in glass, and the button to write something.
private struct TabPill: View {
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @Namespace private var space

    var body: some View {
        GlassGroup(spacing: 10) {
            HStack(spacing: 10) {
                HStack(spacing: 0) { ForEach(Tab.allCases) { button($0) } }.padding(5).frame(height: 58).glass()
                Button {
                    Haptic.tap()
                    if nav.tab == .messages, store.mayAct() { nav.newMessage = true } else if nav.tab != .messages { nav.compose(store) }
                } label: {
                    Image(systemName: nav.tab == .messages ? "square.and.pencil" : "pencil.line").font(.system(size: 21, weight: .semibold)).foregroundStyle(.white).frame(width: 58, height: 58).contentShape(Circle())
                        .contentTransition(.symbolEffect(.replace)).glass(Circle(), tint: C.accent, strength: 0.85, interactive: true)
                }
                .buttonStyle(Press()).accessibilityLabel(nav.tab == .messages ? "New message" : "New post")
            }
        }
        .frame(maxWidth: 520).padding(.horizontal, 14).padding(.bottom, 4)
    }

    private func button(_ tab: Tab) -> some View {
        let on = nav.tab == tab, count = tab == .notices ? store.unreadNotices : tab == .messages ? store.unreadMessages : 0
        return Button { withAnimation(Move.lively) { nav.select(tab) } } label: {
            Group {
                if tab == .me, let me = store.me { Avatar(me.avatar, me.name, 28).overlay { Circle().strokeBorder(on ? C.accentBright : .clear, lineWidth: 2) } }
                else { Image(systemName: tab.icon(on)).font(.system(size: 20, weight: .medium)).foregroundStyle(on ? C.accentBright : C.text.opacity(0.75)) }
            }
            .overlay(alignment: .topTrailing) {
                if count > 0 { Text(count > 99 ? "99+" : "\(count)").font(T.tiny).foregroundStyle(.white).padding(.horizontal, 5).frame(minWidth: 17, minHeight: 17).background(C.accent, in: Capsule()).offset(x: 10, y: -8).fixedSize() }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background { if on { Capsule().fill(C.accent.opacity(0.24)).matchedGeometryEffect(id: "tab", in: space) } }
            .contentShape(Rectangle())
        }
        .buttonStyle(Press(scale: 0.9)).accessibilityLabel(count > 0 ? "\(tab.title), \(count) new" : tab.title).accessibilityAddTraits(on ? .isSelected : [])
    }
}

private struct Toast: View {
    @Environment(Store.self) private var store
    var body: some View {
        ZStack {
            if let text = store.notice {
                Text(text).font(T.button).foregroundStyle(C.text).multilineTextAlignment(.center).padding(.horizontal, 18).padding(.vertical, 12).glass(RoundedRectangle(cornerRadius: 22, style: .continuous), strength: 0.7).padding(.horizontal, 24).padding(.top, 6)
                    .transition(.move(edge: .top).combined(with: .opacity)).accessibilityAddTraits(.isStaticText)
                    .task(id: text) {
                        AccessibilityNotification.Announcement(text).post()
                        try? await Task.sleep(for: .seconds(2.6))
                        if !Task.isCancelled { store.notice = nil }
                    }
            }
        }
        .animation(Move.lively, value: store.notice)
    }
}

/// UIKit switches the edge swipe off when its own bar is hidden. This puts it back.
struct SwipeBack: UIViewControllerRepresentable {
    final class Gate: NSObject, UIGestureRecognizerDelegate {
        static let shared = Gate()
        func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool { ((g.view?.next as? UINavigationController)?.viewControllers.count ?? 0) > 1 }
    }
    final class Controller: UIViewController {
        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            navigationController?.interactivePopGestureRecognizer?.delegate = Gate.shared
            navigationController?.interactivePopGestureRecognizer?.isEnabled = true
        }
    }
    func makeUIViewController(context: Context) -> Controller { Controller() }
    func updateUIViewController(_ c: Controller, context: Context) {}
}

/// Web pages, with the person's own Safari around them.
struct Browser: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> SFSafariViewController {
        let v = SFSafariViewController(url: url)
        v.preferredControlTintColor = UIColor(C.accentBright)
        return v
    }
    func updateUIViewController(_ v: SFSafariViewController, context: Context) {}
}

// MARK: - Pages

/// Darkens what passes under the status bar, so the glass and the clock stay readable.
struct TopShade: View {
    var height: CGFloat = 60
    var body: some View {
        LinearGradient(stops: [.init(color: C.bg.opacity(0.94), location: 0), .init(color: C.bg.opacity(0.7), location: 0.5), .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom).frame(height: height).ignoresSafeArea(edges: .top).allowsHitTesting(false)
    }
}

/// The usual page: a back button, a title and maybe some actions, floating in glass.
struct Page<Content: View, Actions: View>: View {
    let title: String
    var subtitle: String?
    @ViewBuilder var actions: () -> Actions
    @ViewBuilder var content: () -> Content
    @Environment(Nav.self) private var nav

    var body: some View {
        content().safeAreaInset(edge: .top, spacing: 0) {
            HStack(spacing: 8) {
                GlassButton(icon: "chevron.left", label: "Back") { nav.back() }
                VStack(alignment: .leading, spacing: 0) {
                    Text(title).font(T.heading).foregroundStyle(C.text).lineLimit(1)
                    if let subtitle { Text(subtitle).font(.system(size: 11)).foregroundStyle(C.muted).lineLimit(1) }
                }
                .padding(.horizontal, 18).frame(minHeight: 44).glass()
                Spacer(minLength: 0)
                actions()
            }
            .padding(.horizontal, 14).padding(.vertical, 6).background(alignment: .top) { TopShade(height: 74) }
        }
        .background(C.bg)
    }
}
extension Page where Actions == EmptyView {
    init(title: String, subtitle: String? = nil, @ViewBuilder content: @escaping () -> Content) { self.init(title: title, subtitle: subtitle, actions: { EmptyView() }, content: content) }
}

/// The big title a tab opens with. It scrolls away with the page.
struct BigTitle: View {
    let text: String
    var subtitle: String?
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(text).font(T.big).foregroundStyle(C.text)
            if let subtitle { Text(subtitle).font(T.small).foregroundStyle(C.muted) }
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 18).padding(.top, 6).padding(.bottom, 10).accessibilityAddTraits(.isHeader)
    }
}

/// Choices side by side in glass, with the one that's on lit.
struct Segments: View {
    let titles: [String]
    @Binding var at: Int
    var again: () -> Void = {}
    @Namespace private var space
    var body: some View {
        HStack(spacing: 0) {
            ForEach(Array(titles.enumerated()), id: \.offset) { i, t in
                Button { if i == at { again() } else { withAnimation(Move.page) { at = i } } } label: {
                    Text(t).font(T.button).foregroundStyle(i == at ? C.text : C.muted).lineLimit(1).minimumScaleFactor(0.8).frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background { if i == at { Capsule().fill(.white.opacity(0.13)).matchedGeometryEffect(id: "on", in: space) } }.contentShape(Rectangle())
                }
                .buttonStyle(Press(scale: 0.95)).accessibilityAddTraits(i == at ? .isSelected : [])
            }
        }
        .animation(Move.page, value: at).padding(4).frame(height: 44).glass()
    }
}

/// Asks the terms once, before the first post, reply or message.
struct TermsSheet: View {
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Before you post").font(T.title).foregroundStyle(C.text)
            Text("Toka is for people aged 16 and over. Be kind, don’t post anything illegal, hateful or sexual without marking it, and never anything that hurts children. We remove what breaks the rules and suspend who keeps doing it.").font(T.body).foregroundStyle(C.muted)
            HStack(spacing: 18) {
                Button("Terms of service") { store.terms = nil; nav.web("/terms") }
                Button("Child safety") { store.terms = nil; nav.web("/child-safety") }
            }
            .font(T.button).foregroundStyle(C.accentBright)
            Btn("I agree to the terms", tall: true, wide: true) { store.acceptTerms() }.padding(.top, 8)
            Btn("Not now", look: .outline, tall: true, wide: true) { store.terms = nil }
        }
        .padding(24).presentationDetents([.medium]).presentationDragIndicator(.visible).modifier(SheetLook())
    }
}

/// New terms or a new privacy policy: nothing else until they're confirmed, or the person signs out.
struct LegalUpdateView: View {
    let update: LegalUpdate
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var busy = false
    @State private var problem: String?

    var body: some View {
        ZStack {
            Color.black.opacity(0.7).ignoresSafeArea()
            VStack(alignment: .leading, spacing: 14) {
                ViewThatFits(in: .vertical) { text; ScrollView { text } }
                Text("By continuing you agree to the terms and confirm that you’ve seen the privacy policy.").font(T.small).foregroundStyle(C.faint)
                if let problem { Text(problem).font(T.small).foregroundStyle(C.danger) }
                Btn("Agree and continue", tall: true, wide: true, busy: busy) { confirm() }.disabled(busy)
                Btn("Sign out", look: .outline, tall: true, wide: true) { Task { await store.signOut() } }.disabled(busy)
            }
            .padding(24).background(C.panel, in: RoundedRectangle(cornerRadius: 30, style: .continuous))
            .frame(maxWidth: 460).padding(18)
        }
        .accessibilityAddTraits(.isModal)
    }
    private var text: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("We updated our terms and privacy policy").font(T.title).foregroundStyle(C.text).accessibilityAddTraits(.isHeader)
            Text("Please have a look and confirm to keep using Toka.").font(T.body).foregroundStyle(C.muted)
            if !update.changes.isEmpty { Text("What’s new").font(T.name).foregroundStyle(C.text) }
            ForEach(update.changes, id: \.self) { change in
                HStack(alignment: .firstTextBaseline, spacing: 10) { Text("•").foregroundStyle(C.accentBright); Text(change).foregroundStyle(C.muted) }.font(T.body)
            }
            HStack(spacing: 20) { Button("Terms of service") { nav.web("/terms") }; Button("Privacy policy") { nav.web("/privacy") } }
                .font(T.button).foregroundStyle(C.accentBright).padding(.vertical, 6)
        }
        .fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
    }
    private func confirm() {
        busy = true
        problem = nil
        Task {
            do { try await store.confirmLegal(update) } catch { problem = error.friendly() }
            busy = false
        }
    }
}

/// On iOS 26 a sheet is glass by itself; before that it's a panel.
struct SheetLook: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) { content } else { content.presentationBackground(.regularMaterial).presentationCornerRadius(32) }
    }
}
