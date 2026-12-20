import Foundation
import CoreLocation
import UserNotifications
import UIKit
import CoreMotion
import BackgroundTasks
import Shared

/// Knows roughly where the skier is without draining the battery, so it can say
/// "Skiing at Campiglio? Start recording" on the mornings they forget to open the app.
///
/// iOS does the heavy lifting and relaunches the app in the background when needed, with no GPS and no
/// location indicator while away from ski areas:
/// - region monitoring on the nearest ski areas (an "at" circle and a wider "near" one) plus one big "moved away"
///   circle around the last fix whose exit re-picks them (iOS allows 20 circles in all);
/// - a background refresh about every 6 hours (BGAppRefreshTask): one coarse fix, then the same decision;
/// - at a ski area before the day starts: low-power location (~100 m) and the barometer, and a short precise burst
///   only when a climb or a descent shows the day may have begun;
/// - while recording, `LocationRecorder` already has continuous GPS; we only watch for the end of the
///   day to offer "Finish and save".
/// The decisions (when to nudge, once a day, "Not today") are the shared `PresencePolicy`.
/// Needs "Always" location; without it nothing runs and More explains why.
@MainActor
final class PresenceMonitor: NSObject {
    private unowned let model: AppModel
    private let manager = CLLocationManager()
    private let center = UNUserNotificationCenter.current()
    private static let memoryKey = "presenceMemory"

    static let startCategory = "pistio.start"
    static let finishCategory = "pistio.finish"
    /// "Welcome to Madonna di Campiglio": arriving for a trip, too late in the day to start.
    static let welcomeCategory = "pistio.welcome"

    init(model: AppModel) {
        self.model = model
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.showsBackgroundLocationIndicator = false
        manager.allowsBackgroundLocationUpdates = false
        center.delegate = self
        let sp = model.speech
        center.setNotificationCategories([
            UNNotificationCategory(identifier: Self.welcomeCategory, actions: [], intentIdentifiers: []),
            UNNotificationCategory(identifier: Self.friendsCategory, actions: [], intentIdentifiers: []),
            UNNotificationCategory(identifier: Self.autoCategory, actions: [
                UNNotificationAction(identifier: "undo", title: sp.t(en: "Undo", ro: "Anulează"), options: [.destructive]),
            ], intentIdentifiers: []),
            UNNotificationCategory(identifier: Self.startCategory, actions: [
                UNNotificationAction(identifier: "start", title: sp.t(en: "Start", ro: "Pornește"), options: [.foreground]),
                UNNotificationAction(identifier: "notToday", title: sp.t(en: "Not today", ro: "Nu azi")),
            ], intentIdentifiers: []),
            UNNotificationCategory(identifier: Self.finishCategory, actions: [
                UNNotificationAction(identifier: "finish", title: sp.t(en: "Finish", ro: "Închei"), options: [.foreground]),
                UNNotificationAction(identifier: "keep", title: sp.t(en: "Keep going", ro: "Continui")),
            ], intentIdentifiers: []),
        ])
    }

    #if DEBUG
    /// Screenshots, debug builds only: `-presenceArrive 45.357,25.51` feeds one arrival fix a few seconds after launch.
    func debugArrival() {
        guard let v = UserDefaults.standard.string(forKey: "presenceArrive") else { return }
        let p = v.split(separator: ",").compactMap { Double($0) }
        guard p.count == 2 else { return }
        center.requestAuthorization(options: [.alert, .sound]) { _, _ in }
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(4))
            self.handle(CLLocation(coordinate: CLLocationCoordinate2D(latitude: p[0], longitude: p[1]), altitude: 1400,
                                   horizontalAccuracy: 50, verticalAccuracy: 20, timestamp: Date()))
        }
    }
    #endif

    /// The last place the presence checks saw (any time): for fresh-snow pushes and Explore distances.
    var lastKnown: Coordinate? { memory.last?.coordinate }

    var hasAlwaysPermission: Bool { manager.authorizationStatus == .authorizedAlways }

    /// "Bogdan is also skiing here": a second notification right after the welcome.
    static let friendsCategory = "pistio.friendsHere"
    /// "Started your ski day at Sinaia" (Undo) and "Saved your ski day".
    static let autoCategory = "pistio.auto"
    private static let autoDayKey = "autoStartedDay"

    /// After arriving in skiing hours (automatic start on): GPS for a while, until a lift ride or a run shows the day has begun.
    private var watchingSince: Date?
    private let detector = SkiStartDetector()
    private var lastHandled: Date?
    /// GPS watching stops after this long without a lift or a run (then it only asked).
    private static let watchFor: TimeInterval = 2 * 3600
    private var autoStartedDay: String? {
        get { UserDefaults.standard.string(forKey: Self.autoDayKey) }
        set { UserDefaults.standard.set(newValue, forKey: Self.autoDayKey) }
    }

    /// Presets and downloaded areas.
    private var known: [ResortInfo] {
        model.resorts.presets + model.resorts.downloaded.filter { d in !model.resorts.presets.contains { $0.id == d.id } }
    }

    /// Known areas plus every ski area in the world within 60 km of [here] (the bundled catalog): arriving
    /// somewhere never opened in Pistio still gets "Welcome to …".
    private func policy(near here: Coordinate?) -> PresencePolicy {
        guard let here else { return PresencePolicy(resorts: known) }
        return PresencePolicy(resorts: SkiAreas.catalog.around(c: here, known: known, radius: 60_000))
    }
    private var policy: PresencePolicy { policy(near: memory.last?.coordinate) }

    private var memory: PresenceMemory {
        get {
            UserDefaults.standard.string(forKey: Self.memoryKey).flatMap { try? PistioJson.shared.decodePresence(s: $0) }
                ?? PresenceMemory(last: nil, overnight: nil, overnightDay: nil, nudgedDay: nil, quietDay: nil, finishNudgedDay: nil, stillSince: nil, welcomedResort: nil, welcomedDay: nil)
        }
        set { UserDefaults.standard.set(PistioJson.shared.encodePresence(m: newValue), forKey: Self.memoryKey) }
    }

    /// The last cheap fix (significant change or region entry) and its time, if any.
    var lastFix: (Coordinate, Double)? { memory.last.map { ($0.coordinate, $0.time) } }

    /// Turns monitoring on or off to match the setting and permission.
    func refresh() {
        // Significant-change monitoring keeps the status-bar location arrow on all the time: never used (build 29).
        manager.stopMonitoringSignificantLocationChanges()
        guard model.settings.skiDayReminders, hasAlwaysPermission else {
            manager.monitoredRegions.forEach { manager.stopMonitoring(for: $0) }
            Diag.log("presence", "off", ["reminders": model.settings.skiDayReminders, "always": hasAlwaysPermission])
            return
        }
        armRegions(near: memory.last?.coordinate)
        Self.scheduleRefresh()
    }

    // MARK: Background refresh (about every 6 h)

    static let refreshTask = "app.pistio.presence.refresh"

    /// Registered once at launch (before it finishes), as BGTaskScheduler requires.
    static func registerRefresh() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: refreshTask, using: nil) { task in
            guard let task = task as? BGAppRefreshTask else { return }
            Task { @MainActor in AppModel.shared.presence.runRefresh(task) }
        }
    }

    static func scheduleRefresh() {
        let r = BGAppRefreshTaskRequest(identifier: refreshTask)
        r.earliestBeginDate = Date(timeIntervalSinceNow: 6 * 3600)
        do { try BGTaskScheduler.shared.submit(r) } catch { Diag.log("presence", "refresh_schedule_failed", ["error": "\(error)"], level: "warn") }
    }

    private var refreshTaskRunning: BGAppRefreshTask?

    /// One coarse fix (cell/Wi-Fi), then the usual decision and new circles. No GPS, no indicator.
    private func runRefresh(_ task: BGAppRefreshTask) {
        Self.scheduleRefresh()
        guard model.settings.skiDayReminders, hasAlwaysPermission, !model.recorder.isRecording else {
            Diag.log("presence", "refresh", ["result": "skipped", "recording": model.recorder.isRecording])
            task.setTaskCompleted(success: true); return
        }
        refreshTaskRunning = task
        task.expirationHandler = { [weak self] in
            Task { @MainActor in
                Diag.log("presence", "refresh", ["result": "expired"])
                self?.refreshTaskRunning?.setTaskCompleted(success: false); self?.refreshTaskRunning = nil
            }
        }
        Diag.log("presence", "refresh", ["result": "asking"])
        oneFix(coarse: true)
    }

    /// A single fix for a decision (region entry, the "moved away" exit, a refresh): coarse when only the
    /// rough place matters.
    private func oneFix(coarse: Bool) {
        guard watchingMode == nil else { return }
        manager.desiredAccuracy = coarse ? kCLLocationAccuracyKilometer : kCLLocationAccuracyHundredMeters
        manager.requestLocation()
    }

    private func finishRefresh(_ result: String) {
        guard let t = refreshTaskRunning else { return }
        refreshTaskRunning = nil
        Diag.log("presence", "refresh", ["result": result])
        t.setTaskCompleted(success: true)
    }

    /// From More > Reminders: ask for notifications, then "Always" location (iOS shows its own prompt).
    func enable() {
        center.requestAuthorization(options: [.alert, .sound]) { _, _ in }
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
        manager.requestAlwaysAuthorization()
        refresh()
    }

    private func armRegions(near here: Coordinate?) {
        manager.monitoredRegions.forEach { manager.stopMonitoring(for: $0) }
        // The nearest ski areas in the world (catalog) and the known ones; iOS watches 20 circles, two per area.
        let areas = here.map { SkiAreas.catalog.around(c: $0, known: known, radius: 0) + SkiAreas.catalog.nearest(c: $0, n: 10) } ?? known
        var seen = Set<String>()
        let regions = PresencePolicy(resorts: areas.filter { seen.insert($0.id).inserted }).regions().sorted { a, b in
            guard let here else { return false }
            return here.distanceTo(other: a.center) < here.distanceTo(other: b.center)
        }.prefix(here == nil ? 20 : 19)
        for r in regions {
            let region = CLCircularRegion(center: r.center.cl, radius: min(r.radius, manager.maximumRegionMonitoringDistance), identifier: r.id)
            region.notifyOnEntry = true
            region.notifyOnExit = false
            manager.startMonitoring(for: region)
        }
        // Leaving this big circle means a long move: one coarse fix, then the nearest ski areas again.
        if let here {
            let away = CLCircularRegion(center: here.cl, radius: min(Self.movedAwayRadius, manager.maximumRegionMonitoringDistance), identifier: Self.movedAwayId)
            away.notifyOnEntry = false
            away.notifyOnExit = true
            manager.startMonitoring(for: away)
            armedAround = here
        }
        let nearestKm = here.flatMap { h in regions.first.map { Int(h.distanceTo(other: $0.center) / 1000) } }
        Diag.log("presence", "armed", ["regions": regions.count, "movedAway": here != nil, "nearestKm": nearestKm ?? -1])
    }

    private static let movedAwayId = "pistio.movedAway"
    private static let movedAwayRadius: CLLocationDistance = 30_000
    private var armedAround: Coordinate?

    private func handle(_ location: CLLocation) {
        let cal = Calendar.current
        let day = location.timestamp.formatted(.iso8601.year().month().day())
        let sample = PresenceSample(time: location.timestamp.timeIntervalSince1970, coordinate: Coordinate(latitude: location.coordinate.latitude, longitude: location.coordinate.longitude),
                                    altitude: location.verticalAccuracy >= 0 ? KotlinDouble(value: location.altitude) : nil,
                                    speed: location.speed >= 0 ? KotlinDouble(value: location.speed) : nil)
        let before = memory.last?.coordinate
        let decision = policy(near: sample.coordinate).decide(sample: sample, memory: memory, isRecording: model.recorder.isRecording,
                                     localHour: Int32(cal.component(.hour, from: location.timestamp)), localDay: day,
                                     speech: model.speech, remindersOn: model.settings.skiDayReminders)
        memory = decision.memory
        lastHandled = Date()
        let hour = cal.component(.hour, from: location.timestamp)
        // Started by itself today and now well away from the ski area: stop and save, and say so.
        if model.recorder.isRecording, autoStartedDay == day, decision.place == .far {
            Diag.log("presence", "auto_stop", ["reason": "left_area"])
            model.recorder.stopRecording()
            autoStartedDay = nil
            notifyAuto(title: model.speech.t(en: "Saved your ski day", ro: "Ziua de schi a fost salvată"),
                       body: model.speech.t(en: "You left the ski area, so Pistio stopped recording. It's in your Logbook.",
                                            ro: "Ai plecat din zona de schi, așa că Pistio a oprit înregistrarea. E în Jurnal."), undo: false)
            return
        }
        watchForSkiing(decision, hour: hour, day: day)
        if let n = decision.nudge {
            // "Welcome to Sinaia" is an arrival notice: More > Notifications can turn it off (start reminders stay).
            if n.kind != .welcome || model.notificationSettings.prefs.arrival { notify(n) }
            // Arriving: get the piste map ready before the app is even opened.
            if n.kind != .finish, let r = decision.resort {
                model.autoResort.open(r)
                announceFriendsHere(at: r, from: sample.coordinate)
            }
        }
        // Re-pick the nearest ski areas after a long move (or the first fix).
        let moved = armedAround.map { $0.distanceTo(other: sample.coordinate) } ?? before.map { $0.distanceTo(other: sample.coordinate) } ?? .infinity
        if moved > 20_000 { armRegions(near: sample.coordinate) }
        Diag.log("presence", "decided", ["place": "\(decision.place)", "area": decision.resort?.id ?? "", "nudge": decision.nudge.map { "\($0.kind)" } ?? ""])
        finishRefresh("place=\(decision.place)")
    }

    /// How the morning watch at a ski area runs: low power until something looks like skiing, then a short precise burst.
    enum WatchMode: String { case low, confirm }
    private var watchingMode: WatchMode?
    private var confirmSince: Date?
    private let altimeter = CMAltimeter()
    /// Barometer readings (time, relative metres) while watching in low power.
    private var baro: [(Date, Double)] = []
    /// Low-power fixes with altitude, for phones without a barometer.
    private var lowFixes: [CLLocation] = []
    private static let confirmFor: TimeInterval = 10 * 60

    /// At the ski area in the morning, not recording, automatic start on: watch (two hours at most) for the first lift
    /// ride or run, at low power (~100 m, the barometer). Otherwise stop watching.
    private func watchForSkiing(_ d: PresenceDecision, hour: Int, day: String) {
        let wanted = model.settings.autoStartDay && model.settings.skiDayReminders && !model.recorder.isRecording
            && d.place == .atResort && (7..<15).contains(hour) && autoStartedDay != day && memory.quietDay != day
        if wanted, watchingSince == nil {
            watchingSince = Date()
            Diag.log("presence", "watch_start", ["area": d.resort?.id ?? "", "hour": hour])
            setWatch(.low)
        } else if !wanted, watchingSince != nil {
            stopWatching(reason: model.recorder.isRecording ? "recording" : "not_wanted")
        }
    }

    private func setWatch(_ mode: WatchMode) {
        watchingMode = mode
        manager.activityType = .fitness
        manager.allowsBackgroundLocationUpdates = true
        manager.showsBackgroundLocationIndicator = false
        switch mode {
        case .low:
            confirmSince = nil
            manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
            manager.distanceFilter = 100
            manager.pausesLocationUpdatesAutomatically = true
            lowFixes = []; baro = []
            if CMAltimeter.isRelativeAltitudeAvailable() {
                altimeter.startRelativeAltitudeUpdates(to: .main) { [weak self] data, _ in
                    guard let self, let data else { return }
                    Task { @MainActor in self.baroReading(data.relativeAltitude.doubleValue) }
                }
            }
        case .confirm:
            confirmSince = Date()
            altimeter.stopRelativeAltitudeUpdates()
            detector.reset()
            manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
            manager.distanceFilter = 10
            manager.pausesLocationUpdatesAutomatically = false
        }
        manager.startUpdatingLocation()
        Diag.log("presence", "watch_mode", ["mode": mode.rawValue, "baro": CMAltimeter.isRelativeAltitudeAvailable()])
    }

    private func stopWatching(reason: String) {
        if watchingSince != nil { Diag.log("presence", "watch_stop", ["reason": reason]) }
        watchingSince = nil
        watchingMode = nil
        confirmSince = nil
        altimeter.stopRelativeAltitudeUpdates()
        manager.stopUpdatingLocation()
        manager.allowsBackgroundLocationUpdates = false
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.distanceFilter = kCLDistanceFilterNone
    }

    /// Something that may be a lift (a steady climb) or a run (a fast descent): look closer with precise GPS.
    private func looksLikeSkiing(_ why: String) {
        guard watchingMode == .low else { return }
        Diag.log("presence", "watch_suspect", ["why": why])
        setWatch(.confirm)
    }

    private func baroReading(_ metres: Double) {
        guard watchingMode == .low else { return }
        let now = Date()
        baro.append((now, metres))
        baro.removeAll { now.timeIntervalSince($0.0) > 15 * 60 }
        guard let low = baro.min(by: { $0.1 < $1.1 }), let high = baro.max(by: { $0.1 < $1.1 }) else { return }
        // 60 m up within 15 minutes (a lift), or 60 m down (a run).
        if metres - low.1 >= 60, low.0 < now { looksLikeSkiing("baro_climb") }
        else if high.1 - metres >= 60, high.0 < now { looksLikeSkiing("baro_descent") }
    }

    /// One fix while watching.
    private func watched(_ location: CLLocation) {
        guard let since = watchingSince else { return }
        if model.recorder.isRecording { stopWatching(reason: "recording"); return }
        if Date().timeIntervalSince(since) > Self.watchFor { stopWatching(reason: "timeout_2h"); return }
        if watchingMode == .low {
            // No barometer: low-power fixes with altitude, or speed, can still show a lift or a run.
            if location.verticalAccuracy >= 0 {
                lowFixes.append(location)
                lowFixes.removeAll { location.timestamp.timeIntervalSince($0.timestamp) > 15 * 60 }
                if let first = lowFixes.first, abs(location.altitude - first.altitude) >= 80 { looksLikeSkiing("gps_altitude") }
            }
            if location.speed >= 4 { looksLikeSkiing("speed") }
            return
        }
        if let c = confirmSince, Date().timeIntervalSince(c) > Self.confirmFor {
            Diag.log("presence", "confirm_none", ["after_s": Int(Self.confirmFor)])
            setWatch(.low); return
        }
        guard location.verticalAccuracy >= 0, location.verticalAccuracy < 30, location.horizontalAccuracy < 50 else { return }
        let sample = PresenceSample(time: location.timestamp.timeIntervalSince1970,
                                    coordinate: Coordinate(latitude: location.coordinate.latitude, longitude: location.coordinate.longitude),
                                    altitude: KotlinDouble(value: location.altitude), speed: nil)
        let sign = detector.add(s: sample)
        guard sign != SkiStartDetector.Sign.none else { return }
        stopWatching(reason: "auto_start")
        let day = location.timestamp.formatted(.iso8601.year().month().day())
        autoStartedDay = day
        model.selectedTab = .ski
        model.recorder.startRecording()
        clearNotifications()
        let sp = model.speech
        let area = policy(near: sample.coordinate).zoneOf(c: sample.coordinate).second
        Diag.log("presence", "auto_start", ["sign": "\(sign)", "area": area?.id ?? ""])
        let name = area?.name
        notifyAuto(title: name.map { sp.t(en: "Started your ski day at \($0)", ro: "Ziua de schi a început la \($0)") }
                       ?? sp.t(en: "Started your ski day", ro: "Ziua de schi a început"),
                   body: sp.t(en: "You're on the slopes, so Pistio is recording your runs. Not skiing? Tap Undo.",
                              ro: "Ești pe pârtie, așa că Pistio îți înregistrează coborârile. Nu schiezi? Atinge Anulează."), undo: true)
    }

    private func notifyAuto(title: String, body: String, undo: Bool) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        if undo { content.categoryIdentifier = Self.autoCategory }
        center.add(UNNotificationRequest(identifier: "pistio.presence.auto", content: content, trigger: nil))
    }

    /// Right after "Welcome to Sinaia": one call asking which friends (and group-mates) are skiing at this ski area
    /// now, and if any, a second notification "Bogdan is also skiing here". The server applies the usual rules (same
    /// area, sharing on); nothing is stored. Offline, signed out, sharing off or slower than 5 s: nothing more.
    private func announceFriendsHere(at resort: ResortInfo, from here: Coordinate) {
        guard model.server.hasSession, model.settings.shareLiveLocation, model.notificationSettings.prefs.arrival else { return }
        let server = model.server, sp = model.speech
        let task = UIApplication.shared.beginBackgroundTask(withName: "friendsHere")
        Task { @MainActor in
            defer { UIApplication.shared.endBackgroundTask(task) }
            // POST /api/arrival: friends really skiing at this ski area now. 5 s at most; offline: nothing.
            let list: [ArrivalFriend]? = await withTaskGroup(of: [ArrivalFriend]?.self) { g in
                g.addTask { try? await server.arrival(area: resort.id, at: here) }
                g.addTask { try? await Task.sleep(for: .seconds(5)); return nil }
                let first = await g.next() ?? nil
                g.cancelAll()
                return first
            }
            let skiing = list ?? []
            guard let n = PresenceKt.friendsSkiingNudge(names: skiing.map { FriendsSkiing.shared.firstName(name: $0.name) }, resort: resort, s: sp) else { return }
            let content = UNMutableNotificationContent()
            content.title = n.title
            content.body = n.text
            content.sound = .default
            content.categoryIdentifier = Self.friendsCategory
            content.userInfo = ["friendId": skiing[0].id]
            try? await center.add(UNNotificationRequest(identifier: "pistio.presence.friends", content: content, trigger: nil))
        }
    }

    private func notify(_ n: Nudge) {
        let content = UNMutableNotificationContent()
        content.title = n.title
        content.body = n.text
        content.sound = .default
        switch n.kind {
        case .finish: content.categoryIdentifier = Self.finishCategory
        case .welcome: content.categoryIdentifier = Self.welcomeCategory
        default: content.categoryIdentifier = Self.startCategory
        }
        center.add(UNNotificationRequest(identifier: "pistio.presence", content: content, trigger: nil))
    }

    func clearNotifications() {
        center.removeDeliveredNotifications(withIdentifiers: ["pistio.presence"])
    }

    /// "Bogdan is also skiing here" tapped: the Ski map, centred on him once his position is in.
    private func showFriendSoon(_ id: String?) async {
        await model.refreshFriends()
        guard let id else { return }
        for _ in 0..<20 {
            if model.friends.friends.contains(where: { $0.id == id }) { model.showFriendOnMap = id; return }
            try? await Task.sleep(for: .milliseconds(500))
        }
    }

    fileprivate func respond(to action: String, category: String, friendId: String? = nil) {
        if category == Self.autoCategory {
            Diag.log("presence", "auto_action", ["action": action])
            if action == "undo" {
                // Not skiing after all: drop the recording, and no more automatic start (or reminders) today.
                model.recorder.discardRecording()
                memory = policy.quietToday(memory: memory, localDay: Date().formatted(.iso8601.year().month().day()))
            } else { model.selectedTab = .ski }
            center.removeDeliveredNotifications(withIdentifiers: ["pistio.presence.auto"])
            return
        }
        if category == Self.friendsCategory {
            model.selectedTab = .ski
            Task { await self.showFriendSoon(friendId) }
            return
        }
        if category == FriendNudgeController.category {
            model.friendNudge.opened()
            return
        }
        switch action {
        case "notToday", "keep":
            if action == "notToday" { memory = policy.quietToday(memory: memory, localDay: Date().formatted(.iso8601.year().month().day())) }
        case "finish":
            model.selectedTab = .ski
            if model.recorder.isRecording { model.recorder.stopRecording() }
        default:
            // "Start" or tapping the notification itself.
            model.selectedTab = .ski
            if category == Self.startCategory, !model.recorder.isRecording { model.recorder.startRecording() }
            if category == Self.finishCategory, model.recorder.isRecording { model.recorder.stopRecording() }
        }
        clearNotifications()
    }
}

extension PresenceMonitor: CLLocationManagerDelegate {
    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let last = locations.last else { return }
        Task { @MainActor in
            if self.watchingSince != nil {
                for l in locations { self.watched(l) }
                // Fixes keep coming while watching: the usual check every 5 minutes is plenty.
                if let t = self.lastHandled, Date().timeIntervalSince(t) < 300 { return }
            }
            self.handle(last)
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didEnterRegion region: CLRegion) {
        // Entering a ski area (or its approach): get one fresh fix and decide.
        Task { @MainActor in
            Diag.log("presence", "region_enter", ["id": region.identifier])
            self.oneFix(coarse: false)
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didExitRegion region: CLRegion) {
        // Left the big "moved away" circle: where roughly am I now? Then the nearest ski areas again.
        guard region.identifier == PresenceMonitor.movedAwayId else { return }
        Task { @MainActor in
            Diag.log("presence", "region_exit", ["id": "movedAway"])
            self.oneFix(coarse: true)
        }
    }

    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        Task { @MainActor in self.refresh() }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        Task { @MainActor in
            Diag.log("presence", "fix_failed", ["error": (error as NSError).code], level: "warn")
            self.finishRefresh("no_fix")
        }
    }
}

extension PresenceMonitor: UNUserNotificationCenterDelegate {
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        let action = response.actionIdentifier
        let category = response.notification.request.content.categoryIdentifier
        let info = response.notification.request.content.userInfo
        let kind = info["kind"] as? String ?? ""
        await MainActor.run {
            Diag.log("ui", "notification_open", ["kind": kind, "category": category, "action": action])
            // A friend request (or its answer) pushed by the server: open Friends, where the prompt is.
            if kind.hasPrefix("friend_") { self.model.openedFriendNotification(kind: kind, userInfo: info); return }
            // "George joined the Madonna group…": Friends, with the groups fresh.
            if kind == "group" {
                self.model.selectedTab = .friends
                Task { await self.model.refreshFriends() }
                return
            }
            // Fresh snow or a season opening: that resort's page (conditions, forecast, webcams).
            if kind == "snow" || kind == "season" {
                let c = (info["lat"] as? Double).flatMap { lat in (info["lon"] as? Double).map { Coordinate(latitude: lat, longitude: $0) } }
                let name = (info["areaName"] as? String) ?? (info["area"] as? String) ?? ""
                let area = c.flatMap { SkiAreas.catalog.near(c: $0, radius: 15_000).first }
                    ?? SkiAreas.catalog.areas.first { $0.name == name || $0.id == name }
                    ?? self.model.autoResort.known.first { $0.id == (info["area"] as? String) }
                if let area { self.model.resortPage = area }
                return
            }
            // "New Pistio version": straight to where it's installed from (the App Store for App Store installs).
            if kind == "update" {
                let link = AppUpdate.channel == "appstore" ? "https://apps.apple.com/app/pistio/id6848737771" : (info["url"] as? String ?? "")
                if let url = URL(string: link) { UIApplication.shared.open(url) }
                return
            }
            self.respond(to: action, category: category, friendId: info["friendId"] as? String)
        }
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        // Pistio is open: a friend request shows as the in-app prompt instead of a banner.
        let info = notification.request.content.userInfo
        let kind = info["kind"] as? String ?? ""
        if kind == "friend_message" {
            // Straight into the thread (no fetch). Their sheet open: it's on screen already. Mid-run: just the list
            // (the server made it silent), except "Need help", which shows and rings.
            return await MainActor.run { () -> UNNotificationPresentationOptions in
                let m = self.model.messages.received(info)
                let urgent = (info["urgent"] as? String) == "1"
                if let m, self.model.visibleFriendSheet == m.fromId, !urgent { return [] }
                if urgent { return [.banner, .list, .sound] }
                return self.model.recorder.isRecording ? [.list] : [.banner, .list]
            }
        }
        if kind == "group" {
            await MainActor.run { Task { await self.model.refreshFriends() } }
            return [.banner, .list]
        }
        if kind.hasPrefix("friend_") {
            await MainActor.run { Task { await self.model.connectServer() } }
            // "Filip started skiing" isn't asked about in the app: a quiet banner (the server already made it silent while I ski).
            return kind == "friend_day" ? [.banner, .list] : [.list]
        }
        return [.banner, .sound]
    }
}
