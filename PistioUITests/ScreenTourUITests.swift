import XCTest
import CoreLocation

/// A picture of every tab, main sheet, dialog and empty state, for the review every build passes before it is uploaded
/// (docs/design-system.md, "Screen tour"). `tools/screens/ios.sh` runs it on a small and a regular iPhone, in one
/// language picked at random, and lays the pictures out on one page per phone.
///
/// It also fails on what a machine can see: a text cut off (the truncation probe, see LongNamesUITests), a button wider
/// than the screen, and two buttons side by side with different heights (one of them wrapped).
///
/// One walk, like a person's: stops that need the same made-up people and days share one start of the app, and every
/// screen is photographed in every language asked for while it is open (TourSwitches changes the running app). A stop that fails
/// is reported and the next one goes on, from a new start if the app is stuck somewhere.
///
/// `TEST_RUNNER_TOUR_LANG=ro` (or `en,ro`) picks the languages (the first is the one the walk taps in),
/// `TEST_RUNNER_TOUR_SHOTS=<folder>` also writes the pictures to `<folder>-<language>`.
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
    /// What the app that's running now was started with, and where; nil when a stop leaves it unfit for another.
    private static var running: (switches: [String], place: CLLocation)?
    /// The language the app is in right now: another than [lang] only while a picture is taken in it.
    private static var speaking = lang
    /// The app's own texts, read from the repository: the tour taps buttons by what they say.
    private static let allTexts: [String: [String: Any]] = {
        let folder = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("shared/strings")
        var all: [String: [String: Any]] = [:]
        for l in langs {
            guard let data = try? Data(contentsOf: folder.appendingPathComponent("\(l).json")) else { continue }
            all[l] = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        }
        return all
    }()
    private static var texts: [String: Any] { allTexts[speaking] ?? [:] }

    var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = true // one run shows every problem, not just the first
    }

    // MARK: the tour

    func test01_first_open() {
        launch(signedIn: false)
        sleep(2)
        shot("sign-in")
    }

    /// A new skier's way in, from the sign-in screen itself (stop 15 starts after it): level, country, Done. Second in the
    /// tour, because nobody may have signed in on the phone yet. Two people in a row stopped on this screen on build 55,
    /// without ever using anything below its first page.
    func test01b_first_questions_after_sign_in() {
        launch(signedIn: false)
        let developer = app.buttons["Developer sign-in (test builds only)"]
        XCTAssertTrue(developer.waitForExistence(timeout: 20))
        developer.tap()
        let country = app.buttons["whereDoYouLive"], done = app.buttons["onboardingDone"]
        XCTAssertTrue(done.waitForExistence(timeout: 15))
        sleep(6) // the name is looked up for five seconds at most, and Done waits for it
        print("first questions: Done in sight before scrolling: \(done.isHittable), at \(done.frame), window \(app.frame)")
        shot("first-questions-signed-in")
        let levels = ["beginner", "advanced", "intermediate"].compactMap { Self.texts[$0] as? String }
        for level in levels {
            let b = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] %@", level)).firstMatch
            if b.exists, b.isHittable { b.tap(); b.tap() }
        }
        for _ in 0..<4 where !country.isHittable { pageDown() }
        country.tap()
        sleep(2)
        let before = done.frame.minY
        app.swipeDown(velocity: .fast) // the list of countries goes away without a choice
        sleep(2)
        pageDown()
        print("first questions: Done moved from \(before) to \(done.frame.minY)")
        for _ in 0..<5 where !done.isHittable { pageDown() }
        shot("first-questions-signed-in-end")
        XCTAssertTrue(done.isHittable, "Done can be reached")
        XCTAssertTrue(done.isEnabled, "Done can be pressed")
        done.tap()
        XCTAssertTrue(app.descendants(matching: .any)["mapLocate"].waitForExistence(timeout: 15), "past the first questions")
    }

    func test02_away_and_explore() {
        launch(at: Self.bucharest)
        _ = here(el("awayCard"), 20)
        shot("ski-away")
        guard tap(id: "exploreResorts") else { return }
        shot("explore-resorts")
        let row = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'exploreRow_'")).firstMatch
        guard here(row, 10) else { return XCTFail("no resort to open") }
        row.tap()
        sleep(3)
        shot("resort-page")
        app.swipeUp()
        shot("resort-page-below")
        app.swipeUp()
        shot("resort-page-end")
    }

    /// Before the stop that saves a day: afterwards the Logbook isn't empty any more.
    func test02b_logbook_empty() {
        launch(at: Self.bucharest)
        tab(2)
        sleep(1)
        shot("logbook-empty")
        if tap("importPastDays", required: false) {
            shot("import")
            close()
        }
    }

    /// Location never asked, then refused: "Turn on location" is the big button. The answer is forgotten at the end, so
    /// the next stop allows it as on a new phone.
    func test02c_location_off() {
        app = XCUIApplication()
        func forget() { app.terminate(); app.resetAuthorizationStatus(for: .location); Self.running = nil }
        forget()
        LocationForTests.done = true // not answered by launch()
        defer { forget(); LocationForTests.done = false }
        launch(at: Self.bucharest)
        guard here(el("findMe"), 20) else { return XCTFail("no button to turn location on") }
        shot("location-never-asked")
        // Refused while the card is open, at a text size where the new words need a line more than the old ones.
        launch(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryXXL"], at: Self.bucharest)
        guard here(el("findMe"), 20) else { return XCTFail("no button to turn location on") }
        el("findMe").tap()
        let refuse = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons
            .matching(NSPredicate(format: "label BEGINSWITH 'Don' OR label BEGINSWITH 'Nu '")).firstMatch
        guard refuse.waitForExistence(timeout: 10) else { return XCTFail("the phone didn't ask") }
        refuse.tap()
        sleep(1)
        shot("location-refused-bigger-text")
        launch(at: Self.bucharest)
        _ = here(el("awayCard"), 20)
        shot("location-refused")
        launch(Self.largest, at: Self.bucharest)
        _ = here(el("awayCard"), 20)
        shot("location-refused-largest-text")
        app.swipeUp()
        shot("location-refused-largest-text-below")
    }

    func test03_ski_screen_and_slope() {
        launch(Self.everyday)
        guard here(el("startButton"), 90) else { return XCTFail("START isn't there") }
        sleep(4)
        shot("ski-start")
        XCTAssertTrue(here(el("voiceButton"), 5), "the microphone isn't on the map")
        // Three friends in one place: one marker, and a tap says who.
        Self.turn("together")
        if here(el("friendsTogether"), 10) {
            sleep(2)
            shot("friends-together")
            el("friendsTogether").tap()
            if here(el("togetherFriend"), 5) { shot("friends-together-list"); close() } else { XCTFail("the friends in one place aren't listed") }
        } else { XCTFail("friends in one place don't share a marker") }
        Self.turn("apart")
        if tap(id: "conditionsLine") {
            shot("conditions")
            app.swipeUp()
            shot("conditions-below")
            // The resort's page as a sheet: no white bar above its dark header.
            for _ in 0..<4 {
                if tap("allConditionsForecastAndWebcams", required: false) { break } // a "where" would tap again on the page it opened
                app.swipeUp()
            }
            if here(el("resortClose"), 5) {
                sleep(1)
                shot("resort-page-sheet")
                app.swipeUp()
                shot("resort-page-sheet-below")
                _ = tap(id: "resortClose")
            } else { XCTFail("the resort's page didn't open"); close() }
        }
        guard tap(id: "topSearch") else { return }
        shot("search")
        let field = app.searchFields.firstMatch
        guard here(field, 5) else { return XCTFail("nothing to type in") }
        typeText(in: field, "Panorama")
        shot("search-typed")
        let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'Rastkogel'")).firstMatch
        guard here(row, 10) else { return XCTFail("the slope isn't found") }
        row.swipeLeft(velocity: .slow)
        shot("search-swiped", bothLanguages: false)
        if tap("notHere") {
            _ = here(el("fixUndo"), 5)
            shot("search-not-here")
            _ = tap(id: "fixUndo")
            sleep(1)
        }
        row.tap()
        shot("slope-page")
        app.swipeUp()
        guard tap("showOnMap") else { return }
        _ = here(el("takeMeTo"), 15)
        shot("slope-card")
        app.scrollViews.firstMatch.swipeUp()
        shot("slope-card-below")
        // One that isn't there and one that's missing, both only on this phone.
        for _ in 0..<5 where !el("somethingMissing").isHittable { pageDown(x: 0.06) }
        let spot = el("spotRow")
        if spot.exists {
            spot.swipeLeft(velocity: .slow)
            shot("not-here-swiped", bothLanguages: false)
            if tap(id: "notHere", required: false) || here(el("fixUndo"), 2) {
                sleep(1)
                shot("not-here-said")
            }
        } else { XCTFail("nothing at the bottom of the slope") }
        if tap(id: "somethingMissing") {
            _ = here(el("missingSend"), 5)
            shot("missing")
            if tap(id: "missingLift") { shot("missing-lift") }
            if tap(id: "missingSlope"), tap(id: "missingColour.INTERMEDIATE") { shot("missing-filled-in") }
            for _ in 0..<3 where !el("missingSend").isHittable { pageDown(x: 0.02) }
            _ = tap(id: "missingSend")
            sleep(1)
            shot("missing-added")
        }
        // Taken back, so the walks after this one have the whole map.
        for _ in 0..<2 where here(el("fixUndo"), 2) { _ = tap(id: "fixUndo", required: false); sleep(1) }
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
        if tap("reportAProblem") {
            shot("report-a-problem")
            guard tap(id: "closedForGood") else { return close() }
            shot("report-a-problem-closed-for-good")
            guard tap(id: "sendReport") else { return close() }
            sleep(1)
            shot("closed-for-good-sent")
            _ = tap("done")
            sleep(1)
            shot("slope-card-closed-for-good")
            closeCard()
            shot("map-without-the-closed-slope")
        }
    }

    func test04_recording_day() {
        launch(Self.everyday)
        guard here(el("startButton"), 90) else { return XCTFail("START isn't there") }
        sleep(3)
        el("startButton").tap()
        sleep(3)
        keepWhileUsing()
        sleep(3)
        shot("recording")
        XCTAssertTrue(here(el("voiceButton"), 5), "the microphone isn't on the map")
        if tap("report", required: false) {
            shot("live-report")
            app.swipeUp()
            shot("live-report-below")
            addAPlace()
            if el("somethingMissing").exists { close() } // it stopped half way
        }
        // On a short phone the drawer starts as a peek: half way up has the rest of the numbers and Finish.
        if !el("finishSkiDay").exists {
            _ = tap(id: "drawerHandle")
            shot("recording-half-way")
        }
        // Closed by a tap on an empty spot of the drawer, right under the question on every phone: near the top of the
        // screen is the search, and a tap that got through opened it.
        let grip = el("drawerHandle").frame
        guard tap("finishSkiDay") else { return }
        question("finish-question", dismiss: {
            self.app.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0)).withOffset(CGVector(dx: 0, dy: grip.midY + 45)).tap()
            sleep(1)
        }) { tap("finishSkiDay") }
        guard tap("finishAndSave") else { return }
        _ = here(el("bestRun"), 30)
        shot("logbook-day")
        if tap(id: "shareDay") {
            // Every style has its turn before one comes back.
            for i in 1...5 {
                let send = app.buttons["shareDaySend"]
                _ = send.waitForExistence(timeout: 10)
                expectation(for: NSPredicate(format: "enabled == true"), evaluatedWith: send)
                waitForExpectations(timeout: 30)
                shot("share-day-picture-\(i)", bothLanguages: false)
                if i < 5 { _ = tap(id: "shareDayAnother") }
            }
            if tap(id: "shareDaySend") { shareSheetStays("share-day", over: "shareEvent") }
            _ = tap(id: "shareDayClose")
        }
        for i in 1...3 {
            pageDown()
            shot("logbook-day-\(i)")
        }
        back()
        sleep(1)
        shot("logbook")
    }

    /// The first time they skied where the map has nothing: said once, before it's sent.
    func test04d_skied_off_the_map() {
        for size in [[], Self.largest] {
            launch(size)
            guard here(el("startButton"), 90) else { return XCTFail("START isn't there") }
            func ask() -> Bool {
                Self.turn("newslopes")
                return app.alerts.firstMatch.waitForExistence(timeout: 20)
            }
            guard ask() else { return XCTFail("the note isn't there") }
            question("skied-off-the-map" + (size.isEmpty ? "" : "-largest-text"), dismiss: { _ = self.tap("newSlopesDont") }, ask: ask)
            _ = tap("newSlopesDont")
        }
    }

    /// What Pistio's team can see: said once to whoever had an account before.
    func test04e_what_the_team_can_see() {
        for size in [[], Self.largest] {
            launch(size)
            guard here(el("startButton"), 90) else { return XCTFail("START isn't there") }
            func ask() -> Bool {
                Self.turn("staffaccess")
                return app.alerts.firstMatch.waitForExistence(timeout: 20)
            }
            func close() { app.alerts.buttons["OK"].firstMatch.tap() }
            guard ask() else { return XCTFail("the note isn't there") }
            question("what-the-team-can-see" + (size.isEmpty ? "" : "-largest-text"), dismiss: close, ask: ask)
            close()
        }
    }

    /// A day that started by itself: Undo in the drawer, closed and half way up, and its question.
    func test04b_day_started_by_itself() {
        startedByItself()
        XCTAssertTrue(el("startedByItself").exists, "Undo isn't in the drawer")
        shot("started-by-itself")
        _ = tap(id: "drawerHandle")
        shot("started-by-itself-next")
        guard tap(id: "undoAutoStart") else { return }
        question("undo-question", dismiss: { _ = self.tap("keepRecording") }) { tap(id: "undoAutoStart") }
        guard tap("dropIt") else { return }
        XCTAssertTrue(here(el("startButton"), 10), "the recording is still there")
    }

    func test04c_day_started_by_itself_largest_text() {
        startedByItself(Self.largest)
        shot("started-by-itself-largest-text")
        guard tap(id: "undoAutoStart") else { return }
        question("undo-question-largest-text", dismiss: { _ = self.tap("keepRecording") }) { tap(id: "undoAutoStart") }
        _ = tap("dropIt")
    }

    private func startedByItself(_ extra: [String] = []) {
        launch(["-demoDay", "YES", "-demoKeep", "YES", "-forceUndo", "YES"] + extra)
        guard here(el("startButton"), 90) else { return XCTFail("START isn't there") }
        sleep(3)
        el("startButton").tap()
        sleep(3)
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let keep = system.buttons.matching(NSPredicate(format: "label ==[c] 'Keep Only While Using'")).firstMatch
        if here(keep, 5) { keep.tap() }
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
            question("add-a-friend") { tap("addAFriend") }
            if tap("noFindThemOnPistio") {
                shot("find-a-friend")
                close()
            }
        }
        if tap("addAFriend"), tap("yesShakePhonesTogether") {
            shot("shake")
            // The other language swaps the button under it for a taller one: the shake screen stays.
            for other in Self.langs { speak(other); XCTAssertTrue(el("shakeClose").exists, "the shake screen went away (\(other))") }
            speak(Self.lang)
            if tap("tapInsteadOfShaking") { // the tour's phone isn't signed in to the server: "No connection", laid out like "Nobody found"
                _ = here(app.buttons.matching(NSPredicate(format: "label ==[c] %@", Self.texts["shakeAgain"] as? String ?? "")).firstMatch, 20)
                shot("shake-again")
            }
            if tap(id: "shakeClose") { XCTAssertTrue(el("shakeClose").waitForNonExistence(timeout: 5), "the shake screen didn't close") }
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
                question("remove-friend-question") { tap(id: "removeFriend") }
                dismissDialog()
            }
            if tap(id: "reportOrBlock", required: false) {
                question("report-or-block") { tap(id: "reportOrBlock") }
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
        for lang in Self.langs { // it asks by itself, once, at the start
            app.terminate()
            launch(["-fakeFriendRequests", "YES", "-fakeFriendScene", "friends"], lang: lang)
            sleep(3)
            picture("friend-requests", lang, checked: true)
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
        var betterVoice = false
        for i in 1...7 {
            pageDown()
            shot("settings-\(i)")
            if !betterVoice, tap("getABetterVoice", required: false) {
                betterVoice = true
                // The opened text is below the row: a quarter of a screen down.
                app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.65))
                    .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.4)),
                           withVelocity: .default, thenHoldForDuration: 0.5)
                shot("settings-better-voice")
            }
        }
        XCTAssertTrue(betterVoice, "Settings: \"Get a better voice\" never came on the screen")
        if tap("signOutTitle", required: false) {
            question("sign-out-question") { tap("signOutTitle") }
            dismissDialog()
        }
        if tap("deleteAccount", required: false) {
            question("delete-question", dismiss: { _ = self.tap("cancel") }) { tap("deleteAccount") }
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
        launch(["-demoClosed", "YES", "-demoNothingSaid", "YES", "-zoomTo", "47.165,11.805,4500", "-zoomAfter", "20"]) // what test03 took off the map would leave no way there
        guard here(el("startButton"), 90) else { return XCTFail("START isn't there") }
        sleep(25)
        shot("ski-closed-today")
        guard tap(id: "topSearch") else { return }
        let field = app.searchFields.firstMatch
        guard here(field, 5) else { return XCTFail("nothing to type in") }
        typeText(in: field, "Rastkogel")
        let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'Rastkogel'")).firstMatch
        guard here(row, 10) else { return XCTFail("the slope isn't found") }
        row.tap()
        app.swipeUp()
        guard tap("showOnMap"), tap(id: "takeMeTop") else { return }
        sleep(5)
        shot("ski-route")
        // A step that isn't there: the way is planned again without it, with Undo under the steps.
        // The steps start below the fold, under Go: a swipe there would press Go. Nor under the sheet's top bar, where OK
        // takes the swipe: the first step whole between the two.
        let steps = app.buttons.matching(identifier: "step")
        let top = app.navigationBars.firstMatch.frame.maxY
        func clear() -> XCUIElement? {
            let go = el("routeGo").frame.minY
            for i in 0..<steps.count {
                let s = steps.element(boundBy: i)
                if s.isHittable, s.frame.minY > top, s.frame.maxY < go { return s }
            }
            return nil
        }
        var found = clear()
        for _ in 0..<5 where found == nil { pageDown(); found = clear() }
        if let step = found {
            step.swipeLeft(velocity: .slow)
            shot("ski-route-step-swiped", bothLanguages: false)
            // The one the swipe opened: the other rows' hidden ones have no place to tap, and asking fails the test.
            let said = Self.texts["notHere"] as? String ?? ""
            let opened = app.buttons.matching(NSPredicate(format: "label ==[c] %@", said)).allElementsBoundByIndex
                .first { $0.frame.width > 0 && $0.frame.height > 0 && $0.frame.minX.isFinite && $0.frame.midX < app.frame.width }
            if let opened { opened.tap() } else { XCTFail("the swipe didn't open “\(said)”") }
            if opened != nil {
                sleep(3)
                shot("ski-route-without-it")
                for _ in 0..<5 where !(el("fixUndo").exists && el("fixUndo").isHittable) { pageDown() }
                shot("ski-route-without-it-undo")
                if el("fixUndo").exists { _ = tap(id: "fixUndo"); sleep(3) }
            }
        } else { XCTFail("no lift or slope in the steps") }
        close() // the steps' sheet, off the route
        sleep(3)
        shot("ski-route-map")
        // On the way: the next instruction, which must be whole on the smallest phone.
        guard tap("go") else { return }
        sleep(4)
        shot("ski-guiding")
    }

    /// Every colour ruled out, so no way there complies: the question, and the steps after a yes.
    func test17_go_there_anyway() {
        launch(["-prefGreen", "AVOID", "-prefBlue", "AVOID", "-prefRed", "AVOID", "-prefBlack", "AVOID"])
        guard here(el("startButton"), 90) else { return XCTFail("START isn't there") }
        sleep(4)
        func ask() -> Bool {
            guard tap(id: "topSearch") else { return false }
            let field = app.searchFields.firstMatch
            guard here(field, 5) else { XCTFail("nothing to type in"); return false }
            typeText(in: field, "Rastkogel")
            let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'Rastkogel'")).firstMatch
            guard here(row, 10) else { XCTFail("the slope isn't found"); return false }
            row.tap()
            app.swipeUp()
            guard tap("showOnMap"), tap(id: "takeMeTop") else { return false }
            sleep(2)
            return here(app.alerts.firstMatch, 10)
        }
        guard ask() else { return XCTFail("nobody asked") }
        question("go-there-anyway", dismiss: { _ = self.tap("dontGoThere"); sleep(1) }, ask: ask)
        guard tap("goThereAnyway") else { return }
        sleep(3)
        shot("go-there-anyway-route")
        XCTAssertTrue(el("routeGo").isHittable, "Go isn't on the screen")
    }

    /// A friend's meet-up (the card, guided there, who's coming) and mine, from the plan to everyone on their way.
    func test20_meet_up() {
        // It's always late morning here: after the lifts close the group has nowhere to meet, and the stop failed every evening.
        Self.running = nil
        defer { Self.running = nil }
        // On red 49, a few hundred metres from each friend: everyone has a few slopes and lifts to the meeting point, not a walk through the woods.
        launch(Self.everyday, at: CLLocation(latitude: 47.1653765, longitude: 11.8045527), env: ["TZ": Self.lateMorning])
        guard here(el("startButton"), 90) else { return XCTFail("START isn't there") }
        sleep(4)
        el("startButton").tap() // friends meet up during a ski day: theirs is running, with a morning behind it
        XCTAssertTrue(el("startButton").waitForNonExistence(timeout: 10), "the day didn't start")
        sleep(3)
        keepWhileUsing()
        sleep(3)
        Self.turn("meetup")
        guard here(el("meetUpOffer"), 10) else { return XCTFail("the friend's meet-up has no card") }
        sleep(1)
        shot("meet-up-offer")
        // The same in the group's chat, one tap from being guided there.
        tab(1)
        guard tap(id: "groupRow"), here(el("meetUpInChat"), 5) else { return XCTFail("the group's chat doesn't have the meet-up") }
        shot("meet-up-chat")
        XCTAssertTrue(el("meetUpInChat").label.contains(Self.texts["takeMeThere"] as? String ?? "?"), "no way there from the chat")
        el("back").tap()
        tab(0)
        guard tap("takeMeThere"), here(el("meetUpMenu"), 15) else { return XCTFail("nobody guides me there") }
        XCTAssertFalse(el("meetUpOffer").exists, "the card stayed after the answer")
        sleep(3)
        shot("meet-up-guided")
        guard tap("endRoute") else { return }
        sleep(2)
        shot("meet-up-not-guided")
        guard tap(id: "meetUpMenu"), tap("cantMakeIt") else { return }
        XCTAssertTrue(el("meetUpMenu").waitForNonExistence(timeout: 5), "I said no and it's still there")

        tab(1)
        guard tap(id: "meetUp"), tap("planMeetUp"), tap(id: "meetUpOption") else { return }
        sleep(3)
        shot("meet-up-plan")
        guard tap("guideEveryoneThere"), here(el("meetUpMenu"), 15) else { return XCTFail("mine didn't start") }
        sleep(3)
        shot("meet-up-mine")
        tab(1)
        guard tap(id: "meetUp") else { return }
        sleep(3)
        shot("meet-up-who")
        pageDown()
        shot("meet-up-who-below")
        guard tap("endMeetUp") else { return }
        question("meet-up-end") { tap("endMeetUp") }
        dismissDialog()
        close()
    }

    /// Opening hours, where they show: a lift's card and a resort's page, at the normal and the largest text.
    func test12_opening_hours() {
        for (size, name) in [([], ""), (Self.largest, "-largest-text")] {
            launch(size)
            _ = here(el("startButton"), 90)
            if tap(id: "topSearch") {
                let field = app.searchFields.firstMatch
                _ = here(field, 5)
                typeText(in: field, "Ahornbahn")
                let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'Ahornbahn'")).firstMatch
                // At the largest text a row is ~3 lines tall and its lower half runs under the floating search bar: tap its top.
                if here(row, 10) { row.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.15)).tap() } else { XCTFail("the lift isn't found") }
                sleep(1)
                if tap("showOnMap") {
                    XCTAssertTrue(here(el("liftHours"), 15), "no hours on the lift's card")
                    shot("lift-card\(name)")
                    app.scrollViews.firstMatch.swipeUp()
                    shot("lift-card-below\(name)")
                }
            }
            launch(size, at: Self.bucharest)
            if tap(id: "exploreResorts") {
                let sinaia = el("exploreRow_ska-249b71bbd0")
                if !name.isEmpty { _ = here(sinaia, 5); shot("explore-resorts\(name)") }
                // Clear of the search bar floating over the list's end: a tap on a row behind it goes to the bar.
                for _ in 0..<8 where !(sinaia.exists && sinaia.isHittable && sinaia.frame.midY < app.frame.height * 0.75) { pageDown() }
                if sinaia.exists { sinaia.tap() } else { XCTFail("Sinaia isn't in the list") }
                XCTAssertTrue(here(el("openSlopeMap"), 10), "Sinaia's page didn't open")
                XCTAssertTrue(here(el("resortHours"), 10), "no hours on the resort's page")
                shot("resort-page-hours\(name)")
            }
        }
    }

    /// What the resort says is open: a lift's and a slope's card, and the resort's page with its list, also at the largest text.
    func test18_live_status() {
        for (size, name) in [([], ""), (Self.largest, "-largest-text")] {
            launch(size + ["-demoBoard", "YES"])
            _ = here(el("startButton"), 90)
            if name.isEmpty { sleep(5); shot("ski-live-status") }
            for (word, slug) in [("Ahornbahn", "lift"), ("Rastkogel", "slope")] {
                guard tap(id: "topSearch") else { continue }
                let field = app.searchFields.firstMatch
                _ = here(field, 5)
                typeText(in: field, word)
                let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] %@", word)).firstMatch
                if here(row, 10) { row.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.15)).tap() } else { XCTFail("\(word) isn't found") }
                sleep(1)
                shot("\(slug)-details-live-status\(name)")
                guard tap("showOnMap") else { continue }
                XCTAssertTrue(here(el("boardLine"), 15), "nothing about \(word) being open")
                if !name.isEmpty { for _ in 0..<3 where !el("boardLine").isHittable { pageDown(x: 0.06) } } // below the first part of the card there
                shot("\(slug)-card-live-status\(name)")
                for _ in 0..<4 where !el("wayClose").isHittable { pageUp(x: 0.06) } // the X goes up with the card
                _ = tap(id: "wayClose")
            }
            guard tap(id: "conditionsLine") else { continue }
            for _ in 0..<8 {
                if tap("allConditionsForecastAndWebcams", required: false) { break }
                pageDown(x: 0.06)
            }
            guard here(el("resortClose"), 5) else { XCTFail("the resort's page didn't open"); continue }
            for _ in 0..<4 where !el("boardList").isHittable { pageDown(x: 0.06) }
            guard tap(id: "boardList") else { continue }
            shot("resort-page-live-status\(name)")
            pageDown(); shot("resort-page-live-status-below\(name)")
            // Everything on the page leads somewhere: the hours to every lift's, a count to its part of the list, a line to its card on the map.
            for _ in 0..<8 where !el("resortHours").isHittable { pageUp(x: 0.06) }
            guard tap(id: "resortHours") else { continue }
            shot("resort-page-every-lifts-hours\(name)")
            _ = tap(id: "resortHours")
            for _ in 0..<4 where !el("slopeCount").isHittable { pageUp(x: 0.06) }
            guard tap(id: "slopeCount") else { continue }
            sleep(1)
            shot("resort-page-slopes-from-count\(name)")
            // Under the heading: above it is still the last lift, and nobody knows whether that one runs.
            let lines = app.buttons.matching(identifier: "wayLine").allElementsBoundByIndex
            guard let line = lines.first(where: { $0.frame.minY > app.frame.height * 0.18 && $0.isHittable }) else { XCTFail("no slope to tap"); continue }
            line.tap()
            XCTAssertTrue(here(el("boardLine"), 15), "a tapped slope doesn't open its card")
            XCTAssertFalse(el("resortClose").exists, "the page is still there")
            shot("card-from-resort-page\(name)")
        }
    }

    /// From home, on the page of a resort whose map isn't open: a tapped line opens that map, then the lift's card on it.
    func test18c_resort_page_from_afar() {
        launch(["-demoBoard", "YES", "-exploreArea", "Mayrhofen Hippach"], at: Self.bucharest)
        guard here(el("exploringBar"), 120) || here(el("exploreCard"), 5) else { return XCTFail("Mayrhofen didn't open") }
        sleep(3)
        guard tap(id: "mapLocate"), here(el("exploreResorts"), 30) else { return XCTFail("not back home") }
        guard tap(id: "exploreResorts") else { return }
        let row = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'exploreRow_' AND label CONTAINS[c] 'Mayrhofen'")).firstMatch
        if !here(row, 5) {
            let field = app.searchFields.firstMatch
            guard here(field, 5) else { return XCTFail("nothing to type in") }
            typeText(in: field, "Mayrhofen")
        }
        guard here(row, 10) else { return XCTFail("Mayrhofen isn't found") }
        row.tap()
        sleep(2)
        for _ in 0..<6 where !el("liftCount").isHittable { pageDown(x: 0.06) }
        guard tap(id: "liftCount") else { return }
        sleep(1)
        guard let line = app.buttons.matching(identifier: "wayLine").allElementsBoundByIndex.first(where: { $0.frame.minY > app.frame.height * 0.18 && $0.isHittable }) else { return XCTFail("no lift to tap") }
        line.tap()
        XCTAssertTrue(here(el("boardLine"), 60), "a lift tapped from afar doesn't open its card")
        XCTAssertFalse(el("liftCount").exists, "the page is still there")
        shot("card-from-afar-page")
    }

    /// The shake screen at the largest text: it scrolls, and its way out stays.
    func test05b_shake_largest_text() {
        launch(Self.everyday + Self.largest)
        tab(1)
        guard tap("addAFriend"), tap("yesShakePhonesTogether") else { return }
        shot("shake-largest-text")
        pageDown()
        shot("shake-largest-text-below")
        if tap(id: "shakeClose") { XCTAssertTrue(el("shakeClose").waitForNonExistence(timeout: 5), "the shake screen didn't close") }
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
        for i in 1...5 { pageDown(); shot("event-largest-text-\(i)") } // down to the rows at its end
        for _ in 0..<8 where !el("back").isHittable { app.swipeDown(velocity: .fast) }
        _ = tap(id: "back") // an event's page has no tab bar
        tab(4)
        guard tap("settings") else { return }
        var betterVoice = false
        for i in 1...9 {
            pageDown()
            shot("settings-largest-text-\(i)")
            if !betterVoice, tap("getABetterVoice", required: false) {
                betterVoice = true
                shot("settings-better-voice-largest-text")
            }
        }
    }

    /// The slope card at the largest text, from the search. On its own: Settings is a sheet over the tabs, and its Done is far up.
    func test11b_slope_card_largest_text() {
        launch(Self.largest)
        tab(0)
        if tap("report", required: false) {
            shot("live-report-largest-text")
            for i in 1...2 { pageDown(); shot("live-report-largest-text-\(i)") }
            for _ in 0..<3 { app.swipeDown(velocity: .fast) }
            close()
        }
        guard tap(id: "topSearch") else { return }
        let field = app.searchFields.firstMatch
        guard here(field, 5) else { return XCTFail("nothing to type in") }
        typeText(in: field, "Rastkogel")
        let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'Rastkogel'")).firstMatch
        guard here(row, 10) else { return XCTFail("the slope isn't found") }
        row.tap()
        guard tap("showOnMap") else { return }
        shot("slope-card-largest-text")
        for i in 1...8 { pageDown(x: 0.06); shot("slope-card-largest-text-\(i)") } // beside the buttons: a slow drag on one sent a report
        guard tap("reportAProblem") else { return }
        sleep(1)
        shot("report-a-problem-largest-text")
        // Its middle has to be above "Send report", which floats over the list's end.
        for _ in 0..<4 where !el("closedForGood").isHittable || el("closedForGood").frame.midY > el("sendReport").frame.minY - 10 { pageDown() }
        if tap(id: "closedForGood") {
            shot("report-a-problem-closed-for-good-largest-text")
            if tap(id: "sendReport") {
                sleep(1)
                shot("closed-for-good-sent-largest-text")
                // The slope card under the page has an Undo too: the one a finger can reach.
                let undo = app.descendants(matching: .any).matching(identifier: "closedForGood.undo")
                func reachable() -> XCUIElement? { undo.allElementsBoundByIndex.first { $0.isHittable } }
                for _ in 0..<4 where reachable() == nil { pageDown() }
                if let b = reachable() { b.tap() } else { XCTFail("Undo can't be reached") }
                sleep(1)
            }
        }
        close()
        // A report just sent: the thanks with Undo, and my report's card with Remove.
        let snow = el("slopeReport.GREAT_SNOW")
        for _ in 0..<20 where !snow.isHittable { app.scrollViews.firstMatch.swipeDown(velocity: .slow) }
        if tap(id: "slopeReport.GREAT_SNOW") {
            sleep(1)
            for i in 1...4 { pageDown(x: 0.06); shot("slope-card-reported-largest-text-\(i)") }
        }
        closeCard()
    }

    /// Toilets nearby and the resort's page at the largest text.
    func test11c_nearby_and_resort_largest_text() {
        launch(Self.largest)
        tab(0)
        // Big text can push Toilets off the right edge of the sliding row of chips.
        let says = Self.texts["toilets"] as? String ?? ""
        let chip = app.buttons.matching(NSPredicate(format: "label ==[c] %@", says)).firstMatch
        // Half off the edge counts as tappable, but the tap didn't open the list: slide until all of it shows.
        for _ in 0..<4 where here(chip, 5) && chip.frame.maxX > app.frame.width {
            let width = app.frame.width, row = chip.frame.midY / app.frame.height
            let by = min((chip.frame.maxX - width + 24) / width, 0.6) // 24: the first points of a drag don't slide
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: row))
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.8 - by, dy: row)),
                       withVelocity: .default, thenHoldForDuration: 0.5)
            sleep(1)
        }
        if tap("toilets") {
            let title = Self.texts["nearestToilets"] as? String ?? ""
            guard here(app.staticTexts[title].firstMatch, 10) else { return XCTFail("the list of toilets didn't open") }
            shot("toilets-nearby-largest-text")
            for i in 1...2 { pageDown(x: 0.08); shot("toilets-nearby-largest-text-\(i)") }
            for _ in 0..<4 where !(el("somethingMissing").exists && el("somethingMissing").isHittable) { pageDown(x: 0.08) }
            if tap(id: "somethingMissing") {
                sleep(2)
                shot("add-a-place-largest-text")
                for i in 1...3 { pageDown(x: 0.04); shot("add-a-place-largest-text-\(i)") }
                close()
            }
        }
        launch(Self.largest, at: Self.bucharest)
        guard tap(id: "exploreResorts") else { return }
        let row = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'exploreRow_'")).firstMatch
        guard here(row, 10) else { return XCTFail("no resort to open") }
        row.tap()
        sleep(2)
        shot("resort-page-largest-text")
        back()
        XCTAssertTrue(here(row, 5), "back to the list")
    }

    /// A route previewed from home (issue 227): a closed lift's card, the question, the pin, too far, the route and its steps.
    func test19_route_preview() {
        // The first start of all answers the location question, on a card that goes away as soon as a resort opens.
        if !LocationForTests.done { launch(at: Self.bucharest) }
        for (size, name) in [([], ""), (Self.largest, "-largest-text")] {
            launch(size + ["-demoBoard", "YES", "-exploreArea", "Mayrhofen Hippach"], at: Self.bucharest)
            guard here(el("exploringBar"), 120) || here(el("exploreCard"), 5) else { return XCTFail("Mayrhofen didn't open") }
            sleep(6)
            guard tap(id: "topSearch") else { return }
            let field = app.searchFields.firstMatch
            guard here(field, 5) else { return XCTFail("nothing to type in") }
            typeText(in: field, "Knorren")
            let row = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] 'Knorren'")).firstMatch
            guard here(row, 10) else { return XCTFail("the lift isn't found") }
            row.tap()
            sleep(1)
            guard tap("showOnMap") else { return }
            sleep(2)
            shot("card-from-afar\(name)")
            guard tap(id: "takeMeTop"), here(el("previewChoose"), 10) else { return XCTFail("no question") }
            sleep(2)
            XCTAssertEqual(el("previewIgnoreClosed").value as? String, "1", "closures are ignored by default")
            shot("preview-question\(name)")
            if name.isEmpty { XCTAssertFalse(app.descendants(matching: .any)["previewWordsScroll"].exists, "the words are cut: the question") }
            // The X: back to the card; asked again from there.
            guard tap(id: "previewClose"), here(el("takeMeTop"), 10) else { return XCTFail("the X didn't go back to the card") }
            guard tap(id: "takeMeTop"), tap(id: "previewChoose"), here(el("previewDirections"), 10) else { return XCTFail("no picker") }
            sleep(3)
            XCTAssertFalse(el("previewDirections").isEnabled, "nothing is chosen yet")
            shot("preview-pick\(name)")
            _ = tap(id: "previewArrows")
            // Far out in the valley, then out by the X and in again.
            for _ in 0..<4 { _ = tap(id: "previewZoomOut"); sleep(1) }
            let tooFar = Self.texts["previewTooFar"] as? String
            for _ in 0..<6 where el("previewHint").label != tooFar {
                // Between the arrows and the zoom buttons, under the hint.
                let y = (el("previewHint").frame.maxY + 30) / app.frame.height
                app.coordinate(withNormalizedOffset: CGVector(dx: 0.52, dy: y)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: y)))
                sleep(2)
            }
            XCTAssertEqual(el("previewHint").label, tooFar, "still near the slopes")
            XCTAssertFalse(el("previewDirections").isEnabled, "a start, far from the slopes")
            shot("preview-too-far\(name)")
            if name.isEmpty { XCTAssertFalse(app.descendants(matching: .any)["previewWordsScroll"].exists, "the words are cut: too far") }
            guard tap(id: "previewClose"), here(el("takeMeTop"), 10) else { return XCTFail("the X didn't go back to the card") }
            guard tap(id: "takeMeTop"), tap(id: "previewChoose"), here(el("previewDirections"), 10) else { return XCTFail("no picker the second time") }
            sleep(3)
            _ = tap(id: "previewArrows")
            // The map under the pin, by hand; then by the buttons if that spot is no good.
            let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.45, dy: 0.42))
            from.press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.6, dy: 0.25)), withVelocity: .slow, thenHoldForDuration: 0.3)
            sleep(3)
            for way in ["previewDown", "previewRight", "previewDown", "previewLeft", "previewLeft", "previewUp"] where !el("previewDirections").isEnabled {
                for _ in 0..<2 { _ = tap(id: way); sleep(2) }
            }
            XCTAssertTrue(el("previewDirections").isEnabled, "no start near the slopes")
            shot("preview-start\(name)")
            guard tap(id: "previewDirections"), here(el("previewTime"), 40) else { return XCTFail("no route") }
            sleep(3)
            shot("preview-route\(name)")
            if name.isEmpty { XCTAssertFalse(app.descendants(matching: .any)["previewWordsScroll"].exists, "the words are cut: the route") }
            XCTAssertFalse(el("guidanceBanner").exists, "nothing guides them")
            if tap(id: "previewShowSteps") {
                sleep(1)
                shot("preview-steps\(name)")
                // Reading on leaves the map where it was.
                let close = el("previewStepsClose")
                let top = close.frame.minY
                app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.9)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.65)))
                sleep(1)
                XCTAssertEqual(close.frame.minY, top, accuracy: 3, "scrolling the steps moved the sheet")
                shot("preview-steps-scrolled\(name)")
                _ = tap(id: "previewStepsClose")
                sleep(1)
            }
            // Without the closed lift.
            el("previewIgnoreClosed").switches.firstMatch.exists ? el("previewIgnoreClosed").switches.firstMatch.tap() : el("previewIgnoreClosed").tap()
            sleep(4)
            shot("preview-closures-count\(name)")
            if name.isEmpty { XCTAssertFalse(app.descendants(matching: .any)["previewWordsScroll"].exists, "the words are cut: without closed lifts") }
            guard tap(id: "previewClose") else { return }
            XCTAssertTrue(here(el("exploreCard"), 10), "the X didn't go back to the resort")
        }
    }

    /// Town names on the map of a big ski area: all of it on screen, closer, and one village (where they're gone).
    func test16_town_names_on_the_map() {
        for (id, slug, search) in [("ska-68b126bc31", "les-3-vallees", "Trois"), ("ska-b66cd0bd82", "val-thorens", "Val Thorens")] {
            Self.running = nil // from the start: the area before is still open on the Ski tab
            launch(at: Self.bucharest)
            guard tap(id: "exploreResorts") else { return }
            let field = app.searchFields.firstMatch
            guard field.waitForExistence(timeout: 10) else { return XCTFail("no search in Explore") }
            typeText(in: field, search)
            guard tap(id: "exploreRow_\(id)"), tap(id: "openSlopeMap") else { continue }
            _ = el("exploringBar").waitForExistence(timeout: 60)
            sleep(15) // a big area's map, fetched for the first time
            shot("towns-\(slug)", checked: false)
            let map = app.maps.firstMatch
            for i in 1...4 {
                map.pinch(withScale: 2, velocity: 2)
                sleep(4)
                shot("towns-\(slug)-closer-\(i)", checked: false)
            }
        }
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
        if tap(id: "eventFriends") {
            sleep(1)
            shot("event-friends-going")
            _ = tap("done")
        }
        guard tap(id: "event_group") else { return }
        shot("event-sent")
        for _ in 0..<2 { app.swipeDown(velocity: .fast) }
        _ = tap(id: "back") // an event's page has no tab bar
        // One I'm going to, with messages from its organizer.
        if tap(id: "eventRow") {
            shot("event-going")
            for _ in 0..<2 { pageDown() }
            shot("event-going-below")
            let away = { self.app.coordinate(withNormalizedOffset: CGVector(dx: 0.1, dy: 0.1)).tap() }
            if tap(id: "message_more") {
                question("event-message-menu", dismiss: away) { tap(id: "message_more") }
                away()
            }
            for _ in 0..<3 { app.swipeDown(velocity: .fast) }
            _ = tap(id: "back")
        }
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
        if tap(id: "sportSnowboard") { shot("first-questions-snowboard") }
        if tap(id: "sportSki") { shot("first-questions-skis") }
        pageDown()
        shot("first-questions-below")
        if tap(id: "slopeColours") { pageDown(); shot("first-questions-colours") }
        // Twice on Done: the second tap must not press "Explore resorts", which appears under it.
        let done = app.buttons["onboardingDone"]
        XCTAssertTrue(done.waitForExistence(timeout: 10))
        done.doubleTap()
        XCTAssertTrue(app.descendants(matching: .any)["mapLocate"].waitForExistence(timeout: 15))
        sleep(1)
        XCTAssertTrue(app.descendants(matching: .any)["mapLocate"].isHittable, "nothing opened over the map")
        shot("first-questions-done-twice")
        launch(["-onboarding", "YES"] + Self.largest)
        sleep(2)
        shot("first-questions-largest-text")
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
        _ = here(el("dayCompare"), 30)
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

    /// A day that starts asks for the location "also when you're not using the app": answered, or it covers the picture.
    private func keepWhileUsing() {
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let keep = system.buttons.matching(NSPredicate(format: "label ==[c] 'Keep Only While Using'")).firstMatch
        if here(keep, 5) { keep.tap() }
    }

    /// The time zone where it's eleven-something now.
    private static var lateMorning: String {
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(identifier: "UTC")!
        let ahead = 11 - utc.component(.hour, from: Date())
        return "Etc/GMT" + (ahead > 0 ? "-\(ahead)" : "+\(-ahead)") // these names count the other way round
    }

    private func launch(_ extra: [String] = [], at place: CLLocation = LongNamesUITests.mayrhofen, signedIn: Bool = true, name: String = "Tester",
                        lang: String = ScreenTourUITests.lang, env: [String: String] = [:]) {
        app = XCUIApplication()
        if let r = Self.running, r.switches == extra, r.place == place, signedIn, app.state == .runningForeground, home(start: extra.contains("-demoDay")) { return }
        Self.running = signedIn && lang == Self.lang && (extra.isEmpty || extra.contains("-demoDay")) ? (extra, place) : nil
        Self.speaking = Self.lang
        XCUIDevice.shared.location = XCUILocation(location: place)
        let me = signedIn ? ["-devSignIn", "YES", "-nameConfirmed", "YES", "-displayName", name] : ["-AppleLanguages", "(\(lang))"]
        app.launchArguments = me + ["-splashSeconds", "0.1", "-discardDay", "YES", "-messageRulesAgreed", "YES",
                                    "-truncationProbe", "YES", "-tourLang", lang] + extra
        app.launchEnvironment = env
        app.launch()
        if extra.contains("-demoGroup") { tab(0) } // the made-up group opens on Friends
        if signedIn { LocationForTests.allow(app) }
    }

    /// Back to the Ski tab from wherever the stop before ended; false when it can't be done, or a day is still running.
    private func home(start: Bool) -> Bool {
        let ski = app.tab(0)
        for _ in 0..<4 where !(ski.exists && ski.isHittable) {
            back()
            if !(ski.exists && ski.isHittable) { close() }
        }
        guard ski.exists, ski.isHittable else { return false }
        // Pages opened inside a tab would still be there: tapping the tab that's open goes back to its first page.
        for i in [1, 3, 4, 0] {
            let t = app.tab(i)
            t.tap()
            t.tap()
        }
        return !start || here(el("startButton"), 5)
    }

    /// The app in [lang] from now on, with that language's look.
    private func speak(_ lang: String) {
        Self.speaking = lang
        Self.turn(lang)
        usleep(500_000)
    }

    /// Changes the running app (TourSwitches).
    private static func turn(_ which: String) {
        CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(),
                                             CFNotificationName("app.pistio.tour.\(which)" as CFString), nil, nil, true)
    }

    private func el(_ id: String) -> XCUIElement { app.descendants(matching: .any)[id].firstMatch }

    private func tab(_ i: Int) {
        let t = app.tab(i)
        if here(t, 30) { t.tap() } else { XCTFail("no tab bar") }
    }

    /// From the report sheet: a restaurant the map doesn't have, where they stand; then taken back.
    private func addAPlace() {
        guard tap(id: "somethingMissing") else { return }
        guard here(el("place.RESTAURANT"), 10) else { return XCTFail("the form didn't open") }
        sleep(2) // where they stand
        shot("add-a-place")
        guard tap(id: "place.TOILETS") else { return }
        shot("add-a-place-toilets")
        guard tap(id: "place.RESTAURANT"), tap(id: "placeToilets.SLOPE_LEVEL") else { return }
        typeText(in: el("placeName"), "Rifugio Panoramico al Sole")
        shot("add-a-place-filled-in")
        app.typeText("\n") // Done
        sleep(1)
        XCTAssertFalse(app.keyboards.firstMatch.exists, "Done leaves the keyboard over the button")
        guard tap(id: "placeSend") else { return }
        guard here(el("placeAdded"), 10) else { return XCTFail("nothing says it was added") }
        sleep(1)
        shot("add-a-place-added")
        // Right there again: the map has it now.
        guard tap(id: "somethingMissing"), tap(id: "place.BAR") else { return }
        XCTAssertTrue(here(el("placeKnown"), 5), "it can be added twice")
        shot("add-a-place-already-there")
        close()
        close() // the report sheet
        sleep(1)
        // Its own card: Undo is there too.
        Self.turn("ownplace")
        guard here(el("fixUndo"), 10) else { return XCTFail("its card didn't open") }
        sleep(1)
        shot("a-place-of-mine")
        _ = tap(id: "fixUndo")
        sleep(1)
        Self.turn("ownplace")
        XCTAssertFalse(here(el("fixUndo"), 3), "Undo didn't take it back")
    }

    /// Types once the keyboard is up. On a slow machine the first tap can land before the page is ready for it.
    private func typeText(in field: XCUIElement, _ text: String) {
        for _ in 0..<3 {
            field.tap()
            // The keyboard can be up while the field isn't the one it types in.
            if app.keyboards.firstMatch.waitForExistence(timeout: 5), field.value(forKey: "hasKeyboardFocus") as? Bool == true { break }
        }
        field.typeText(text)
    }

    /// There within [seconds]? `waitForExistence` waits a whole second before its first look, and a tour asks hundreds of times.
    private func here(_ e: XCUIElement, _ seconds: Double) -> Bool {
        let until = Date(timeIntervalSinceNow: seconds)
        while !e.exists {
            if Date() > until { return false }
            usleep(200_000)
        }
        return true
    }

    /// On screen, where a finger can reach it. A question that's still opening (or closing) has buttons without a place
    /// yet, and asking whether one can be tapped then fails the test outright: wait until it has one.
    private func canTap(_ e: XCUIElement) -> Bool {
        guard e.exists else { return false }
        for _ in 0..<20 {
            let f = e.frame
            if !f.isEmpty, !f.minX.isInfinite { return e.isHittable }
            usleep(200_000)
            if !e.exists { return false }
        }
        return false
    }

    private func press(_ e: XCUIElement, _ what: String, required: Bool) -> Bool {
        _ = here(e, required ? 5 : 2)
        var can = canTap(e)
        for _ in 0..<12 where !can {
            pageDown()
            can = canTap(e)
        }
        guard can else {
            if required {
                XCTFail("“\(what)” can't be tapped")
                shot("missing-\(what)", bothLanguages: false)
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

    private func pageDown(x: CGFloat = 0.5) {
        app.coordinate(withNormalizedOffset: CGVector(dx: x, dy: 0.75))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: x, dy: 0.25)),
                   withVelocity: .default, thenHoldForDuration: 0.5) // held at the end: half a screen, no fling (on a slow machine 0.2 s threw Settings to its end)
    }

    private func pageUp(x: CGFloat = 0.5) {
        app.coordinate(withNormalizedOffset: CGVector(dx: x, dy: 0.4))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: x, dy: 0.8)),
                   withVelocity: .default, thenHoldForDuration: 0.5)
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
    /// Never by a button's words: in Romanian the card's "Undo" says the same as "Cancel".
    private func closeCard() {
        let x = el("wayClose")
        for y in [0.09, 0.14, 0.52] where x.exists && !x.isHittable {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: y))
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.98)))
            sleep(1)
        }
        if x.exists && x.isHittable {
            x.tap()
            sleep(1)
        }
    }

    // MARK: looking

    private var count = 0

    private func shot(_ screen: String, checked: Bool = true, bothLanguages: Bool = true) {
        usleep(400_000) // layout settles
        picture(screen, Self.lang, checked: checked)
        for other in Self.langs.dropFirst() where bothLanguages {
            speak(other)
            picture(screen, other, checked: checked)
        }
        if bothLanguages, Self.langs.count > 1 { speak(Self.lang) }
        count += 1
    }

    /// An open question keeps the language it was asked in: it's closed and asked again in each, and left open.
    private func question(_ screen: String, dismiss: (() -> Void)? = nil, ask: () -> Bool) {
        let away = dismiss ?? dismissDialog
        usleep(400_000)
        picture(screen, Self.lang, checked: true)
        for other in Self.langs.dropFirst() {
            away()
            speak(other)
            if ask() {
                usleep(400_000)
                picture(screen, other, checked: true)
                away()
            }
        }
        if Self.langs.count > 1 {
            speak(Self.lang)
            _ = ask()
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
            // Without a place or a size (0, 0, 0, 0) it isn't on the screen: a leftover of the page under a sheet, with no words.
            let seen = e.frame != .zero && window.contains(CGPoint(x: e.frame.midX, y: e.frame.midY))
            if seen, (e.value as? String)?.contains("TRUNCATED") == true { XCTFail("\(screen): cut off: “\(e.label)” (\(e.identifier), \(e.elementType.rawValue), at \(e.frame.integral))") }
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

extension XCUIApplication {
    /// The tab at place [i]: the app's own icons on a short phone (`TabStrip`), iOS's tab bar on the others.
    func tab(_ i: Int) -> XCUIElement {
        let screen = UIScreen.main.bounds
        return max(screen.height, screen.width) < 700 ? buttons["tab.\(i)"] : tabBars.buttons.element(boundBy: i)
    }
}
