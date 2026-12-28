import XCTest
import CoreLocation

/// Explore and the Ski screen, as a skier taps through them: every way into Explore and out, from the away card
/// shown and closed, and at a resort. The location buttons leave Explore for where I am (the away card, or my
/// resort and START, me at street zoom); Explore's Back flies the camera back to the explored area, still exploring. Runs on the simulator with a simulated location; no network mocks.
///
///     xcodebuild test -project Pistio.xcodeproj -scheme Pistio -destination 'platform=iOS Simulator,name=iPhone 17 Pro'
final class ExploreUITests: XCTestCase {
    static let bucharest = CLLocation(latitude: 44.4268, longitude: 26.1025)
    static let sinaia = CLLocation(latitude: 45.3515, longitude: 25.5260)
    /// A town ~12 km down the valley from Sinaia's slopes, in no ski area.
    static let comarnic = CLLocation(latitude: 45.2512, longitude: 25.6355)

    var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = false
        // System prompts (location, notifications) may come up on a fresh simulator.
        addUIInterruptionMonitor(withDescription: "system alert") { alert in
            for title in ["Allow While Using App", "Allow", "OK"] where alert.buttons[title].exists {
                alert.buttons[title].tap(); return true
            }
            return false
        }
    }

    override func tearDown() {
        // A screenshot of where each test ended, kept with the results.
        if let app {
            let shot = XCTAttachment(screenshot: app.screenshot())
            shot.name = name
            shot.lifetime = .keepAlways
            add(shot)
        }
    }

    // MARK: helpers

    func launch(at place: CLLocation, _ extra: [String] = []) {
        XCUIDevice.shared.location = XCUILocation(location: place)
        app = XCUIApplication()
        // No ski day left over from another test (a restored day changes everything here).
        app.launchArguments = ["-devSignIn", "YES", "-splashSeconds", "0.1", "-nameConfirmed", "YES", "-discardDay", "YES"] + extra
        app.launch()
        LocationForTests.allow(app)
        // (no tap on the map here: a map tap can swallow the next tap on a control)
    }

    func el(_ id: String) -> XCUIElement { app.descendants(matching: .any)[id] }

    @discardableResult
    func see(_ id: String, _ timeout: TimeInterval = 20, file: StaticString = #filePath, line: UInt = #line) -> XCUIElement {
        let e = el(id)
        XCTAssertTrue(e.waitForExistence(timeout: timeout), "\(id) should be on screen", file: file, line: line)
        return e
    }

    func gone(_ id: String, _ timeout: TimeInterval = 10, file: StaticString = #filePath, line: UInt = #line) {
        let e = el(id)
        let p = expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: e)
        XCTAssertEqual(XCTWaiter().wait(for: [p], timeout: timeout), .completed, "\(id) should be gone", file: file, line: line)
    }

    /// Away card → Explore resorts → one tap on [name]'s row → Open slope map.
    func exploreFromAwayCard(_ name: String = "Sinaia") {
        see("exploreResorts").tap()
        let row = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'exploreRow_' AND label CONTAINS[c] %@", name)).firstMatch
        if !row.waitForExistence(timeout: 10) {
            // Not near the top: search for it.
            let field = app.searchFields.firstMatch
            field.tap(); field.typeText(name)
        }
        XCTAssertTrue(row.waitForExistence(timeout: 10), "a row for \(name)")
        row.tap() // a single tap opens the resort page (build 29 needed a long press)
        see("openSlopeMap").tap()
        see("exploringBar")
        XCTAssertFalse(el("startButton").exists, "no START while only exploring")
    }

    /// (east–west km shown, km from the map's centre to me), once the map has settled.
    func mapSpan() -> (span: Int, me: Int) {
        sleep(4)
        let parts = see("mapSpanKm").label.split(separator: " ").compactMap { Int($0) }
        XCTAssertEqual(parts.count, 2, "map span probe")
        return (parts.first ?? -1, parts.last ?? -1)
    }

    /// A location button leaves Explore: the bar goes, [expect] shows, the camera is on me at street zoom.
    func locateLeavesExplore(_ button: String = "mapLocate", expect: String, file: StaticString = #filePath, line: UInt = #line) {
        see(button, file: file, line: line).tap()
        gone("exploringBar", 20, file: file, line: line)
        see(expect, 40, file: file, line: line)
        let m = mapSpan()
        XCTAssertLessThanOrEqual(m.me, 2, "camera on me (\(m.me) km off)", file: file, line: line)
        if expect == "awayCard" {
            XCTAssertTrue((10...25).contains(m.span), "the town around me, not the way there (\(m.span) km)", file: file, line: line)
            leftTheArea(file: file, line: line)
        }
    }

    /// Away with no area open: the top bar searches ski areas; no area's name, conditions or places are left.
    func leftTheArea(file: StaticString = #filePath, line: UInt = #line) {
        let top = see("topSearch", file: file, line: line)
        let p = expectation(for: NSPredicate(format: "label CONTAINS 'Search ski areas'"), evaluatedWith: top)
        XCTAssertEqual(XCTWaiter().wait(for: [p], timeout: 10), .completed, "top bar: \(top.label)", file: file, line: line)
        XCTAssertFalse(el("conditionsLine").exists, "no conditions of the explored area", file: file, line: line)
        XCTAssertFalse(app.buttons["Toilets"].exists, "no places of the explored area", file: file, line: line)
    }

    /// Move the map well away from the explored area (pans and a zoom out).
    func lookAround() {
        // On the map itself (a swipe on the app can change tabs).
        let map = app.maps.firstMatch
        XCTAssertTrue(map.waitForExistence(timeout: 10), "the map")
        for _ in 0..<3 {
            map.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5)).press(forDuration: 0.05, thenDragTo: map.coordinate(withNormalizedOffset: CGVector(dx: 0.1, dy: 0.5)))
        }
        map.pinch(withScale: 0.3, velocity: -2)
        sleep(2)
    }

    // MARK: away, card shown

    func test01_awayCard_explore_locate_leaves() {
        launch(at: Self.bucharest)
        see("awayCard")
        exploreFromAwayCard()
        XCTAssertFalse(el("exploreBack").exists, "no Back on the card")
        XCTAssertFalse(el("exploreLocate").exists, "the card's button shows the slopes, not me")
        // The card's mountain button: the camera on Sinaia's slopes, still exploring.
        see("exploreSlopes").tap()
        let m = mapSpan()
        XCTAssertGreaterThan(m.me, 50, "on Sinaia, not on me (\(m.me) km)")
        XCTAssertTrue((1...30).contains(m.span), "Sinaia framed (\(m.span) km)")
        see("exploringBar")
        XCTAssertTrue(see("conditionsLine").exists, "in that resort: its conditions")
        locateLeavesExplore(expect: "awayCard") // Sinaia is ~100 km away: me, not the way there
    }

    func test02_explore_panAway_isHome_cameraStays() {
        launch(at: Self.bucharest)
        see("awayCard")
        exploreFromAwayCard()
        lookAround()
        // Off Sinaia without reaching another area: home (no area, the away card), the map left where I put it.
        gone("exploringBar", 20)
        leftTheArea()
        see("awayCard", 20)
        let m = mapSpan()
        XCTAssertGreaterThan(m.me, 40, "the camera stays where I moved it (\(m.me) km from me)")
        XCTAssertFalse(el("startButton").exists)
    }

    func test11_home_zoomInOverResort_isInIt_noStart() {
        launch(at: Self.bucharest, ["-zoomTo", "45.3515,25.5260,4000", "-zoomAfter", "12"])
        see("awayCard", 40)
        // The user zooms in over Sinaia: in that resort, no START, then the location button brings me home.
        see("exploringBar", 40)
        XCTAssertFalse(el("startButton").exists, "no START away from it")
        locateLeavesExplore("mapLocate", expect: "awayCard")
    }

    // MARK: away, card closed (build 29: Back did nothing)

    func test03_awayCardClosed_locate_showsCardAgain() {
        launch(at: Self.bucharest, ["-exploreArea", "Sinaia"])
        see("exploringBar", 30)
        locateLeavesExplore(expect: "awayCard")
        see("awayClose").tap()
        // Sinaia was unloaded: no bar, no area; the top bar searches ski areas…
        XCTAssertFalse(el("exploringBar").exists, "Sinaia left behind")
        leftTheArea()
        // …and the location button brings the away card back.
        see("mapLocate").tap()
        see("awayCard", 20)
    }

    func test04_awayCardClosed_mapLocate_showsCardAgain() {
        launch(at: Self.bucharest, ["-exploreArea", "Sinaia"])
        see("exploringBar", 30)
        locateLeavesExplore("mapLocate", expect: "awayCard")
        see("awayClose").tap()
        locateLeavesExplore("mapLocate", expect: "awayCard")
        XCTAssertFalse(el("startButton").exists)
    }

    // MARK: the map's location button

    func test05_mapLocate_everywhere() {
        launch(at: Self.bucharest)
        see("awayCard")
        see("mapLocate").tap()
        see("awayCard")
        exploreFromAwayCard()
        locateLeavesExplore("mapLocate", expect: "awayCard")
        app.terminate()
        launch(at: Self.sinaia)
        see("startButton", 40)
        see("mapLocate").tap()
        see("startButton")
    }

    // MARK: kill and relaunch while exploring

    func test06_relaunch_while_exploring() {
        launch(at: Self.bucharest, ["-exploreArea", "Sinaia"])
        see("exploringBar", 30)
        app.terminate()
        launch(at: Self.bucharest)
        // Not exploring any more: the away card, or (map kept) a bar whose location button leaves.
        if el("exploringBar").waitForExistence(timeout: 15) { locateLeavesExplore(expect: "awayCard") } else { see("awayCard") }
        XCTAssertFalse(el("startButton").exists)
    }

    // MARK: at a resort

    func test07_atResort_exploreAnother_locate_backToMineWithStart() {
        launch(at: Self.sinaia)
        see("startButton", 40)
        launch(at: Self.sinaia, ["-exploreArea", "Poiana Brașov"])
        see("exploringBar", 40)
        XCTAssertFalse(el("startButton").exists, "no START at an area I'm not in")
        see("mapLocate").tap()
        gone("exploringBar", 20)
        see("startButton", 40) // back at my resort, with START
        XCTAssertLessThanOrEqual(mapSpan().me, 2, "camera on me")
    }

    func test10_away_topBar_opensExploreSearch() {
        launch(at: Self.bucharest)
        see("awayCard", 40)
        leftTheArea()
        see("topSearch").tap()
        let field = app.searchFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 10), "Explore's search")
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), "typing straight away")
        field.typeText("Sinaia")
        let row = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'exploreRow_' AND label CONTAINS[c] 'Sinaia'")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 10), "Sinaia found")
    }

    func test12_busyMapServers_calmMessage_thenLoadsByItself() {
        launch(at: Self.bucharest, ["-exploreArea", "Poiana Brașov", "-areaBusyTimes", "1", "-areaRetrySeconds", "4"])
        see("areaBusy", 40) // "Map servers are busy. We'll keep trying…"
        gone("areaBusy", 30)
        let top = see("topSearch")
        let p = expectation(for: NSPredicate(format: "label CONTAINS 'Poiana'"), evaluatedWith: top)
        XCTAssertEqual(XCTWaiter().wait(for: [p], timeout: 30), .completed, "loaded on its own: \(top.label)")
    }

    func test13_exploring_noOnLocationActions_atResort_yes() {
        // Exploring from home: information only (no Report, no nearby toilets/food, no START).
        launch(at: Self.bucharest, ["-exploreArea", "Sinaia"])
        see("exploringBar", 40)
        _ = see("conditionsLine", 30)
        XCTAssertFalse(app.buttons["Report"].exists, "no Report while exploring")
        XCTAssertFalse(app.buttons["Toilets"].exists, "no nearby toilets while exploring")
        XCTAssertFalse(el("startButton").exists)
        // There: all of it.
        launch(at: Self.sinaia)
        see("startButton", 40)
        XCTAssertTrue(app.buttons["Report"].waitForExistence(timeout: 10), "Report at the resort")
        XCTAssertTrue(app.buttons["Toilets"].exists, "nearby toilets at the resort")
    }

    func test08_conditions_open_close() {
        launch(at: Self.sinaia)
        see("startButton", 40)
        sleep(3) // the map and the line's weather settle (a tap during the first render can be lost by the simulator)
        let line = app.buttons["conditionsLine"]
        XCTAssertTrue(line.waitForExistence(timeout: 20), "the conditions line")
        let all = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'All conditions, forecast and webcams'")).firstMatch
        var tries = 0
        repeat {
            tries += 1
            // XCUITest can't compute a hit point for this capsule over the map ({-1,-1}); a finger can: tap its centre.
            line.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        } while !all.waitForExistence(timeout: 6) && tries < 3
        XCTAssertTrue(all.exists, "the conditions panel opens")
        XCTAssertEqual(tries, 1, "the first tap opens it")
        app.swipeDown(velocity: .fast)
        XCTAssertTrue(all.waitForNonExistence(timeout: 10), "the conditions panel closes")
        see("startButton", 15)
    }

    // MARK: onboarding

    func test09_nameConfirm_once() {
        XCUIDevice.shared.location = XCUILocation(location: Self.bucharest)
        app = XCUIApplication()
        app.launchArguments = ["-devSignIn", "YES", "-splashSeconds", "0.1", "-nameConfirmed", "NO"]
        app.launch()
        XCTAssertTrue(app.staticTexts["Is this your name?"].waitForExistence(timeout: 20))
        XCTAssertTrue(app.staticTexts["Friends see this name."].exists)
        app.buttons["Done"].tap()
        see("mapLocate")
    }
}

/// Nothing asks for location at launch: on a phone that never answered, tap "Turn on location" on the away card and allow it.
/// Once per test run (the answer stays), so the tests that need a position call this after every launch.
enum LocationForTests {
    static var done = false
    static func allow(_ app: XCUIApplication) {
        if done { return }
        let find = app.buttons["findMe"]
        // Not on this screen (the briefing's page covers the map): the next start asks.
        guard find.waitForExistence(timeout: 12) else { return }
        done = true
        find.tap()
        let board = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        for title in ["Allow While Using App", "Permite cât timp folosești aplicația"] {
            let b = board.buttons[title]
            if b.waitForExistence(timeout: 5) { b.tap(); return }
        }
    }
}
