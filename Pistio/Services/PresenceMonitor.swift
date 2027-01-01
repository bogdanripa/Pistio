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
/// The decisions are shared with Android: `PresencePolicy` (when to nudge, once a day, "Not today") and `AutoStart`
/// (when to watch the lifts, when a burst may run, when the day starts or ends by itself).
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
        // Saved: iOS closes the app overnight or for memory, and a lift fence then starts it from nothing.
        // Before the delegate: iOS answers it at once, and that arms the regions again.
        let store = UserDefaults.standard
        let auto = AutoStart(saved: store.string(forKey: Self.autoStartKey)) { UserDefaults.standard.set($0, forKey: PresenceMonitor.autoStartKey) }
        // Builds up to 42 kept these in keys of their own.
        if let day = store.string(forKey: "autoStartedDay") { auto.started(day: day) }
        ["autoStartedDay", "presenceLiftFences", "presenceLastBurst"].forEach { store.removeObject(forKey: $0) }
        self.auto = auto
        super.init()
        if let area = auto.area { Diag.log("presence", "lift_fences_restored", ["count": auto.fences.count, "area": area]) }
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.showsBackgroundLocationIndicator = false
        manager.allowsBackgroundLocationUpdates = false
        // Builds up to 28 started significant-change monitoring, which iOS keeps running across launches and
        // updates (the status-bar arrow) until the app stops it: stop it, and visits, every launch. A day that's
        // recording needs it (LocationRecorder), and turns it off itself.
        if !model.recorder.isRecording { manager.stopMonitoringSignificantLocationChanges() }
        manager.stopMonitoringVisits()
        manager.stopUpdatingLocation()
        Diag.log("location", "slc_stopped", ["recording": model.recorder.isRecording, "regions": manager.monitoredRegions.count])
        center.delegate = self
        let sp = model.speech
        center.setNotificationCategories([
            UNNotificationCategory(identifier: Self.welcomeCategory, actions: [], intentIdentifiers: []),
            UNNotificationCategory(identifier: Self.friendsCategory, actions: [], intentIdentifiers: []),
            UNNotificationCategory(identifier: Self.autoCategory, actions: [
                UNNotificationAction(identifier: "undo", title: sp.texts.undo, options: [.destructive]),
            ], intentIdentifiers: []),
            UNNotificationCategory(identifier: Self.startCategory, actions: [
                UNNotificationAction(identifier: "start", title: sp.texts.start, options: [.foreground]),
                UNNotificationAction(identifier: "notToday", title: sp.texts.notToday),
            ], intentIdentifiers: []),
            UNNotificationCategory(identifier: Self.finishCategory, actions: [
                UNNotificationAction(identifier: "finish", title: sp.texts.finish, options: [.foreground]),
                UNNotificationAction(identifier: "keep", title: sp.texts.keepGoing),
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
    nonisolated private static let autoStartKey = "presenceAutoStart"

    /// Every decision about starting (and ending) the day by itself.
    private let auto: AutoStart
    private var lastHandled: Date?

    /// yyyy-mm-dd where the skier is.
    private static func localDay(_ date: Date) -> String {
        let c = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
    }

    /// What `auto` decides with.
    private var moment: AutoStart.Moment {
        let now = Date()
        return AutoStart.Moment(time: now.timeIntervalSince1970, day: Self.localDay(now), hour: Int32(Calendar.current.component(.hour, from: now)),
                                enabled: model.settings.autoStartDay && monitoring, recording: model.recorder.isRecording, quietDay: memory.quietDay)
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
        // Significant-change monitoring keeps the status-bar location arrow on all the time: only while a day records.
        if !model.recorder.isRecording { manager.stopMonitoringSignificantLocationChanges() }
        guard model.settings.skiDayReminders, hasAlwaysPermission else {
            endBurst("none")
            _ = auto.disarm()
            manager.monitoredRegions.forEach { manager.stopMonitoring(for: $0) }
            Diag.log("presence", "off", ["reminders": model.settings.skiDayReminders, "always": hasAlwaysPermission])
            return
        }
        armRegions(near: memory.last?.coordinate)
        Self.scheduleRefresh()
        if UIApplication.shared.applicationState == .active { checkHere() }
    }

    /// The app came on screen (or was just allowed to know where I am): where am I? iOS says when I enter a circle, not
    /// that I'm already in one, so someone who opens Pistio at the ski area would get no lift fences for hours. The
    /// map's GPS is on by now, so this costs nothing more.
    func checkHere() {
        guard monitoring else { return }
        if let t = lastAsked, Date().timeIntervalSince(t) < 60 { return }
        lastAsked = Date()
        Diag.log("presence", "check_here")
        oneFix(coarse: false)
    }
    private var lastAsked: Date?

    /// The day just ended on screen: where am I? Skiers put the phone away right after Finish, and iOS may not run Pistio
    /// again before the next morning's first lift, whose fences this check puts up.
    func dayEnded() {
        guard UIApplication.shared.applicationState == .active else { return }
        lastAsked = nil
        checkHere()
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

    private static let morningCheckKey = "presenceMorningCheck"

    /// The check wanted just after 7:00, while I'm staying at a ski area. Kept: iOS holds one request at a time, and a
    /// launch in between would put the usual one in its place.
    private static var morningCheck: Date? {
        get { (UserDefaults.standard.object(forKey: morningCheckKey) as? Date).flatMap { $0 > Date() ? $0 : nil } }
        set { UserDefaults.standard.set(newValue, forKey: morningCheckKey) }
    }

    /// The next check: in about 6 hours, or at the time of the morning check (one request at a time: this replaces the last).
    static func scheduleRefresh() {
        let r = BGAppRefreshTaskRequest(identifier: refreshTask)
        r.earliestBeginDate = morningCheck ?? Date(timeIntervalSinceNow: 6 * 3600)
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
        guard !bursting else { return }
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
        center.requestAuthorization(options: [.alert, .sound]) { granted, _ in
            Task { @MainActor in Diag.log("permission", "notifications_result", ["granted": granted, "from": "ski_day"]) }
        }
        Diag.log("permission", "always_ask", ["status": "\(manager.authorizationStatus.rawValue)"])
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
        manager.requestAlwaysAuthorization()
        refresh()
    }

    private func armRegions(near here: Coordinate?) {
        let stale = manager.monitoredRegions
        stale.forEach { manager.stopMonitoring(for: $0) }
        Diag.log("presence", "regions_cleaned", ["removed": stale.count])
        // The lift bases of the ski area I'm at (before the day starts), then the ski areas around with what's left.
        for b in auto.fences {
            let region = CLCircularRegion(center: b.center.cl, radius: LiftBases.shared.RADIUS_METRES, identifier: b.id)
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
        }.prefix(max(0, (here == nil ? 20 : 19) - auto.fences.count))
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
        Diag.log("presence", "armed", ["regions": regions.count, "lifts": auto.fences.count, "movedAway": here != nil, "nearestKm": nearestKm ?? -1])
    }

    // MARK: Lift-base fences (before the day starts, instead of background GPS)

    /// At most this many: iOS watches 20 circles in all.
    private static let maxLiftFences: Int32 = 14

    /// Watch [area]'s lift bases. Its map may still be loading (just arrived): wait for it a little, else no fences
    /// (then only the "Skiing? Start" notification) until the next check.
    private func armLiftFences(_ area: ResortInfo, near here: Coordinate) {
        let task = UIApplication.shared.beginBackgroundTask(withName: "liftFences")
        Task { @MainActor in
            defer { UIApplication.shared.endBackgroundTask(task) }
            var map = await self.model.resorts.savedMap(area)
            for _ in 0..<20 where map == nil {
                try? await Task.sleep(for: .seconds(1))
                map = self.model.resorts.loadedMap(area.id)
            }
            guard let arming = self.auto.arm(area: area.id, map: map, near: here, max: Self.maxLiftFences, now: self.moment) else { return }
            if let why = arming.why {
                Diag.log("presence", "lift_fences", ["count": 0, "area": area.id, "why": why])
            } else {
                Diag.log("presence", "lift_fences", ["count": arming.fences.count, "area": area.id, "main": Int(arming.mainLifts)])
            }
            guard self.auto.area == area.id else { return }
            self.armRegions(near: here)
            // Standing at a lift already counts as getting there: iOS won't say so for a new fence I'm inside of.
            if let at = arming.fences.first(where: { $0.center.distanceTo(other: here) <= LiftBases.shared.RADIUS_METRES }) {
                self.liftFence(at.id, entered: true)
            }
        }
    }

    private func disarmLiftFences(reason: String) {
        guard let area = auto.disarm() else { return }
        Diag.log("presence", "lift_fences_off", ["area": area, "reason": reason])
        armRegions(near: memory.last?.coordinate)
    }

    /// Got to or left a lift's bottom station: a short precise look for a lift ride or a run.
    private func liftFence(_ id: String, entered: Bool) {
        endOverdueBurst()
        let now = moment, reason = entered ? "enter" : "exit"
        let lift = String(id.dropFirst(LiftBases.shared.PREFIX.count))
        if let why = auto.fence(id: id, entered: entered, now: now) {
            Diag.log("presence", "burst_skip", ["reason": reason, "fence": lift, "why": why])
            if auto.stale(now: now) != nil { disarmLiftFences(reason: why) }
            return
        }
        Diag.log("presence", "burst_start", ["reason": reason, "fence": lift])
        startBurst()
    }

    /// GPS on outside a recording: only a burst. For the background check.
    var bursting: Bool { auto.bursting }

    private static let movedAwayId = "pistio.movedAway"
    private static let movedAwayRadius: CLLocationDistance = 30_000
    private var armedAround: Coordinate?

    private func handle(_ location: CLLocation) {
        let cal = Calendar.current
        let day = Self.localDay(location.timestamp)
        let sample = PresenceSample(time: location.timestamp.timeIntervalSince1970, coordinate: Coordinate(latitude: location.coordinate.latitude, longitude: location.coordinate.longitude),
                                    altitude: location.verticalAccuracy >= 0 ? KotlinDouble(value: location.altitude) : nil,
                                    speed: location.speed >= 0 ? KotlinDouble(value: location.speed) : nil)
        let before = memory.last?.coordinate
        let decision = policy(near: sample.coordinate).decide(sample: sample, memory: memory, isRecording: model.recorder.isRecording,
                                     localHour: Int32(cal.component(.hour, from: location.timestamp)), localDay: day,
                                     speech: model.speech, remindersOn: model.settings.skiDayReminders)
        memory = decision.memory
        lastHandled = Date()
        let step = auto.atCheck(d: decision, now: moment)
        switch step.action {
        case .stopDay:
            // Started by itself today and now well away from the ski area: stop and save, and say so.
            Diag.log("presence", "auto_stop", ["reason": step.reason])
            model.recorder.stopRecording()
            auto.stopped()
            notifyAuto(title: model.speech.texts.savedYourSkiDay,
                       body: model.speech.texts.youLeftTheSkiArea, undo: false)
            return
        case .arm:
            if let area = decision.resort { armLiftFences(area, near: sample.coordinate) }
        case .disarm:
            endBurst("none")
            disarmLiftFences(reason: step.reason)
        default: break
        }
        // At the ski area outside skiing hours: look again when they start, not in 6 hours.
        let start = step.checkAtStart ? cal.nextDate(after: Date(), matching: DateComponents(hour: Int(AutoStart.companion.FIRST_HOUR), minute: 1), matchingPolicy: .nextTime) : nil
        if start != Self.morningCheck {
            Self.morningCheck = start
            Self.scheduleRefresh()
        }
        if let n = decision.nudge {
            // "Welcome to Sinaia" is an arrival notice: More > Notifications can turn it off (start reminders stay).
            // With the app on screen there's no need to say it: the area is open, with its START button.
            let onScreen = n.kind != .finish && UIApplication.shared.applicationState == .active
            let shown = !onScreen && (n.kind != .welcome || model.notificationSettings.prefs.arrival)
            if shown { notify(n) }
            Diag.log("presence", "nudge", ["kind": n.kind.name.lowercased(), "area": n.resortId, "shown": shown])
            // Arriving: get the piste map ready before the app is even opened.
            if n.kind != .finish, let r = decision.resort {
                // Not over an area being explored on screen.
                if !(onScreen && model.autoResort.browsing) { model.autoResort.open(r) }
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

    // MARK: The burst at a lift base: precise GPS for a few minutes, the only location use outside a recording

    /// Ends it on time even if no fix comes.
    private var burstTimeout: Task<Void, Never>?
    /// A burst ends after this long with no lift ride or run (`-burstSeconds` shortens it in DEBUG tests).
    private static var burstSeconds: Double {
        #if DEBUG
        let t = UserDefaults.standard.double(forKey: "burstSeconds"); if t > 0 { return t }
        #endif
        return AutoStart.companion.BURST_S
    }

    private func startBurst() {
        manager.activityType = .fitness
        manager.allowsBackgroundLocationUpdates = true
        manager.showsBackgroundLocationIndicator = false
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
        // No distance filter: without the background indicator, iOS 16.4+ may suspend an app that sets one
        // (https://developer.apple.com/forums/thread/726945). With 10 m here (builds up to 59) a
        // real skier's phone went quiet in a burst, and the timer below with it.
        manager.distanceFilter = kCLDistanceFilterNone
        manager.pausesLocationUpdatesAutomatically = false
        manager.startUpdatingLocation()
        burstTimeout = Task { @MainActor in
            try? await Task.sleep(for: .seconds(Self.burstSeconds))
            // Late: the app slept. The fixes iOS kept meanwhile come now, and may show the ride.
            if !Task.isCancelled, self.auto.overdue(time: Date().timeIntervalSince1970 - 5) { try? await Task.sleep(for: .seconds(2)) }
            if !Task.isCancelled { self.endBurst("timeout") }
        }
    }

    /// The timer sleeps when iOS suspends the app: whatever wakes it ends a burst that's past its time.
    private func endOverdueBurst() {
        if auto.overdue(time: Date().timeIntervalSince1970) { endBurst("timeout") }
    }

    /// The burst ends: lift | run (the day starts) | none (started by hand, not today, left) | timeout.
    private func endBurst(_ result: String) {
        guard let b = auto.endBurst(time: Date().timeIntervalSince1970) else { return }
        burstTimeout?.cancel()
        Diag.log("presence", "burst_end", ["result": result, "reason": b.transition, "fence": String(b.fence.dropFirst(LiftBases.shared.PREFIX.count)),
                                           "fixes": Int(b.fixes), "s": Int(b.seconds), "longest_gap_s": Int(b.longestGap)])
        manager.stopUpdatingLocation()
        manager.allowsBackgroundLocationUpdates = false
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.distanceFilter = kCLDistanceFilterNone
    }

    /// One fix during a burst: a lift ride or a run starts the day.
    private func burstFix(_ location: CLLocation) {
        guard bursting else { return }
        if model.recorder.isRecording { endBurst("none"); return }
        let sample = PresenceSample(time: location.timestamp.timeIntervalSince1970,
                                    coordinate: Coordinate(latitude: location.coordinate.latitude, longitude: location.coordinate.longitude),
                                    altitude: KotlinDouble(value: location.altitude), speed: nil)
        let sign = auto.burstFix(s: sample, accuracy: location.horizontalAccuracy, altitudeAccuracy: location.verticalAccuracy)
        guard sign != SkiStartDetector.Sign.none else { return }
        endBurst(sign == SkiStartDetector.Sign.lift ? "lift" : "run")
        auto.started(day: Self.localDay(Date()), time: Date().epoch)
        disarmLiftFences(reason: "auto_started")
        model.selectedTab = .ski
        model.recorder.startRecording()
        clearNotifications()
        let sp = model.speech
        let area = policy(near: sample.coordinate).zoneOf(c: sample.coordinate).second
        Diag.log("presence", "auto_start", ["sign": "\(sign)", "area": area?.id ?? ""])
        let name = area?.name
        notifyAuto(title: name.map { sp.texts.startedYourSkiDayAt(name: $0) }
                       ?? sp.texts.startedYourSkiDay,
                   body: sp.texts.youreOnTheSlopesSo, undo: true)
    }

    /// Undo on the Ski screen: whether the recording there started by itself a little while ago.
    var undo: AutoStart.Undo {
        guard model.recorder.isRecording else { return .hidden }
        #if DEBUG
        // Screen tour: `-forceUndo YES`, as if the day had started by itself ten minutes ago.
        if UserDefaults.standard.bool(forKey: "forceUndo") { return .ask }
        #endif
        return auto.undo(now: Date().epoch, since: model.recorder.points.first.map { KotlinDouble(value: $0.time) })
    }

    /// Not skiing after all: the recording goes, and nothing more starts (or reminds) today.
    func undoAutoStart(from: String) {
        Diag.log("presence", "auto_undo", ["points": model.recorder.points.count, "from": from])
        model.recorder.discardRecording()
        memory = policy.quietToday(memory: memory, localDay: Self.localDay(Date()))
        auto.undone()
        disarmLiftFences(reason: "undo")
        center.removeDeliveredNotifications(withIdentifiers: ["pistio.presence.auto"])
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
                undoAutoStart(from: "notification")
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
            if action == "notToday" {
                memory = policy.quietToday(memory: memory, localDay: Self.localDay(Date()))
                endBurst("none")
                disarmLiftFences(reason: "not_today")
            }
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
            if self.bursting {
                for l in locations { self.burstFix(l) }
                self.endOverdueBurst()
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
            // "Meeting point: Rifugio Graffer": the Ski screen, where its card has "Take me there".
            if kind == "meet_up" {
                self.model.selectedTab = .ski
                Task { await self.model.rideShares.poll(); if info["groupId"] != nil { await self.model.refreshFriends() } }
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
            // An event, or several new ones: its page, or the list.
            if kind == "event" { self.model.openEvent(slug: info["slug"] as? String); return }
            // "New Pistio version": straight to where it's installed from (the App Store for App Store installs).
            if kind == "update" {
                let link = AppUpdate.channel == "appstore" ? "https://apps.apple.com/app/pistio/id6848737771" : (info["url"] as? String ?? "")
                if let url = URL(string: link) { UIApplication.shared.open(url) }
                return
            }
            // Location switched off or limited during a day: Pistio's settings, where it's turned on.
            if kind == "recording_problem" {
                if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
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
                // Signed out without signal: the server may not have heard yet.
                guard self.model.account.account != nil else { return [] }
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
        if kind == "meet_up" {
            // For a group: its chat has it too.
            let group = info["groupId"] != nil
            await MainActor.run { Task { await self.model.rideShares.poll(); if group { await self.model.refreshFriends() } } }
            // The server left the sound out if they're on a run; then the list is enough too.
            return notification.request.content.sound == nil ? [.list] : [.banner, .list, .sound]
        }
        if kind.hasPrefix("friend_") {
            await MainActor.run { Task { await self.model.connectServer() } }
            // "Filip started skiing" isn't asked about in the app: a quiet banner (the server already made it silent while I ski).
            return kind == "friend_day" ? [.banner, .list] : [.list]
        }
        return [.banner, .sound]
    }
}
