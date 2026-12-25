import XCTest
import CoreLocation

/// Long names at the largest text sizes, in one language picked at random: nothing that names a
/// place or a person may be cut off. `TEST_RUNNER_TOUR_LANG=ro` picks the language, to repeat a finding (it says which one it was).
///
/// How a cut is found: debug builds launched with `-truncationProbe YES` lay every name text (the ones drawn with
/// `.fitLines(…)`, see FitText.swift) out a second time, hidden and without a line limit, and compare the heights.
/// A text that needed more room than it got carries the accessibility value "TRUNCATED". XCUI labels of cut text still
/// hold the full string, so the label alone can't tell; this can, on every screen the test opens, sheets included.
/// On top, key texts must sit inside the window (nothing clipped off the side).
///
/// `-longNames YES` gives the demo group, its friends and "friends skiing" the longest real names; `-displayName` is mine.
/// The resort is Mayrhofen Hippach (simulated location on the Penken), and its "Red 66 Rastkogel Panoramaabfahrt".
///
///     xcodebuild test-without-building … -only-testing:PistioUITests/LongNamesUITests
final class LongNamesUITests: XCTestCase {
    /// On the Penken, inside Mayrhofen Hippach.
    static let mayrhofen = CLLocation(latitude: 47.1640, longitude: 11.8420)
    static let longMe = "Alexandru-Constantin Popescu-Ionescu"
    static let longFriend = "Maria-Magdalena Constantinescu-Dumitrescu"

    private static let strings = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("shared/strings")
    /// One for the whole run: a new language never makes it longer.
    static let lang: String = {
        if let asked = ProcessInfo.processInfo.environment["TOUR_LANG"] { return asked }
        let files = (try? FileManager.default.contentsOfDirectory(atPath: strings.path)) ?? []
        return files.filter { $0.hasSuffix(".json") }.randomElement()?.replacingOccurrences(of: ".json", with: "") ?? "en"
    }()
    /// The app's own words in [lang]: buttons are found by what they say.
    private static let texts = (try? Data(contentsOf: strings.appendingPathComponent("\(lang).json")))
        .flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] } ?? [:]

    var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = true // one run lists every cut text, not just the first
        addUIInterruptionMonitor(withDescription: "system alert") { alert in
            for title in ["Allow While Using App", "Allow", "OK", "Permite cât timp folosești aplicația", "Permite"] where alert.buttons[title].exists {
                alert.buttons[title].tap(); return true
            }
            return false
        }
    }

    func launch(_ lang: String, size: String = "UICTContentSizeCategoryAccessibilityXL", _ extra: [String] = []) {
        XCUIDevice.shared.location = XCUILocation(location: Self.mayrhofen)
        app = XCUIApplication()
        app.launchArguments = ["-devSignIn", "YES", "-splashSeconds", "0.1", "-nameConfirmed", "YES", "-discardDay", "YES",
                               "-UIPreferredContentSizeCategoryName", size,
                               "-truncationProbe", "YES", "-longNames", "YES", "-language", lang,
                               "-displayName", Self.longMe] + extra
        app.launch()
        LocationForTests.allow(app)
    }

    func el(_ id: String) -> XCUIElement { app.descendants(matching: .any)[id] }

    /// Fails for every text on screen the probe saw cut, and for [mustFit] texts that run off the window's sides.
    func assertNothingCut(_ screen: String, mustFit: [String] = [], file: StaticString = #filePath, line: UInt = #line) {
        let screen = "\(screen) (\(Self.lang))"
        sleep(1) // layout settles (sheets animate in)
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "\(name) \(screen)"
        shot.lifetime = .keepAlways
        add(shot)
        // Only what can be seen: not the screen behind a sheet, not rows scrolled away.
        let cut = app.descendants(matching: .any).matching(NSPredicate(format: "value CONTAINS 'TRUNCATED'")).allElementsBoundByIndex
            .filter { $0.isHittable }
        XCTAssertTrue(cut.isEmpty, "\(screen): cut off: \(cut.map { "“\($0.label)”" }.joined(separator: ", "))", file: file, line: line)
        let window = app.windows.firstMatch.frame
        for text in mustFit {
            let e = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", text)).firstMatch
            guard e.exists else { XCTFail("\(screen): “\(text)” not on screen", file: file, line: line); continue }
            let f = e.frame
            XCTAssertTrue(f.minX >= window.minX - 1 && f.maxX <= window.maxX + 1,
                          "\(screen): “\(text)” runs off the screen (\(f) in \(window))", file: file, line: line)
        }
    }

    // MARK: tests

    /// What the 7 AM briefing opens: today next to yesterday, whole at the largest text sizes.
    func test00_briefing() {
        let lang = Self.lang
        for size in ["UICTContentSizeCategoryL", "UICTContentSizeCategoryAccessibilityXXXL"] {
            launch(lang, size: size, ["-demoBriefing", "YES"])
            XCTAssertTrue(el("dayCompare").waitForExistence(timeout: 30), "today next to yesterday (\(lang), \(size))")
            assertNothingCut("briefing \(size)")
            for i in 1...4 {
                app.swipeUp()
                assertNothingCut("briefing \(size), below \(i)")
            }
            app.terminate()
        }
    }

    func test05_exploring_largest_text() {
        launch(Self.lang, size: "UICTContentSizeCategoryAccessibilityXXXL", ["-exploreArea", "Campiglio Dolomiti di Brenta"])
        XCTAssertTrue(el("exploringBar").waitForExistence(timeout: 40), "exploring Campiglio")
        assertNothingCut("exploring card", mustFit: ["CAMPIGLIO"])
    }

    /// Ski screen at Mayrhofen (top bar, conditions line, Start card with friends skiing), then the slope card of
    /// Red 66 Rastkogel Panoramaabfahrt with its TAKE ME TO buttons, from the search and from the map.
    func test01_ski_and_slope_card() {
        launch(Self.lang, ["-demoFriendsSkiing", "YES"])
        XCTAssertTrue(el("startButton").waitForExistence(timeout: 60), "at Mayrhofen with START")
        XCTAssertTrue(el("topSearch").waitForExistence(timeout: 10))
        assertNothingCut("ski screen", mustFit: ["Mayrhofen"])

        el("topSearch").tap()
        let field = app.searchFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        field.tap(); field.typeText("Panoramaabfahrt")
        let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'Rastkogel'")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 10), "Red 66 Rastkogel Panoramaabfahrt in the search")
        assertNothingCut("slope search")
        row.tap()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS[c] 'Rastkogel'")).firstMatch.waitForExistence(timeout: 10))
        // TAKE ME TO is at the bottom of the list.
        app.swipeUp()
        assertNothingCut("slope detail")
        let show = app.buttons[Self.texts["showOnMap"] as? String ?? "Show on map"]
        if show.waitForExistence(timeout: 5) {
            show.tap()
            XCTAssertTrue(el("takeMeTo").waitForExistence(timeout: 15), "the slope card's TAKE ME TO")
            assertNothingCut("slope card", mustFit: ["Rastkogel"])
            // Up to the large detent, then down the card to the report tiles, the links and the footer.
            let list = app.scrollViews.firstMatch
            XCTAssertTrue(el("slopeLiveLine").exists, "the slope card's live line")
            list.swipeUp()
            // The one-tap report tiles (not tapped: a tap sends a real report); further down at the largest text.
            for _ in 0..<3 where !el("slopeReport.GREAT_SNOW").waitForExistence(timeout: 2) { list.swipeUp() }
            XCTAssertTrue(el("slopeReport.GREAT_SNOW").waitForExistence(timeout: 5), "the slope card's report tiles")
            for _ in 0..<3 where !el("slopeReport.ACCIDENT").waitForExistence(timeout: 2) { list.swipeUp() }
            XCTAssertTrue(el("slopeReport.ACCIDENT").exists, "the last report tile")
            list.swipeUp()
            assertNothingCut("slope card, scrolled")
        }
    }

    /// Friends tab with the demo group (long names, long group name), and a friend's sheet.
    func test03_friends_and_group() {
        launch(Self.lang, ["-demoGroup", "YES"])
        let tab = app.tabBars.buttons.element(boundBy: 1)
        XCTAssertTrue(tab.waitForExistence(timeout: 30))
        tab.tap()
        sleep(2)
        assertNothingCut("friends", mustFit: ["Mayrhofen Hippach Freeride"])
        // The group's chat and its members page.
        app.buttons["groupRow"].firstMatch.tap()
        XCTAssertTrue(el("groupMembers").waitForExistence(timeout: 10), "the group's chat")
        assertNothingCut("group chat", mustFit: ["Mayrhofen Hippach Freeride"])
        el("groupMembers").tap()
        XCTAssertTrue(app.buttons["groupMember"].firstMatch.waitForExistence(timeout: 10), "the members page")
        assertNothingCut("group members")
        app.swipeUp()
        assertNothingCut("group members, below")
        app.buttons["back"].firstMatch.tap()
        XCTAssertTrue(el("groupMembers").waitForExistence(timeout: 10))
        app.buttons["back"].firstMatch.tap()
        XCTAssertTrue(app.buttons["groupRow"].firstMatch.waitForExistence(timeout: 10), "back in Friends")
        let friend = app.buttons.matching(NSPredicate(format: "identifier == 'friendRow' AND label CONTAINS[c] %@", "Constantinescu")).firstMatch
        if !friend.isHittable { app.swipeUp() }
        if friend.waitForExistence(timeout: 5) {
            friend.tap()
            assertNothingCut("friend sheet", mustFit: ["CONSTANTINESCU"])
            // "Write your own": the rules once, then the box; the words land in the conversation as written.
            let write = el("writeYourOwn")
            if !write.isHittable { app.scrollViews.firstMatch.swipeUp() }
            write.tap()
            let agree = app.alerts.firstMatch.buttons.element(boundBy: 0)
            if agree.waitForExistence(timeout: 5) { agree.tap() }
            let box = el("messageBox")
            XCTAssertTrue(box.waitForExistence(timeout: 5), "the box to type in")
            box.tap(); box.typeText("Got us a table by the window")
            assertNothingCut("friend sheet, writing")
            el("sendMessage").tap()
            XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Got us a table by the window'")).firstMatch
                .waitForExistence(timeout: 5), "the typed message in the conversation")
            assertNothingCut("friend sheet, conversation")
        }
        app.tabBars.buttons.element(boundBy: 2).tap()
        assertNothingCut("logbook")
        app.tabBars.buttons.element(boundBy: 4).tap()
        assertNothingCut("more")
    }
}
