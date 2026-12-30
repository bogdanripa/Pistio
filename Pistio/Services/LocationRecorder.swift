import Foundation
import CoreLocation
import CoreMotion
import UserNotifications
import Observation
import Shared
import UIKit

/// Background GPS recording. Keeps working without reception (GPS needs no network) and
/// saves in-progress points to disk so a crash or force-quit doesn't lose the day.
@MainActor
@Observable
final class LocationRecorder: NSObject {
    private(set) var authorization: CLAuthorizationStatus = .notDetermined
    private(set) var isRecording = false
    private(set) var lastPoint: TrackPoint?
    private(set) var points: [TrackPoint] = []
    /// Live statistics for the current recording (refreshed every few fixes).
    private(set) var liveStats = SkiDayStats.empty
    /// What the skier is doing now (see LiveActivityDetector); nil until there's enough data ("Starting…").
    private(set) var liveState: ActivityKind?
    /// Hysteresis for [liveState]: a new state holds ~50 s before it's shown, except boarding a lift and getting off at
    /// its top (see LiveStateHold). Its `raw` is the detector's own last state, passed back as `previous`.
    @ObservationIgnored private var stateHold = PistioCore.shared.liveStateHold()
    /// The one live mode every surface shows (drawer, Lock Screen, watch), from [liveState] and the pause (see LiveStatus).
    var liveMode: LiveMode { LiveStatus.shared.mode(activity: liveState, pause: pauseReason) }
    /// [liveMode] as an activity: stopped while it isn't known or the recording is paused (friends' map, the watch).
    var currentActivity: ActivityKind { liveMode.activity }
    /// Paused by hand (.manual) or after standing still (.auto, see AutoPause): low-power location, no track.
    private(set) var pauseReason: PauseReason?
    var isPaused: Bool { pauseReason != nil }
    @ObservationIgnored private let autoPause = AutoPause()
    @ObservationIgnored private var autoPauseMap: String?
    /// The ski area map, for matching a climb to a lift line.
    @ObservationIgnored var currentMap: () -> ResortMap? = { nil }
    /// Today's skiing / lift stretches (track on the map) and runs (the drawer's list), refreshed with the stats.
    private(set) var liveSegments: [ActivitySegment] = []
    private(set) var liveRuns: [RunSummary] = []
    /// Today's runs and lift rides, oldest first (the drawer's "Today" list, see DayTimeline).
    private(set) var liveTimeline: [TimelineItem] = []
    /// This recording started from a made-up demo morning: never shared, never saved.
    private(set) var isDemo = false
    /// Barometric altitude, which iOS anchors with GPS (iPhone 12 and later); nil elsewhere, where GPS altitude stands.
    private(set) var altitude: Double?
    @ObservationIgnored private let altimeter = CMAltimeter()
    @ObservationIgnored private var altimeterOn = false

    var onLocation: ((TrackPoint) -> Void)?
    /// The finished day, and the file that holds its track until the Logbook has it.
    var onFinishDay: ((SkiDay, URL) -> Void)?
    /// Recording started (false) or resumed from the checkpoint after the app was killed or relaunched (true).
    var onStart: ((_ resumed: Bool) -> Void)?
    /// Recording stopped, whether or not the day was long enough to keep.
    var onStop: (() -> Void)?
    /// The live state or the pause changed (also between fixes, on the clock): the Lock Screen and the watch follow.
    var onStateChange: (() -> Void)?
    /// Every 15 s while a day records, paused or not: the Lock Screen is told that it still does.
    var onTick: (() -> Void)?

    @ObservationIgnored private let manager = CLLocationManager()
    @ObservationIgnored private var lastStatsUpdate = Date.distantPast
    @ObservationIgnored private var lastCheckpoint = Date.distantPast
    @ObservationIgnored private var analysing = false
    @ObservationIgnored private let recording = RecordingFile(LocationRecorder.checkpointURL)
    @ObservationIgnored private let quality = TrackQuality()
    /// Ticks while recording: standing still sends no fixes, yet auto-pause and the live state must move on.
    @ObservationIgnored private var clock: Timer?
    /// Keeps a recording alive in the background, and lets iOS resume it after relaunching the app (iOS 17).
    @ObservationIgnored private var backgroundSession: CLBackgroundActivitySession?
    /// Continuous location updates are on (the map's GPS, or a day's). For the background check: off unless recording.
    @ObservationIgnored private(set) var updating = false
    private func startGPS() { updating = true; manager.startUpdatingLocation() }
    private func stopGPS() { updating = false; manager.stopUpdatingLocation() }
    /// Restored from the checkpoint at launch; `resume()` picks it up.
    @ObservationIgnored private(set) var restoredFromCheckpoint = false
    /// On screen (scene active). Off screen and not recording, no continuous location at all.
    @ObservationIgnored private var appActive = true
    #if DEBUG || PISTIO_REPLAY
    /// Developer replay (tools/replay): a recorded day stands in for the GPS; the real fixes are ignored.
    @ObservationIgnored private var replay: LiveReplay?
    @ObservationIgnored private var replayTimer: Timer?
    @ObservationIgnored private var replayPending = false
    #endif

    private static var checkpointURL: URL {
        FileStore.directory("recording").appendingPathComponent("in-progress.json")
    }

    /// A finished day's track, kept until the Logbook has it: the phone can die, or the app be ended, in between.
    private static var unfiledDir: URL { FileStore.directory("unfiled") }

    /// Days that were finished but never reached the Logbook, with the file to delete once they do.
    func unfiledDays() -> [(file: URL, points: [TrackPoint])] {
        let files = (try? FileManager.default.contentsOfDirectory(at: Self.unfiledDir, includingPropertiesForKeys: nil)) ?? []
        return files.compactMap { f in
            FileStore.read(f) { try PistioJson.shared.decodePoints(s: $0) }.map { (f, $0) }
        }
    }

    override init() {
        super.init()
        manager.stopMonitoringVisits()
        manager.delegate = self
        manager.activityType = .otherNavigation
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.distanceFilter = 3
        manager.pausesLocationUpdatesAutomatically = false
        authorization = manager.authorizationStatus
        // A recording interrupted by the app being killed (or relaunched by iOS): the same day goes on.
        let saved = recording.resume()
        if !saved.isEmpty {
            points = saved
            lastPoint = saved.last
            isRecording = true
            restoredFromCheckpoint = true
        } else if recording.begunLately {
            isRecording = true
            restoredFromCheckpoint = true
        }
        // iOS keeps this one across launches and updates until the app stops it (older builds left it on, with its
        // location arrow): only a day that's recording may have it, see [beginBackgroundUpdates].
        if !isRecording { manager.stopMonitoringSignificantLocationChanges() }
        #if DEBUG || PISTIO_REPLAY
        startReplayIfAsked()
        #endif
    }

    #if DEBUG || PISTIO_REPLAY
    /// `-replayTrack <.csv|.skiz> [-replayFrom <fixture epoch>] [-replayWallStart <epoch>] [-replaySpeed 1] [-replayAutoStart YES]`:
    /// the fixture's fixes arrive once a second as if from GPS (altitude, speed and accuracy kept), and START loads its
    /// morning so far. See tools/replay/README.md.
    private func startReplayIfAsked() {
        let d = UserDefaults.standard
        guard let path = d.string(forKey: "replayTrack") else { return }
        // A replay starts the day afresh: a recording left over from an earlier replay is dropped, not resumed.
        if restoredFromCheckpoint {
            points = []; lastPoint = nil; isRecording = false; restoredFromCheckpoint = false
            recording.remove()
        }
        // Parsed off the main thread: a whole day is thousands of fixes, and launch shouldn't wait for them.
        Task.detached(priority: .userInitiated) { [weak self] in
            guard let data = FileManager.default.contents(atPath: path) else { return }
            let points = LiveReplay.companion.parse(name: path, data: IosInterop.shared.bytes(data: data))
            await self?.beginReplay(points)
        }
        // Real fixes stay out from the start.
        replayPending = true
    }

    private func beginReplay(_ points: [TrackPoint]) {
        guard let first = points.first else { replayPending = false; return }
        let d = UserDefaults.standard
        let now = Date().epoch
        let from = d.double(forKey: "replayFrom") > 0 ? d.double(forKey: "replayFrom") : first.time
        let wall = d.double(forKey: "replayWallStart") > 0 ? d.double(forKey: "replayWallStart") : now
        let speed = d.double(forKey: "replaySpeed") > 0 ? d.double(forKey: "replaySpeed") : 1
        replay = LiveReplay(points: points, from: from, wallStart: wall, speed: speed, now: now)
        QuickMessages.shared.replayClockShiftS = from - wall
        print("replay: \(points.count) fixes at \(speed)x")
        var autoStart = d.bool(forKey: "replayAutoStart")
        replayTimer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self, let replay = self.replay else { return }
                // A tick after the replay is ready, once the app has wired the recorder up.
                if autoStart, !self.isRecording { autoStart = false; self.startRecording() }
                let fixes = replay.due(now: Date().epoch).map { p in
                    CLLocation(coordinate: CLLocationCoordinate2D(latitude: p.coordinate.latitude, longitude: p.coordinate.longitude),
                               altitude: p.altitude?.doubleValue ?? 0, horizontalAccuracy: p.horizontalAccuracy?.doubleValue ?? 5,
                               verticalAccuracy: p.altitude == nil ? -1 : 8, course: -1, speed: p.speed?.doubleValue ?? -1,
                               timestamp: Date(timeIntervalSince1970: p.time))
                }
                if !fixes.isEmpty { self.ingest(fixes, replayed: true) }
            }
        }
    }
    #endif

    /// Picks up the recording restored from the checkpoint: GPS straight away (the app may have been relaunched
    /// in the background, where no view appears to start it), then the day's stats and state from the saved track.
    func resume() {
        guard isRecording, restoredFromCheckpoint else { return }
        restoredFromCheckpoint = false
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.endedNotice])
        leaveAwayMode()
        beginBackgroundUpdates()
        startGPS()
        startAltimeter()
        startClock()
        onStart?(true)
        analyse(force: true)
    }

    /// Pistio may use location (while in use or always).
    var allowed: Bool { authorization == .authorizedWhenInUse || authorization == .authorizedAlways }
    @ObservationIgnored private var onAllowed: (() -> Void)?

    /// Someone tapped something that needs location: the system's question, or Pistio's settings when it was refused
    /// before (iOS asks only once). `then` runs if it's allowed.
    func askForLocation(then: (() -> Void)? = nil) {
        Diag.log("permission", "location_ask", ["status": "\(authorization.rawValue)"])
        if authorization == .notDetermined {
            onAllowed = then
            manager.requestWhenInUseAuthorization()
        } else if !allowed, let url = URL(string: UIApplication.openSettingsURLString) {
            UIApplication.shared.open(url)
        }
    }

    /// Whether the map wants GPS while nothing records: not on the sign-in screen, which has no map (battery).
    @ObservationIgnored var mapWantsLocation: () -> Bool = { true }

    /// Whether I'm at a ski area (one is open and I'm in it, not exploring from afar): only then does the map get GPS.
    @ObservationIgnored var mapAtSkiArea: () -> Bool = { true }
    /// Away from the slopes with nothing recording: no GPS, one rough fix now and then.
    @ObservationIgnored private(set) var awayMode = false

    /// Location for the map, without recording. At a ski area (or during a day): GPS for the blue dot. Away from
    /// the slopes: no continuous updates at all (no location arrow); the last known fix or one rough Wi-Fi/cell fix
    /// for the "not at a ski area" card, Explore and friends. Arriving (regions, significant changes, or that fix
    /// opening an area) switches GPS on; leaving switches it off.
    func startMonitoring() {
        if isRecording {
            leaveAwayMode()
            beginBackgroundUpdates(); if !isPaused { startAltimeter() }
            startGPS()
            return
        }
        guard mapWantsLocation() else { return }
        if mapAtSkiArea() {
            leaveAwayMode()
            startGPS()
            return
        }
        if !awayMode { Diag.log("location", "away_no_gps") }
        awayMode = true
        stopGPS()
        manager.allowsBackgroundLocationUpdates = false
        manager.showsBackgroundLocationIndicator = false
        backgroundSession?.invalidate()
        backgroundSession = nil
        manager.desiredAccuracy = kCLLocationAccuracyKilometer
        manager.distanceFilter = kCLDistanceFilterNone
        if let l = manager.location, Date().timeIntervalSince(l.timestamp) < 10 * 60 { ingestCoarse(l) }
        else { manager.requestLocation() }
    }

    private func leaveAwayMode() {
        guard awayMode else { return }
        awayMode = false
        fullPower()
        Diag.log("location", "ski_area_gps")
    }

    /// Explore's location button: one precise fix now (the app is on screen, so GPS is fine), then back to how it was.
    func locateOnce() {
        guard appActive, authorization == .authorizedWhenInUse || authorization == .authorizedAlways else {
            Diag.log("location", "locate_once", ["result": "no_permission"]); return
        }
        Diag.log("location", "locate_once", ["away": awayMode])
        if awayMode { manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters; manager.requestLocation() }
        else if let l = manager.location { ingest([l]) }
    }

    /// Arrived at or left a ski area while on screen: GPS follows.
    func placeChanged() {
        guard appActive, !isRecording, authorization == .authorizedWhenInUse || authorization == .authorizedAlways else { return }
        startMonitoring()
    }

    /// A rough fix away from the slopes: where I am, too rough for a track (never while recording).
    private func ingestCoarse(_ loc: CLLocation) {
        guard !isRecording, loc.horizontalAccuracy >= 0, loc.horizontalAccuracy <= 3_000 else { return }
        if loc.horizontalAccuracy <= 50 { ingest([loc]); return }
        if let last = lastPoint, last.time >= loc.timestamp.epoch { return }
        let point = TrackPoint(time: loc.timestamp.epoch,
                               coordinate: Coordinate(latitude: loc.coordinate.latitude, longitude: loc.coordinate.longitude),
                               altitude: nil, horizontalAccuracy: KotlinDouble(value: loc.horizontalAccuracy), speed: nil)
        lastPoint = point
        onLocation?(point)
    }

    /// The app is on screen: the map gets live fixes again.
    func appBecameActive() {
        appActive = true
        if manager.authorizationStatus == .authorizedWhenInUse || manager.authorizationStatus == .authorizedAlways {
            startMonitoring()
        }
    }

    /// The app left the screen. With no ski day recording, GPS goes fully off: the map's fixes only matter on screen,
    /// and left running they kept GPS on (the blue location pill) for as long as iOS let the app live in the background.
    /// Ski-day reminders use significant-change / regions in PresenceMonitor, which don't need this.
    func appLeftForeground() {
        appActive = false
        if isRecording {
            // The day so far, written now: iOS may end the app in the background before the next 30 s checkpoint.
            if !isDemo { recording.save(points, wait: true) }
            return
        }
        stopGPS()
        manager.allowsBackgroundLocationUpdates = false
        manager.showsBackgroundLocationIndicator = false
        backgroundSession?.invalidate()
        backgroundSession = nil
        Diag.log("location", "idle_off", ["away": awayMode])
    }

    private func startAltimeter() {
        guard !altimeterOn, CMAltimeter.isAbsoluteAltitudeAvailable() else { return }
        altimeterOn = true
        altimeter.startAbsoluteAltitudeUpdates(to: .main) { [weak self] data, _ in
            if let d = data, d.accuracy < 30 { self?.altitude = d.altitude }
        }
    }

    private func stopAltimeter() {
        guard altimeterOn else { return }
        altimeter.stopAbsoluteAltitudeUpdates()
        altimeterOn = false
        altitude = nil
    }

    func startRecording() {
        Diag.log("ui", "day_start", ["auth": "\(manager.authorizationStatus.rawValue)"])
        // "Always" lets iOS relaunch us; when-in-use plus the background indicator also works.
        if manager.authorizationStatus == .authorizedWhenInUse { manager.requestAlwaysAuthorization() }
        // Started by Siri before the map ever asked.
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
        points = []
        recording.begin()
        liveStats = .empty
        liveSegments = []
        liveRuns = []
        liveTimeline = []
        stateHold.reset(state: nil)
        setState(nil)
        isDemo = false
        isRecording = true
        restoredFromCheckpoint = false
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.endedNotice])
        leaveAwayMode()
        beginBackgroundUpdates()
        startGPS()
        startAltimeter()
        autoPause.reset()
        pauseReason = nil
        fullPower()
        startClock()
        onStart?(false)
        #if DEBUG || PISTIO_REPLAY
        // A replay's morning so far, as if the day had been recorded since its first fix.
        if let replay { loadDemo(replay.soFar(now: Date().epoch), demo: false) }
        #endif
    }

    /// Developer demo: pretend the morning so far was [demo] (see DemoDay). A replay's morning ([demo] false) is
    /// recorded like a real one: auto-pause works and the day is filed at the end.
    func loadDemo(_ demo: [TrackPoint], demo isDemo: Bool = true) {
        guard isRecording, demo.count > 10 else { return }
        self.isDemo = isDemo
        points = demo
        recording.start()
        // With the map: the demo's lifts named and drawn by kind in the drawer's list.
        let analysis = PistioCore.shared.analyseLive(points: points, map: currentMap(), previous: nil, now: points.last?.time ?? 0)
        liveStats = analysis.stats
        stateHold.reset(state: nil)
        setState(stateHold.offer(verdict: analysis.verdict, now: points.last?.time ?? 0))
        liveSegments = analysis.segments
        liveRuns = analysis.runs
        liveTimeline = analysis.timeline
    }

    func stopRecording() {
        Diag.log("ui", "day_stop", ["points": points.count])
        if !isPaused { logQuality(force: true) }
        isRecording = false
        manager.stopMonitoringSignificantLocationChanges()
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.problemNotice])
        stopClock()
        autoPause.reset()
        pauseReason = nil
        fullPower()
        stopAltimeter()
        manager.allowsBackgroundLocationUpdates = false
        manager.showsBackgroundLocationIndicator = false
        backgroundSession?.invalidate()
        backgroundSession = nil
        stateHold.reset(state: nil)
        setState(nil)
        let recorded = points
        let wasDemo = isDemo
        // A made-up demo morning is never saved to the Logbook (it would pass for a real day).
        let keep = recorded.count >= 20 && !wasDemo
        // The whole track is on disk under its own name before the checkpoint goes. If that can't be written, the
        // checkpoint stays until the day is filed.
        var unfiled: URL?
        if keep {
            let file = Self.unfiledDir.appendingPathComponent("\(UUID().uuidString).json")
            unfiled = FileStore.writeText(PistioJson.shared.encodePoints(list: recorded), to: file) ? file : Self.checkpointURL
        }
        if unfiled != Self.checkpointURL { recording.remove() }
        isDemo = false
        points = []
        onStop?()
        // The day is over: on screen the map's location follows where I am (no GPS away from the slopes); off screen, none.
        if appActive { startMonitoring() } else { stopGPS() }
        guard keep, let unfiled else { return }
        onFinishDay?(PistioCore.shared.recordedDay(points: recorded), unfiled)
    }

    /// "Undo" on an automatic start: ends the recording without saving a day.
    func discardRecording() {
        Diag.log("ui", "day_discard", ["points": points.count])
        guard isRecording else { return }
        points = []
        stopRecording()
    }

    /// Pauses the recording by hand: it waits for [resumeRecording], whatever the skier does.
    func pause() {
        Diag.log("ui", "day_pause", ["points": points.count])
        guard isRecording, !isDemo else { return }
        if let change = autoPause.pause(now: Date().epoch) { apply(change) } else { pauseReason = autoPause.reason; onStateChange?() }
    }

    func resumeRecording() {
        Diag.log("ui", "day_resume", ["points": points.count])
        if let change = autoPause.resume(now: Date().epoch) { apply(change) }
    }

    /// A pause or a resume, by hand or on its own: logged (never a position) and GPS to low power or back.
    private func apply(_ change: PauseChange) {
        if change.mode == .paused {
            pauseReason = change.reason
            setState(.stopped)
            onStateChange?()
            Diag.log("recording", "pause", ["reason": change.reason.name.lowercased()])
            logQuality(force: true)
            lowPower()
        } else {
            pauseReason = nil
            onStateChange?()
            Diag.log("recording", "resume", ["reason": change.reason.name.lowercased(), "pausedS": Int(change.pausedFor),
                                             "trigger": change.trigger])
            quality.start(now: Date().epoch)
            fullPower()
            analyse(force: true)
        }
    }

    /// Paused: cell / Wi-Fi grade fixes, only after moving 50 m, and no barometer. Updates keep running, with the
    /// background session, so the app stays alive to notice the skier moving off (and friends still see where they are).
    private func lowPower() {
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.distanceFilter = 50
        stopAltimeter()
    }

    private func fullPower() {
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.distanceFilter = 3
        if isRecording { startAltimeter() }
    }

    /// Before starting updates: set after, a session started in the background isn't a background session.
    private func beginBackgroundUpdates() {
        manager.allowsBackgroundLocationUpdates = true
        manager.showsBackgroundLocationIndicator = true
        if backgroundSession == nil { backgroundSession = CLBackgroundActivitySession() }
        // Pistio ended while the day records (iOS, or swiped away): moving a few hundred metres lets iOS start it again,
        // and `resume()` goes on with the day. Whether it does so after a swipe is up to iOS. Only while a day records:
        // `stopRecording` turns it off. With the indicator off, iOS 16.4+ may suspend an app that uses this together with
        // a distance filter, so `showsBackgroundLocationIndicator` above must stay on.
        if isRecording, authorization == .authorizedAlways, CLLocationManager.significantLocationChangeMonitoringAvailable() {
            manager.startMonitoringSignificantLocationChanges()
        }
    }

    /// Logs a change of the live state (never every fix, never a position).
    private func setState(_ new: ActivityKind?) {
        guard new != liveState else { return }
        let from = LiveActivityDetector.shared.label(kind: liveState)
        liveState = new
        if isRecording { Diag.log("activity", "state", ["from": from, "to": LiveActivityDetector.shared.label(kind: new)]) }
        onStateChange?()
    }

    /// How the GPS did since the last time, never where: now and then while recording, and at every pause and the end ([force]).
    private func logQuality(force: Bool = false) {
        guard !isDemo, let r = quality.report(now: Date().epoch, force: force) else { return }
        let data = r.merging(["low_power": ProcessInfo.processInfo.isLowPowerModeEnabled]) { a, _ in a }
        let onScreen = UIApplication.shared.applicationState == .active
        Diag.log("recording", "gps_quality", later: { data.merging(Load.sample(onScreen: onScreen)) { a, _ in a } })
    }

    /// iOS ends the app while a day records, most often because it was swiped away in the app switcher. The day goes on
    /// when it's opened again, or sooner if iOS starts it (see [beginBackgroundUpdates]), but nobody can count on that: say so. Called on the way out, so it waits for the notification.
    func appWillTerminate(speech: Speech) {
        guard isRecording, !isDemo else { return }
        recording.save(points, wait: true)
        Diag.log("recording", "app_ended", ["paused": isPaused, "points": points.count], level: "warn")
        Diag.save()
        let content = UNMutableNotificationContent()
        content.title = speech.texts.recordingEndedTitle
        content.body = speech.texts.recordingEndedText
        content.sound = .default
        content.userInfo = ["kind": "recording_ended"]
        let done = DispatchSemaphore(value: 0)
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: Self.endedNotice, content: content, trigger: nil)) { @Sendable _ in done.signal() }
        _ = done.wait(timeout: .now() + 2)
    }
    private static let endedNotice = "pistio.recording.ended"
    static let problemNotice = "pistio.recording.problem"
    /// The skier's language, for a notification.
    @ObservationIgnored var speech: () -> Speech? = { nil }
    @ObservationIgnored private let notices = ProblemNotices(saved: UserDefaults.standard.string(forKey: "recordingProblems")) {
        UserDefaults.standard.set($0, forKey: "recordingProblems")
    }

    /// Location was switched off or limited while a day records: nothing is recorded any more, so the skier is told, once a day for each
    /// problem, with a tap that opens the setting (Bogdan, 29 Dec 2026). Android has the same, plus its Battery Saver (GpsSaver.kt).
    private func checkProblems() {
        guard isRecording, !isDemo else { return }
        let status = manager.authorizationStatus, precise = manager.accuracyAuthorization == .fullAccuracy
        if status == .notDetermined { return }
        if allowed, precise {
            UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.problemNotice])
            return
        }
        Task {
            // Not on the main thread: iOS may take its time to answer.
            let on = await Task.detached { CLLocationManager.locationServicesEnabled() }.value
            let problem: RecordingProblem = !on ? .locationOff : !allowed ? .locationRefused : .locationRough
            let c = Calendar.current.dateComponents([.year, .month, .day], from: Date())
            let today = "\(c.year ?? 0)-\(c.month ?? 0)-\(c.day ?? 0)"
            guard isRecording, !notices.wasTold(p: problem, today: today), let texts = speech()?.texts else { return }
            notices.told(p: problem, today: today)
            Diag.log("recording", "problem_notice", ["problem": problem.key], level: "warn")
            let content = UNMutableNotificationContent()
            content.title = problem.title(t: texts)
            content.body = problem.text(t: texts)
            content.sound = .default
            content.interruptionLevel = .active
            content.userInfo = ["kind": "recording_problem"]
            try? await UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: Self.problemNotice, content: content, trigger: nil))
        }
    }

    private func startClock() {
        quality.start(now: Date().epoch)
        clock?.invalidate()
        clock = Timer.scheduledTimer(withTimeInterval: 15, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.tick() }
        }
    }

    private func stopClock() {
        clock?.invalidate()
        clock = nil
    }

    /// No fixes for a while (standing still, indoors): auto-pause may still pause, and the live state moves on
    /// ("On a lift" becomes "Stopped" a minute after getting off) instead of sticking at the last thing it saw.
    private func tick() {
        if isRecording { onTick?() }
        guard isRecording, !isDemo, !isPaused else { return }
        logQuality()
        let now = Date().epoch
        if let change = autoPause.tick(now: now, activity: liveState) { apply(change); return }
        guard !analysing, let last = points.last, now - last.time >= 20 else { return }
        let verdict = PistioCore.shared.liveVerdict(points: points, map: currentMap(), previous: stateHold.raw, now: now)
        setState(stateHold.offer(verdict: verdict, now: now))
    }

    /// Stats, segments, runs and the live state, worked out off the main thread (a full day is thousands of fixes).
    /// The state is only taken from a recent track: a checkpoint minutes old says nothing about now ("Starting…").
    private func analyse(force: Bool = false) {
        guard isRecording, !analysing, !points.isEmpty, force || points.count > 10 else { return }
        analysing = true
        lastStatsUpdate = Date()
        let snapshot = points
        let map = currentMap()
        let previous = stateHold.raw
        let now = Date().epoch
        Task.detached(priority: .sharedCode) { [weak self] in
            let analysis = PistioCore.shared.analyseLive(points: snapshot, map: map, previous: previous, now: now)
            await MainActor.run {
                guard let self else { return }
                self.analysing = false
                guard self.isRecording else { return }
                self.liveStats = analysis.stats
                self.liveSegments = analysis.segments
                self.liveRuns = analysis.runs
                self.liveTimeline = analysis.timeline
                // Judged at the clock: a long silence is a stop (assumed for a restored day: never "Starting…" with fixes).
                self.setState(self.isPaused ? .stopped : self.stateHold.offer(verdict: analysis.verdict, now: now))
            }
        }
    }

    fileprivate func ingest(_ locations: [CLLocation], replayed: Bool = false) {
        #if DEBUG || PISTIO_REPLAY
        if replayPending, !replayed { return }
        #endif
        if isRecording, autoPauseMap != currentMap()?.id {
            autoPauseMap = currentMap()?.id
            autoPause.useMap(map: currentMap())
        }
        for loc in locations {
            guard loc.horizontalAccuracy >= 0 else { continue }
            let point = TrackPoint(time: loc.timestamp.epoch,
                                   coordinate: Coordinate(latitude: loc.coordinate.latitude, longitude: loc.coordinate.longitude),
                                   altitude: loc.verticalAccuracy >= 0 ? KotlinDouble(value: loc.altitude) : nil,
                                   horizontalAccuracy: KotlinDouble(value: loc.horizontalAccuracy),
                                   speed: loc.speed >= 0 ? KotlinDouble(value: loc.speed) : nil)
            // Every fix, poor ones too (they weigh less), decides whether to pause or resume.
            if isRecording, !isDemo, let change = autoPause.onFix(p: point, activity: liveState) { apply(change) }
            if isRecording, !isPaused {
                quality.fix(time: point.time, usable: loc.horizontalAccuracy <= 50, altitude: point.altitude)
            }
            // Discard poor fixes; they ruin speeds and run detection.
            guard loc.horizontalAccuracy <= 50 else { continue }
            lastPoint = point
            if isRecording, !isPaused {
                if let last = points.last, point.time <= last.time { continue }
                points.append(point)
            }
            onLocation?(point)
        }
        guard isRecording, !isPaused else { return }
        let now = Date()
        if now.timeIntervalSince(lastStatsUpdate) > 10 { analyse() }
        // A demo morning is never written down: after a restart it would pass for a real one.
        // Every 30 s the new fixes are added to the file, off the main thread.
        if now.timeIntervalSince(lastCheckpoint) > 30, !isDemo {
            lastCheckpoint = now
            recording.save(points)
        }
    }

    fileprivate func updateAuthorization(_ status: CLAuthorizationStatus) {
        // The answer to the question, or a change made in the phone's Settings.
        if status != authorization, status != .notDetermined {
            Diag.log("permission", "location_result", ["granted": status == .authorizedWhenInUse || status == .authorizedAlways, "always": status == .authorizedAlways,
                                                       "precise": manager.accuracyAuthorization == .fullAccuracy, "from": authorization == .notDetermined ? "ask" : "settings"])
        }
        authorization = status
        checkProblems()
        if (status == .authorizedWhenInUse || status == .authorizedAlways) && ((appActive && mapWantsLocation()) || isRecording) {
            startMonitoring()
        }
        if allowed { let then = onAllowed; onAllowed = nil; then?() }
        else if status != .notDetermined { onAllowed = nil }
    }
}

extension LocationRecorder: CLLocationManagerDelegate {
    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        Task { @MainActor in
            if self.awayMode, !self.isRecording { locations.forEach { self.ingestCoarse($0) } } else { self.ingest(locations) }
        }
    }

    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        Task { @MainActor in self.updateAuthorization(status) }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        // Transient (e.g. kCLErrorLocationUnknown in a gondola); keep going.
    }
}
