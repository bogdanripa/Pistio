import XCTest
import CoreLocation

/// Pictures for an ad, not a test: friends with English names skiing in Ischgl (`-reel YES`, ReelScene).
/// `TEST_RUNNER_REEL_SHOTS=<folder>` is where they go; `TEST_RUNNER_REEL_PIN` moves the map ("lat,lon,metres").
final class ReelUITests: XCTestCase {
    private let env = ProcessInfo.processInfo.environment
    /// `TEST_RUNNER_REEL_PLACE=campiglio`: Madonna di Campiglio instead of Ischgl.
    private var campiglio: Bool { env["REEL_PLACE"] == "campiglio" }
    /// `TEST_RUNNER_REEL_PLACE=sinaia`: the Romanian ad. Three friends, everything in Romanian, a made-up board (tools/reel/sinaia.py).
    private var sinaia: Bool { env["REEL_PLACE"] == "sinaia" }
    /// `TEST_RUNNER_REEL_PLACE=poiana`: Poiana Brașov, only the map picture (tools/reel/poiana.py). `TEST_RUNNER_REEL_LANG=en|ro`;
    /// `TEST_RUNNER_REEL_BOARD=<file>`: with the made-up open count, without it the app says nothing about what's open.
    private var poiana: Bool { env["REEL_PLACE"] == "poiana" }
    private var ro: Bool { env["REEL_LANG"].map { $0 == "ro" } ?? (sinaia || poiana) }
    private var place: String { poiana ? "poiana" : sinaia ? "sinaia" : campiglio ? "campiglio" : "ischgl" }
    /// What the app says, in the language of the pictures.
    private func says(_ en: String, _ ro: String) -> String { self.ro ? ro : en }
    /// Who I ski to, and who is with them in the "started skiing" banner.
    private var first: String { sinaia ? "Ioana" : "Emma" }
    private var second: String { sinaia ? "Andrei" : "Jack" }
    /// Far away, for the long way (George at Rifugio Graffer, Mihai down at 1400).
    private var far: String { sinaia ? "Mihai" : "George" }
    private var lift: String { env["REEL_LIFT"] ?? (sinaia ? "Telescaun Dorului" : campiglio ? "Rododendro express" : "Greitspitzbahn") }
    private var language: [String] { ro ? ["-tourLang", "ro", "-AppleLanguages", "(ro)", "-AppleLocale", "ro_RO"] : ["-tourLang", "en"] }
    private var timeZone: String { env["REEL_TZ"] ?? (sinaia || poiana ? "Europe/Bucharest" : "Europe/Vienna") }
    private var app: XCUIApplication!
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    override func setUp() { continueAfterFailure = true }

    /// `TEST_RUNNER_REEL_PLAN=<scenes.json>` (build/reel/plan.py): per place and picture, where the map looks ("pin": the way
    /// with the steps open under it | the way alone), where the crew is, the lifts of the morning and where I ski.
    private func plan(_ scene: String) -> [String: String] {
        guard let f = env["REEL_PLAN"], let d = FileManager.default.contents(atPath: f),
              let all = try? JSONDecoder().decode([String: [String: [String: String]]].self, from: d) else { return [:] }
        return all[place]?[scene] ?? [:]
    }
    private var scene: [String: String] = [:]

    private func at(_ s: String?) -> CLLocation? {
        let n = (s ?? "").split(separator: ",").compactMap { Double($0) }
        return n.count >= 2 ? CLLocation(latitude: n[0], longitude: n[1]) : nil
    }

    private func launch(_ which: String = "main", _ extra: [String] = [], pinned: Bool = true, kept: Bool = true) {
        scene = plan(which)
        guard let top = at(scene["top"]) else { return XCTFail("no plan for \(which)") }
        app = XCUIApplication()
        XCUIDevice.shared.location = XCUILocation(location: top)
        app.launchArguments = ["-devSignIn", "YES", "-nameConfirmed", "YES", "-displayName", "Alex", "-splashSeconds", "0.1", "-discardDay", "YES",
                               "-messageRulesAgreed", "YES", "-reel", "YES", "-demoGroup", "YES", "-reelPlace", place,
                               "-demoDay", "YES", "-demoKeep", kept ? "YES" : "NO", "-reelMorning", scene["morning"] ?? "", "-reelPeople", scene["people"] ?? ""]
            + language + (pinned ? ["-pinCamera", scene["pin"] ?? ""] : []) + extra
            + (sinaia ? ["-reelBoard", "\(env["REEL_REAL"] ?? "")/sinaia-board.json"] : []) // 80% open in every picture, on the map too
        if poiana, let board = env["REEL_BOARD"] { app.launchArguments += ["-reelBoard", board] }
        app.launchEnvironment["TZ"] = timeZone
        app.launch()
        sleep(3)
        allow("Allow")
        nameScreen()
        tab(0)
        LocationForTests.allow(app)
        if sinaia || poiana { tab(3); sleep(4); tab(0) } // Events seen, so its red number isn't in the pictures
        XCTAssertTrue(el("startButton").waitForExistence(timeout: 120), "START isn't there")
        sleep(6)
        turn("moving")
    }

    private func el(_ id: String) -> XCUIElement { app.descendants(matching: .any)[id].firstMatch }
    private func tab(_ i: Int) { let t = app.tabBars.buttons.element(boundBy: i); _ = t.waitForExistence(timeout: 30); t.tap() }
    private func button(_ says: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label CONTAINS[c] %@", says)).firstMatch }

    private func allow(_ title: String) {
        let b = springboard.buttons[title]
        if b.waitForExistence(timeout: 4) { b.tap() }
    }

    /// The first launch after an install may still ask "Is this your name?".
    private func nameScreen() {
        let field = app.textFields[says("First name", "Prenume")]
        guard !app.tabBars.firstMatch.waitForExistence(timeout: 5), field.exists else { return }
        field.tap()
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 12) + "Alex")
        app.buttons[says("Done", "Gata")].firstMatch.tap()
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
        if sinaia { // the ways are left of the middle, and small
            map?.coordinate(withNormalizedOffset: CGVector(dx: 0.35, dy: 0.8))
                .press(forDuration: 0.05, thenDragTo: map!.coordinate(withNormalizedOffset: CGVector(dx: 0.6, dy: 0.8)), withVelocity: .slow, thenHoldForDuration: 0.3)
            sleep(1)
            map?.pinch(withScale: 3, velocity: 2)
            sleep(6)
            return
        }
        map?.pinch(withScale: 3, velocity: 2)
        sleep(1)
        map?.pinch(withScale: campiglio ? 1.4 : 2.5, velocity: 2) // the meeting point is down in the town there
        if campiglio { // up a little, for its name
            sleep(1)
            map?.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.7))
                .press(forDuration: 0.05, thenDragTo: map!.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.45)))
        }
        sleep(6)
    }

    /// START, with the morning so far; then down to where the picture is taken. [moving] false: standing still.
    private func start(moving: Bool = true) {
        el("startButton").tap()
        let keep = springboard.buttons.matching(NSPredicate(format: "label ==[c] 'Keep Only While Using'")).firstMatch
        if keep.waitForExistence(timeout: 5) { keep.tap() }
        XCTAssertTrue(el("drawerHandle").waitForExistence(timeout: 20), "the day isn't running")
        if moving { ski([scene["top"], scene["me"]].compactMap { at($0) }) }
        drawer(to: 0.95)
        // The first drag can be lost while the panel redraws: then it's still half open, over the map.
        for _ in 0..<3 where poiana && el("drawerHandle").frame.minY < app.frame.height * 0.6 { drawer(to: 0.95) }
        sleep(8) // the map's own tiles
    }

    /// The drawer's handle to that height of the screen: 0.95 closed, about 0.45 half open.
    private func drawer(to y: CGFloat) {
        el("drawerHandle").coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: y)))
        sleep(3)
    }

    private var height: Double?
    /// A fix a second along the slope at 9.5 m/s: the panel says Skiing.
    private func ski(_ way: [CLLocation]) {
        guard way.count > 1 else { return }
        for (a, b) in zip(way, way.dropFirst()) {
            let d = b.distance(from: a), n = max(1, Int((d / 8.5).rounded()))
            for i in 1...n {
                let f = Double(i) / Double(n)
                height = (height ?? (poiana ? 1_580 : sinaia ? 2_060 : campiglio ? 2_090 : 2_430)) - 0.18 * d / Double(n)
                let c = CLLocationCoordinate2D(latitude: a.coordinate.latitude + (b.coordinate.latitude - a.coordinate.latitude) * f,
                                               longitude: a.coordinate.longitude + (b.coordinate.longitude - a.coordinate.longitude) * f)
                XCUIDevice.shared.location = XCUILocation(location: CLLocation(coordinate: c, altitude: height ?? 0, horizontalAccuracy: 5, verticalAccuracy: 4,
                                                                              course: -1, speed: 9.5, timestamp: Date()))
                usleep(880_000)
            }
        }
    }

    private func stand() {
        guard let me = at(scene["me"]) else { return }
        XCUIDevice.shared.location = XCUILocation(location: CLLocation(coordinate: me.coordinate, altitude: height ?? 0, horizontalAccuracy: 5, verticalAccuracy: 4,
                                                                      course: -1, speed: 0, timestamp: Date()))
    }

    /// 0: the way above its open steps; 1: the way alone.
    private func pin(_ n: Int) { turn("reelpin\(n)"); sleep(7) }

    /// The way just asked for: the map with its steps under it (the main picture), all the steps, the way alone, and on the way.
    private func directions(_ no: Int, _ to: String) {
        guard app.buttons["routeGo"].waitForExistence(timeout: 15) || el("routeGo").exists else { return XCTFail("the steps aren't open") }
        pin(0)
        shot("\(no)a-map-and-steps-to-\(to)")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.465))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.08)))
        sleep(2)
        shot("\(no)b-all-steps-to-\(to)")
        app.buttons[says("Done", "Gata")].firstMatch.tap()
        sleep(2)
        pin(1)
        shot("\(no)c-route-to-\(to)")
        go()
        ski((scene["ski"] ?? "").split(separator: ";").compactMap { at(String($0)) })
        shot("\(no)d-on-the-way-to-\(to)")
        // On the way, the steps open again from the banner.
        button(says("arrive", "ajungi la")).tap()
        sleep(3)
        turn("reelpin0")
        ski((scene["ski"] ?? "").split(separator: ";").suffix(2).compactMap { at(String($0)) })
        sleep(3)
        shot("\(no)e-on-the-way-map-and-steps-to-\(to)")
    }

    /// The route's own Go; the turn banner stays.
    private func go() {
        let all = app.buttons.matching(NSPredicate(format: "label ==[c] %@", says("Go", "Du-mă"))).allElementsBoundByIndex
        guard let go = all.filter({ $0.isHittable }).max(by: { $0.frame.maxY < $1.frame.maxY }) else { return XCTFail("no Go") }
        go.tap()
        sleep(2)
    }

    /// The crew on the map, the day running; the day's numbers.
    func test1_map() {
        launch()
        start()
        shot("01-friends-on-the-map" + (poiana ? "-\(ro ? "ro" : "en")\(env["REEL_BOARD"] == nil ? "" : "-open-count")" : ""))
        if poiana {
            // More cameras after the first ("pin": "a|b|c"): to choose one.
            for n in 1..<max(1, (scene["pin"] ?? "").split(separator: "|").count) { pin(n); shot("try-\(ro ? "ro" : "en")-\(n)") }
            return
        }
        drawer(to: 0.45)
        pin(1)
        shot("04-my-day-so-far")
    }

    /// Message banners don't come while a day records: over the Friends tab, before it.
    func test1b_notifications() {
        launch("main", ["-askNotifications", "YES"])
        tab(1)
        sleep(2)
        turn("reelfriend")
        banner()
        shot("02-message-from-\(first.lowercased())")
        sleep(8)
        turn("reelgroup")
        banner()
        shot("03-message-from-the-crew")
    }

    /// "Emma and Jack are skiing at ...": only while I'm standing still.
    func test2_friends_started_skiing() {
        launch("main", ["-fakeFriendRequests", "YES", "-fakeFriendScene", "day"])
        start()
        let news = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", says("Emma and Jack", "Ioana și Andrei"))).firstMatch
        // Standing still, a fix every other second, until the app sees that I stopped.
        for _ in 0..<90 where !news.exists { stand(); sleep(2) }
        XCTAssertTrue(news.exists, "no banner")
        sleep(2)
        shot("05-friends-started-skiing")
    }

    func test3_to_emma() {
        launch(first.lowercased(), ["-reelCard", "demo-\(first.lowercased())"])
        start()
        turn("reelcard")
        sleep(4)
        shot("06-friend-card")
        for _ in 0..<3 where !el("takeMeThere").isHittable { app.swipeUp() }
        el("takeMeThere").tap()
        directions(21, first.lowercased())
    }

    func test4_crew_chat_and_meet_up() {
        launch()
        start()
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
        for _ in 0..<3 where !button(says("Plan meet-up", "Pune la cale")).isHittable { app.swipeUp() }
        button(says("Plan meet-up", "Pune la cale")).tap()
        sleep(4)
        app.swipeUp()
        sleep(1)
        shot("12-meeting-points")
    }

    // MARK: the second set, directions

    /// `TEST_RUNNER_REEL_LIFT`: where to, as the search finds it.
    func test6_to_a_lift() {
        launch("lift")
        start()
        el("topSearch").tap()
        let field = app.searchFields.firstMatch
        _ = field.waitForExistence(timeout: 10)
        field.tap()
        if !app.keyboards.firstMatch.waitForExistence(timeout: 3) { field.tap(); sleep(1) }
        field.typeText(lift)
        sleep(2)
        shot("24-search")
        button(lift).tap()
        sleep(1)
        for _ in 0..<4 where !button(says("Show on map", "Arată pe hartă")).isHittable { app.swipeUp() }
        button(says("Show on map", "Arată pe hartă")).tap()
        sleep(3)
        shot("25-lift-card")
        el("takeMeTop").tap()
        directions(26, "the-lift")
    }

    func test7_group_directions() {
        launch(sinaia ? "meet" : "main") // in Sinaia we meet at Bistro Carp: that way's own camera and crew
        start()
        tab(1)
        sleep(2)
        el("meetUp").tap()
        sleep(2)
        for _ in 0..<3 where !button(says("Plan meet-up", "Pune la cale")).isHittable { app.swipeUp() }
        button(says("Plan meet-up", "Pune la cale")).tap()
        sleep(4)
        let spot = button(says("Everyone there in", "Toți acolo în"))
        for _ in 0..<3 where !spot.waitForExistence(timeout: 4) { app.swipeUp() } // seven people push the points off the screen
        guard spot.exists else { return XCTFail("no meeting point") }
        spot.tap()
        sleep(4)
        showMeetUpMap()
        shot("29a-group-directions")
        for name in [first, second] {
            let row = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@ AND label CONTAINS %@", name, "ETA")).firstMatch
            for _ in 0..<4 where !row.isHittable { app.swipeUp(velocity: .slow) }
            if row.exists {
                row.tap()
                sleep(1)
                if name == second { // his way is longer: up a little, by the list, not by the map
                    app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.9))
                        .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.62)))
                    sleep(1)
                }
                shot("30-steps-for-\(name.lowercased())")
                row.tap()
                sleep(1)
            }
        }
        // Not the friend card's button, which says the same.
        let go = app.buttons.matching(NSPredicate(format: "label ==[c] %@ AND identifier != 'takeMeThere'", says("Take me there", "Du-mă acolo"))).firstMatch
        for _ in 0..<5 where !go.isHittable { app.swipeUp() }
        guard go.exists else { return XCTFail("no way for me") }
        go.tap()
        sleep(1)
        if app.buttons[says("Done", "Gata")].exists { app.buttons[says("Done", "Gata")].tap() }
        tab(0)
        if sinaia { drawer(to: 0.95) } // half open, it leaves no room for the way
        pin(1)
        shot("31-my-way-to-the-meeting-point")
        button(says("arrive", "ajungi la")).tap()
        sleep(4)
        if sinaia { pin(0) }
        shot("29b-map-and-steps-to-the-meeting-point")
    }

    /// The resort's weather, and at Campiglio its open lifts and slopes, as they really are now: public data read on the build
    /// Mac (build/reel/real.mjs) into `TEST_RUNNER_REEL_REAL=<folder>`. No session, no key.
    func test8_weather() throws {
        guard let real = env["REEL_REAL"] else { throw XCTSkip("no forecast") }
        launch("main", ["-reelWeather", "\(real)/\(place)-weather.json"] + (campiglio ? ["-reelBoard", "\(real)/campiglio-board.json"] : []))
        start()
        el("conditionsLine").tap()
        sleep(4)
        shot("41-weather")
        let all = button(says("forecast and webcams", "Tot despre vreme"))
        for _ in 0..<4 where !all.isHittable { app.swipeUp() }
        guard all.exists else { return XCTFail("no way to the resort's page") }
        all.tap()
        sleep(4)
        shot("42-resort-weather")
        if campiglio || sinaia {
            guard el("boardList").waitForExistence(timeout: 5) else { return XCTFail("nothing about what's open") }
            el("boardList").tap()
            sleep(2)
            shot("44-open-lifts-and-slopes")
            app.swipeUp()
            sleep(2)
            shot("45-open-list")
            for _ in 0..<4 where !el("boardList").isHittable { app.swipeDown() }
            el("boardList").tap()
            sleep(1)
        }
        // The seven days whole, from their title down.
        let days = app.staticTexts.matching(NSPredicate(format: "label CONTAINS[c] %@", says("7 days", "7 zile"))).firstMatch
        for _ in 0..<8 where !(days.exists && days.frame.minY < app.frame.height * 0.3) {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.05, dy: 0.7)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.05, dy: 0.5)), withVelocity: .slow, thenHoldForDuration: 0.3)
        }
        sleep(2)
        shot("43-forecast")
    }

    /// The long way: George is at Rifugio Graffer; in Sinaia, Mihai is down at 1400. Not in Ischgl.
    func test0a_take_me_to_george() throws {
        guard campiglio || sinaia else { throw XCTSkip("not in Ischgl") }
        launch(far.lowercased(), ["-reelCard", "demo-\(far.lowercased())"])
        start()
        turn("reelcard")
        sleep(4)
        for _ in 0..<3 where !el("takeMeThere").isHittable { app.swipeUp() }
        shot("51-\(far.lowercased())-card")
        el("takeMeThere").tap()
        directions(52, far.lowercased())
    }

    /// Said out loud, it starts at once: no Go. The same way from the search has one.
    func test0b_take_me_to_folgarida() throws {
        guard campiglio || sinaia else { throw XCTSkip("not in Ischgl") }
        let to = sinaia ? "bistro-carp" : "folgarida"
        launch(sinaia ? "bistro" : "folgarida")
        start()
        turn("reelpin1")
        turn("reelsay")
        sleep(2)
        shot("55-saying-take-me-to-\(to)")
        turn("reelgo")
        pin(1)
        shot("56a-route-to-\(to)-with-the-answer")
        turn("reelhush")
        sleep(2)
        shot("56c-route-to-\(to)")
        button(says("arrive", "ajungi la")).tap()
        sleep(2)
        pin(0)
        shot("56b-map-and-steps-to-\(to)")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.51))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.08)))
        sleep(2)
        shot("57-all-steps-to-\(to)")
        app.buttons[says("Done", "Gata")].firstMatch.tap()
        sleep(2)
        turn("reelpin1")
        ski((scene["ski"] ?? "").split(separator: ";").compactMap { at(String($0)) })
        shot("58-on-the-way-to-\(to)")
    }

    /// Looking at the resort from home: the route preview, with the cards of PR 257 (an X in the corner). The camera opens
    /// on the resort, and the start is wherever its pin first stands near a slope.
    func test9_route_preview() {
        app = XCUIApplication()
        XCUIDevice.shared.location = XCUILocation(location: CLLocation(latitude: 44.4268, longitude: 26.1025)) // Bucharest
        app.launchArguments = ["-devSignIn", "YES", "-nameConfirmed", "YES", "-displayName", "Alex", "-splashSeconds", "0.1", "-discardDay", "YES",
                               "-exploreArea", sinaia ? "Sinaia" : campiglio ? "Campiglio Dolomiti di Brenta" : "Silvretta Arena Ischgl/Samnaun"] + language
            // Nobody on the map, but what's open is known (or the way's card says it isn't).
            + (sinaia ? ["-reel", "YES", "-reelPlace", place, "-reelPeople", "", "-reelBoard", "\(env["REEL_REAL"] ?? "")/sinaia-board.json"] : [])
        app.launchEnvironment["TZ"] = timeZone
        app.launch()
        LocationForTests.allow(app)
        guard el("exploringBar").waitForExistence(timeout: 120) || el("exploreCard").exists else { return XCTFail("the resort didn't open") }
        sleep(6)
        // Events seen, so its red number isn't in the pictures.
        tab(3); sleep(3); tab(0); sleep(3)
        turn("moving")
        el("topSearch").tap()
        let field = app.searchFields.firstMatch
        _ = field.waitForExistence(timeout: 10)
        field.tap()
        if !app.keyboards.firstMatch.waitForExistence(timeout: 3) { field.tap(); sleep(1) }
        field.typeText(lift)
        sleep(2)
        button(lift).tap()
        sleep(1)
        for _ in 0..<4 where !button(says("Show on map", "Arată pe hartă")).isHittable { app.swipeUp() }
        button(says("Show on map", "Arată pe hartă")).tap()
        sleep(3)
        el("takeMeTop").tap()
        guard el("previewChoose").waitForExistence(timeout: 10) else { return XCTFail("no question") }
        sleep(2)
        shot("61-preview-question")
        el("previewChoose").tap()
        guard el("previewDirections").waitForExistence(timeout: 10) else { return XCTFail("no picker") }
        sleep(3)
        // Campiglio's slopes come down from the north-west of this lift; anywhere else is a walk.
        let from = app.coordinate(withNormalizedOffset: campiglio ? CGVector(dx: 0.3, dy: 0.4) : CGVector(dx: 0.45, dy: 0.42))
        for to in campiglio ? [CGVector(dx: 0.6, dy: 0.55)]
            : sinaia ? [CGVector(dx: 0.65, dy: 0.56), CGVector(dx: 0.5, dy: 0.47)] // on red 18; south of the lift is a closed slope
            : [CGVector(dx: 0.6, dy: 0.25), CGVector(dx: 0.35, dy: 0.45), CGVector(dx: 0.45, dy: 0.3)] {
            from.press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: to), withVelocity: .slow, thenHoldForDuration: 0.3)
            sleep(3)
            if el("previewDirections").isEnabled { break }
        }
        shot("62-preview-start")
        guard el("previewDirections").isEnabled else { return XCTFail("no start near the slopes") }
        el("previewDirections").tap()
        guard el("previewTime").waitForExistence(timeout: 40) else { return XCTFail("no route") }
        sleep(4)
        shot("63-preview-route")
        XCTAssertTrue(el("previewClose").exists, "still the old card, without the X")
        el("previewShowSteps").tap()
        sleep(2)
        shot("64-preview-steps")
    }
}
