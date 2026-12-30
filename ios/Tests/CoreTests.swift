import XCTest
#if canImport(TokaCore)
@testable import TokaCore
#else
@testable import Toka
#endif

final class CoreTests: XCTestCase {
    private func post(_ id: String, at: String = "2026-12-29T10:00:00.000Z") -> Post {
        try! JSONDecoder().decode(Post.self, from: Data(#"{"_id":"\#(id)","user":{"_id":"u","name":"U","username":"u"},"createdAt":"\#(at)"}"#.utf8))
    }

    func testAPostWithLittleOrOddInItStillReads() throws {
        let p = post("1")
        XCTAssertEqual(p.kind, "")
        XCTAssertFalse(p.isReply)
        XCTAssertTrue(p.mediaFiles.isEmpty)
        let odd = #"{"_id":"2","kind":"reply","user":{"username":"a"},"likesCount":null,"isLiked":"yes","mediaFiles":null,"new":1,"quotedTweet":{"_id":"3","user":{},"content":"q"}}"#
        let q = try JSONDecoder().decode(Post.self, from: Data(odd.utf8))
        XCTAssertEqual(q.likesCount, 0)
        XCTAssertEqual(q.api, "/api/replies/2")
        XCTAssertEqual(q.quotedTweet?.value.content, "q")
        XCTAssertEqual(try JSONDecoder().decode(Post.self, from: JSONEncoder().encode(q)), q)
    }

    func testTrendsWithAndWithoutAStory() throws {
        let all = try JSONDecoder().decode(TrendingResponse.self, from: Data(##"{"trending":[{"hashtag":"The bridge is closed","count":7,"line":"Again.","category":"News","people":4,"faces":[{"username":"a","name":"A"}],"picture":"https://x.test/a.webp","isNew":true,"later":1},{"hashtag":"#Ado","count":2}]}"##.utf8)).trending
        XCTAssertEqual(all.map(\.line), ["Again.", ""])
        XCTAssertEqual(all[0].faces.first?.name, "A")
        XCTAssertNil(all[1].picture)
        XCTAssertFalse(all[1].isNew)
        XCTAssertEqual(try JSONDecoder().decode(SearchResponse.self, from: Data(#"{"items":[],"trend":{"topic":"t","line":"l","category":"News"}}"#.utf8)).trend?.category, "News")
        XCTAssertNil(try JSONDecoder().decode(SearchResponse.self, from: Data(#"{"items":[]}"#.utf8)).trend)
    }

    func testNewPosts() {
        let top = ["5", "4", "3", "2"].map { post($0) }
        XCTAssertEqual(news(top, known: ["3", "2"], ranked: false, asOf: nil).map(\.id), ["5", "4"])
        XCTAssertEqual(news(top, known: [], ranked: false, asOf: nil).count, 4)
        let asOf = parseTime("2026-12-29T09:00:00.000Z").timeIntervalSince1970 * 1000
        XCTAssertEqual(news([post("9"), post("8", at: "2026-12-29T08:00:00.000Z"), post("2")], known: ["2"], ranked: true, asOf: asOf).map(\.id), ["9"])
        XCTAssertTrue(news(top, known: [], ranked: true, asOf: nil).isEmpty)
    }

    func testPieces() {
        let id = "00000000-0000-4000-8000-000000000001", e = CustomEmoji(id: id, name: "wave")
        XCTAssertEqual(pieces("hi <:wave:\(id)> @mika #fun **b** me@mail.test", emojis: [e]), [.text("hi "), .emoji(e), .text(" "), .mention("mika"), .text(" "), .tag("fun"), .text(" "), .bold([.text("b")]), .text(" me@mail.test")])
        XCTAssertEqual(pieces("<:gone:\(id)>", emojis: []), [.text(":gone:")])
        XCTAssertEqual(pieces("see https://www.x.test/a.", emojis: []), [.text("see "), .link("https://www.x.test/a", shown: "x.test/a"), .text(".")])
        XCTAssertEqual(visibleLength("a<:wave:\(id)>b"), 3)
        XCTAssertEqual(plain("a<:wave:\(id)>"), "a:wave:")
    }

    func testOnlyEmojis() {
        XCTAssertEqual(emojiOnly("😀 👍🏽"), 2)
        XCTAssertEqual(emojiOnly("👨‍👩‍👧"), 1)
        XCTAssertEqual(emojiOnly("🇳🇱"), 1)
        XCTAssertEqual(emojiOnly("hi 😀"), 0)
        XCTAssertEqual(emojiOnly("123"), 0)
        XCTAssertEqual(emojiOnly("™"), 0)
        XCTAssertEqual(emojiOnly(""), 0)
    }

    func testMentions() {
        XCTAssertEqual(mentionAt("hi @ser"), "ser")
        XCTAssertEqual(mentionAt("@s"), "s")
        for t in ["hi @", "mail@ser", "@serika "] { XCTAssertNil(mentionAt(t)) }
        let people = [SearchUser(id: "1", name: "x", username: "bob"), SearchUser(id: "2", name: "Sera", username: "sera"), SearchUser(id: "3", name: "Serika", username: "serika", isAssistant: true), SearchUser(id: "2", name: "Sera", username: "sera")]
        XCTAssertEqual(rankMentions(people, typed: "SER").map(\.username), ["serika", "sera", "bob"])
    }

    func testEmojiNames() {
        let names = EmojiNames()
        let a = CustomEmoji(id: "1", name: "wave"), b = CustomEmoji(id: "2", name: "wave", animated: true), n = CustomEmoji(id: "3", name: "30")
        for e in [a, b, n] { _ = names.name(of: e) }
        XCTAssertEqual(names.toTokens("hi :wave: :wave~1: :nope:"), "hi <:wave:1> <a:wave:2> :nope:")
        XCTAssertEqual(names.toTokens("at 10:30:45"), "at 10:30:45")
        XCTAssertEqual(names.toTokens("x:wave:"), "x<:wave:1>")
        // What the text field gives has its emojis as tokens already.
        let hi = CustomEmoji(id: "1c106cbb-c694-473c-a9a0-5b1c56b21c99", name: "hi"), hi2 = CustomEmoji(id: "817413856182665259", name: "hi", animated: true)
        for e in [hi, hi2] { _ = names.name(of: e) }
        let sent = names.toTokens(":hi: :hi~1::hi:")
        XCTAssertEqual(sent, "\(hi.token) \(hi2.token)\(hi.token)")
        XCTAssertEqual(names.toTokens(sent), sent)
        XCTAssertEqual(names.toTokens("\(hi2.token):hi:"), "\(hi2.token)\(hi.token)")
    }

    func testVideos() {
        XCTAssertEqual(parseVideo("https://youtu.be/dQw4w9WgXcQ?t=1m30s")?.player, "https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ?autoplay=1&rel=0&playsinline=1&start=90")
        XCTAssertEqual(parseVideo("https://m.youtube.com/shorts/dQw4w9WgXcQ")?.vertical, true)
        XCTAssertEqual(parseVideo("https://video.serika.dev/watch/abcd1234?t=5")?.player, "https://video.serika.dev/embed/abcd1234?t=5")
        XCTAssertEqual(parseVideo("https://twitch.tv/serika")?.live, true)
        for bad in ["https://youtube.com/watch?v=<script>", "https://twitch.tv/settings", "https://user@youtu.be/dQw4w9WgXcQ", "https://evil.test/youtu.be/dQw4w9WgXcQ", "https://youtu.be:81/dQw4w9WgXcQ", "nope"] { XCTAssertNil(parseVideo(bad), bad) }
        XCTAssertEqual(withoutVideoLink("look https://youtu.be/dQw4w9WgXcQ"), "look")
        XCTAssertEqual(withoutVideoLink("https://youtu.be/dQw4w9WgXcQ look"), "https://youtu.be/dQw4w9WgXcQ look")
    }

    func testLinkedPictures() {
        let gif = "https://media1.tenor.com/x/a.gif"
        XCTAssertEqual(linkedImages("a \(gif) b https://evil.test/a.png https://cdn.ado.wtf.evil.test/a.png"), [gif])
        XCTAssertEqual(withoutLinks("a \(gif)", [gif]), "a")
        XCTAssertEqual(gifVideo("https://cdn.ado.wtf/gifs/a/b.gif"), "https://cdn.ado.wtf/gifs/a/b.mp4")
        XCTAssertNil(gifVideo(gif))
    }

    func testRoutes() {
        let id = String(repeating: "a", count: 24)
        XCTAssertEqual(route("https://toka.serika.dev/tweet/\(id)"), .post(kind: "tweet", id: id))
        XCTAssertEqual(route("/@mika"), .profile("mika"))
        XCTAssertEqual(route("/@mika/followers"), .people("mika", following: false))
        XCTAssertEqual(route("/@mika/following"), .people("mika", following: true))
        XCTAssertEqual(route("/@serika/members"), .members("serika"))
        XCTAssertEqual(route("/messages/dm/x"), .conversation(kind: "dm", id: "x"))
        XCTAssertEqual(route("/explore?q=%23fun"), .search("#fun"))
        for other in ["https://evil.test/@mika", "/tweet/../admin", "/terms", "/@mika/x"] { XCTAssertNil(route(other), other) }
    }

    func testTimesAndNumbers() {
        let now = parseTime("2026-12-29T12:00:00Z")
        XCTAssertEqual(["2026-12-29T11:59:50.000Z", "2026-12-29T11:30:00Z", "2026-12-29T02:00:00Z", "2026-12-26T12:00:00Z"].map { shortTime($0, now: now) }, ["now", "30m", "10h", "3d"])
        XCTAssertEqual([0, 999, 1000, 1540, 120_000, 2_500_000].map(compact), ["0", "999", "1K", "1.5K", "120K", "2.5M"])
        XCTAssertEqual([-5, 9.4, 65].map(countdown), ["0:00", "0:09", "1:05"])
        XCTAssertEqual((0...6).map(retryAfter), [3, 6, 12, 24, 40, 40, 40])
        XCTAssertEqual((0..<30).filter(isAdPosition), [3, 15, 27])
    }

    func testMessagesInOrder() {
        let m = { (id: String, at: String, text: String) in Message(id: id, content: text, authorId: nil, createdAt: at, emojis: [], pending: false) }
        let old = [m("1", "2026-12-29T10:00:00Z", "a"), m("3", "2026-12-29T12:00:00Z", "c")]
        let now = merged(old, with: [m("2", "2026-12-29T11:00:00Z", "b"), m("3", "2026-12-29T12:00:00Z", "changed"), m("0", "2026-12-29T12:00:00Z", "same time")])
        XCTAssertEqual(now.map(\.id), ["1", "2", "0", "3"])
        XCTAssertEqual(now.last?.content, "changed")
    }

    func testAds() throws {
        let ad = try JSONDecoder().decode(Ad.self, from: Data(#"{"id":1,"title":"T","clickUrl":"https://cdn.serika.dev/c?redirect=https%3A%2F%2Fwww.x.test%2Fa","impressionPixel":"https://cdn.serika.dev/p"}"#.utf8))
        XCTAssertTrue(ad.valid)
        XCTAssertEqual(ad.host, "x.test")
        XCTAssertEqual(ad.button, "Learn more")
        var bad = ad
        bad.clickUrl = "https://cdn.serika.dev.evil.test/c"
        XCTAssertFalse(bad.valid)
    }

    func testWhatAnUploadAnswers() throws {
        let json = #"{"message":"Uploaded","media":[{"id":"6b33ed9e105df308f1b537ec","url":"https://x.test/a.png","mimeType":"image/png","size":5,"filename":"a.png"}]}"#
        let file = try JSONDecoder().decode(Uploaded.self, from: Data(json.utf8)).media[0]
        XCTAssertEqual(file.id, "6b33ed9e105df308f1b537ec")
        XCTAssertEqual(file.url, "https://x.test/a.png")
    }
}
