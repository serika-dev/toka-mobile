#if canImport(CryptoKit)
import CryptoKit
import XCTest
#if canImport(TokaCore)
@testable import TokaCore
#else
@testable import Toka
#endif

/// Against keys and messages made by SerikaCord's own code (tests/fixtures in the website).
final class SealTests: XCTestCase {
    private struct Jwk: Decodable { let d: String }
    private struct Keys: Decodable { let pub: String, jwk: Jwk }
    private struct Dev: Decodable { let id: String, ecdhPub: String, signPub: String, sig: String, ecdhJwk: Jwk, signJwk: Jwk }
    private struct Fixture: Decodable {
        struct Frame: Decodable { let input: [String], hex: String }
        struct Pin: Decodable { let salt: String, iterations: Int, verifier: String }
        struct Box: Decodable { let secret: String, identityPub: String, bundle: String }
        struct All: Decodable { let meIdentity: Keys, meBackup: Keys, peerIdentity: Keys, peerBackup: Keys, meDevice: Dev, peerDevice: Dev, peerBackupSig: String }
        struct Sent: Decodable { struct Payload: Decodable { let content: String }; let payload: Payload, envelope: Envelope }
        let me: String, peer: String, channel: String, pin: String, frame: Frame, pinKat: Pin, pinBundle: Box, keys: All, serikacordEnvelope: Sent
    }
    private var fx: Fixture!
    override func setUpWithError() throws {
        let url = try XCTUnwrap(Bundle(for: SealTests.self).url(forResource: "serikacord-e2ee", withExtension: "json"))
        fx = try JSONDecoder().decode(Fixture.self, from: Data(contentsOf: url))
    }
    private func pair(_ pub: String, _ j: Jwk) -> Seal.Pair {
        let std = j.d.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        return Seal.Pair(d: std + String(repeating: "=", count: (4 - std.count % 4) % 4), pub: pub)
    }
    private var mine: Seal.Device { let d = fx.keys.meDevice; return Seal.Device(id: d.id, ecdh: pair(d.ecdhPub, d.ecdhJwk), sign: pair(d.signPub, d.signJwk), sig: d.sig) }
    private var backup: Seal.Pair { pair(fx.keys.meBackup.pub, fx.keys.meBackup.jwk) }

    func testFramesAreTheSame() {
        XCTAssertEqual(Seal.frame(fx.frame.input[0], fx.frame.input[1], fx.frame.input[2]).map { String(format: "%02x", $0) }.joined(), fx.frame.hex)
    }

    func testThePinOpensSerikaCordsBackup() throws {
        let keys = try Seal.pinKeys(fx.pin, fx.me, salt: fx.pinKat.salt, iterations: fx.pinKat.iterations), b = fx.pinBundle
        XCTAssertEqual(Seal.b64(keys.verifier), fx.pinKat.verifier)
        let open = try Seal.openBundle(keys, secret: b.secret, user: fx.me, identityPub: b.identityPub, bundle: b.bundle)
        XCTAssertEqual(open.identity.pub, fx.keys.meIdentity.pub)
        XCTAssertEqual(open.backup.pub, fx.keys.meBackup.pub)
        XCTAssertThrowsError(try Seal.openBundle(keys, secret: Seal.b64(Data(count: 32)), user: fx.me, identityPub: b.identityPub, bundle: b.bundle))
        let wrong = try Seal.pinKeys("482914", fx.me, salt: fx.pinKat.salt, iterations: 600_000)
        XCTAssertThrowsError(try Seal.openBundle(wrong, secret: b.secret, user: fx.me, identityPub: b.identityPub, bundle: b.bundle))
        XCTAssertThrowsError(try Seal.pinKeys("12345", fx.me, salt: fx.pinKat.salt, iterations: 600_000))
    }

    func testDevicesAreVouchedFor() throws {
        let d = fx.keys.peerDevice, theirs = Seal.PublicDevice(id: d.id, ecdhPub: d.ecdhPub, signPub: d.signPub, sig: d.sig)
        XCTAssertTrue(Seal.verifyDevice(fx.keys.peerIdentity.pub, fx.peer, theirs))
        XCTAssertFalse(Seal.verifyDevice(fx.keys.meIdentity.pub, fx.peer, theirs))
        XCTAssertFalse(Seal.verifyDevice(fx.keys.peerIdentity.pub, fx.me, theirs))
        XCTAssertTrue(Seal.verifyBackupKey(fx.keys.peerIdentity.pub, fx.peer, fx.keys.peerBackup.pub, fx.keys.peerBackupSig))
        let made = try Seal.newDevice(pair(fx.keys.meIdentity.pub, fx.keys.meIdentity.jwk), fx.me)
        XCTAssertTrue(Seal.verifyDevice(fx.keys.meIdentity.pub, fx.me, .init(id: made.id, ecdhPub: made.ecdh.pub, signPub: made.sign.pub, sig: made.sig)))
    }

    func testASerikaCordMessageOpens() throws {
        let e = fx.serikacordEnvelope.envelope, signer = fx.keys.peerDevice.signPub, other = "11111111-2222-3333-4444-555555555556"
        for (id, key) in [(mine.id, mine.ecdh), (Seal.backupId(fx.me), backup)] { XCTAssertEqual(try Seal.open(e, channel: fx.channel, sender: fx.peer, id: id, key: key).content, fx.serikacordEnvelope.payload.content) }
        XCTAssertTrue(Seal.signedBy(e, channel: fx.channel, signer))
        XCTAssertFalse(Seal.signedBy(e, channel: fx.channel, mine.sign.pub))
        XCTAssertFalse(Seal.signedBy(e, channel: other, signer))
        XCTAssertThrowsError(try Seal.open(e, channel: other, sender: fx.peer, id: mine.id, key: mine.ecdh))
        XCTAssertThrowsError(try Seal.open(e, channel: fx.channel, sender: fx.me, id: mine.id, key: mine.ecdh))
        XCTAssertThrowsError(try Seal.open(e, channel: fx.channel, sender: fx.peer, id: String(repeating: "A", count: 22), key: mine.ecdh)) { XCTAssertEqual($0 as? Seal.Bad, .noKey) }
    }

    func testWhatIsChangedIsRefused() throws {
        let e = fx.serikacordEnvelope.envelope
        var ct = try Seal.unb64(e.ct)
        ct[0] ^= 1
        let changed = Envelope(v: 1, sd: e.sd, epk: e.epk, iv: e.iv, ct: Seal.b64(ct), cm: e.cm, sig: e.sig, keys: e.keys)
        XCTAssertThrowsError(try Seal.open(changed, channel: fx.channel, sender: fx.peer, id: mine.id, key: mine.ecdh)) { XCTAssertEqual($0 as? Seal.Bad, .commitment) }
        XCTAssertFalse(Seal.signedBy(changed, channel: fx.channel, fx.keys.peerDevice.signPub))
        // An odd envelope doesn't take the message with it.
        let m = try JSONDecoder().decode(Message.self, from: Data(#"{"id":"1","encrypted":true,"envelope":{"v":1,"sd":4}}"#.utf8))
        XCTAssertTrue(m.encrypted)
        XCTAssertNil(m.envelope?.value)
        XCTAssertThrowsError(try Seal.unb64("AQI"))
    }

    /// The website's tests open what this writes (tests/e2ee-apps.test.ts), so SerikaCord can too.
    func testWhatIsSentOpensForEveryone() throws {
        let text = "from iPhone 👋 \"quoted\"\n<:miku:1>", peer = fx.keys.peerDevice
        let to = [Seal.Recipient(id: peer.id, pub: peer.ecdhPub), .init(id: Seal.backupId(fx.peer), pub: fx.keys.peerBackup.pub), .init(id: mine.id, pub: mine.ecdh.pub), .init(id: Seal.backupId(fx.me), pub: backup.pub)]
        let e = try Seal.seal(text, channel: fx.channel, sender: fx.me, device: mine, to: to)
        XCTAssertTrue(Seal.signedBy(e, channel: fx.channel, mine.sign.pub))
        XCTAssertEqual(try Seal.open(e, channel: fx.channel, sender: fx.me, id: peer.id, key: pair(peer.ecdhPub, peer.ecdhJwk)).content, text)
        XCTAssertEqual(try Seal.open(e, channel: fx.channel, sender: fx.me, id: Seal.backupId(fx.me), key: backup).content, text)
        // Shows up in the log of the check, for the website's test.
        print("SEALED \(try JSONEncoder().encode(e).base64EncodedString())")
        let note = XCTAttachment(data: try JSONEncoder().encode(e), uniformTypeIdentifier: "public.json")
        note.name = "sealed-by-iphone"
        note.lifetime = .keepAlways
        add(note)
    }

    func testFilesOpenOnlyWhole() throws {
        let key = SymmetricKey(size: .bits256), plain = Data("a picture".utf8), nonce = AES.GCM.Nonce()
        let box = try AES.GCM.seal(plain, using: key, nonce: nonce, authenticating: Seal.frame("serika-e2ee-file-v1"))
        let blob = Data([0x53, 0x52, 0x4b, 0x45, 0x32, 0x45, 0x45, 0x01]) + box.ciphertext + box.tag
        let f = Seal.File(id: "1", url: "https://x/1", name: "a.png", type: "image/png", size: 9, key: key.withUnsafeBytes { Data($0).base64EncodedString() }, iv: Data(nonce).base64EncodedString(), sha256: Data(SHA256.hash(data: plain)).base64EncodedString())
        XCTAssertEqual(try Seal.openFile(blob, f), plain)
        XCTAssertThrowsError(try Seal.openFile(blob.dropLast(), f))
        XCTAssertThrowsError(try Seal.openFile(Data(blob.dropFirst()), f))
    }
}
#endif
