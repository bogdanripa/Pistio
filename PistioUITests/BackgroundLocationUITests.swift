import XCTest
import CoreLocation

/// The location arrow's rule: location keeps running in the background only while a ski day records (or during a
/// short lift-base burst). The app logs `location bg_state` each time it goes to the background; DEBUG builds also
/// keep it for these tests (the `bgState` probe on the Ski screen, read when the app comes back).
/// Also: a day survives the app being killed (the launch-time cleanup of old location services never stops it).
final class BackgroundLocationUITests: XCTestCase {
    static let bucharest = CLLocation(latitude: 44.4268, longitude: 26.1025)
    static let sinaia = CLLocation(latitude: 45.3515, longitude: 25.5260)
    var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = false
        addUIInterruptionMonitor(withDescription: "system alert") { alert in
            for title in ["Allow While Using App", "Allow", "OK"] where alert.buttons[title].exists {
                alert.buttons[title].tap(); return true
            }
            return false
        }
    }

    override func tearDown() {
        if let app {
            let shot = XCTAttachment(screenshot: app.screenshot())
            shot.name = name
            shot.lifetime = .keepAlways
            add(shot)
        }
    }

    func launch(at place: CLLocation, _ extra: [String] = []) {
        XCUIDevice.shared.location = XCUILocation(location: place)
        app = XCUIApplication()
        app.launchArguments = ["-devSignIn", "YES", "-splashSeconds", "0.1", "-nameConfirmed", "YES"] + extra
        app.launch()
        LocationForTests.allow(app)
    }

    func see(_ id: String, _ timeout: TimeInterval = 30, file: StaticString = #filePath, line: UInt = #line) -> XCUIElement {
        let e = app.descendants(matching: .any)[id]
        XCTAssertTrue(e.waitForExistence(timeout: timeout), "\(id) should be on screen", file: file, line: line)
        return e
    }

    /// Home, a few seconds in the background, back: the state the app logged when it left.
    func backgroundState() -> String {
        // An open system question keeps the app on screen: what the page then says is from an earlier time.
        // (app.state can't tell: it stays "foreground" on the Home screen while a day records in the background.)
        let question = XCUIApplication(bundleIdentifier: "com.apple.springboard").alerts.firstMatch
        XCTAssertFalse(question.exists, "a system question is open: \(question.label)")
        XCUIDevice.shared.press(.home)
        sleep(4)
        app.activate()
        let probe = see("bgState")
        let p = expectation(for: NSPredicate(format: "label BEGINSWITH 'updating='"), evaluatedWith: probe)
        _ = XCTWaiter().wait(for: [p], timeout: 10)
        return probe.label
    }

    func test01_away_noLocationInBackground() {
        launch(at: Self.bucharest, ["-discardDay", "YES"])
        _ = see("awayCard")
        let s = backgroundState()
        XCTAssertTrue(s.hasPrefix("updating=false"), "away: no location in the background (\(s))")
        XCTAssertTrue(s.contains("reason=none"), s)
    }

    func test02_exploring_noLocationInBackground() {
        launch(at: Self.bucharest, ["-discardDay", "YES", "-exploreArea", "Sinaia"])
        _ = see("exploringBar")
        let s = backgroundState()
        XCTAssertTrue(s.hasPrefix("updating=false"), "exploring: no location in the background (\(s))")
    }

    func test03_atResort_notRecording_noLocationInBackground() {
        launch(at: Self.sinaia, ["-discardDay", "YES"])
        _ = see("startButton", 40)
        let s = backgroundState()
        XCTAssertTrue(s.hasPrefix("updating=false"), "at a resort before the day: no location in the background (\(s))")
        XCTAssertTrue(s.contains("recording=false"), s)
    }

    /// The first START asks for location "always", and the Home button does nothing while that question is open.
    /// Answered with the lesser permission: the day has to go on in the background with it too.
    func answerAlways() {
        let keep = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Keep Only While Using"]
        if keep.waitForExistence(timeout: 6) { keep.tap() }
    }

    func test04_recording_keepsLocation_andSurvivesKill() {
        launch(at: Self.sinaia, ["-discardDay", "YES"])
        see("startButton", 40).tap()
        answerAlways()
        // A few fixes on the move, so the day has points to keep.
        for i in 1...4 {
            sleep(2)
            XCUIDevice.shared.location = XCUILocation(location: CLLocation(latitude: Self.sinaia.coordinate.latitude + 0.0004 * Double(i),
                                                                          longitude: Self.sinaia.coordinate.longitude))
        }
        sleep(2)
        var s = backgroundState()
        XCTAssertTrue(s.hasPrefix("updating=true"), "recording: GPS stays on in the background (\(s))")
        XCTAssertTrue(s.contains("reason=recording"), s)
        // Killed mid-day (iOS or a crash), relaunched: the day goes on with GPS (the launch cleanup doesn't stop it).
        app.terminate()
        launch(at: Self.sinaia.coordinate.latitude == 0 ? Self.sinaia : CLLocation(latitude: Self.sinaia.coordinate.latitude + 0.002, longitude: Self.sinaia.coordinate.longitude))
        XCTAssertFalse(app.descendants(matching: .any)["startButton"].waitForExistence(timeout: 8), "the day resumed: no START")
        s = backgroundState()
        XCTAssertTrue(s.hasPrefix("updating=true") && s.contains("recording=true"), "resumed day records in the background (\(s))")
        // Clean up for the other tests.
        app.terminate()
        launch(at: Self.sinaia, ["-discardDay", "YES"])
        _ = see("startButton", 40)
    }

    func test05_recording_exploreAnother_location_backToTheDay() {
        launch(at: Self.sinaia, ["-discardDay", "YES"])
        see("startButton", 40).tap()
        answerAlways()
        for i in 1...3 {
            sleep(2)
            XCUIDevice.shared.location = XCUILocation(location: CLLocation(latitude: Self.sinaia.coordinate.latitude + 0.0004 * Double(i),
                                                                          longitude: Self.sinaia.coordinate.longitude))
        }
        sleep(2)
        app.terminate()
        // The day resumes; I look at Poiana meanwhile, then the location button brings me back to the day.
        launch(at: Self.sinaia, ["-exploreArea", "Poiana Brașov"])
        see("exploringBar", 40)
        see("mapLocate").tap()
        let gone = expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: app.descendants(matching: .any)["exploringBar"])
        XCTAssertEqual(XCTWaiter().wait(for: [gone], timeout: 20), .completed, "out of Explore")
        let top = see("topSearch")
        let onSinaia = expectation(for: NSPredicate(format: "label CONTAINS 'Sinaia'"), evaluatedWith: top)
        XCTAssertEqual(XCTWaiter().wait(for: [onSinaia], timeout: 30), .completed, "back on the day's resort: \(top.label)")
        XCTAssertFalse(app.descendants(matching: .any)["startButton"].exists, "still recording")
        let s = backgroundState()
        XCTAssertTrue(s.contains("recording=true"), s)
        app.terminate()
        launch(at: Self.sinaia, ["-discardDay", "YES"])
        _ = see("startButton", 40)
    }
}
