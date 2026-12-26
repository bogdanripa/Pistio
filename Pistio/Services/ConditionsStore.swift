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
    /// Area key (ConditionsAsk.key) → the last answer, with when it came.
    private var cache: [String: CachedConditions] = [:]
    private(set) var byKey: [String: ResortConditions] = [:]
    private(set) var loading: Set<String> = []
    @ObservationIgnored private let server: PistioServer
    private static let cacheKey = "conditionsCache2"

    init(server: PistioServer) {
        self.server = server
        if let saved = UserDefaults.standard.dictionary(forKey: Self.cacheKey) as? [String: String] {
            cache = saved.compactMapValues { PistioJson.shared.decodeCachedConditions(s: $0) }
            byKey = cache.mapValues(\.c)
        }
    }

    func cached(_ q: ConditionsAsk) -> ResortConditions? { byKey[q.key] }

    /// Asks the server unless what's on the phone is fresh (or [force]). Offline: the copy on the phone stays.
    func load(_ q: ConditionsAsk, force: Bool = false) async {
        let key = q.key
        #if DEBUG
        if let c = ReelScene.weather() { byKey[key] = c; return } // ad pictures: memory only, nothing asked
        #endif
        if !force, let c = cache[key], c.isFresh(now: Date().epoch) { return }
        guard server.hasSession, !loading.contains(key) else { return }
        loading.insert(key)
        defer { loading.remove(key) }
        do {
            let c = try await server.conditions(q)
            cache[key] = CachedConditions(c: c, fetchedAt: Date().epoch)
            byKey[key] = c
            save()
        } catch {
            if Task.isCancelled { return } // the view moved on (its map opened, or it closed): not a failure
            Diag.log("conditions", "load_failed", ["status": PistioServer.status(of: error)], level: "warn")
        }
    }

    #if DEBUG
    /// Screenshots and UI tests (`-demoBriefing YES`): conditions as if just loaded, today next to yesterday. Memory only.
    func debugBriefing(_ q: ConditionsAsk) {
        let f = DateFormatter(); f.dateFormat = "yyyy-MM-dd"; f.locale = Locale(identifier: "en_US_POSIX")
        let days: [(code: Int, hi: Int, lo: Int, snow: Double, sun: Double)] = [(0, -3, -9, 0, 7), (2, -4, -10, 0, 5), (73, -6, -12, 18, 0),
                                                                                (71, -5, -11, 0.3, 2), (3, -2, -8, 0, 1), (45, -1, -6, 0, 0), (1, 2, -4, 0, 6)]
        let forecast = days.enumerated().map { i, d in
            "{\"day\":\"\(f.string(from: Date().addingTimeInterval(Double(i) * 86400)))\",\"code\":\(d.code),\"hiC\":\(d.hi),\"loC\":\(d.lo),\"snowCm\":\(d.snow),\"sunH\":\(d.sun)}"
        }.joined(separator: ",")
        let json = """
        {"top":{"alt":2504,"tempC":-4,"code":0,"windKmh":12},"base":{"alt":1520,"tempC":1,"code":1,"windKmh":5},"forecast":[\(forecast)],
         "compare":{"day":"\(f.string(from: Date()))","utcOffsetS":\(TimeZone.current.secondsFromGMT()),"alt":2504,
          "today":{"tempC":-3,"feelsC":-6,"code":0,"sunH":7},"yesterday":{"tempC":-7,"feelsC":-11,"code":73,"sunH":2}},
         "webcams":[
          {"id":"tour","name":"Grostè, Campiglio","lat":46.23,"lon":10.82,"pageUrl":"https://webcamromania.ro/webcam-partii-de-schi/webcam-partia-clabucet/"},
          {"id":"tour-offline","name":"Carosello 3000","lat":46.23,"lon":10.82,"pageUrl":"https://webcam.invalid/"}]}
        """
        guard let c = PistioJson.shared.decodeConditions(s: json) else { return }
        cache[q.key] = CachedConditions(c: c, fetchedAt: Date().epoch)
        byKey[q.key] = c
    }
    #endif

    private func save() {
        // Only the 12 most recent areas.
        let keep = cache.sorted { $0.value.fetchedAt > $1.value.fetchedAt }.prefix(12)
        UserDefaults.standard.set(Dictionary(uniqueKeysWithValues: keep.map { ($0.key, PistioJson.shared.encodeCachedConditions(c: $0.value)) }),
                                  forKey: Self.cacheKey)
    }
}

/// More > Notifications: one switch per kind, kept on the server (every push checks it there). A copy stays on the
/// phone so the screen opens offline, and the arrival switch works with no signal.
@MainActor
@Observable
final class NotificationSettings {
    private(set) var prefs: NotifyPrefs
    @ObservationIgnored private let server: PistioServer
    /// The switches I flipped, until the server has heard.
    @ObservationIgnored private let actions: UploadStore
    private static let key = "notificationPrefs"

    init(server: PistioServer, actions: UploadStore) {
        self.server = server
        self.actions = actions
        prefs = UserDefaults.standard.string(forKey: Self.key).flatMap { PistioJson.shared.decodeNotificationPrefs(s: $0) }
            ?? NotifyPrefs(requests: true, friendDays: true, messages: true, groups: true, arrival: true, season: true, snow: true, updates: true, briefing: true, events: true, eventsNew: true, eventReminders: true, eventMessages: true)
    }

    func refresh() async {
        guard server.hasSession, let p = try? await server.notificationPrefs() else { return }
        keep(p.withWaiting(bodies: actions.bodies(UploadQueue.companion.KIND_SWITCH)))
    }

    func set(_ type: NotifyType, _ on: Bool) {
        Diag.log("ui", "setting", ["name": "notify_" + type.key, "on": on])
        keep(prefs.with(t: type, on: on))
        actions.add(kind: UploadQueue.companion.KIND_SWITCH, body: ServerApi.shared.setNotificationPref(key: type.key, on: on).body ?? "{}", urgent: true)
    }

    private func keep(_ p: NotifyPrefs) {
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
    @MainActor static func received(_ info: [AnyHashable: Any], last: Coordinate?, lastAt: Double?) async {
        let data = info.reduce(into: [String: String]()) { d, kv in
            if let k = kv.key as? String { d[k] = kv.value as? String ?? (kv.value as? NSNumber)?.stringValue }
        }
        guard SnowNotice.shared.shouldShow(data: data, lastKnown: last, lastKnownAt: lastAt.map { KotlinDouble(value: $0) }, now: Date().epoch, enabled: true),
              let cm = data["cm"].flatMap(Int.init), let lat = data["lat"].flatMap(Double.init), let lon = data["lon"].flatMap(Double.init) else {
            Diag.log("push", "snow_skipped", ["located": last != nil])
            return
        }
        let name = data["areaName"].flatMap { $0.isEmpty ? nil : $0 } ?? ""
        FreshSnow(cm: cm, areaName: name, lat: lat, lon: lon, at: Date()).save()
        let content = UNMutableNotificationContent()
        content.title = data["title"] ?? texts.cmOfFreshSnowAt(cm: cm, name: name)
        content.body = data["body"] ?? ""
        content.sound = .default
        content.userInfo = ["kind": "snow", "lat": lat, "lon": lon, "areaName": name]
        try? await UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "pistio.snow", content: content, trigger: nil))
        Diag.log("push", "snow_shown", ["cm": cm])
    }
}
