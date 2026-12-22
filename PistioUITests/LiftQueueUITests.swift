import XCTest

/// A past day in the Logbook: no "Lift queues" card any more; tapping a lift ride in the timeline shows every
/// ride on that lift that day with its measured wait ("10:42 · 3 min wait").
///
/// Imports a real recorded day (`PISTIO_TEST_TRACK`, else ~/.pistio/skiz/Day_16_-_2026-2027.skiz on the Mac running
/// the simulator); skipped when there is none. Needs network the first time (the day's ski area map).
final class LiftQueueUITests: XCTestCase {
    var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = false
    }

    override func tearDown() {
        if let app {
            let shot = XCTAttachment(screenshot: app.screenshot())
            shot.name = name
            shot.lifetime = .keepAlways
            add(shot)
        }
    }

    private func track() throws -> String {
        let env = ProcessInfo.processInfo.environment
        let home = env["SIMULATOR_HOST_HOME"] ?? NSHomeDirectory()
        let path = env["PISTIO_TEST_TRACK"] ?? "\(home)/.pistio/skiz/Day_16_-_2026-2027.skiz"
        guard FileManager.default.fileExists(atPath: path) else { throw XCTSkip("No recorded day at \(path)") }
        return path
    }

    private func shot(_ name: String) {
        let s = XCTAttachment(screenshot: app.screenshot())
        s.name = name
        s.lifetime = .keepAlways
        add(s)
    }

    func testLogbookDayHasNoQueueCardAndALiftRideShowsItsWaits() throws {
        let path = try track()
        app = XCUIApplication()
        app.launchArguments = ["-devSignIn", "YES", "-splashSeconds", "0.1", "-nameConfirmed", "YES", "-discardDay", "YES",
                               "-importTrack", path, "-openLatestDay", "YES"]
        app.launch()
        LocationForTests.allow(app)

        // The day opens at its summary; the timeline is further down (a lazy list: rows exist once scrolled to).
        let day = app.collectionViews.firstMatch
        XCTAssertTrue(day.waitForExistence(timeout: 90), "the day opened")
        // The day's longest run stands above the numbers.
        let best = app.buttons["bestRun"]
        for _ in 0..<4 where !best.exists { day.swipeUp(velocity: .slow) }
        XCTAssertTrue(best.waitForExistence(timeout: 5), "the best run")
        shot("logbook-best-run")
        // A finger that lands on the small map scrolls the page like anywhere else.
        let map = app.otherElements["dayMap"].firstMatch
        XCTAssertTrue(map.waitForExistence(timeout: 5), "the day's map")
        let before = best.frame.minY
        let finger = map.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7))
        finger.press(forDuration: 0.05, thenDragTo: finger.withOffset(CGVector(dx: 0, dy: -150)))
        XCTAssertTrue(!best.exists || best.frame.minY < before - 50, "a drag that starts on the map scrolls the day")
        let lift = app.buttons.matching(identifier: "timelineLift").firstMatch
        // From low on the screen, whatever is in the middle of it.
        for _ in 0..<15 where !lift.exists {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.8))
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25)))
        }
        XCTAssertTrue(lift.waitForExistence(timeout: 5), "the day's timeline lists a lift ride")
        shot("logbook-day")

        // Down the whole day screen: no lift-queue card anywhere.
        let list = app.collectionViews.firstMatch
        for _ in 0..<12 {
            XCTAssertFalse(app.staticTexts["Lift queues"].exists, "the Lift queues card is gone")
            XCTAssertFalse(app.staticTexts["LIFT QUEUES"].exists, "the Lift queues card is gone")
            list.swipeUp()
        }
        list.swipeDown(velocity: .fast); list.swipeDown(velocity: .fast)

        // The first lift ride, tapped: its lift's rides that day, each with its wait.
        var tries = 0
        while !lift.isHittable && tries < 15 { list.swipeUp(velocity: .slow); tries += 1 }
        lift.tap()
        let ride = app.descendants(matching: .any).matching(identifier: "liftRideWait").firstMatch
        XCTAssertTrue(ride.waitForExistence(timeout: 10), "the tapped lift shows its rides with their waits")
        XCTAssertNotNil(ride.label.range(of: #"^\d\d:\d\d · "#, options: .regularExpression), ride.label)
        XCTAssertTrue(app.staticTexts["YOUR RIDES ON THIS LIFT"].exists)
        if !ride.isHittable { list.swipeUp(velocity: .slow) }
        shot("logbook-lift-ride-waits")
    }
}
