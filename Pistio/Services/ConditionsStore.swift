import Foundation
import Observation
import UserNotifications
import Shared

/// Conditions at ski areas (weather top and base, forecast, skier reports, webcams): asked only when the
/// Conditions panel or a resort page opens, or the app comes to the front at a ski area, and kept on the phone
/// (20 minutes fresh, shown older when offline). Never polled.
@MainActor
@Observable
final class ConditionsStore {
    /// Area key (ConditionsQuery.key) → the last answer.
    private(set) var byKey: [String: Conditions] = [:]
    private(set) var loading: Set<String> = []
    @ObservationIgnored private let server: PistioServer
    private static let cacheKey = "conditionsCache"

    init(server: PistioServer) {
        self.server = server
        if let saved = UserDefaults.standard.dictionary(forKey: Self.cacheKey) as? [String: String] {
            byKey = saved.compactMapValues { PistioJson.shared.decodeConditions(s: $0) }
        }
    }

    func cached(_ q: ConditionsQuery) -> Conditions? { byKey[q.key] }

    /// Asks the server unless what's on the phone is fresh (or [force]). Offline: the copy on the phone stays.
    func load(_ q: ConditionsQuery, force: Bool = false) async {
        let key = q.key
        if !force, let c = byKey[key], c.isFresh(now: Date().epoch) { return }
        guard server.hasSession, !loading.contains(key) else { return }
        loading.insert(key)
        defer { loading.remove(key) }
        do {
            let c = try await server.conditions(q)
            byKey[key] = c.doCopy(top: c.top, base: c.base, forecast: c.forecast, reports: c.reports, webcams: c.webcams,
                                  skiersToday: c.skiersToday, fetchedAt: Date().epoch)
            save()
        } catch {
            Diag.log("conditions", "load_failed", ["status": PistioServer.status(of: error)], level: "warn")
        }
    }

    private func save() {
        // Only the 12 most recent areas.
        let keep = byKey.sorted { $0.value.fetchedAt > $1.value.fetchedAt }.prefix(12)
        UserDefaults.standard.set(Dictionary(uniqueKeysWithValues: keep.map { ($0.key, PistioJson.shared.encodeConditions(c: $0.value)) }),
                                  forKey: Self.cacheKey)
    }
}

/// More > Notifications: one switch per kind, kept on the server (every push checks it there). A copy stays on the
/// phone so the screen opens offline, and the arrival switch works with no signal.
@MainActor
@Observable
final class NotificationSettings {
    private(set) var prefs: NotificationPrefs
    private(set) var failed = false
    @ObservationIgnored private let server: PistioServer
    private static let key = "notificationPrefs"

    init(server: PistioServer) {
        self.server = server
        prefs = UserDefaults.standard.string(forKey: Self.key).flatMap { PistioJson.shared.decodeNotificationPrefs(s: $0) }
            ?? NotificationPrefs(requests: true, friendDays: true, messages: true, groups: true, arrival: true, season: true, snow: true, updates: true)
    }

    func refresh() async {
        guard server.hasSession, let p = try? await server.notificationPrefs() else { return }
        keep(p)
    }

    func set(_ key: String, _ on: Bool) async {
        let before = prefs
        keep(prefs.with(key: key, on: on))
        do { keep(try await server.setNotificationPref(key, on)); failed = false }
        catch { keep(before); failed = true }
    }

    private func keep(_ p: NotificationPrefs) {
        prefs = p
        UserDefaults.standard.set(PistioJson.shared.encodeNotificationPrefs(p: p), forKey: Self.key)
    }
}

/// The last fresh-snow push this phone showed, for the "Fresh snow near you" row on the away card (two days).
struct FreshSnow: Codable {
    let cm: Int
    let areaName: String
    let lat: Double
    let lon: Double
    let at: Date

    private static let key = "freshSnow"

    static var latest: FreshSnow? {
        guard let d = UserDefaults.standard.data(forKey: key), let s = try? JSONDecoder().decode(FreshSnow.self, from: d),
              Date().timeIntervalSince(s.at) < 48 * 3600 else { return nil }
        return s
    }

    func save() { UserDefaults.standard.set(try? JSONEncoder().encode(self), forKey: Self.key) }

    /// A silent kind=snow push: shown only when the last place this phone knows is within radiusKm.
    @MainActor static func received(_ info: [AnyHashable: Any], last: Coordinate?) async {
        let data = info.reduce(into: [String: String]()) { d, kv in
            if let k = kv.key as? String { d[k] = kv.value as? String ?? (kv.value as? NSNumber)?.stringValue }
        }
        guard SnowPush.shared.shouldShow(last: last, data: data),
              let cm = data["cm"].flatMap(Int.init), let lat = data["lat"].flatMap(Double.init), let lon = data["lon"].flatMap(Double.init) else {
            Diag.log("push", "snow_skipped", ["located": last != nil])
            return
        }
        let name = data["areaName"].flatMap { $0.isEmpty ? nil : $0 } ?? ""
        FreshSnow(cm: cm, areaName: name, lat: lat, lon: lon, at: Date()).save()
        let content = UNMutableNotificationContent()
        content.title = data["title"] ?? "\(cm) cm of fresh snow at \(name)"
        content.body = data["body"] ?? ""
        content.sound = .default
        content.userInfo = ["kind": "snow", "lat": lat, "lon": lon, "areaName": name]
        try? await UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "pistio.snow", content: content, trigger: nil))
        Diag.log("push", "snow_shown", ["cm": cm])
    }
}
