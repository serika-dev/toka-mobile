import XCTest

/// Taps through the app, signed in at the pretend server (UITests/mock.py).
final class AppTests: XCTestCase {
    private let app = XCUIApplication()

    override func setUp() {
        continueAfterFailure = false
        app.launchArguments = ["-toka-url", "http://localhost:3177", "-session", "test"]
        app.launch()
        XCTAssertTrue(app.staticTexts["First snow of the year ❄️"].waitForExistence(timeout: 20))
    }
    private func see(_ e: XCUIElement, _ what: String, _ wait: TimeInterval = 8) { XCTAssertTrue(e.waitForExistence(timeout: wait), "\(what) isn't there") }

    func testNewTermsAreConfirmedOnce() {
        func open() { app.terminate(); app.launchArguments = ["-toka-url", "http://localhost:3177", "-session", "legal"]; app.launch() }
        open()
        let title = app.staticTexts["We updated our terms and privacy policy"], agree = app.buttons["Agree and continue"]
        see(title, "The question", 20)
        XCTAssertTrue(app.buttons["Privacy policy"].exists)
        // A tap where the button for a new post is, behind the question, does nothing.
        app.buttons["New post"].firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        XCTAssertFalse(app.buttons["Post"].waitForExistence(timeout: 2), "What's behind the question can be used")
        XCTAssertTrue(title.exists)
        agree.tap()
        XCTAssertTrue(title.waitForNonExistence(timeout: 8), "The question is still there")
        open()
        see(app.staticTexts["First snow of the year ❄️"], "The feed", 20)
        XCTAssertFalse(title.exists)
    }

    func testLikeAndVote() {
        app.buttons["Like, 12"].firstMatch.tap()
        see(app.buttons["Unlike, 13"].firstMatch, "The like")
        let tea = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Tea'")).firstMatch
        for _ in 0..<4 where !tea.isHittable { app.swipeUp(velocity: .slow) }
        tea.tap()
        see(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH '11 votes'")).firstMatch, "The vote")
    }

    func testWritingWithASuggestion() {
        app.buttons["New post"].tap()
        let field = app.textViews.firstMatch
        see(field, "The text field")
        field.tap()
        field.typeText("hey @serik")
        let serika = app.buttons["Mention Serika"]
        see(serika, "The suggestion")
        serika.tap()
        field.typeText("what is this")
        XCTAssertEqual(field.value as? String, "hey @serika what is this")
        app.buttons["Post"].tap()
        see(app.staticTexts["Posted"], "Being told it's posted")
        see(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'what is this'")).firstMatch, "The new post in the feed")
    }

    /// The pretend server refuses it unless the emoji arrives as exactly one token.
    func testAnEmojiIsSentAsOne() {
        app.buttons["New post"].tap()
        let field = app.textViews.firstMatch
        see(field, "The text field")
        field.tap()
        field.typeText("look :labwave: here")
        app.buttons["Post"].tap()
        see(app.staticTexts["Posted"], "The emoji being sent right")
    }

    func testPostingYourOwnEmailAsksFirst() {
        app.buttons["New post"].tap()
        let field = app.textViews.firstMatch
        see(field, "The text field")
        field.tap()
        field.typeText("write to mika@example.test")
        app.buttons["Post"].tap()
        let question = app.alerts["Are you sure you wish to post this?"]
        see(question, "The question")
        question.buttons["Cancel"].tap()
        XCTAssertTrue(question.waitForNonExistence(timeout: 5))
        XCTAssertEqual(field.value as? String, "write to mika@example.test")
        app.buttons["Post"].tap()
        see(question, "The question, again")
        question.buttons["Post anyway"].tap()
        see(app.staticTexts["Posted"], "Being told it's posted")
    }

    func testJoiningAnOrganisation() {
        app.buttons["Notifications, 2 new"].tap()
        app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'invited you to be part of them'")).firstMatch.tap()
        see(app.staticTexts["Serika Games invited you"], "The invitation")
        app.buttons["Accept"].tap()
        XCTAssertTrue(app.staticTexts["Serika Games invited you"].waitForNonExistence(timeout: 8), "The invitation is still there")
        app.buttons["2 members"].tap()
        see(app.staticTexts["Members"], "The list of members")
        see(app.staticTexts["Yuki"].firstMatch, "A member")
    }

    func testVideoPlaysInTheFeed() {
        let play = app.buttons["Play video"].firstMatch
        for _ in 0..<4 where !play.isHittable { app.swipeUp(velocity: .slow) }
        play.tap()
        see(app.buttons["Full screen"].firstMatch, "The video's controls")
    }

    func testAMessageRequest() {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Messages'")).firstMatch.tap()
        let requests = app.buttons["Requests (1)"], ren = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Ren'")).firstMatch
        see(requests, "The tab for requests")
        XCTAssertFalse(ren.exists, "A request among the chats")
        requests.tap()
        see(ren, "Who's asking")
        ren.tap()
        see(app.staticTexts["Ren wants to message you"], "The question")
        XCTAssertFalse(app.buttons["Send"].exists, "Writing back before a yes")
        app.buttons["Accept"].tap()
        see(app.buttons["Send"], "The message field")
        XCTAssertTrue(app.staticTexts["Ren wants to message you"].waitForNonExistence(timeout: 5), "The question is still there")
    }

    /// A swipe goes to the list next to this one, and back.
    func testSwipingBetweenLists() {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Messages'")).firstMatch.tap()
        let requests = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Requests'")).firstMatch, yuki = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Yuki'")).firstMatch
        see(yuki, "A chat")
        XCTAssertFalse(requests.isSelected)
        app.swipeLeft()
        XCTAssertTrue(yuki.waitForNonExistence(timeout: 5), "The chats are still there")
        XCTAssertTrue(requests.isSelected, "Not at the requests")
        app.swipeRight()
        see(yuki, "The chats again")
        XCTAssertFalse(requests.isSelected)
        app.swipeRight()
        XCTAssertTrue(yuki.exists, "Swiped past the first list")
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Profile'")).firstMatch.tap()
        see(app.staticTexts["Trying the new app!"], "A post")
        app.swipeLeft()
        see(app.staticTexts["No replies yet"], "The replies")
        app.swipeRight()
        see(app.staticTexts["Trying the new app!"], "The posts again")
    }

    func testPrivateLikes() {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Profile'")).firstMatch.tap()
        app.buttons["Settings"].firstMatch.tap()
        let toggle = app.switches.matching(NSPredicate(format: "label CONTAINS 'Private likes'")).firstMatch
        see(toggle, "The setting")
        app.swipeUp(velocity: .slow)
        toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap()
        app.buttons["Back"].tap()
        app.buttons["Likes"].firstMatch.tap()
        see(app.staticTexts["Only you can see your likes"], "What it says about private likes")
        see(app.staticTexts["Something I liked"], "The likes")
    }

    func testEditingShowsTheGif() {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Profile'")).firstMatch.tap()
        see(app.staticTexts["Look at this"], "Your own post")
        app.swipeUp(velocity: .slow)
        app.buttons.matching(identifier: "More").element(boundBy: 1).tap()
        app.buttons["Edit"].tap()
        let field = app.textViews.firstMatch
        see(field, "The text field")
        XCTAssertEqual(field.value as? String, "Look at this")
        XCTAssertFalse(app.buttons["Save"].isEnabled, "Nothing changed yet")
        app.buttons["Remove"].firstMatch.tap()
        XCTAssertTrue(app.buttons["Remove"].firstMatch.waitForNonExistence(timeout: 5), "The GIF is still there")
        XCTAssertTrue(app.buttons["Save"].isEnabled)
    }

    func testPinningAPost() {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Profile'")).firstMatch.tap()
        see(app.staticTexts["Trying the new app!"], "Your own post")
        app.buttons["More"].firstMatch.tap()
        app.buttons["Pin to your profile"].tap()
        see(app.staticTexts["Pinned"].firstMatch, "The pin")
    }

    func testAnEncryptedChat() {
        app.buttons["Messages, 1 new"].tap()
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'Nora'")).firstMatch.tap()
        see(app.staticTexts["Unlock encrypted messages"], "The PIN")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'hello from SerikaCord'")).firstMatch.exists, "Readable without the PIN")
        let pin = app.secureTextFields["6-digit PIN"]
        pin.tap()
        pin.typeText("111111")
        XCTAssertTrue(app.staticTexts["Wrong PIN. 9 tries left."].waitForExistence(timeout: 20), "A wrong PIN")
        pin.typeText("482913")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'hello from SerikaCord'")).firstMatch.waitForExistence(timeout: 25), "What SerikaCord sealed")
        see(app.staticTexts["End-to-end encrypted"], "The line that says so")
        let field = app.textViews.firstMatch
        field.tap()
        field.typeText("sealed on a phone")
        app.buttons["Send"].tap()
        see(app.staticTexts["sealed on a phone"], "Our own message")
        XCTAssertTrue(app.staticTexts["Sending…"].waitForNonExistence(timeout: 8))
        XCTAssertFalse(app.staticTexts["Not sent. Tap to try again."].exists)
        // Known again without the PIN, until it's locked.
        app.buttons["Back"].tap()
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'Nora'")).firstMatch.tap()
        see(app.staticTexts["sealed on a phone"], "Still open")
        app.buttons["Lock encrypted messages"].tap()
        app.buttons["Lock"].firstMatch.tap()
        see(app.staticTexts["Unlock encrypted messages"], "Locked again")
        XCTAssertTrue(app.staticTexts["sealed on a phone"].waitForNonExistence(timeout: 8), "Still readable")
    }

    func testSomebodysPrivateProfile() {
        app.terminate()
        app.launchArguments += ["-open", "/@kira"]
        app.launch()
        see(app.staticTexts["This profile is private"], "What it says instead of posts", 20)
        XCTAssertFalse(app.buttons["Replies"].exists, "Tabs with nothing in them")
        app.buttons["Follow"].firstMatch.tap()
        see(app.buttons["Requested"].firstMatch, "That it was asked")
        app.buttons["Requested"].firstMatch.tap()
        see(app.buttons["Follow"].firstMatch, "Taking it back")
    }

    func testMyOwnPrivateProfile() {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Profile'")).firstMatch.tap()
        app.buttons["Settings"].firstMatch.tap()
        let toggle = app.switches.matching(NSPredicate(format: "label CONTAINS 'Private profile'")).firstMatch
        see(toggle, "The setting")
        for _ in 0..<4 where !toggle.isHittable { app.swipeUp(velocity: .slow) }
        toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap()
        let requests = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Follow requests'")).firstMatch
        see(requests, "Who waits")
        requests.tap()
        see(app.staticTexts["@ren"], "Who asks")
        app.buttons["Accept Ren"].tap()
        see(app.staticTexts["No follow requests"], "Nobody left")
    }

    func testChoosingWhoCanReply() {
        app.buttons["New post"].tap()
        let field = app.textViews.firstMatch
        see(field, "The text field")
        app.buttons["Everyone can reply"].tap()
        app.buttons["Only people you mention"].tap()
        see(app.buttons["Only people you mention can reply"], "The choice")
        field.tap()
        field.typeText("just for you")
        app.buttons["Post"].tap()
        see(app.staticTexts["just for you"], "The post")
    }

    func testAChat() {
        app.buttons["Messages, 1 new"].tap()
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'Yuki'")).firstMatch.tap()
        see(app.staticTexts["Perfect"], "The conversation")
        let field = app.textViews.firstMatch
        field.tap()
        field.typeText("See you soon")
        app.buttons["Send"].tap()
        see(app.staticTexts["See you soon"], "The message")
        XCTAssertFalse(app.staticTexts["Not sent. Tap to try again."].exists)
        app.buttons["Back"].tap()
        see(app.staticTexts["In sync with SerikaCord"], "The list of chats")
    }

    func testEveryTabAndSettings() {
        app.buttons["Notifications, 2 new"].tap()
        see(app.staticTexts["Can I come too?"], "A notification")
        app.buttons["Explore"].tap()
        see(app.staticTexts["What’s happening"], "Trends")
        app.buttons["Profile"].tap()
        see(app.staticTexts["Photos, cats and too much tea"], "The profile")
        app.buttons["Settings"].firstMatch.tap()
        see(app.staticTexts["Delete Toka profile"], "Settings")
    }

    func testATrendOpensItsPosts() {
        app.buttons["Explore"].tap()
        see(app.staticTexts["What’s happening"], "Trends")
        see(app.buttons.matching(NSPredicate(format: "label CONTAINS 'Everybody is a cat person today'")).firstMatch, "The story below")
        let top = app.buttons.matching(NSPredicate(format: "label CONTAINS 'The last cookie is missing'")).firstMatch
        see(top, "The biggest story")
        top.tap()
        see(app.staticTexts["Food · Trending"], "What the trend is")
        see(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'who ate it'")).firstMatch, "A post about it")
    }

    func testWhoFollowsMe() {
        app.buttons["Profile"].tap()
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'Followers'")).firstMatch.tap()
        see(app.staticTexts["@ren · Follows you"], "A follower")
        // The switch, not the button of somebody in the list.
        app.segmentedControls.buttons["Following"].tap()
        XCTAssertTrue(app.staticTexts["@ren · Follows you"].waitForNonExistence(timeout: 8), "The list didn't change")
        see(app.staticTexts["@yuki · Follows you"], "Someone I follow")
    }

    func testEditingStartsWithTheText() {
        app.buttons["Profile"].tap()
        see(app.staticTexts["Trying the new app!"], "My post")
        app.buttons["More"].firstMatch.tap()
        app.buttons["Edit"].firstMatch.tap()
        let field = app.textViews.firstMatch
        see(field, "The text field")
        XCTAssertEqual(field.value as? String, "Trying the new app!")
    }

    func testAThread() {
        app.staticTexts["First snow of the year ❄️"].firstMatch.tap()
        see(app.staticTexts["So pretty!"], "The reply")
        see(app.staticTexts["Reply to @yuki"], "The reply bar")
    }
}
