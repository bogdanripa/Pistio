import XCTest
import CoreLocation

/// Pictures for an ad, not a test: friends with English names skiing in Ischgl (`-reel YES`, ReelScene).
/// `TEST_RUNNER_REEL_SHOTS=<folder>` is where they go; `TEST_RUNNER_REEL_PIN` moves the map ("lat,lon,metres").
final class ReelUITests: XCTestCase {
    private let env = ProcessInfo.processInfo.environment
    /// `TEST_RUNNER_REEL_PLACE=campiglio`: Madonna di Campiglio instead of Ischgl.
    private var campiglio: Bool { env["REEL_PLACE"] == "campiglio" }
    private var app: XCUIApplication!
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    override func setUp() { continueAfterFailure = true }

    private func launch(_ extra: [String] = [], pinned: Bool = true, pin: String? = nil) {
        app = XCUIApplication()
        XCUIDevice.shared.location = XCUILocation(location: campiglio ? CLLocation(latitude: 46.2241, longitude: 10.8520) : CLLocation(latitude: 46.9804, longitude: 10.3245))
        app.launchArguments = ["-devSignIn", "YES", "-nameConfirmed", "YES", "-displayName", "Alex", "-splashSeconds", "0.1", "-discardDay", "YES",
                               "-messageRulesAgreed", "YES", "-tourLang", "en", "-reel", "YES", "-demoGroup", "YES", "-reelPlace", campiglio ? "campiglio" : "ischgl"]
            + (pinned ? ["-pinCamera", pin ?? env["REEL_PIN"] ?? (campiglio ? "46.2231,10.8487,1700" : "46.9787,10.3225,1650")] : []) + extra
        app.launchEnvironment["TZ"] = env["REEL_TZ"] ?? "Europe/Vienna"
        app.launch()
        sleep(3)
        allow("Allow")
        tab(0)
        LocationForTests.allow(app)
        XCTAssertTrue(el("startButton").waitForExistence(timeout: 120), "START isn't there")
        sleep(12) // the map's own tiles
        turn("moving")
    }

    private func el(_ id: String) -> XCUIElement { app.descendants(matching: .any)[id].firstMatch }
    private func tab(_ i: Int) { let t = app.tabBars.buttons.element(boundBy: i); _ = t.waitForExistence(timeout: 30); t.tap() }
    private func button(_ says: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label CONTAINS[c] %@", says)).firstMatch }

    private func allow(_ title: String) {
        let b = springboard.buttons[title]
        if b.waitForExistence(timeout: 4) { b.tap() }
    }

    private func turn(_ which: String) {
        CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(), CFNotificationName("app.pistio.tour.\(which)" as CFString), nil, nil, true)
    }

    private func shot(_ name: String) {
        let png = XCUIScreen.main.screenshot().pngRepresentation
        let folder = URL(fileURLWithPath: env["REEL_SHOTS"] ?? NSTemporaryDirectory())
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        XCTAssertNoThrow(try png.write(to: folder.appendingPathComponent("\(name).png")))
    }

    /// The first notification takes a few seconds longer than the next ones.
    private func banner() {
        _ = springboard.descendants(matching: .any)["NotificationShortLookView"].firstMatch.waitForExistence(timeout: 15)
        usleep(900_000)
    }

    /// The meet-up page from its top, the map close enough to see everyone's way. Never a swipe on the map: that moves it.
    private func showMeetUpMap() {
        for _ in 0..<2 {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.75))
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.88)))
            sleep(1)
        }
        let map = app.sheets.maps.firstMatch.exists ? app.sheets.maps.firstMatch : app.maps.allElementsBoundByIndex.last { $0.isHittable }
        map?.pinch(withScale: 3, velocity: 2)
        sleep(1)
        map?.pinch(withScale: 2.5, velocity: 2)
        sleep(6)
    }

    private func start() {
        el("startButton").tap()
        let keep = springboard.buttons.matching(NSPredicate(format: "label ==[c] 'Keep Only While Using'")).firstMatch
        if keep.waitForExistence(timeout: 5) { keep.tap() }
        ski()
    }

    /// Down blue 11 towards Idalp, a fix a second: the panel says Skiing, not Starting.
    private func ski() {
        for i in 0..<30 {
            let f = Double(i) / 30
            let at = CLLocation(coordinate: CLLocationCoordinate2D(latitude: 46.9804 + 0.0004 * f, longitude: 10.3245 - 0.0038 * f),
                                altitude: 2_420 - 55 * f, horizontalAccuracy: 5, verticalAccuracy: 4, course: 278, speed: 9.5, timestamp: Date())
            XCUIDevice.shared.location = XCUILocation(location: at)
            usleep(900_000)
        }
    }

    /// The route's own Go, at the foot of its steps; the steps close and the turn banner stays.
    private func go() {
        let all = app.buttons.matching(NSPredicate(format: "label ==[c] 'Go'")).allElementsBoundByIndex
        guard let go = all.filter({ $0.isHittable }).max(by: { $0.frame.maxY < $1.frame.maxY }) else { return XCTFail("no Go") }
        go.tap()
        sleep(3)
        let done = app.buttons["Done"].firstMatch
        if done.exists, done.isHittable { done.tap(); sleep(2) }
    }

    /// `-askNotifications YES`: the app asks to send notifications at the start.
    func test1_map_and_notifications() {
        launch(["-askNotifications", "YES"])
        shot("01-friends-already-skiing")
        turn("reelfriend")
        banner()
        shot("02-message-from-emma")
        sleep(8)
        turn("reelgroup")
        banner()
        shot("03-message-from-the-crew")
        sleep(8)
        start()
        shot("04-friends-on-the-map-half")
        if el("drawerHandle").exists {
            el("drawerHandle").coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.95)))
            sleep(3)
            shot("04-friends-on-the-map")
        }
    }

    func test2_friends_started_skiing() {
        launch(["-fakeFriendRequests", "YES", "-fakeFriendScene", "day"])
        shot("05-friends-started-skiing")
    }

    func test3_take_me_there() {
        launch(["-openFriend", "demo-emma"])
        sleep(2)
        shot("06-friend-card")
        guard el("takeMeThere").exists else { return XCTFail("no Take me there") }
        el("takeMeThere").tap()
        sleep(8)
        go()
        shot("08-route-to-emma")
    }

    func test4_crew_chat_and_meet_up() {
        launch(pinned: false)
        tab(1)
        sleep(2)
        shot("09-friends")
        el("groupRow").tap()
        sleep(2)
        shot("10-crew-chat")
        app.buttons["back"].firstMatch.tap()
        sleep(1)
        el("meetUp").tap()
        sleep(2)
        shot("11-lets-meet-up")
        for _ in 0..<3 where !button("Plan meet-up").isHittable { app.swipeUp() }
        button("Plan meet-up").tap()
        sleep(4)
        app.swipeUp()
        sleep(1)
        shot("12-meeting-points")
        let spot = button("Everyone there in")
        guard spot.waitForExistence(timeout: 10) else { return XCTFail("no meeting point") }
        spot.tap()
        sleep(4)
        showMeetUpMap()
        shot("13-everyones-route")
    }

    // MARK: the second set, directions

    func test5_to_emma_step_by_step() {
        launch(["-openFriend", "demo-emma"])
        for _ in 0..<3 where !el("takeMeThere").isHittable { app.swipeUp() }
        el("takeMeThere").tap()
        sleep(8)
        shot("21-route-to-emma")
        directions("22-steps-to-emma", "23-on-the-way-to-emma")
    }

    /// `TEST_RUNNER_REEL_LIFT`: where to, as the search finds it.
    func test6_to_a_lift() {
        launch(pin: env["REEL_LIFT_PIN"] ?? "46.9670,10.3350,4000")
        el("topSearch").tap()
        let field = app.searchFields.firstMatch
        _ = field.waitForExistence(timeout: 10)
        field.tap()
        let lift = env["REEL_LIFT"] ?? (campiglio ? "Rododendro" : "Greitspitzbahn")
        field.typeText(lift)
        sleep(2)
        shot("24-search")
        button(lift).tap()
        sleep(1)
        for _ in 0..<4 where !button("Show on map").isHittable { app.swipeUp() }
        button("Show on map").tap()
        sleep(3)
        shot("25-lift-card")
        el("takeMeTop").tap()
        sleep(8)
        shot("26-route-to-the-lift")
        directions("27-steps-to-the-lift", "28-on-the-way-to-the-lift")
    }

    func test7_group_directions() {
        launch()
        tab(1)
        sleep(2)
        el("meetUp").tap()
        sleep(2)
        for _ in 0..<3 where !button("Plan meet-up").isHittable { app.swipeUp() }
        button("Plan meet-up").tap()
        sleep(4)
        let spot = button("Everyone there in")
        guard spot.waitForExistence(timeout: 10) else { return XCTFail("no meeting point") }
        spot.tap()
        sleep(4)
        showMeetUpMap()
        shot("29-group-directions")
        for name in ["Emma", "Jack"] {
            let row = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@ AND label CONTAINS 'ETA'", name)).firstMatch
            for _ in 0..<4 where !row.isHittable { app.swipeUp(velocity: .slow) }
            if row.exists {
                row.tap()
                sleep(1)
                if name == "Jack" { // his way is longer: up a little, by the list, not by the map
                    app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.9))
                        .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.62)))
                    sleep(1)
                }
                shot("30-steps-for-\(name.lowercased())")
                row.tap()
                sleep(1)
            }
        }
        let go = button("Navigate me there")
        for _ in 0..<5 where !go.isHittable { app.swipeUp() }
        guard go.exists else { return XCTFail("no way for me") }
        go.tap()
        sleep(1)
        if app.buttons["Done"].exists { app.buttons["Done"].tap() }
        tab(0)
        sleep(3)
        start()
        shot("31-my-way-to-the-meeting-point")
    }

    /// The resort's weather and snow, as they really are now.
    func test8_weather() {
        launch(pinned: false)
        el("conditionsLine").tap()
        sleep(8)
        shot("41-weather")
        let all = button("forecast and webcams")
        for _ in 0..<4 where !all.isHittable { app.swipeUp() }
        guard all.exists else { return XCTFail("no way to the resort's page") }
        all.tap()
        sleep(8)
        shot("42-resort-weather")
        app.swipeUp()
        sleep(2)
        shot("43-forecast")
    }

    /// Madonna di Campiglio only: George is at Rifugio Graffer.
    func test0a_take_me_to_george() throws {
        guard campiglio else { throw XCTSkip("Campiglio only") }
        launch(["-openFriend", "demo-george"], pinned: false)
        sleep(2)
        for _ in 0..<3 where !el("takeMeThere").isHittable { app.swipeUp() }
        shot("51-george-card")
        el("takeMeThere").tap()
        sleep(8)
        shot("52-route-to-george")
        directions("53-steps-to-george", "54-on-the-way-to-george")
    }

    func test0b_take_me_to_folgarida() throws {
        guard campiglio else { throw XCTSkip("Campiglio only") }
        launch(pinned: false)
        turn("reelsay")
        sleep(2)
        shot("55-saying-take-me-to-folgarida")
        turn("reelgo")
        sleep(10)
        shot("56-route-to-folgarida")
        directions("57-steps-to-folgarida", "58-on-the-way-to-folgarida")
    }

    private func directions(_ steps: String, _ onTheWay: String) {
        if app.buttons["Done"].firstMatch.exists { // the steps are open under the map: all the way up, then away
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.44))
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.08)))
            sleep(2)
            shot(steps)
        }
        go()
        if el("startButton").exists { start() }
        shot(onTheWay)
    }
}
