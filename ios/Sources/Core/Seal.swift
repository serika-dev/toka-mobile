#if canImport(CryptoKit)
import CommonCrypto
import CryptoKit
import Foundation

/// SerikaCord's end-to-end encryption, version 1: the same steps as src/lib/e2ee/core on the website, which is
/// SerikaCord's own code. Nothing here is made up for Toka; SealTests checks it against messages SerikaCord made.
/// Only Apple's own cryptography is used: P-256, AES-256-GCM, HKDF, PBKDF2 and SHA-256.
public enum Seal {
    /// Something that doesn't check out. The name says which step, as on the website.
    public enum Bad: String, Error { case malformed, pin, noKey, unwrap, commitment, decrypt, payload, file, locked }

    public static let maxRecipients = 128
    private static let skew: Double = 10 * 60_000

    // MARK: Bytes

    public static func b64(_ d: Data) -> String { d.base64EncodedString() }
    public static func unb64(_ s: String?, _ size: Int? = nil) throws -> Data {
        // Encoding it again has to give the same: only one way to write anything.
        guard let s, let d = Data(base64Encoded: s), d.base64EncodedString() == s, size == nil || d.count == size else { throw Bad.malformed }
        return d
    }
    private static func random(_ n: Int) -> Data { SymmetricKey(size: .init(bitCount: n * 8)).withUnsafeBytes { Data($0) } }

    /// Each part with its length in front, so two different inputs never look the same.
    public static func frame(_ parts: Any...) -> Data {
        var out = Data()
        for p in parts {
            let d = (p as? String).map { Data($0.utf8) } ?? (p as! Data)
            withUnsafeBytes(of: UInt32(d.count).bigEndian) { out.append(contentsOf: $0) }
            out.append(d)
        }
        return out
    }
    private static func hkdf(_ key: Data, _ info: Data) -> SymmetricKey { HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: key), salt: Data(count: 32), info: info, outputByteCount: 32) }
    private static func same(_ a: Data, _ b: Data) -> Bool { a.count == b.count && zip(a, b).reduce(UInt8(0)) { $0 | ($1.0 ^ $1.1) } == 0 }

    private static func lock(_ data: Data, _ key: SymmetricKey, _ iv: Data, _ aad: Data) throws -> Data {
        let box = try AES.GCM.seal(data, using: key, nonce: .init(data: iv), authenticating: aad)
        return box.ciphertext + box.tag
    }
    private static func unlock(_ data: Data, _ key: SymmetricKey, _ iv: Data, _ aad: Data) throws -> Data {
        guard data.count >= 16 else { throw Bad.malformed }
        return try AES.GCM.open(.init(nonce: .init(data: iv), ciphertext: data.dropLast(16), tag: data.suffix(16)), using: key, authenticating: aad)
    }

    // MARK: Keys

    /// Both halves in base64: `d` is the private one, `pub` is 0x04, x and y.
    public struct Pair: Codable, Equatable {
        public let d: String, pub: String
        public init(d: String, pub: String) { self.d = d; self.pub = pub }
    }
    public static func newPair() -> Pair { let k = P256.KeyAgreement.PrivateKey(); return Pair(d: b64(k.rawRepresentation), pub: b64(k.publicKey.x963Representation)) }

    private static func raw(_ pub: String) throws -> Data {
        let d = try unb64(pub, 65)
        guard d.first == 4 else { throw Bad.malformed }
        return d
    }

    struct Jwk: Decodable { let kty: String, crv: String, d: String, x: String, y: String }
    private static func pair(_ j: Jwk) throws -> Pair {
        func part(_ s: String) throws -> Data {
            let std = s.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
            guard let d = Data(base64Encoded: std + String(repeating: "=", count: (4 - std.count % 4) % 4)), d.count == 32 else { throw Bad.malformed }
            return d
        }
        guard j.kty == "EC", j.crv == "P-256" else { throw Bad.malformed }
        let d = try part(j.d), pub = Data([4]) + (try part(j.x)) + (try part(j.y))
        // The two halves have to belong together.
        guard try P256.KeyAgreement.PrivateKey(rawRepresentation: d).publicKey.x963Representation == pub else { throw Bad.malformed }
        return Pair(d: b64(d), pub: b64(pub))
    }

    private static func sign(_ d: String, _ data: Data) throws -> String { b64(try P256.Signing.PrivateKey(rawRepresentation: unb64(d, 32)).signature(for: data).rawRepresentation) }
    private static func verify(_ pub: String, _ sig: String?, _ data: () throws -> Data) -> Bool {
        guard let key = try? P256.Signing.PublicKey(x963Representation: raw(pub)), let s = try? P256.Signing.ECDSASignature(rawRepresentation: unb64(sig, 64)), let d = try? data() else { return false }
        return key.isValidSignature(s, for: d)
    }

    // MARK: Devices

    public struct PublicDevice: Codable, Equatable {
        @Default public var id: String
        @Default public var ecdhPub: String
        @Default public var signPub: String
        @Default public var sig: String
        public var revokedAt: String?
        public init(id: String, ecdhPub: String, signPub: String, sig: String) { self.id = id; self.ecdhPub = ecdhPub; self.signPub = signPub; self.sig = sig }
    }
    public struct NotifyKey: Codable, Equatable {
        @Default public var id: String
        @Default public var deviceId: String
        @Default public var ecdhPub: String
        @Default public var sig: String
    }
    public struct Device: Codable, Equatable {
        public let id: String, ecdh: Pair, sign: Pair, sig: String
        public init(id: String, ecdh: Pair, sign: Pair, sig: String) { self.id = id; self.ecdh = ecdh; self.sign = sign; self.sig = sig }
    }

    public static func isUuid(_ s: String?) -> Bool { s.map { $0.count == 36 && UUID(uuidString: $0) != nil } ?? false }
    private static func uid(_ s: String) throws -> String {
        guard isUuid(s) else { throw Bad.malformed }
        return s.lowercased()
    }
    static func isDevice(_ s: String) -> Bool { s.utf8.count == 22 && s.utf8.allSatisfy { ($0 >= 48 && $0 <= 57) || ($0 >= 65 && $0 <= 90) || ($0 >= 97 && $0 <= 122) || $0 == 45 || $0 == 95 } }
    private static func isRecipient(_ s: String) -> Bool { s.hasPrefix("backup:") ? isUuid(String(s.dropFirst(7))) : isDevice(s) }

    private static func deviceBytes(_ user: String, _ id: String, _ ecdh: String, _ sign: String) throws -> Data {
        guard isDevice(id) else { throw Bad.malformed }
        return frame("serika-e2ee-device-v1", try uid(user), id, try raw(ecdh), try raw(sign))
    }
    /// Keys for this phone, vouched for by the account's identity key.
    public static func newDevice(_ identity: Pair, _ user: String) throws -> Device {
        let id = b64(random(16)).replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
        let ecdh = newPair(), own = newPair()
        return Device(id: id, ecdh: ecdh, sign: own, sig: try sign(identity.d, deviceBytes(user, id, ecdh.pub, own.pub)))
    }
    public static func verifyDevice(_ identityPub: String, _ user: String, _ d: PublicDevice) -> Bool { verify(identityPub, d.sig) { try deviceBytes(user, d.id, d.ecdhPub, d.signPub) } }
    public static func verifyBackupKey(_ identityPub: String, _ user: String, _ backupPub: String, _ sig: String?) -> Bool { verify(identityPub, sig) { frame("serika-e2ee-backup-key-v1", try uid(user), try raw(backupPub)) } }

    /// The keys with which phones show encrypted notifications: at most one per device, signed by it.
    public static func notifyRecipients(_ user: String, _ keys: [NotifyKey], _ devices: [String: String]) -> [Recipient] {
        var seen = Set<String>(), out: [Recipient] = []
        for k in keys where out.count < 10 {
            guard isDevice(k.id), devices[k.id] == nil, let by = devices[k.deviceId], !seen.contains(k.id), !seen.contains(k.deviceId),
                  verify(by, k.sig, { frame("serika-e2ee-notify-v1", try uid(user), k.deviceId, k.id, try raw(k.ecdhPub)) }) else { continue }
            seen.formUnion([k.id, k.deviceId])
            out.append(Recipient(id: k.id, pub: k.ecdhPub))
        }
        return out
    }

    // MARK: The PIN

    /// `verifier` is what's sent; the PIN and `wrap` stay here.
    public struct PinKeys { public let verifier: Data; let wrap: Data }

    /// Slow on purpose.
    public static func pinKeys(_ pin: String, _ user: String, salt: String, iterations: Int) throws -> PinKeys {
        guard pin.utf8.count == 6, pin.utf8.allSatisfy({ $0 >= 48 && $0 <= 57 }), (600_000...5_000_000).contains(iterations) else { throw Bad.malformed }
        let id = try uid(user), secret = "\(pin):\(id)", s = [UInt8](try unb64(salt, 16))
        var master = [UInt8](repeating: 0, count: 32)
        guard CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2), secret, secret.utf8.count, s, s.count, CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256), UInt32(iterations), &master, 32) == kCCSuccess else { throw Bad.pin }
        let m = Data(master)
        return PinKeys(verifier: hkdf(m, frame("serika-e2ee-pin-verifier-v1", id)).withUnsafeBytes { Data($0) }, wrap: hkdf(m, frame("serika-e2ee-pin-wrap-v1", id)).withUnsafeBytes { Data($0) })
    }
    public static func openBundle(_ keys: PinKeys, secret: String, user: String, identityPub: String, bundle: String) throws -> (identity: Pair, backup: Pair) {
        struct Bundle: Decodable { let v: Int, identity: Jwk, backup: Jwk }
        let id = try uid(user), box = try unb64(bundle)
        guard box.count >= 30 else { throw Bad.malformed }
        let key = hkdf(keys.wrap + (try unb64(secret, 32)), frame("serika-e2ee-pin-v1", id))
        guard let plain = try? unlock(Data(box.dropFirst(12)), key, Data(box.prefix(12)), frame("serika-e2ee-pin-bundle-v1", id, try raw(identityPub))) else { throw Bad.pin }
        guard let b = try? JSONDecoder().decode(Bundle.self, from: plain), b.v == 1 else { throw Bad.malformed }
        let identity = try pair(b.identity)
        guard identity.pub == identityPub else { throw Bad.pin }
        return (identity, try pair(b.backup))
    }

    // MARK: Messages

    /// Who can open a message: a device, or `backup:<user id>`.
    public struct Recipient: Equatable { public let id: String, pub: String; public init(id: String, pub: String) { self.id = id; self.pub = pub } }
    public static func backupId(_ user: String) -> String { "backup:\(user.lowercased())" }

    public struct File: Codable, Equatable, Identifiable {
        public let id: String, url: String, name: String, type: String, size: Int, key: String, iv: String, sha256: String
        /// What an opened one is called on this phone: nothing about what it is.
        public var cached: String { SHA256.hash(data: Data((url + sha256).utf8)).prefix(16).map { String(format: "%02x", $0) }.joined() }
    }
    /// What's inside. `mid` is on edits: the message it belongs to.
    public struct Payload: Equatable { public let content: String; public var files: [File] = []; public var sticker: String?; public var mid: String? }

    private static func check(_ e: Envelope) throws {
        guard e.v == 1, isDevice(e.sd), (1...maxRecipients).contains(e.keys.count), Set(e.keys.map(\.r)).count == e.keys.count, e.keys.allSatisfy({ isRecipient($0.r) }) else { throw Bad.malformed }
        _ = try raw(e.epk)
        _ = try unb64(e.sig, 64)
        guard (18...(32 * 1024 + 16)).contains(try unb64(e.ct).count) else { throw Bad.malformed }
    }
    private static func aad(_ channel: String, _ sender: String, _ device: String) throws -> Data { frame("serika-e2ee-msg-v1", try uid(channel), try uid(sender), device) }
    private static func signed(_ channel: String, _ e: Envelope) throws -> Data { frame("serika-e2ee-sig-v1", try uid(channel), e.sd, try unb64(e.iv, 12), try unb64(e.ct), try unb64(e.cm, 32), try raw(e.epk)) }
    private static func wrapKey(_ d: String, _ pub: String, _ iv: Data, _ id: String, _ epk: String) throws -> SymmetricKey {
        try P256.KeyAgreement.PrivateKey(rawRepresentation: unb64(d, 32)).sharedSecretFromKeyAgreement(with: .init(x963Representation: raw(pub)))
            .hkdfDerivedSymmetricKey(using: SHA256.self, salt: iv, sharedInfo: frame("serika-e2ee-wrap-v1", id, try raw(epk)), outputByteCount: 32)
    }

    /// Opens it with one of our keys, and makes sure it was written for this chat, by this person, on that device.
    public static func open(_ e: Envelope, channel: String, sender: String, id: String, key: Pair) throws -> Payload {
        try check(e)
        guard let entry = e.keys.first(where: { $0.r.lowercased() == id.lowercased() && ($0.r == id || id.hasPrefix("backup:")) }) else { throw Bad.noKey }
        let iv = try unb64(e.iv, 12), ct = try unb64(e.ct)
        guard let k = try? unlock(unb64(entry.k, 48), wrapKey(key.d, e.epk, iv, id, e.epk), unb64(entry.iv, 12), frame("serika-e2ee-wrap-v1", id)), k.count == 32 else { throw Bad.unwrap }
        guard same(Data(SHA256.hash(data: k + ct)), try unb64(e.cm, 32)) else { throw Bad.commitment }
        guard let plain = try? unlock(ct, SymmetricKey(data: k), iv, aad(channel, sender, e.sd)) else { throw Bad.decrypt }
        guard let p = try? payload(plain) else { throw Bad.payload }
        return p
    }
    public static func signedBy(_ e: Envelope, channel: String, _ signPub: String) -> Bool { (try? check(e)) != nil && verify(signPub, e.sig) { try signed(channel, e) } }

    private static func payload(_ plain: Data) throws -> Payload {
        struct Sticker: Decodable { let name: String }
        struct Raw: Decodable { let v: Int, content: String, ts: Double; var attachments: [File]?; var sticker: Sticker?; var mid: String? }
        let r = try JSONDecoder().decode(Raw.self, from: plain), files = r.attachments ?? []
        guard r.v == 1, r.ts >= 0, r.content.utf16.count <= 4000, files.count <= 10, !r.content.isEmpty || !files.isEmpty || r.sticker != nil else { throw Bad.payload }
        for f in files {
            _ = try unb64(f.key, 32); _ = try unb64(f.iv, 12); _ = try unb64(f.sha256, 32)
            guard f.url.hasPrefix("https://") || f.url.hasPrefix("http://") else { throw Bad.payload }
        }
        return Payload(content: r.content, files: files, sticker: r.sticker.map { String($0.name.prefix(100)) }, mid: r.mid?.lowercased())
    }

    /// A new message for everyone in `to`, signed by this phone.
    public static func seal(_ text: String, channel: String, sender: String, device: Device, to: [Recipient], now: Date = Date()) throws -> Envelope {
        struct Raw: Encodable { let v = 1, content: String, ts: Int }
        var known = Set<String>()
        let people = to.filter { known.insert($0.id).inserted }
        guard !text.isEmpty, text.utf16.count <= 4000, (1...maxRecipients).contains(people.count), people.allSatisfy({ isRecipient($0.id) }) else { throw Bad.malformed }
        let plain = try JSONEncoder().encode(Raw(content: text, ts: Int(now.timeIntervalSince1970 * 1000)))
        let k = random(32), iv = random(12), once = newPair()
        let ct = try lock(plain, SymmetricKey(data: k), iv, aad(channel, sender, device.id))
        let keys = try people.map { p in
            let own = random(12)
            return Envelope.Key(r: p.id, iv: b64(own), k: b64(try lock(k, wrapKey(once.d, p.pub, iv, p.id, once.pub), own, frame("serika-e2ee-wrap-v1", p.id))))
        }
        var e = Envelope(v: 1, sd: device.id, epk: once.pub, iv: b64(iv), ct: b64(ct), cm: b64(Data(SHA256.hash(data: k + ct))), sig: "", keys: keys)
        e.sig = try sign(device.sign.d, signed(channel, e))
        return e
    }

    // MARK: Files

    private static let magic = Data([0x53, 0x52, 0x4b, 0x45, 0x32, 0x45, 0x45, 0x01])
    public static func openFile(_ blob: Data, _ f: File) throws -> Data {
        guard blob.count >= magic.count + 16, blob.prefix(magic.count) == magic else { throw Bad.file }
        guard let plain = try? unlock(Data(blob.dropFirst(magic.count)), SymmetricKey(data: unb64(f.key, 32)), unb64(f.iv, 12), frame("serika-e2ee-file-v1")), same(Data(SHA256.hash(data: plain)), try unb64(f.sha256, 32)) else { throw Bad.file }
        return plain
    }

    // MARK: Turning it off

    /// A member's signed word that a chat isn't encrypted any more. The server alone can't say so.
    public struct Off: Decodable {
        let v: Int, channelId: String, kind: String, userId: String, deviceId: String, state: String, ts: Double, sig: String
        var members: [String]?
        public var user: String { userId.lowercased() }
        public var device: String { deviceId }
        public var at: Double { ts }

        private var sound: Bool {
            guard v == 1, state == "off", ts > 0, isUuid(channelId), isUuid(userId), isDevice(deviceId) else { return false }
            guard kind == "dm" else { return kind == "group_dm" && members == nil }
            guard let m = members, m.count == 2, m.allSatisfy({ isUuid($0) && $0 == $0.lowercased() }), m[0] < m[1] else { return false }
            return m.contains(user)
        }
        public func signedBy(_ signPub: String) -> Bool { sound && verify(signPub, sig) { frame("serika-e2ee-conv-state-v1", channelId.lowercased(), kind, members?[0] ?? "", members?[1] ?? "", user, deviceId, "off", String(Int64(ts))) } }
        /// Whether it's for this chat, by someone in it, and newer than the last time we saw it encrypted. Times in ms.
        public func fits(channel: String, pair: [String]?, people: [String], revokedAt: Double?, now: Double, seenEncryptedAt: Double?, consumed: Double?) -> Bool {
            sound && channelId.lowercased() == channel.lowercased() && kind == (pair != nil ? "dm" : "group_dm") && members == pair.map { $0.map { $0.lowercased() }.sorted() }
                && people.contains { $0.lowercased() == user } && (revokedAt.map { ts <= $0 + 60_000 } ?? true) && ts <= now + skew
                && (seenEncryptedAt.map { ts >= $0 - skew } ?? true) && (consumed.map { ts > $0 } ?? true)
        }
    }
}
#endif
