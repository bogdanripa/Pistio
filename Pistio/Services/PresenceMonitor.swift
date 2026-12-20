import Foundation
import CoreLocation
import UserNotifications
import UIKit
import Shared

/// Knows roughly where the skier is without draining the battery, so it can say
/// "Skiing at Campiglio? Start recording" on the mornings they forget to open the app.
///
/// iOS does the heavy lifting and relaunches the app in the background when needed:
/// - significant-location changes (cell/Wi-Fi, ~500 m steps): the cheap "where am I, roughly" signal,
///   at home and on the drive;
/// - region monitoring on the nearest ski areas (an "at" circle and a wider "near" one; iOS allows 20);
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
        guard model.settings.skiDayReminders, hasAlwaysPermission else {
            manager.stopMonitoringSignificantLocationChanges()
            manager.monitoredRegions.forEach { manager.stopMonitoring(for: $0) }
            return
        }
        manager.startMonitoringSignificantLocationChanges()
        armRegions(near: memory.last?.coordinate)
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
        }.prefix(20)
        for r in regions {
            let region = CLCircularRegion(center: r.center.cl, radius: min(r.radius, manager.maximumRegionMonitoringDistance), identifier: r.id)
            region.notifyOnEntry = true
            region.notifyOnExit = false
            manager.startMonitoring(for: region)
        }
    }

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
        // Re-pick the 20 nearest ski areas after a long move.
        if let before, before.distanceTo(other: sample.coordinate) > 50_000 { armRegions(near: sample.coordinate) }
    }

    /// At the ski area in the morning, not recording, automatic start on: watch GPS (for two hours at most) for the
    /// first lift ride or run. Otherwise stop watching.
    private func watchForSkiing(_ d: PresenceDecision, hour: Int, day: String) {
        let wanted = model.settings.autoStartDay && model.settings.skiDayReminders && !model.recorder.isRecording
            && d.place == .atResort && (7..<15).contains(hour) && autoStartedDay != day && memory.quietDay != day
        if wanted, watchingSince == nil {
            watchingSince = Date()
            detector.reset()
            manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
            manager.distanceFilter = 25
            manager.activityType = .fitness
            manager.pausesLocationUpdatesAutomatically = true
            manager.allowsBackgroundLocationUpdates = true
            manager.startUpdatingLocation()
        } else if !wanted, watchingSince != nil {
            stopWatching()
        }
    }

    private func stopWatching() {
        watchingSince = nil
        manager.stopUpdatingLocation()
        manager.allowsBackgroundLocationUpdates = false
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.distanceFilter = kCLDistanceFilterNone
    }

    /// One GPS fix while watching: a lift ride or a run starts the day; every few minutes the usual check runs too.
    private func watched(_ location: CLLocation) {
        guard let since = watchingSince else { return }
        if model.recorder.isRecording || Date().timeIntervalSince(since) > Self.watchFor { stopWatching(); return }
        guard location.verticalAccuracy >= 0, location.verticalAccuracy < 30, location.horizontalAccuracy < 50 else { return }
        let sample = PresenceSample(time: location.timestamp.timeIntervalSince1970,
                                    coordinate: Coordinate(latitude: location.coordinate.latitude, longitude: location.coordinate.longitude),
                                    altitude: KotlinDouble(value: location.altitude), speed: nil)
        guard detector.add(s: sample) != SkiStartDetector.Sign.none else { return }
        stopWatching()
        let day = location.timestamp.formatted(.iso8601.year().month().day())
        autoStartedDay = day
        model.selectedTab = .ski
        model.recorder.startRecording()
        clearNotifications()
        let sp = model.speech
        let name = policy(near: sample.coordinate).zoneOf(c: sample.coordinate).second?.name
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
                // GPS fixes come every few seconds while watching: the usual check every 5 minutes is plenty.
                if let t = self.lastHandled, Date().timeIntervalSince(t) < 300 { return }
            }
            self.handle(last)
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didEnterRegion region: CLRegion) {
        // Entering a ski area (or its approach): get one fresh fix and decide.
        Task { @MainActor in self.manager.requestLocation() }
    }

    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        Task { @MainActor in self.refresh() }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {}
}

extension PresenceMonitor: UNUserNotificationCenterDelegate {
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        let action = response.actionIdentifier
        let category = response.notification.request.content.categoryIdentifier
        let info = response.notification.request.content.userInfo
        let kind = info["kind"] as? String ?? ""
        await MainActor.run {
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
