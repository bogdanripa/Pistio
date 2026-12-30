import XCTest
import CoreLocation

/// Friends → a group with 3 unseen messages → its chat → a reply → the members page, and the red numbers gone after.
/// The demo group (`-demoGroup YES`) lives on this phone only; nothing is sent.
final class GroupChatUITests: XCTestCase {
    var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = false
        addUIInterruptionMonitor(withDescription: "system alert") { alert in
            for title in ["Allow While Using App", "Allow", "OK"] where alert.buttons[title].exists { alert.buttons[title].tap(); return true }
            return false
        }
    }

    private func launch(_ extra: [String] = []) {
        XCUIDevice.shared.location = XCUILocation(location: LongNamesUITests.mayrhofen)
        app = XCUIApplication()
        app.launchArguments = ["-devSignIn", "YES", "-splashSeconds", "0.1", "-nameConfirmed", "YES", "-discardDay", "YES", "-language", "en",
                               "-displayName", "Tester", "-demoGroup", "YES", "-messageRulesAgreed", "YES"] + extra
        app.launch()
        LocationForTests.allow(app)
    }

    private func el(_ id: String) -> XCUIElement { app.descendants(matching: .any)[id].firstMatch }

    private func shot(_ screen: String) {
        sleep(1)
        let s = XCTAttachment(screenshot: app.screenshot())
        s.name = "\(name) \(screen)"
        s.lifetime = .keepAlways
        add(s)
    }

    /// The card stops at half height on its way down, so one swipe may not close it (and a tap above a half-open card
    /// only closes the card).
    private func closeCard() {
        let card = el("reportOrBlock")
        for y in [0.12, 0.55, 0.55] where card.exists {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: y))
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.98)), withVelocity: .fast, thenHoldForDuration: 0)
            _ = card.waitForNonExistence(timeout: 2)
        }
        XCTAssertFalse(card.exists, "the card closes")
    }

    func test01_unread_reply_members() {
        launch()
        let row = app.buttons["groupRow"].firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 60), "the demo group in Friends")
        XCTAssertTrue(row.label.contains("3 unread messages"), "red 3 on the group's row: \(row.label)")
        shot("friends, unread")

        row.tap()
        XCTAssertTrue(el("newLine").waitForExistence(timeout: 10), "“3 new” above the first unseen message")
        XCTAssertFalse(app.tab(0).exists && app.tab(0).isHittable, "no tab bar in the chat")
        shot("chat")

        el("quickSuggestion").tap()
        shot("chat, after one tap")
        XCTAssertTrue(el("newLine").exists, "“3 new” stays while the chat is open")
        el("writeYourOwn").tap()
        let box = el("messageBox")
        XCTAssertTrue(box.waitForExistence(timeout: 5))
        box.tap(); box.typeText("Got us a table by the window")
        shot("chat, writing")
        el("sendMessage").tap()
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Got us a table by the window'")).firstMatch
            .waitForExistence(timeout: 5), "my words in the conversation")

        el("groupMembers").tap()
        XCTAssertTrue(app.staticTexts["4 MEMBERS"].waitForExistence(timeout: 10), "the members page")
        XCTAssertTrue(el("memberAdd").exists, "George isn't a friend: “Add friend”")
        shot("members")
        // A member's card, over the page.
        app.buttons.matching(NSPredicate(format: "identifier == 'groupMember' AND label CONTAINS 'George'")).firstMatch.tap()
        XCTAssertTrue(el("reportOrBlock").waitForExistence(timeout: 10), "George's card")
        closeCard()
        shot("members, card closed")
        XCTAssertTrue(app.staticTexts["4 MEMBERS"].isHittable, "the members page again, nothing over it")

        app.buttons["back"].firstMatch.tap()
        XCTAssertTrue(el("groupMembers").waitForExistence(timeout: 10))
        app.buttons["back"].firstMatch.tap()
        XCTAssertTrue(row.waitForExistence(timeout: 10))
        XCTAssertFalse(row.label.contains("unread"), "seen: no red number (\(row.label))")
        XCTAssertTrue(row.label.contains("You: Got us a table by the window"), "the last message on the row: \(row.label)")
        shot("friends, all read")
    }

    /// The same screens at the largest text size.
    func test02_largest_text() {
        launch(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])
        let row = app.buttons["groupRow"].firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 60))
        shot("friends, largest text")
        row.tap()
        XCTAssertTrue(el("conversation").waitForExistence(timeout: 10))
        shot("chat, largest text")
        // Two answers whole; the others open below them.
        let few = app.buttons.matching(identifier: "quickSuggestion").count
        XCTAssertLessThanOrEqual(few, 2)
        if el("moreReplies").exists {
            el("moreReplies").tap()
            XCTAssertGreaterThan(app.buttons.matching(identifier: "quickSuggestion").count, few)
            shot("chat, largest text, more replies")
        }
        el("groupMembers").tap()
        XCTAssertTrue(app.buttons["groupMember"].firstMatch.waitForExistence(timeout: 10))
        shot("members, largest text")
    }
}
