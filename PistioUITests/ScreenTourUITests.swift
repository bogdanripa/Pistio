import XCTest
import CoreLocation

/// A picture of every tab, main sheet, dialog and empty state, for the review every build passes before it is uploaded
/// (docs/design-system.md, "Screen tour"). `tools/screens/ios.sh` runs it on a small and a regular iPhone, in both
/// languages, and lays the pictures out on one page per phone and language.
///
/// It also fails on what a machine can see: a text cut off (the truncation probe, see LongNamesUITests), a button wider
/// than the screen, and two buttons side by side with different heights (one of them wrapped).
///
/// One walk, like a person's: stops that need the same made-up people and days share one start of the app, and every
/// screen is photographed in both languages while it is open (TourSwitches changes the running app). A stop that fails
/// is reported and the next one goes on, from a new start if the app is stuck somewhere.
///
/// `TEST_RUNNER_TOUR_LANG=en,ro` picks the languages (the first is the one the walk taps in), `TEST_RUNNER_TOUR_DARK=ro`
/// photographs that one in dark mode, `TEST_RUNNER_TOUR_SHOTS=<folder>` also writes the pictures to `<folder>-<language>`.
final class ScreenTourUITests: XCTestCase {
    private static let bucharest = CLLocation(latitude: 44.4268, longitude: 26.1025)
    private static let env = ProcessInfo.processInfo.environment
    private static let langs = (env["TOUR_LANG"] ?? "en").components(separatedBy: ",")
    private static let lang = langs[0]
    /// Made-up people, days and events that don't get in each other's way: the stops with these share one start.
    private static let everyday = ["-demoGroup", "YES", "-demoFriendsSkiing", "YES", "-demoDay", "YES", "-demoKeep", "YES",
                                   "-demoPace", "YES", "-demoBadge", "YES", "-demoEvents", "list"]
    private static let largest = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
    private static let everydayLargest = everyday + ["-demoMine", "YES"] + largest
    /// What the app that's running now was started with.
    private static var running: [String]?
    /// The app's own texts, read from the repository: the tour taps buttons by what they say.
    private static let texts: [String: Any] = {
        let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("shared/strings/\(lang).json")
        guard let data = try? Data(contentsOf: file) else { return [:] }
        return (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
    }()

    var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = true // one run shows every problem, not just the first
    }

    /// The stops that share a start come one after the other.
    override class var defaultTestSuite: XCTestSuite {
        let suite = XCTestSuite(name: String(describing: self))
        func group(_ t: XCTest) -> Int {
            func among(_ stops: [String]) -> Bool { stops.contains { t.name.contains(" \($0)") } }
            return among(["test03_", "test04_", "test05_", "test09", "test14_events"]) ? 0 : among(["test11_", "test13_"]) ? 1 : 2
        }
        let tests = super.defaultTestSuite.tests
        for n in 0...2 { tests.filter { group($0) == n }.forEach(suite.addTest) }
        return suite
    }

    // MARK: the tour

    func test01_first_open() {
        launch(signedIn: false)
        sleep(2)
        shot("sign-in")
    }

    func test02_away_and_explore() {
        launch(at: Self.bucharest)
        _ = el("awayCard").waitForExistence(timeout: 20)
        shot("ski-away")
        guard tap(id: "exploreResorts") else { return }
        shot("explore-resorts")
        let row = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'exploreRow_'")).firstMatch
        guard row.waitForExistence(timeout: 10) else { return XCTFail("no resort to open") }
        row.tap()
        sleep(3)
        shot("resort-page")
        app.swipeUp()
        shot("resort-page-below")
        app.swipeUp()
        shot("resort-page-end")
    }

    func test03_ski_screen_and_slope() {
        launch(Self.everyday)
        guard el("startButton").waitForExistence(timeout: 90) else { return XCTFail("START isn't there") }
        sleep(4)
        shot("ski-start")
        XCTAssertTrue(el("voiceButton").waitForExistence(timeout: 5), "the microphone isn't on the map")
        if tap(id: "conditionsLine") {
            shot("conditions")
            app.swipeUp()
            shot("conditions-below")
            close()
        }
        guard tap(id: "topSearch") else { return }
        shot("search")
        let field = app.searchFields.firstMatch
        guard field.waitForExistence(timeout: 5) else { return XCTFail("nothing to type in") }
        field.tap()
        field.typeText("Panorama")
        shot("search-typed")
        let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'Rastkogel'")).firstMatch
        guard row.waitForExistence(timeout: 10) else { return XCTFail("the slope isn't found") }
        row.tap()
        shot("slope-page")
        app.swipeUp()
        guard tap("showOnMap") else { return }
        _ = el("takeMeTo").waitForExistence(timeout: 15)
        shot("slope-card")
        app.scrollViews.firstMatch.swipeUp()
        shot("slope-card-below")
        app.scrollViews.firstMatch.swipeUp()
        shot("slope-card-end")
        for (key, name) in [("nicknameIt", "nickname"), ("fixTheMap", "fix-the-map")] where tap(key, required: false) {
            shot(name)
            guard name == "nickname" else { close(); continue }
            // Save one and open it again: now it's listed, to change or remove.
            el("nickname").tap()
            app.typeText("N1")
            guard tap("save"), tap("nicknameIt") else { continue }
            shot("nickname-saved")
            if tap(id: "removeNickname") { shot("nickname-removed") }
            close()
        }
        // Said on the phone only: this account has no server. The card stays, the slope leaves the map and the search.
        for _ in 0..<4 where !el("closedForGood.closed").isHittable { app.scrollViews.firstMatch.swipeDown(velocity: .slow) }
        if tap(id: "closedForGood.closed") {
            sleep(1)
            shot("slope-card-closed-for-good")
            closeCard()
            shot("map-without-the-closed-slope")
        }
    }

    func test04_recording_day() {
        launch(Self.everyday)
        guard el("startButton").waitForExistence(timeout: 90) else { return XCTFail("START isn't there") }
        sleep(3)
        el("startButton").tap()
        sleep(3)
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard") // "also when you're not using the app?"
        let keep = system.buttons.matching(NSPredicate(format: "label ==[c] 'Keep Only While Using'")).firstMatch
        if keep.waitForExistence(timeout: 5) { keep.tap() }
        sleep(3)
        shot("recording")
        XCTAssertTrue(el("voiceButton").waitForExistence(timeout: 5), "the microphone isn't on the map")
        if tap("report", required: false) {
            shot("live-report")
            app.swipeUp()
            shot("live-report-below")
            close()
        }
        // On a short phone the drawer starts as a peek: half way up has the rest of the numbers and Finish.
        if !el("finishSkiDay").exists {
            _ = tap(id: "drawerHandle")
            shot("recording-half-way")
        }
        guard tap("finishSkiDay") else { return }
        shot("finish-question")
        guard tap("finishAndSave") else { return }
        _ = el("bestRun").waitForExistence(timeout: 30)
        shot("logbook-day")
        for i in 1...3 {
            pageDown()
            shot("logbook-day-\(i)")
        }
        back()
        sleep(1)
        shot("logbook")
    }

    /// A day that started by itself: Undo in the drawer, closed and half way up, and its question.
    func test04b_day_started_by_itself() {
        startedByItself()
        XCTAssertTrue(el("startedByItself").exists, "Undo isn't in the drawer")
        shot("started-by-itself")
        _ = tap(id: "drawerHandle")
        shot("started-by-itself-next")
        guard tap(id: "undoAutoStart") else { return }
        shot("undo-question")
        guard tap("dropIt") else { return }
        XCTAssertTrue(el("startButton").waitForExistence(timeout: 10), "the recording is still there")
    }

    func test04c_day_started_by_itself_largest_text() {
        startedByItself(Self.largest)
        shot("started-by-itself-largest-text")
        guard tap(id: "undoAutoStart") else { return }
        shot("undo-question-largest-text")
        _ = tap("dropIt")
    }

    private func startedByItself(_ extra: [String] = []) {
        launch(["-demoDay", "YES", "-demoKeep", "YES", "-forceUndo", "YES"] + extra)
        guard el("startButton").waitForExistence(timeout: 90) else { return XCTFail("START isn't there") }
        sleep(3)
        el("startButton").tap()
        sleep(3)
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let keep = system.buttons.matching(NSPredicate(format: "label ==[c] 'Keep Only While Using'")).firstMatch
        if keep.waitForExistence(timeout: 5) { keep.tap() }
        sleep(3)
    }

    func test05_friends() {
        launch(Self.everyday)
        tab(1)
        sleep(3)
        shot("friends")
        let meetUp = el("meetUp").frame.height
        XCTAssertTrue((47...56).contains(meetUp), "“Meet up” is \(meetUp) pt high")
        pageDown()
        shot("friends-below")
        pageDown()
        shot("friends-end")
        app.swipeDown(velocity: .fast)
        if tap("addAFriend") {
            shot("add-a-friend")
            if tap("noFindThemOnPistio") {
                shot("find-a-friend")
                close()
            }
        }
        Self.turn("moving")
        if tap("addAFriend"), tap("noSendALink") {
            shareSheetStays("share-friend-link", over: "addAFriend")
        }
        Self.turn("still")
        if tap(id: "meetUp") {
            shot("meet-up")
            app.swipeUp()
            shot("meet-up-below")
            close()
        }
        if tap("aNewGroup") {
            shot("new-group")
            close()
        }
        if tap(id: "friendRow") {
            shot("friend-card")
            app.scrollViews.firstMatch.swipeUp()
            shot("friend-card-below")
            if tap(id: "removeFriend") {
                shot("remove-friend-question")
                dismissDialog()
            }
            if tap(id: "reportOrBlock", required: false) {
                shot("report-or-block")
                dismissDialog()
            }
            close()
        }
        app.swipeDown(velocity: .fast)
        guard tap(id: "groupRow") else { return }
        shot("group-chat")
        guard tap(id: "groupMembers") else { return }
        shot("group-members")
        pageDown()
        shot("group-members-below")
    }

    func test06_friends_with_long_names() {
        launch(["-demoGroup", "YES", "-longNames", "YES"], name: LongNamesUITests.longMe)
        tab(1)
        sleep(3)
        shot("friends-long-names")
        if tap(id: "groupRow") { shot("group-chat-long-names") }
    }

    func test07_no_friends_and_requests() {
        launch(["-forceFriendNudge", "YES"])
        tab(1)
        sleep(2)
        shot("friends-empty")
        app.terminate()
        launch(["-fakeFriendRequests", "YES", "-fakeFriendScene", "friends"])
        sleep(3)
        shot("friend-requests")
    }

    func test08_logbook_empty() {
        launch(at: Self.bucharest)
        tab(2)
        sleep(1)
        shot("logbook-empty")
        if tap("importPastDays", required: false) {
            shot("import")
            close()
        }
    }

    func test09_more_and_settings() {
        launch(Self.everyday)
        tab(4)
        sleep(1)
        shot("more")
        if tap("notifications") {
            shot("notifications")
            app.swipeUp()
            shot("notifications-below")
            back()
        }
        if tap("improveTheMap") {
            shot("improve-the-map")
            app.swipeUp()
            shot("improve-the-map-below")
            close()
        }
        if tap("reportAProblem") {
            shot("report-a-problem")
            close()
        }
        guard tap("settings") else { return }
        shot("settings")
        for i in 1...7 {
            pageDown()
            shot("settings-\(i)")
        }
        if tap("signOutTitle", required: false) {
            shot("sign-out-question")
            dismissDialog()
        }
        if tap("deleteAccount", required: false) {
            shot("delete-question")
            _ = tap("cancel", required: false)
        }
    }

    /// Both share buttons of the Founding Skier card, with an earned badge.
    func test09b_founding_skier_share() {
        launch(Self.everyday)
        // Moving like on a skier's phone: the sheet that closed by itself did so while it slid in.
        Self.turn("moving")
        defer { Self.turn("still") }
        tab(4)
        sleep(1)
        guard tap("settings"), tap("inviteFriends") else { return }
        shareSheetStays("share-invite", over: "inviteFriends")
        guard tap("shareMyBadge") else { return }
        shareSheetStays("share-badge", over: "shareMyBadge")
    }

    func test10_offline() {
        launch(["-forceOffline", "YES"])
        sleep(8)
        shot("ski-offline")
        tab(1)
        sleep(1)
        shot("friends-offline")
    }

    /// Dotted: the slopes and lifts that are closed today, and nothing else. A route's lifts and walks are whole lines.
    func test14_closed_today() {
        launch(["-demoClosed", "YES", "-zoomTo", "47.165,11.805,4500", "-zoomAfter", "20"])
        guard el("startButton").waitForExistence(timeout: 90) else { return XCTFail("START isn't there") }
        sleep(25)
        shot("ski-closed-today")
        guard tap(id: "topSearch") else { return }
        let field = app.searchFields.firstMatch
        guard field.waitForExistence(timeout: 5) else { return XCTFail("nothing to type in") }
        field.tap()
        field.typeText("Rastkogel") // not the Panoramaabfahrt: test03 says that one is closed for good, and it leaves the search
        let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'Rastkogel'")).firstMatch
        guard row.waitForExistence(timeout: 10) else { return XCTFail("the slope isn't found") }
        row.tap()
        app.swipeUp()
        guard tap("showOnMap"), tap(id: "takeMeTop") else { return }
        sleep(5)
        shot("ski-route")
        close() // the steps' sheet, off the route
        sleep(3)
        shot("ski-route-map")
    }

    /// Opening hours, where they show: a lift's card and a resort's page, at the normal and the largest text.
    func test12_opening_hours() {
        for (size, name) in [([], ""), (Self.largest, "-largest-text")] {
            launch(size)
            _ = el("startButton").waitForExistence(timeout: 90)
            if tap(id: "topSearch") {
                let field = app.searchFields.firstMatch
                _ = field.waitForExistence(timeout: 5)
                field.tap()
                field.typeText("Ahornbahn")
                let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'Ahornbahn'")).firstMatch
                if row.waitForExistence(timeout: 10) { row.tap() } else { XCTFail("the lift isn't found") }
                sleep(1)
                if tap("showOnMap") {
                    XCTAssertTrue(el("liftHours").waitForExistence(timeout: 15), "no hours on the lift's card")
                    shot("lift-card\(name)")
                    app.scrollViews.firstMatch.swipeUp()
                    shot("lift-card-below\(name)")
                }
            }
            launch(size, at: Self.bucharest)
            if tap(id: "exploreResorts") {
                let sinaia = el("exploreRow_ska-249b71bbd0")
                if !name.isEmpty { _ = sinaia.waitForExistence(timeout: 5); shot("explore-resorts\(name)") }
                // Clear of the search bar floating over the list's end: a tap on a row behind it goes to the bar.
                for _ in 0..<8 where !(sinaia.exists && sinaia.isHittable && sinaia.frame.midY < app.frame.height * 0.75) { pageDown() }
                if sinaia.exists { sinaia.tap() } else { XCTFail("Sinaia isn't in the list") }
                XCTAssertTrue(el("openSlopeMap").waitForExistence(timeout: 10), "Sinaia's page didn't open")
                XCTAssertTrue(el("resortHours").waitForExistence(timeout: 10), "no hours on the resort's page")
                shot("resort-page-hours\(name)")
            }
        }
    }

    /// The tabs at the largest text.
    func test11_largest_text() {
        launch(Self.everydayLargest)
        for (i, name) in ["ski", "friends", "logbook", "events", "more"].enumerated() {
            tab(i)
            sleep(2)
            shot("\(name)-largest-text")
        }
        tab(3)
        pageDown()
        shot("events-largest-text-below")
        app.swipeDown(velocity: .fast)
        guard tap(id: "nextEvent") else { return }
        shot("event-largest-text")
        for i in 1...2 { pageDown(); shot("event-largest-text-\(i)") }
        for _ in 0..<4 where !el("back").isHittable { app.swipeDown(velocity: .fast) }
        _ = tap(id: "back") // an event's page has no tab bar
        tab(4)
        guard tap("settings") else { return }
        for i in 1...9 {
            pageDown()
            shot("settings-largest-text-\(i)")
        }
        // The slope card, from the search.
        tab(0)
        guard tap(id: "topSearch") else { return }
        let field = app.searchFields.firstMatch
        guard field.waitForExistence(timeout: 5) else { return XCTFail("nothing to type in") }
        field.tap()
        field.typeText("Rastkogel")
        let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'Rastkogel'")).firstMatch
        guard row.waitForExistence(timeout: 10) else { return XCTFail("the slope isn't found") }
        row.tap()
        guard tap("showOnMap") else { return }
        shot("slope-card-largest-text")
        guard tap(id: "closedForGood.closed") else { return }
        sleep(1)
        shot("slope-card-closed-for-good-largest-text")
        _ = tap(id: "closedForGood.undo")
        closeCard()
    }

    func test14_events() {
        launch(Self.everyday)
        tab(3)
        sleep(2)
        shot("events")
        for i in 1...2 { pageDown(); shot("events-\(i)") }
        for _ in 0..<3 { app.swipeDown(velocity: .fast) }
        // "Yes / Another country" when something says where I live, else "Choose your country".
        if tap(el("yesILiveThere").exists ? "anotherCountry" : "chooseCountry") {
            sleep(1)
            shot("country-picker")
            _ = tap("cancel")
        }
        for _ in 0..<3 { app.swipeDown(velocity: .fast) }
        guard tap(id: "nextEvent") else { return }
        shot("event")
        pageDown()
        shot("event-below")
        for _ in 0..<2 { app.swipeDown(velocity: .fast) }
        guard tap(id: "event_group") else { return }
        shot("event-sent")
        for _ in 0..<2 { app.swipeDown(velocity: .fast) }
        _ = tap(id: "back") // an event's page has no tab bar
        tab(1)
        sleep(2)
        if tap(id: "groupRow") { shot("group-chat-with-event") }
    }

    func test15_no_events_and_first_questions() {
        for scene in ["none", "loading", "failed"] {
            launch(["-demoEvents", scene], at: Self.bucharest)
            tab(3)
            sleep(1)
            shot("events-\(scene)")
            app.terminate()
        }
        launch(["-onboarding", "YES"])
        sleep(2)
        shot("first-questions")
        pageDown()
        shot("first-questions-below")
    }

    func test12_my_messages() {
        myMessages(["-demoGroup", "YES", "-demoMine", "YES"], "")
    }

    func test13_my_messages_largest_text() {
        myMessages(Self.everydayLargest, "-largest-text")
    }

    /// The checkmarks: a friend's chat and a group's, both ending with messages of mine (sent, delivered, read, waiting).
    private func myMessages(_ switches: [String], _ suffix: String) {
        launch(switches)
        tab(1)
        sleep(3)
        if tap(id: "friendRow") { // Ana, the first by name
            shot("my-messages-friend\(suffix)")
            app.scrollViews.firstMatch.swipeUp()
            shot("my-messages-friend-below\(suffix)")
            close()
        }
        app.swipeDown(velocity: .fast)
        guard tap(id: "groupRow") else { return }
        shot("my-messages-group\(suffix)")
        app.swipeDown()
        shot("my-messages-group-above\(suffix)")
    }

    /// The webcams on a resort's page, a camera's page, and a page that doesn't open.
    func test14_webcams() {
        launch(["-demoBriefing", "YES"])
        _ = el("dayCompare").waitForExistence(timeout: 30)
        for (id, name) in [("webcam_tour", "webcam-page"), ("webcam_tour-offline", "webcam-offline")] {
            guard tap(id: id) else { return }
            if name == "webcam-page" { shot("webcam-loading", checked: false) }
            sleep(12)
            shot(name, checked: false) // the page's own buttons are the site's business
            close()
            shot("webcams")
        }
    }

    // MARK: getting around

    private func launch(_ extra: [String] = [], at place: CLLocation = LongNamesUITests.mayrhofen, signedIn: Bool = true, name: String = "Tester") {
        app = XCUIApplication()
        let shared = extra == Self.everyday || extra == Self.everydayLargest
        if shared, Self.running == extra, app.state == .runningForeground, home() { return }
        Self.running = shared ? extra : nil
        XCUIDevice.shared.location = XCUILocation(location: place)
        let me = signedIn ? ["-devSignIn", "YES", "-nameConfirmed", "YES", "-displayName", name] : ["-AppleLanguages", "(\(Self.lang))"]
        app.launchArguments = me + ["-splashSeconds", "0.1", "-discardDay", "YES", "-messageRulesAgreed", "YES",
                                    "-truncationProbe", "YES", "-tourLang", Self.lang] + extra
        app.launch()
        if shared { tab(0) } // the made-up group opens on Friends
        if signedIn { LocationForTests.allow(app) }
    }

    /// Back to the Ski tab from wherever the stop before ended; false when it can't be done, or a day is still running.
    private func home() -> Bool {
        let ski = app.tabBars.buttons.element(boundBy: 0)
        for _ in 0..<4 where !(ski.exists && ski.isHittable) {
            back()
            if !(ski.exists && ski.isHittable) { close() }
        }
        guard ski.exists, ski.isHittable else { return false }
        // Pages opened inside a tab would still be there: tapping the tab that's open goes back to its first page.
        for i in [1, 3, 4, 0] {
            let t = app.tabBars.buttons.element(boundBy: i)
            t.tap()
            t.tap()
        }
        return el("startButton").waitForExistence(timeout: 5)
    }

    /// Changes the running app (TourSwitches).
    private static func turn(_ which: String) {
        CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(),
                                             CFNotificationName("app.pistio.tour.\(which)" as CFString), nil, nil, true)
    }

    private func el(_ id: String) -> XCUIElement { app.descendants(matching: .any)[id].firstMatch }

    private func tab(_ i: Int) {
        let t = app.tabBars.buttons.element(boundBy: i)
        if t.waitForExistence(timeout: 30) { t.tap() } else { XCTFail("no tab bar") }
    }

    private func press(_ e: XCUIElement, _ what: String, required: Bool) -> Bool {
        // A question that's still opening (or closing) has buttons without a place on screen yet, and asking whether one
        // can be tapped then fails the test outright: wait until it has one.
        if e.waitForExistence(timeout: 5) {
            let until = Date(timeIntervalSinceNow: 5)
            while e.exists, e.frame.isEmpty || e.frame.minX.isInfinite, Date() < until { usleep(200_000) }
        }
        if !e.exists || !e.isHittable {
            for _ in 0..<12 where !(e.exists && e.isHittable) { pageDown() }
        }
        guard e.exists, e.isHittable else {
            if required {
                XCTFail("“\(what)” can't be tapped")
                shot("missing-\(what)")
            }
            return false
        }
        e.tap()
        return true
    }

    /// Taps the button that says the text [key]; false (and a failure when [required]) if there's none.
    private func tap(_ key: String, required: Bool = true) -> Bool {
        guard let says = Self.texts[key] as? String else {
            XCTFail("no text “\(key)”")
            return false
        }
        return press(app.buttons.matching(NSPredicate(format: "label ==[c] %@", says)).firstMatch, key, required: required)
    }

    private func tap(id: String, required: Bool = true) -> Bool { press(el(id), id, required: required) }

    private func pageDown() {
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.75))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25)),
                   withVelocity: .slow, thenHoldForDuration: 0.5) // held at the end: half a screen, no fling (on a slow machine 0.2 s threw Settings to its end)
    }

    private func back() {
        let own = app.buttons["back"].firstMatch
        if own.exists && own.isHittable { own.tap(); return }
        let bar = app.navigationBars.buttons.firstMatch
        if bar.exists && bar.isHittable { bar.tap() }
    }

    /// The share sheet opens and is still there a few seconds later (it once closed by itself), then goes away.
    private func shareSheetStays(_ screen: String, over key: String) {
        sleep(4)
        shot(screen, bothLanguages: false) // the phone's own sheet, in the phone's language
        let says = Self.texts[key] as? String ?? ""
        let under = app.buttons.matching(NSPredicate(format: "label ==[c] %@", says)).firstMatch
        XCTAssertFalse(under.exists && under.isHittable, "\(screen): the share sheet closed by itself")
        // Away again: its own Close, a tap above it, a drag down. Which one works depends on the phone.
        let ways: [() -> Void] = [
            { let x = self.app.buttons["Close"].firstMatch; if x.exists && x.isHittable { x.tap() } },
            { self.app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.08)).tap() },
            { self.app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.52))
                .press(forDuration: 0.05, thenDragTo: self.app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.98))) },
        ]
        for close in ways where !(under.exists && under.isHittable) {
            close()
            sleep(2)
        }
        if !(under.exists && under.isHittable) { shot("\(screen)-still-open") }
    }

    /// A tap beside a question closes it.
    private func dismissDialog() {
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.07)).tap()
        sleep(1)
    }

    /// Closes the sheet on top: its own button, or a drag from its top edge.
    private func close() {
        for key in ["done", "cancel", "close"] {
            guard let says = Self.texts[key] as? String else { continue }
            let b = app.buttons.matching(NSPredicate(format: "label ==[c] %@", says)).firstMatch
            if b.exists && b.isHittable {
                b.tap()
                sleep(1)
                return
            }
        }
        for y in [0.09, 0.14, 0.52] {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: y))
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.98)))
            sleep(1)
        }
    }

    /// Closes the slope card from anywhere in it: scrolled down its button is off screen, and a drag only makes it half as tall.
    private func closeCard() {
        close()
        let x = el("wayClose")
        if x.exists && x.isHittable {
            x.tap()
            sleep(1)
        }
    }

    // MARK: looking

    private var count = 0

    private func shot(_ screen: String, checked: Bool = true, bothLanguages: Bool = true) {
        usleep(700_000) // layout settles
        picture(screen, Self.lang, checked: checked)
        for other in Self.langs.dropFirst() where bothLanguages {
            let dark = other == Self.env["TOUR_DARK"]
            Self.turn(other)
            if dark { Self.turn("dark") }
            usleep(700_000)
            picture(screen, other, checked: checked)
            Self.turn(Self.lang)
            if dark { Self.turn("light") }
            usleep(300_000)
        }
        count += 1
    }

    private func picture(_ screen: String, _ lang: String, checked: Bool) {
        let picture = app.screenshot()
        let kept = XCTAttachment(screenshot: picture)
        kept.name = "\(screen)-\(lang)"
        kept.lifetime = .keepAlways
        add(kept)
        if let folder = Self.env["TOUR_SHOTS"].map({ "\($0)-\(lang)" }) {
            let test = name.components(separatedBy: " test").last?.prefix(2) ?? "00"
            let file = "\(test)-\(String(format: "%02d", count))-\(screen).png"
            try? FileManager.default.createDirectory(atPath: folder, withIntermediateDirectories: true)
            try? picture.pngRepresentation.write(to: URL(fileURLWithPath: folder).appendingPathComponent(file))
        }
        if checked { check("\(screen) (\(lang))") }
    }

    private func check(_ screen: String) {
        guard let root = try? app.snapshot() else { return }
        let window = root.frame
        var buttons: [(says: String, frame: CGRect)] = []
        func walk(_ e: XCUIElementSnapshot) {
            let seen = window.contains(CGPoint(x: e.frame.midX, y: e.frame.midY))
            if seen, (e.value as? String)?.contains("TRUNCATED") == true { XCTFail("\(screen): cut off: “\(e.label)”") }
            // (A comma: a whole row read as one, with its picture and lines, not a button with a label.)
            if seen, e.elementType == .button, !e.label.isEmpty, !e.label.contains(", ") { buttons.append((e.label, e.frame)) }
            e.children.forEach(walk)
        }
        walk(root)
        for b in buttons where b.frame.width > window.width + 1 { XCTFail("\(screen): “\(b.says)” is wider than the screen") }
        // Side by side, words in both, one taller than the other: a label wrapped.
        for (i, a) in buttons.enumerated() {
            for b in buttons.dropFirst(i + 1) {
                let level = abs(a.frame.midY - b.frame.midY) < 12 || abs(a.frame.minY - b.frame.minY) < 2
                let gap = max(a.frame.minX, b.frame.minX) - min(a.frame.maxX, b.frame.maxX)
                let low = min(a.frame.height, b.frame.height), high = max(a.frame.height, b.frame.height)
                guard level, gap >= 0, gap <= 24, low >= 40, min(a.frame.width, b.frame.width) >= 80, high - low > 2 else { continue }
                XCTFail("\(screen): “\(a.says)” and “\(b.says)” have different heights (\(Int(a.frame.height)) and \(Int(b.frame.height)))")
            }
        }
    }
}
