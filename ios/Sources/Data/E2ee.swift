import Foundation
import Observation
import Security

/// Encrypted SerikaCord chats in the app, the way the website has them (src/lib/e2ee/client.ts): this phone is one more
/// SerikaCord device of the account. The 6-digit PIN is stretched here and opens the account's keys, which stay on the
/// phone. Toka's server only passes on public keys, sealed messages and what SerikaCord's PIN check needs.
@MainActor @Observable
final class E2ee {
    enum Phase { case checking, off, notSetUp, noPin, pinReset, locked, ready, error }
    enum Mode { case plain, encrypt, refuse }
    /// Which chat is open: a person's id, or a group's channel. What the server says is held against it.
    struct Chat: Equatable {
        let kind: String, id: String
        var key: String { "\(kind):\(id.lowercased())" }
    }
    /// A message once it has been looked at: what's in it, or why it stays closed. `later`: only no connection.
    struct Opened: Equatable { var payload: Seal.Payload?; var why = ""; var later = false }

    private(set) var phase = Phase.checking
    private(set) var problem: String?
    private(set) var triesLeft: Int?
    /// After wrong PINs: not before this moment.
    private(set) var waitUntil = Date.distantPast

    private struct Pin: Codable {
        var key: String, seen: [String], pending: String?
        init(_ key: String) { self.key = key; seen = [key] }
    }
    private struct Seen: Codable { var at: Double?; var offAt: Double?; var consumed: Double? }
    /// Everything that's kept, in one Keychain item that never leaves this phone.
    private struct Kept: Codable {
        let user: String
        var identity: Seal.Pair?
        var backup: Seal.Pair?
        var device: Seal.Device?
        var pins: [String: Pin] = [:]
        var chats: [String: Seen] = [:]
    }

    @ObservationIgnored private unowned let store: Store
    @ObservationIgnored private var kept: Kept?
    @ObservationIgnored private var user: String?
    @ObservationIgnored private var wrong = 0
    @ObservationIgnored private var starting: Task<Void, Never>?
    /// Goes up when the keys go: work from before that must not write anything.
    @ObservationIgnored private var round = 0

    init(_ store: Store) { self.store = store }
    private var api: Api { store.api }

    private func save(_ k: Kept) {
        kept = k
        if let d = try? JSONEncoder().encode(k) { Vault.write(d) }
    }
    /// Slow work, away from the screen.
    private func away<T>(_ run: @escaping @Sendable () throws -> T) async throws -> T { try await Task.detached(priority: .userInitiated) { try run() }.value }

    // MARK: Starting

    private struct Status: Decodable {
        struct Identity: Decodable { let identityPub: String, backupPub: String }
        struct Active: Decodable { let active: Bool }
        struct Pin: Decodable { let available: Bool, set: Bool; var attemptsLeft: Int?; var lockedAt: String? }
        let enabled: Bool
        var identity: Identity?
        var device: Active?
        let pin: Pin
    }

    /// Safe to call often. `me` is the viewer's SerikaCord id.
    func start(_ me: String, again: Bool = false) {
        guard Seal.isUuid(me) else { return }
        let id = me.lowercased()
        if user != id { reset(); user = id } else if starting != nil || (!again && phase != .checking && phase != .error) { return }
        let mine = round
        if phase != .ready { phase = .checking }
        starting = Task {
            do { try await begin(id, mine) } catch { if mine == round { problem = error.friendly("Encryption could not start"); phase = .error } }
            if mine == round { starting = nil }
        }
    }
    func again() { if let user { start(user, again: true) } }

    private func begin(_ id: String, _ mine: Int) async throws {
        let old = kept ?? Vault.read().flatMap { try? JSONDecoder().decode(Kept.self, from: $0) }.flatMap { $0.user == id ? $0 : nil }
        // What's known about chats counts from the first moment.
        kept = old
        let status: Status = try await api.get("/api/e2ee/status" + (old?.device.map { "?device=\(enc($0.id))" } ?? ""))
        guard mine == round else { return }
        guard status.enabled else { phase = .off; return }
        guard let server = status.identity else { Vault.clear(); kept = nil; phase = .notSetUp; return }
        if let old, let a = old.identity, let b = old.backup, a.pub == server.identityPub, b.pub == server.backupPub {
            // Taken off the account's devices elsewhere: be a new one.
            if old.device == nil || status.device?.active != true { try await register(a, id, mine) }
            if mine == round { phase = .ready }
            return
        }
        // Keys from before a reset, or none at all. Whom we know and which chats were encrypted stays.
        var k = Kept(user: id)
        k.pins = old?.pins ?? [:]
        k.chats = old?.chats ?? [:]
        kept = k
        triesLeft = status.pin.attemptsLeft
        phase = !status.pin.available ? .noPin : status.pin.set ? .locked : status.pin.lockedAt != nil ? .pinReset : .noPin
    }
    private func register(_ identity: Seal.Pair, _ id: String, _ mine: Int) async throws {
        let d = try await away { try Seal.newDevice(identity, id) }
        try await api.call("POST", "/api/e2ee/devices", ["id": d.id, "ecdhPub": d.ecdh.pub, "signPub": d.sign.pub, "sig": d.sig, "name": "Toka app (iPhone)"])
        guard mine == round, var k = kept else { return }
        k.device = d
        save(k)
    }

    // MARK: The PIN

    /// Nil when it worked, or what to tell.
    func unlock(_ pin: String) async -> String? {
        struct Info: Decodable { let salt: String, iterations: Int }
        struct Unlocked: Decodable { let secret: String, bundle: String, identityPub: String }
        guard let id = user else { return "Messages aren’t loaded yet." }
        guard Date() >= waitUntil else { return "Wait a moment before trying again." }
        let mine = round
        do {
            let info: Info = try await api.get("/api/e2ee/pin")
            let keys = try await away { try Seal.pinKeys(pin, id, salt: info.salt, iterations: info.iterations) }
            let r: Unlocked = try await api.send("POST", "/api/e2ee/pin/unlock", ["verifier": Seal.b64(keys.verifier)])
            let open = try await away { try Seal.openBundle(keys, secret: r.secret, user: id, identityPub: r.identityPub, bundle: r.bundle) }
            let now: Status = try await api.get("/api/e2ee/status")
            guard open.identity.pub == now.identity?.identityPub, open.backup.pub == now.identity?.backupPub else { return "This PIN backup doesn’t match your current keys. Reset encryption in SerikaCord to start over." }
            guard mine == round else { return nil }
            var k = kept ?? Kept(user: id)
            k.identity = open.identity
            k.backup = open.backup
            save(k)
            try await register(open.identity, id, mine)
            guard mine == round else { return nil }
            wrong = 0
            triesLeft = nil
            waitUntil = .distantPast
            forgetKeys()
            phase = .ready
            return nil
        } catch is Seal.Bad { return "Your PIN backup couldn’t be opened. Check it in SerikaCord." } catch let e as ApiError {
            switch e.status {
            case _ where e.code == "e2ee_pin_wrong":
                wrong += 1
                triesLeft = e.attemptsLeft
                if wrong >= 2 { waitUntil = Date().addingTimeInterval([5, 15, 30].indices.contains(wrong - 2) ? [5, 15, 30][wrong - 2] : 60) }
                return e.attemptsLeft.map { "Wrong PIN. \($0) \($0 == 1 ? "try" : "tries") left." } ?? "Wrong PIN."
            case 410: phase = .pinReset; return "Too many wrong PINs: your PIN backup was reset. Set a new PIN in SerikaCord."
            case 404: return "Your account has no PIN backup. Set one in SerikaCord."
            case 429: return "Too many tries. Wait a minute and try again."
            case 503: return "SerikaCord can’t check PINs right now. Try again later."
            default: return "Couldn’t unlock right now. Try again."
            }
        } catch { return error.friendly("Couldn’t unlock right now. Try again.") }
    }

    /// Forget the keys on this phone and take it off the account's devices.
    func lock() async {
        let id = user, device = kept?.device?.id
        forget()
        if let device { _ = try? await api.call("DELETE", "/api/e2ee/devices/\(enc(device))") }
        if let id { start(id) }
    }
    /// Signing out: for this phone alone, while calls still work.
    func revoke() async { if let d = kept?.device?.id { _ = try? await api.call("DELETE", "/api/e2ee/devices/\(enc(d))") } }
    func forget() { reset(); Vault.clear(); OpenedFiles.clear() }

    private func reset() {
        round += 1
        starting?.cancel()
        starting = nil
        kept = nil
        user = nil
        wrong = 0
        triesLeft = nil
        waitUntil = .distantPast
        problem = nil
        forgetKeys()
        sent = [:]
        phase = .checking
    }

    // MARK: Others' keys

    private struct Bundle: Codable {
        @Default var userId: String
        var identityPub: String?
        var backupPub: String?
        var backupSig: String?
        @Default var devices: [Seal.PublicDevice]
        @Default var revokedDevices: [Seal.PublicDevice]
        @Default var notifyKeys: [Seal.NotifyKey]
    }
    private struct Signer { let pub: String, revokedAt: Double?, trusted: Bool }
    private struct Member { let id: String, isMe: Bool, pending: String?, to: [Seal.Recipient], notify: [Seal.Recipient], signers: [String: Signer] }
    private struct Members { let at: Date, version: String?, people: [Member] }

    @ObservationIgnored private var channels: [String: Members] = [:]
    @ObservationIgnored private var asking: [String: Task<Members, Error>] = [:]
    @ObservationIgnored private var people: [String: (at: Date, member: Member)] = [:]
    @ObservationIgnored private var opened: [String: Opened] = [:]
    /// What this phone sent, by signature, so it's known when the server gives it back.
    @ObservationIgnored private var sent: [String: String] = [:]

    private func forgetKeys() { channels = [:]; people = [:]; opened = [:]; asking.values.forEach { $0.cancel() }; asking = [:] }

    private func member(_ b: Bundle) async throws -> Member {
        guard Seal.isUuid(b.userId), let k = kept else { throw Seal.Bad.malformed }
        let id = b.userId.lowercased(), isMe = id == k.user
        var pin = k.pins[id], current: String?, pending: String?
        if isMe { current = k.identity?.pub } else if let key = b.identityPub {
            if pin == nil { pin = Pin(key); current = key }
            else if pin?.key == key { pin?.pending = nil; current = key }
            // Somebody else could be behind a new key: nothing goes to it until the viewer says so.
            else { pin?.pending = key; pending = key }
            if k.pins[id]?.key != pin?.key || k.pins[id]?.pending != pin?.pending, var now = kept { now.pins[id] = pin; save(now) }
        }
        let trusted = isMe ? [current].compactMap { $0 } : pin?.seen ?? [], own = isMe ? k.device : nil, key = current, waiting = pending
        return try await away {
            var signers: [String: Signer] = [:], to: [Seal.Recipient] = [], active: [String: String] = [:]
            for d in b.devices + b.revokedDevices {
                signers[d.id] = Signer(pub: d.signPub, revokedAt: d.revokedAt.map { parseTime($0).timeIntervalSince1970 * 1000 }, trusted: trusted.contains { Seal.verifyDevice($0, id, d) })
                if d.revokedAt == nil, let key, Seal.verifyDevice(key, id, d) { to.append(.init(id: d.id, pub: d.ecdhPub)); active[d.id] = d.signPub }
            }
            let notify = Seal.notifyRecipients(id, b.notifyKeys, active)
            if let key, let pub = b.backupPub, Seal.verifyBackupKey(key, id, pub, b.backupSig) { to.append(.init(id: Seal.backupId(id), pub: pub)) }
            if let own {
                if !to.contains(where: { $0.id == own.id }) { to.append(.init(id: own.id, pub: own.ecdh.pub)) }
                if signers[own.id] == nil { signers[own.id] = Signer(pub: own.sign.pub, revokedAt: nil, trusted: true) }
            }
            return Member(id: id, isMe: isMe, pending: waiting, to: to, notify: notify, signers: signers)
        }
    }

    private func members(_ channel: String, fresh: Bool = false) async throws -> Members {
        struct Answer: Decodable { var version: String?; let members: [Bundle] }
        let id = channel.lowercased()
        if !fresh, let m = channels[id], Date().timeIntervalSince(m.at) < 60 { return m }
        // One question at a time, however many messages wait for the answer.
        if !fresh, let t = asking[id] { return try await t.value }
        let mine = round
        let t = Task { () throws -> Members in
            let r: Answer = try await api.get("/api/e2ee/channels/\(enc(id))/keys")
            guard Set(r.members.map { $0.userId.lowercased() }).count == r.members.count else { throw Seal.Bad.malformed }
            var all: [Member] = []
            for b in r.members { all.append(try await member(b)) }
            return Members(at: Date(), version: r.version, people: all)
        }
        asking[id] = t
        defer { if asking[id] == t { asking[id] = nil } }
        let m = try await t.value
        if mine == round { channels[id] = m }
        return m
    }
    private func person(_ id: String) async throws -> Member {
        struct Answer: Decodable { let keys: Bundle }
        if let p = people[id], Date().timeIntervalSince(p.at) < 60 { return p.member }
        let r: Answer = try await api.get("/api/e2ee/users/\(enc(id))/keys")
        guard r.keys.userId.lowercased() == id else { throw Seal.Bad.malformed }
        let m = try await member(r.keys)
        people[id] = (Date(), m)
        return m
    }

    /// People whose security code changed, with the new key. Sending waits until it's accepted.
    func changed(_ channel: String) async -> [String: String] {
        guard phase == .ready, let m = try? await members(channel) else { return [:] }
        return Dictionary(uniqueKeysWithValues: m.people.compactMap { p in p.pending.map { (p.id, $0) } })
    }
    func accept(_ codes: [String: String]) {
        guard var k = kept else { return }
        for (id, key) in codes {
            var pin = Pin(key)
            if let old = k.pins[id] { pin.seen = old.seen + [old.key, key].filter { !old.seen.contains($0) } }
            k.pins[id] = pin
        }
        save(k)
        forgetKeys()
    }

    /// A chat with one person has exactly the viewer and them.
    private func fits(_ m: Members, _ chat: Chat) -> Bool { m.people.count == 2 && user != chat.id.lowercased() && Set(m.people.map(\.id)) == Set([user ?? "", chat.id.lowercased()]) }

    // MARK: Reading

    /// The text of our own message, when this is the server giving it back.
    func mine(_ e: Envelope?) -> String? { e.flatMap { sent[$0.sig] } }

    func open(_ m: Message, _ channel: String, _ chat: Chat) async -> Opened {
        guard let e = m.envelope?.value, let sender = m.authorId?.lowercased(), Seal.isUuid(sender), Seal.isUuid(channel) else { return Opened(why: "Couldn’t read this encrypted message") }
        let wait = Opened(why: "Couldn’t check this message. Try again later.", later: true)
        // The server can't show a message from another chat here.
        var bound = chat.id.lowercased() == channel.lowercased()
        if chat.kind != "group" { guard let all = try? await members(channel) else { return wait }; bound = fits(all, chat) }
        guard bound, m.channelId.isEmpty || m.channelId.lowercased() == channel.lowercased() else { return Opened(why: "This message belongs to another conversation") }
        let key = "\(channel):\(m.id):\(e.sig)"
        if let o = opened[key] { return o }
        let mine = round, o = await read(e, m, channel, sender) ?? wait
        if mine == round, !o.later { if opened.count > 3000 { opened = [:] }; opened[key] = o }
        return o
    }
    /// Nil without a connection.
    private func read(_ e: Envelope, _ m: Message, _ channel: String, _ sender: String) async -> Opened? {
        guard let k = kept else { return nil }
        var ours: [(String, Seal.Pair)] = []
        if let d = k.device { ours.append((d.id, d.ecdh)) }
        if let b = k.backup { ours.append((Seal.backupId(k.user), b)) }
        let keys = ours
        let payload: Seal.Payload
        do {
            payload = try await away {
                var bad = Seal.Bad.noKey
                for (id, pair) in keys {
                    do { return try Seal.open(e, channel: channel, sender: sender, id: id, key: pair) } catch let b as Seal.Bad where b == .noKey || b == .unwrap { if bad == .noKey { bad = b } }
                }
                throw bad
            }
        } catch {
            return Opened(why: (error as? Seal.Bad) == .noKey ? "This message wasn’t encrypted for your keys" : (error as? Seal.Bad) == .commitment ? "Couldn’t verify this message" : "Couldn’t decrypt this message")
        }
        if let mid = payload.mid, mid != m.id.lowercased() { return Opened(why: "This edit doesn’t belong to this message") }
        // A device from after we last looked, or somebody who has left the group.
        let known = try? await members(channel)
        func find(_ all: Members?) -> Signer? { all?.people.first { $0.id == sender }?.signers[e.sd] }
        var found = find(known)
        if found == nil { found = find(try? await members(channel, fresh: true)) }
        if found == nil { found = (try? await person(sender))?.signers[e.sd] }
        guard let signer = found else { return known == nil ? nil : Opened(why: "Sent from a device you haven’t verified") }
        guard signer.trusted else { return Opened(why: "Sent from a device you haven’t verified") }
        guard (try? await away { Seal.signedBy(e, channel: channel, signer.pub) }) == true else { return Opened(why: "Couldn’t verify who sent this message") }
        if let gone = signer.revokedAt, parseTime(m.createdAt).timeIntervalSince1970 * 1000 > gone + 60_000 { return Opened(why: "Sent from a removed device") }
        return Opened(payload: payload)
    }

    /// The file itself, checked against what the sender signed, for as long as its chat is open.
    func file(_ f: Seal.File) async throws -> URL {
        let to = OpenedFiles.place(f)
        if FileManager.default.fileExists(atPath: to.path) { return to }
        let blob = try await api.call("GET", "/api/e2ee/blob?url=\(enc(f.url))")
        try await away {
            let plain = try Seal.openFile(blob, f)
            try FileManager.default.createDirectory(at: to.deletingLastPathComponent(), withIntermediateDirectories: true)
            try plain.write(to: to, options: [.atomic, .completeFileProtection])
        }
        return to
    }

    // MARK: Sending

    /// Only for the people the viewer opened this chat with, whoever else the server lists. `shown` are a group's members on screen.
    func seal(_ text: String, _ channel: String, _ chat: Chat, shown: [String], fresh: Bool) async throws -> (envelope: Envelope, version: String?) {
        guard phase == .ready, let me = user, let device = kept?.device else { throw ApiError(status: 0, message: "Unlock encrypted messages first.") }
        let on = Set(shown.map { $0.lowercased() })
        func allowed(_ m: Members) -> [Member]? { chat.kind == "group" ? m.people.filter { $0.isMe || on.contains($0.id) } : fits(m, chat) ? m.people : nil }
        var all = try await members(channel, fresh: fresh), found = allowed(all)
        if found == nil, !fresh { all = try await members(channel, fresh: true); found = allowed(all) }
        guard let to = found else { throw ApiError(status: 0, message: "This conversation’s members don’t match its encryption keys.") }
        guard !to.contains(where: { $0.pending != nil }) else { throw ApiError(status: 0, message: "Someone’s security code changed. Review it before sending.") }
        let others = to.filter { !$0.isMe }
        guard others.isEmpty || others.contains(where: { !$0.to.isEmpty }) else { throw ApiError(status: 0, message: "Nobody here can receive encrypted messages yet.") }
        let primary = to.flatMap(\.to), rest = to.flatMap(\.notify).prefix(max(Seal.maxRecipients - primary.count, 0))
        let e = try await away { try Seal.seal(text, channel: channel, sender: me, device: device, to: primary + rest) }
        if sent.count > 200 { sent = [:] }
        sent[e.sig] = text
        saw(chat)
        return (e, all.version)
    }

    // MARK: Not falling back silently

    private func saw(_ chat: Chat) {
        guard var k = kept else { return }
        let s = k.chats[chat.key] ?? Seen(), now = Date().timeIntervalSince1970 * 1000
        if let at = s.at, now - at < 60_000, s.offAt == nil { return }
        k.chats[chat.key] = Seen(at: now, offAt: nil, consumed: s.offAt ?? s.consumed)
        save(k)
    }
    /// A chat that was encrypted here only stops being so when one of its people signed for that.
    func mode(_ chat: Chat, _ channel: String?, serverSays: Bool) async -> Mode {
        struct Answer: Decodable { var record: Seal.Off? }
        await starting?.value
        if serverSays { if phase == .ready { saw(chat) }; return .encrypt }
        guard let k = kept, let s = k.chats[chat.key], let at = s.at, s.offAt == nil, let channel else { return .plain }
        guard phase == .ready, let r: Answer = try? await api.get("/api/e2ee/channels/\(enc(channel))/state"), let off = r.record else { return .refuse }
        func signer(_ m: Members?) -> Signer? { m?.people.first { $0.id == off.user }?.signers[off.device] }
        var found = try? await members(channel)
        if signer(found) == nil { found = try? await members(channel, fresh: true) }
        guard let all = found, let by = signer(all), by.trusted, chat.kind == "group" || fits(all, chat), off.signedBy(by.pub),
              off.fits(channel: channel, pair: chat.kind == "group" ? nil : [k.user, chat.id], people: all.people.map(\.id), revokedAt: by.revokedAt, now: Date().timeIntervalSince1970 * 1000, seenEncryptedAt: at, consumed: s.consumed) else { return .refuse }
        if var now = kept { now.chats[chat.key]?.offAt = off.at; save(now) }
        return .plain
    }
}

/// One item in this phone's Keychain. It's in no backup and no other device.
private enum Vault {
    private static let item: [CFString: Any] = [kSecClass: kSecClassGenericPassword, kSecAttrService: "dev.serika.toka.e2ee", kSecAttrAccount: "keys"]
    static func read() -> Data? {
        var out: CFTypeRef?
        return SecItemCopyMatching(item.merging([kSecReturnData: true, kSecMatchLimit: kSecMatchLimitOne]) { $1 } as CFDictionary, &out) == errSecSuccess ? out as? Data : nil
    }
    static func write(_ d: Data) {
        let new: [CFString: Any] = [kSecValueData: d, kSecAttrAccessible: kSecAttrAccessibleWhenUnlockedThisDeviceOnly]
        if SecItemUpdate(item as CFDictionary, new as CFDictionary) == errSecItemNotFound { SecItemAdd(item.merging(new) { $1 } as CFDictionary, nil) }
    }
    static func clear() { SecItemDelete(item as CFDictionary) }
}

/// Opened files, for as long as their chat is on screen.
enum OpenedFiles {
    private static let folder = FileManager.default.temporaryDirectory.appending(path: "opened")
    static func place(_ f: Seal.File) -> URL {
        // Its own name, for when it's shared, in a folder that says nothing.
        let name = f.name.replacingOccurrences(of: "/", with: "_").trimmingCharacters(in: CharacterSet(charactersIn: ". "))
        return folder.appending(path: f.cached).appending(path: name.isEmpty ? "file" : String(name.suffix(120)))
    }
    static func clear() { try? FileManager.default.removeItem(at: folder) }
}
