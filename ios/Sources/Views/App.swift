import SwiftUI

@main
struct TokaApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @State private var store = Store()
    @State private var nav = Nav()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            Shell()
                .environment(store).environment(nav)
                .preferredColorScheme(.dark).tint(C.accentBright)
                .task {
                    delegate.store = store
                    delegate.nav = nav
                    store.beforeSignOut = { await Push.forget(store) }
                    await store.loadConfig()
                    #if DEBUG
                    // For screenshots: launch with -open /explore
                    if let path = UserDefaults.standard.string(forKey: "open") { nav.open(path) }
                    if let text = UserDefaults.standard.string(forKey: "draft") { nav.draft = Draft(text: text) }
                    #endif
                }
                // While it's on screen: who's here, what's unread, and what happens live.
                .task(id: Watch(active: phase == .active, signedIn: store.signedIn, guest: store.guest)) {
                    guard phase == .active, store.signedIn || store.guest else { return store.live.stop() }
                    store.live.start()
                    await store.loadMe()
                    // What came in since is offered, not pushed under your finger.
                    if !store.forYou.loaded { await store.forYou.refreshIfStale() }
                    while !Task.isCancelled {
                        await store.loadUnread()
                        try? await Task.sleep(for: .seconds(45))
                    }
                }
                // Ask once, a moment after signing in; Settings has the switch from then on.
                .task(id: store.signedIn) {
                    guard store.signedIn else { return }
                    try? await Task.sleep(for: .seconds(1.5))
                    if !Task.isCancelled { await Push.start(ask: true) }
                }
                .onOpenURL { nav.open($0.absoluteString) }
                .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { if let url = $0.webpageURL { nav.open(url.absoluteString) } }
                .environment(\.openURL, OpenURLAction { url in
                    nav.open(url.absoluteString)
                    return .handled
                })
        }
    }

    private struct Watch: Equatable { let active: Bool, signedIn: Bool, guest: Bool }
}

enum Tab: String, CaseIterable, Identifiable {
    case home, explore, notices, messages, me
    var id: String { rawValue }
    var title: String { ["home": "Home", "explore": "Explore", "notices": "Notifications", "messages": "Messages", "me": "Profile"][rawValue]! }
    func icon(_ on: Bool) -> String {
        switch self {
        case .home: return on ? "house.fill" : "house"
        case .explore: return "magnifyingglass"
        case .notices: return on ? "bell.fill" : "bell"
        case .messages: return on ? "envelope.fill" : "envelope"
        case .me: return on ? "person.fill" : "person"
        }
    }
}

/// What the compose screen is for.
struct Draft: Identifiable {
    let id = UUID()
    var replyTo: String?, quote: String?, edit: String?
    var text = ""
}

/// Which tab is showing, what is stacked on each, and what covers them.
@MainActor @Observable
final class Nav {
    var tab = Tab.home
    var paths: [Tab: [Route]] = [:]
    var draft: Draft?
    var page: WebPage?
    var newMessage = false
    var viewer: Viewing?
    /// Goes up when the tab you're on is tapped again.
    private(set) var again = 0

    var deep: Bool { !(paths[tab] ?? []).isEmpty }
    func path(_ tab: Tab) -> Binding<[Route]> { Binding { self.paths[tab] ?? [] } set: { self.paths[tab] = $0 } }

    func select(_ t: Tab) {
        if t != tab { tab = t } else if deep { paths[t] = [] } else { again += 1 }
    }
    func go(_ r: Route) {
        if paths[tab]?.last != r { paths[tab, default: []].append(r) }
    }
    func back() { if deep { paths[tab]?.removeLast() } }
    func profile(_ username: String) { go(.profile(username)) }

    /// A link: a page of the app when it has one, and otherwise the web.
    func open(_ address: String) {
        let link = address.hasPrefix("toka:") ? String(address.dropFirst(5)) : address
        switch route(link) {
        case .home?: tab = .home; paths[.home] = []
        case .notifications?: tab = .notices; paths[.notices] = []
        case .messages?: tab = .messages; paths[.messages] = []
        case let r?: draft = nil; go(r)
        case nil: web(link)
        }
    }
    func web(_ address: String) {
        guard let url = absolute(address) else { return }
        if ["http", "https"].contains(url.scheme?.lowercased() ?? "") { page = WebPage(url: url) } else if ["mailto", "tel"].contains(url.scheme?.lowercased() ?? "") { UIApplication.shared.open(url) }
    }
    func compose(replyTo: String? = nil, quote: String? = nil, edit: String? = nil, text: String = "", _ store: Store) {
        store.mayWrite { self.draft = Draft(replyTo: replyTo, quote: quote, edit: edit, text: text) }
    }
}

struct WebPage: Identifiable { let url: URL; var id: String { url.absoluteString } }
