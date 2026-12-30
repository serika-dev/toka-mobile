import Foundation
import Network

/// Events from the server for as long as it's running; it reconnects by itself.
@MainActor
final class Live {
    private let api: Api
    private let path: String
    private let onOpen: () -> Void
    private let onEvent: ([String: Any]) -> Void
    private var task: Task<Void, Never>?
    private(set) var connected = false

    init(_ api: Api, _ path: String, onOpen: @escaping () -> Void = {}, onEvent: @escaping ([String: Any]) -> Void) {
        self.api = api
        self.path = path
        self.onOpen = onOpen
        self.onEvent = onEvent
    }

    func start() {
        task?.cancel()
        connected = false
        task = Task { [weak self] in
            var failures = 0
            while !Task.isCancelled {
                guard let self else { return }
                if await self.listen() { failures = 0 }
                if Task.isCancelled { return }
                self.connected = false
                try? await Task.sleep(for: .seconds(retryAfter(failures)))
                failures += 1
            }
        }
    }

    func stop() {
        task?.cancel()
        task = nil
        connected = false
    }

    /// One connection, until it ends. True when it had been open.
    private func listen() async -> Bool {
        var request = api.request("GET", path)
        // The server says something every 25 seconds, so a minute of silence is a dead connection.
        request.timeoutInterval = 65
        request.setValue("text/event-stream", forHTTPHeaderField: "Accept")
        var opened = false
        do {
            let (bytes, response) = try await api.session.bytes(for: request)
            guard (response as? HTTPURLResponse)?.statusCode == 200 else { return false }
            for try await line in bytes.lines {
                guard !Task.isCancelled, line.hasPrefix("data:"), let event = try? JSONSerialization.jsonObject(with: Data(line.dropFirst(5).utf8)) as? [String: Any] else { continue }
                if event["type"] as? String == "connected" {
                    opened = true
                    connected = true
                    onOpen()
                } else { onEvent(event) }
            }
        } catch {
            // It ended; start() tries again.
        }
        return opened
    }
}

/// What happens on Toka while the app is on screen (GET /api/live): counts, edits
/// and deletions go to the posts, new posts and replies to the lists that are
/// open. Events only carry ids and counts; anything else is asked for the normal
/// way, so blocks and mutes apply.
@MainActor
final class LiveToka {
    private unowned let store: Store
    private var live: Live?
    private var network: NWPathMonitor?
    /// Changes to one post in a row are read once.
    private var rereads: [String: Task<Void, Never>] = [:]

    init(_ store: Store) { self.store = store }
    /// Counts come in by themselves right now.
    var on: Bool { live?.connected == true }

    func start() {
        stop()
        // Whatever happened while nobody was listening.
        let live = Live(store.api, "/api/live", onOpen: { [weak store] in store?.feeds.forEach { $0.nudge() } }, onEvent: { [weak self] in self?.receive($0) })
        self.live = live
        live.start()
        // On another network, or back on one: don't wait for the old connection to be missed.
        let monitor = NWPathMonitor()
        var last: String?
        monitor.pathUpdateHandler = { path in
            let now = path.status == .satisfied ? path.availableInterfaces.first?.name ?? "?" : nil
            Task { @MainActor [weak live] in
                defer { last = now ?? "none" }
                if let last, now != nil, now != last { live?.start() }
            }
        }
        monitor.start(queue: .global(qos: .utility))
        network = monitor
    }

    func stop() {
        network?.cancel()
        network = nil
        live?.stop()
        live = nil
    }

    private func receive(_ e: [String: Any]) {
        let id = e["id"] as? String ?? ""
        let by = e["by"] as? String
        switch e["type"] as? String {
        case "counts": store.counted(id, likes: e["likes"] as? Int, retweets: e["retweets"] as? Int, replies: e["replies"] as? Int)
        case "changed":
            guard store.post(id) != nil, rereads[id] == nil else { return }
            rereads[id] = Task {
                try? await Task.sleep(for: .milliseconds(150))
                await store.fetch(id, reply: e["kind"] as? String == "reply")
                rereads[id] = nil
            }
        case "deleted": store.gone(id)
        case "post":
            // Your own too: it may come from the website.
            store.forYou.nudge()
            store.latest.nudge()
            if e["followed"] as? Bool == true || (by != nil && by == store.me?.id) { store.following.nudge() }
        case "reply": store.replied(id, tweetId: e["tweetId"] as? String ?? "", parentId: e["parentId"] as? String)
        case "notification": store.notified()
        default: break
        }
    }
}
