import Foundation
import CoreLocation
import UserNotifications
import UIKit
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
/// - at a ski area before the day starts: NO location updates. Small geofences around the lifts' bottom stations
///   (`LiftBases`) wake the app when I get to or leave one; only then a short precise burst (5 minutes at most, ending
///   on a decision) looks for a lift ride or a run. The status-bar arrow shows only while a day records (and during
///   those bursts);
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
        // Before the delegate: iOS answers it at once, and that arms the regions again.
        loadLiftFences()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.showsBackgroundLocationIndicator = false
        manager.allowsBackgroundLocationUpdates = false
        // Builds up to 28 started significant-change monitoring, which iOS keeps running across launches and
        // updates (the status-bar arrow) until the app stops it: stop it, and visits, every launch.
        manager.stopMonitoringSignificantLocationChanges()
        manager.stopMonitoringVisits()
        manager.stopUpdatingLocation()
        Diag.log("location", "slc_stopped", ["regions": manager.monitoredRegions.count])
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

    /// A burst is running (since when).
    private var watchingSince: Date?
    private let detector = SkiStartDetector()
    private var lastHandled: Date?
    private var autoStartedDay: String? {
        get { UserDefaults.standard.string(forKey: Self.autoDayKey) }
        set { UserDefaults.standard.set(newValue, forKey: Self.autoDayKey) }
    }

    /// Presets and downloaded areas.
    private var known: [ResortInfo] {
        model.resorts.presets + model.resorts.downloaded.filter { d in !model.resorts.presets.contains { $0.id == d.id } }
    }

    /// Background location and the ski-day checks on: leaving a ski area is noticed.
    var monitoring: Bool { hasAlwaysPermission && model.settings.skiDayReminders }

    /// The ski area I'm staying at with this fix (in it, or a hotel down the road).
    func stayArea(at c: Coordinate, current: String?) -> ResortInfo? { policy(near: c).stayArea(c: c, current: current) }

    /// At (or close to) a ski area at the last check: a smaller "moved away" circle, so leaving ends the 7 AM briefing soon.
    private var staying: Bool {
        get { UserDefaults.standard.bool(forKey: "presenceStaying") }
        set { UserDefaults.standard.set(newValue, forKey: "presenceStaying") }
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

    /// The last cheap fix (a region entry or the 6-hourly check) and its time, if any.
    var lastFix: (Coordinate, Double)? { memory.last.map { ($0.coordinate, $0.time) } }

    /// Record the permission gate separately from the settings and geofence registration.
    func logAccess() {
        Task { [weak self] in
            guard let status = await self?.center.notificationSettings().authorizationStatus,
                  let self else { return }
            let notifications: String
            switch status {
            case .authorized, .ephemeral: notifications = "granted"
            case .provisional: notifications = "provisional"
            case .denied: notifications = "not_granted"
            default: notifications = "unknown"
            }
            let background: String
            switch manager.authorizationStatus {
            case .authorizedAlways: background = "granted"
            case .authorizedWhenInUse, .restricted, .denied: background = "not_granted"
            default: background = "unknown"
            }
            let settings = model.settings
            Diag.log("presence", "access", [
                "background": background, "notifications": notifications,
                "monitoring": hasAlwaysPermission && settings.skiDayReminders,
                "autoStart": settings.autoStartDay, "reminders": settings.skiDayReminders,
                "arrival": model.notificationSettings.prefs.arrival
            ])
        }
    }

    /// Turns monitoring on or off to match the setting and permission.
    func refresh() {
        logAccess()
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
        let stale = manager.monitoredRegions
        stale.forEach { manager.stopMonitoring(for: $0) }
        Diag.log("presence", "regions_cleaned", ["removed": stale.count])
        // The lift bases of the ski area I'm at (before the day starts), then the ski areas around with what's left.
        for b in liftBases {
            let region = CLCircularRegion(center: b.center, radius: LiftBases.shared.RADIUS_METRES, identifier: b.id)
            region.notifyOnEntry = true
            region.notifyOnExit = true
            manager.startMonitoring(for: region)
        }
        // The nearest ski areas in the world (catalog) and the known ones; iOS watches 20 circles, two per area.
        let areas = here.map { SkiAreas.catalog.around(c: $0, known: known, radius: 0) + SkiAreas.catalog.nearest(c: $0, n: 10) } ?? known
        var seen = Set<String>()
        let regions = PresencePolicy(resorts: areas.filter { seen.insert($0.id).inserted }).regions().sorted { a, b in
            guard let here else { return false }
            return here.distanceTo(other: a.center) < here.distanceTo(other: b.center)
        }.prefix(max(0, (here == nil ? 20 : 19) - liftBases.count))
        for r in regions {
            let region = CLCircularRegion(center: r.center.cl, radius: min(r.radius, manager.maximumRegionMonitoringDistance), identifier: r.id)
            region.notifyOnEntry = true
            region.notifyOnExit = false
            manager.startMonitoring(for: region)
        }
        // Leaving this big circle means a long move: one coarse fix, then the nearest ski areas again.
        if let here {
            let away = CLCircularRegion(center: here.cl, radius: min(staying ? Stays.shared.LEAVE_RADIUS_M : Self.movedAwayRadius, manager.maximumRegionMonitoringDistance), identifier: Self.movedAwayId)
            away.notifyOnEntry = false
            away.notifyOnExit = true
            manager.startMonitoring(for: away)
            armedAround = here
        }
        let nearestKm = here.flatMap { h in regions.first.map { Int(h.distanceTo(other: $0.center) / 1000) } }
        Diag.log("presence", "armed", ["regions": regions.count, "lifts": liftBases.count, "movedAway": here != nil, "nearestKm": nearestKm ?? -1])
    }

    // MARK: Lift-base fences (before the day starts, instead of background GPS)

    /// A lift base being watched.
    private struct LiftFence: Codable {
        let id: String, latitude: Double, longitude: Double
        var center: CLLocationCoordinate2D { CLLocationCoordinate2D(latitude: latitude, longitude: longitude) }
    }
    private struct LiftFences: Codable { let area: String, day: String, bases: [LiftFence] }
    private static let liftFencesKey = "presenceLiftFences", lastBurstKey = "presenceLastBurst"

    /// The lift bases being watched (at most 14: iOS watches 20 circles in all), the area they're in and the day they
    /// were set up. Saved, because iOS closes the app overnight or for memory and a fence then starts it from nothing.
    private var liftBases: [LiftFence] = []
    private var liftArea: String?
    private var liftDay: String?
    /// The last burst per fence and direction: getting to a lift and riding away from it each count, a fence's edge
    /// flapping doesn't (no new one within 10 minutes).
    private var lastBurst: [String: Double] {
        get { UserDefaults.standard.dictionary(forKey: Self.lastBurstKey) as? [String: Double] ?? [:] }
        set { UserDefaults.standard.set(newValue, forKey: Self.lastBurstKey) }
    }
    private static let maxLiftFences = 14

    private func loadLiftFences() {
        guard let data = UserDefaults.standard.data(forKey: Self.liftFencesKey),
              let f = try? JSONDecoder().decode(LiftFences.self, from: data) else { return }
        (liftArea, liftDay, liftBases) = (f.area, f.day, f.bases)
        Diag.log("presence", "lift_fences_restored", ["count": f.bases.count, "area": f.area])
    }

    /// Watch [area]'s lift bases. Its map may still be loading (just arrived): wait for it a little, else no fences
    /// (then only the "Skiing? Start" notification).
    private func armLiftFences(_ area: ResortInfo, near here: Coordinate) {
        let day = Date().formatted(.iso8601.year().month().day())
        guard liftArea != area.id || liftDay != day else { return }
        liftArea = area.id
        liftDay = day
        let task = UIApplication.shared.beginBackgroundTask(withName: "liftFences")
        Task { @MainActor in
            defer { UIApplication.shared.endBackgroundTask(task) }
            var map = await self.model.resorts.savedMap(area)
            for _ in 0..<20 where map == nil {
                try? await Task.sleep(for: .seconds(1))
                map = self.model.resorts.loadedMap(area.id)
            }
            guard self.liftArea == area.id else { return }
            guard let map else {
                Diag.log("presence", "lift_fences", ["count": 0, "area": area.id, "why": "no_map"])
                self.liftArea = nil // the next check tries again
                return
            }
            // Started, silenced or left for a recording while the map loaded.
            guard self.autoStartWanted else { self.disarmLiftFences(reason: "not_wanted"); return }
            self.liftBases = LiftBases.shared.of(map: map, near: here, max: Int32(Self.maxLiftFences)).map {
                LiftFence(id: $0.id, latitude: $0.center.latitude, longitude: $0.center.longitude)
            }
            self.lastBurst = [:]
            UserDefaults.standard.set(try? JSONEncoder().encode(LiftFences(area: area.id, day: day, bases: self.liftBases)), forKey: Self.liftFencesKey)
            Diag.log("presence", "lift_fences", ["count": self.liftBases.count, "area": area.id])
            self.armRegions(near: here)
        }
    }

    private func disarmLiftFences(reason: String) {
        guard liftArea != nil || !liftBases.isEmpty else { return }
        Diag.log("presence", "lift_fences_off", ["reason": reason])
        liftArea = nil
        liftDay = nil
        liftBases = []
        UserDefaults.standard.removeObject(forKey: Self.liftFencesKey)
        armRegions(near: memory.last?.coordinate)
    }

    /// Still worth a burst now: the morning at the ski area, nothing recording, not started or silenced today.
    private var autoStartWanted: Bool {
        let now = Date()
        let day = now.formatted(.iso8601.year().month().day())
        let hour = Calendar.current.component(.hour, from: now)
        return model.settings.autoStartDay && model.settings.skiDayReminders && !model.recorder.isRecording
            && (7..<15).contains(hour) && autoStartedDay != day && memory.quietDay != day
    }

    /// Got to or left a lift's bottom station: a short precise look for a lift ride or a run.
    private func liftFence(_ id: String, entered: Bool) {
        guard liftBases.contains(where: { $0.id == id }) else { return }
        guard autoStartWanted else { disarmLiftFences(reason: "not_wanted"); return }
        let key = "\(id)|\(entered ? "enter" : "exit")", now = Date().timeIntervalSince1970
        if let t = lastBurst[key], now - t < 10 * 60 { return }
        guard watchingMode == nil else { return }
        lastBurst[key] = now
        watchingSince = Date()
        Diag.log("presence", "burst_start", ["reason": entered ? "enter" : "exit", "fence": id])
        setWatch(.confirm)
    }

    /// GPS on outside a recording: only a burst. For the background check.
    var bursting: Bool { watchingMode != nil }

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
        watchForSkiing(decision, hour: hour, day: day, at: sample.coordinate)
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
        let stay = model.notificationSettings.prefs.briefing && stayArea(at: sample.coordinate, current: nil) != nil
        let changed = stay != staying
        staying = stay
        model.stays.seen(sample.coordinate, at: sample.time)
        if changed || moved > (stay ? 8_000 : 20_000) { armRegions(near: sample.coordinate) }
        Diag.log("presence", "decided", ["place": "\(decision.place)", "area": decision.resort?.id ?? "", "nudge": decision.nudge.map { "\($0.kind)" } ?? ""])
        finishRefresh("place=\(decision.place)")
    }

    /// A burst at a lift base: precise GPS for a few minutes, the only location use outside a recording.
    enum WatchMode: String { case confirm }
    private var watchingMode: WatchMode?
    private var confirmSince: Date?
    /// A burst ends after this long with no lift ride or run (`-burstSeconds` shortens it in DEBUG tests).
    private static var confirmFor: TimeInterval {
        #if DEBUG
        let t = UserDefaults.standard.double(forKey: "burstSeconds"); if t > 0 { return t }
        #endif
        return 5 * 60
    }

    /// At the ski area in the morning, not recording, automatic start on: fences around the lifts' bottom stations
    /// (no location updates until one wakes the app for a short burst). Otherwise none.
    private func watchForSkiing(_ d: PresenceDecision, hour: Int, day: String, at c: Coordinate) {
        let wanted = model.settings.autoStartDay && model.settings.skiDayReminders && !model.recorder.isRecording
            && d.place == .atResort && (7..<15).contains(hour) && autoStartedDay != day && memory.quietDay != day
        if wanted, let area = d.resort {
            armLiftFences(area, near: c)
        } else if !wanted {
            if watchingSince != nil { stopWatching(reason: model.recorder.isRecording ? "recording" : "not_wanted") }
            disarmLiftFences(reason: model.recorder.isRecording ? "recording" : "not_wanted")
        }
    }

    private func setWatch(_ mode: WatchMode) {
        watchingMode = mode
        confirmSince = Date()
        detector.reset()
        manager.activityType = .fitness
        manager.allowsBackgroundLocationUpdates = true
        manager.showsBackgroundLocationIndicator = false
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
        manager.distanceFilter = 10
        manager.pausesLocationUpdatesAutomatically = false
        manager.startUpdatingLocation()
        // Ends on time even if no fix comes.
        let since = confirmSince
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(Self.confirmFor + 5))
            if self.watchingMode != nil, self.confirmSince == since {
                Diag.log("presence", "burst_end", ["result": "timeout"])
                self.stopWatching(reason: "burst_timeout")
            }
        }
    }

    private func stopWatching(reason: String) {
        if watchingSince != nil { Diag.log("presence", "watch_stop", ["reason": reason]) }
        watchingSince = nil
        watchingMode = nil
        confirmSince = nil
        manager.stopUpdatingLocation()
        manager.allowsBackgroundLocationUpdates = false
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.distanceFilter = kCLDistanceFilterNone
    }

    /// One fix while watching.
    private func watched(_ location: CLLocation) {
        guard watchingSince != nil else { return }
        if model.recorder.isRecording { stopWatching(reason: "recording"); return }
        if let c = confirmSince, Date().timeIntervalSince(c) > Self.confirmFor {
            Diag.log("presence", "burst_end", ["result": "none"])
            stopWatching(reason: "burst_none"); return
        }
        guard location.verticalAccuracy >= 0, location.verticalAccuracy < 30, location.horizontalAccuracy < 50 else { return }
        let sample = PresenceSample(time: location.timestamp.timeIntervalSince1970,
                                    coordinate: Coordinate(latitude: location.coordinate.latitude, longitude: location.coordinate.longitude),
                                    altitude: KotlinDouble(value: location.altitude), speed: nil)
        let sign = detector.add(s: sample)
        guard sign != SkiStartDetector.Sign.none else { return }
        Diag.log("presence", "burst_end", ["result": sign == SkiStartDetector.Sign.lift ? "lift" : "run"])
        stopWatching(reason: "auto_start")
        let day = location.timestamp.formatted(.iso8601.year().month().day())
        autoStartedDay = day
        disarmLiftFences(reason: "auto_started")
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
    /// area, sharing on); nothing is stored. Offline, signed out, sharing off, no friends or slower than 5 s: nothing more.
    private func announceFriendsHere(at resort: ResortInfo, from here: Coordinate) {
        guard model.server.hasSession, model.friends.hasAudience(), model.settings.shareLiveLocation, model.notificationSettings.prefs.arrival else { return }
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
            let id = UUID().uuidString
            content.userInfo["noticeId"] = id
            content.userInfo["noticeKind"] = "friends"
            do {
                try await center.add(UNNotificationRequest(identifier: "pistio.presence.friends", content: content, trigger: nil))
                Diag.log("presence", "scheduled", ["noticeId": id, "kind": "friends"])
            } catch {
                Diag.log("presence", "failed", ["noticeId": id, "kind": "friends"])
            }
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
        if n.kind == .finish {
            center.add(UNNotificationRequest(identifier: "pistio.presence", content: content, trigger: nil))
        } else {
            schedule(content, identifier: "pistio.presence", kind: n.kind == .welcome ? "welcome" : "start")
        }
    }

    private func schedule(_ content: UNMutableNotificationContent, identifier: String, kind: String) {
        let id = UUID().uuidString
        content.userInfo["noticeId"] = id
        content.userInfo["noticeKind"] = kind
        center.add(UNNotificationRequest(identifier: identifier, content: content, trigger: nil)) { error in
            let event = error == nil ? "scheduled" : "failed"
            Task { @MainActor in
                Diag.log("presence", event, ["noticeId": id, "kind": kind])
            }
        }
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
                // Fixes keep coming during a burst: the usual check every 5 minutes is plenty.
                if let t = self.lastHandled, Date().timeIntervalSince(t) < 300 { return }
            }
            self.handle(last)
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didEnterRegion region: CLRegion) {
        let id = region.identifier
        Task { @MainActor in
            Diag.log("presence", "region_enter", ["id": id])
            // At a lift's bottom station: a short look for a lift ride.
            if id.hasPrefix(LiftBases.shared.PREFIX) { self.liftFence(id, entered: true); return }
            // Entering a ski area (or its approach): get one fresh fix and decide.
            self.oneFix(coarse: false)
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didExitRegion region: CLRegion) {
        let id = region.identifier
        // Left a lift's bottom station (riding up, often): a short look for the ride.
        if id.hasPrefix(LiftBases.shared.PREFIX) {
            Task { @MainActor in
                Diag.log("presence", "region_exit", ["id": id])
                self.liftFence(id, entered: false)
            }
            return
        }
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
    // With completion handlers, not `async`: those answer iOS from a background thread, and iOS then crashes the app
    // (it takes its app-switcher picture there, which needs the main thread).
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                            withCompletionHandler completionHandler: @escaping () -> Void) {
        Task { @MainActor in
            await self.opened(response)
            completionHandler()
        }
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                                            withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        Task { @MainActor in completionHandler(await self.presentation(of: notification)) }
    }

    nonisolated private func opened(_ response: UNNotificationResponse) async {
        let action = response.actionIdentifier
        let category = response.notification.request.content.categoryIdentifier
        let info = response.notification.request.content.userInfo
        let kind = info["kind"] as? String ?? ""
        await MainActor.run {
            if let id = info["noticeId"] as? String, UUID(uuidString: id) != nil,
               let notice = info["noticeKind"] as? String, ["welcome", "start", "friends"].contains(notice) {
                let choice = action == "notToday" ? "decline" : action == "start" ? "start" : "open"
                Diag.log("presence", "interaction", ["noticeId": id, "kind": notice, "action": choice])
            }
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
            // The 7 AM briefing too: that page starts with today next to yesterday.
            if kind == "snow" || kind == "season" || kind == "briefing" {
                // Local notices carry numbers, server pushes strings.
                func number(_ k: String) -> Double? { info[k] as? Double ?? (info[k] as? String).flatMap(Double.init) }
                let c = number("lat").flatMap { lat in number("lon").map { Coordinate(latitude: lat, longitude: $0) } }
                let name = (info["areaName"] as? String) ?? (info["area"] as? String) ?? ""
                let exact = kind == "briefing" ? (SkiAreas.catalog.areas + self.model.autoResort.known).first { $0.id == (info["area"] as? String) } : nil
                let area = exact ?? c.flatMap { SkiAreas.catalog.near(c: $0, radius: 15_000).first }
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

    nonisolated private func presentation(of notification: UNNotification) async -> UNNotificationPresentationOptions {
        // Pistio is open: a friend request shows as the in-app prompt instead of a banner.
        let info = notification.request.content.userInfo
        let kind = info["kind"] as? String ?? ""
        if kind == "friend_message" || kind == "group_message" {
            // Straight into the thread (no fetch). That chat open: it's on screen already. Mid-run: just the list
            // (the server made it silent), except "Need help", which shows and rings.
            return await MainActor.run { () -> UNNotificationPresentationOptions in
                let m = self.model.messages.received(info)
                let urgent = (info["urgent"] as? String) == "1"
                if let m, self.model.visibleChat == m.chat(meId: self.model.userId), !urgent { return [] }
                if urgent { return [.banner, .list, .sound, .badge] }
                return self.model.recorder.isRecording ? [.list, .badge] : [.banner, .list, .badge]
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
