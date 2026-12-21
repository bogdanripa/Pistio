import XCTest
import CoreLocation

/// Explore and the Ski screen, as a skier taps through them: every way into Explore and every way back, from
/// the away card shown and closed, and at a resort. After each Back the Exploring bar is gone and the away card
/// (or START, at a resort) is back. Runs on the simulator with a simulated location; no network mocks.
///
///     xcodebuild test -project Pistio.xcodeproj -scheme Pistio -destination 'platform=iOS Simulator,name=iPhone 17 Pro'
final class ExploreUITests: XCTestCase {
    static let bucharest = CLLocation(latitude: 44.4268, longitude: 26.1025)
    static let sinaia = CLLocation(latitude: 45.3515, longitude: 25.5260)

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
        app.launchArguments = ["-devSignIn", "YES", "-splashSeconds", "0.1", "-nameConfirmed", "YES"] + extra
        app.launch()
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

    func backLeavesExplore(expect: String) {
        see("exploreBack").tap()
        gone("exploringBar")
        see(expect)
    }

    // MARK: away, card shown

    func test01_awayCard_explore_back() {
        launch(at: Self.bucharest)
        see("awayCard")
        exploreFromAwayCard()
        backLeavesExplore(expect: "awayCard")
    }

    func test02_awayCard_explore_locate_then_back() {
        launch(at: Self.bucharest)
        see("awayCard")
        exploreFromAwayCard()
        see("exploreLocate").tap()
        sleep(3)
        see("exploringBar") // the location button doesn't leave Explore
        XCTAssertFalse(el("awayCard").exists, "the away card doesn't come back while exploring")
        backLeavesExplore(expect: "awayCard")
    }

    // MARK: away, card closed (the build 29 bug: Back did nothing)

    func test03_awayCardClosed_back() {
        launch(at: Self.bucharest, ["-exploreArea", "Sinaia"])
        see("exploringBar", 30)
        backLeavesExplore(expect: "awayCard")
        see("awayClose").tap()
        // The map still shows the last area, so the bar offers the way back again…
        see("exploringBar")
        // …and Back must show the away card again.
        backLeavesExplore(expect: "awayCard")
    }

    func test04_awayCardClosed_mapLocate_then_back() {
        launch(at: Self.bucharest, ["-exploreArea", "Sinaia"])
        see("exploringBar", 30)
        see("mapLocate").tap()
        sleep(3)
        see("exploringBar")
        backLeavesExplore(expect: "awayCard")
        see("awayClose").tap()
        see("mapLocate").tap()
        sleep(2)
        XCTAssertFalse(el("startButton").exists)
    }

    // MARK: the map's location button

    func test05_mapLocate_everywhere() {
        launch(at: Self.bucharest)
        see("awayCard")
        see("mapLocate").tap()
        exploreFromAwayCard()
        see("mapLocate").tap()
        sleep(3)
        see("exploringBar") // still exploring
        backLeavesExplore(expect: "awayCard")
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
        // Not exploring any more: the away card, or (map kept) a bar whose Back works.
        if el("exploringBar").waitForExistence(timeout: 15) { backLeavesExplore(expect: "awayCard") } else { see("awayCard") }
        XCTAssertFalse(el("startButton").exists)
    }

    // MARK: at a resort

    func test07_atResort_exploreAnother_backToMine() {
        launch(at: Self.sinaia)
        see("startButton", 40)
        launch(at: Self.sinaia, ["-exploreArea", "Poiana Brașov"])
        see("exploringBar", 40)
        XCTAssertFalse(el("startButton").exists, "no START at an area I'm not in")
        see("exploreBack").tap()
        gone("exploringBar", 20)
        see("startButton", 40) // back at my resort, with START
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
