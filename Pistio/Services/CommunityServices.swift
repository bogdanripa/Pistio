import Foundation
import Observation
import UserNotifications
import Shared

/// Where you ski is automatic: a known area around you opens by itself, otherwise OpenStreetMap is
/// asked which ski area you're in. Far from any, no ski area is open.
@MainActor
@Observable
final class AutoResort {
    /// "Welcome to …" on the Ski tab, set when an area opens because you arrived there.
    var welcome: String?
    /// Away from the slopes: the nearest ski area, for the "You're not at a ski area" card.
    var nearest: NearestArea?
    @ObservationIgnored private var lastNearestLookup: Coordinate?
    @ObservationIgnored private let resorts: ResortStore
    @ObservationIgnored private var busy = false
    @ObservationIgnored private var manualUntil: Double = 0
    @ObservationIgnored private var lastLookup: (Coordinate, Double)?

    init(resorts: ResortStore) { self.resorts = resorts }

    func pickedByHand() { manualUntil = Date().epoch + 2 * 3600 }

    var known: [ResortInfo] {
        resorts.downloaded + resorts.presets.filter { p in !resorts.downloaded.contains { $0.id == p.id } }
    }

    func onLocation(_ c: Coordinate) {
        let now = Date().epoch
        guard !busy, now >= manualUntil, !resorts.isLoading else { return }
        if let open = resorts.currentInfo {
            if open.box.expanded(metres: ResortFinder.shared.MARGIN).contains(c: c) { return }
            // Well away from it (driving home): close it; the ski area always follows where you are.
            if !open.box.expanded(metres: 15_000).contains(c: c) { resorts.close(); welcome = nil }
        }
        if let k = ResortFinder.shared.known(c: c, areas: known) { open(k); return }
        if let (at, when) = lastLookup, at.distanceTo(other: c) < 3_000, now - when < 30 * 60 { return }
        lastLookup = (c, now)
        busy = true
        Task {
            defer { busy = false }
            guard let data = try? await resorts.overpass(ResortFinder.shared.query(c: c)),
                  let json = String(data: data, encoding: .utf8),
                  let found = ResortFinder.shared.parse(json: json, c: c, minWays: 8) else {
                await findNearest(c)
                return
            }
            open(found)
        }
    }

    /// Not at a ski area: which one is closest (once every 20 km).
    private func findNearest(_ c: Coordinate) async {
        guard resorts.currentInfo == nil else { return }
        if let last = lastNearestLookup, last.distanceTo(other: c) < 20_000, nearest != nil { return }
        lastNearestLookup = c
        nearest = ResortFinder.shared.nearest(json: nil, c: c, known: known)
        let data = try? await resorts.overpass(ResortFinder.shared.nearestQuery(c: c))
        if let data, let json = String(data: data, encoding: .utf8) {
            nearest = ResortFinder.shared.nearest(json: json, c: c, known: known)
        }
    }

    func open(_ info: ResortInfo) {
        guard resorts.currentInfo?.id != info.id else { return }
        busy = true
        Task {
            await resorts.select(info)
            if resorts.currentInfo?.id == info.id { welcome = info.name; nearest = nil }
            busy = false
        }
    }
}

/// "George is nearby": spoken and as a notification, only when George was away for a while
/// (the shared `NearbyFriends` decides).
@MainActor
@Observable
final class NearbyAnnouncer {
    /// The latest alert, for the in-app banner.
    var last: NearbyAlert?
    @ObservationIgnored private let detector = NearbyFriends()
    @ObservationIgnored private let speak: (String) -> Void
    private static let key = "nearbyMemory"

    init(speak: @escaping (String) -> Void) { self.speak = speak }

    private var memory: NearbyMemory {
        get { UserDefaults.standard.string(forKey: Self.key).flatMap { try? PistioJson.shared.decodeNearby(s: $0) }
            ?? NearbyMemory(lastNear: [:], lastAnnounced: [:]) }
        set { UserDefaults.standard.set(PistioJson.shared.encodeNearby(m: newValue), forKey: Self.key) }
    }

    /// Not chatty: speaks at most once every 10 minutes, never while skiing downhill (the banner and
    /// a quiet notification still show), and several friends at once become one line.
    @ObservationIgnored private var lastSpoken: Date = .distantPast

    func check(me: Coordinate?, friends: [Sighting], active: Bool, skiing: Bool, speech: Speech) {
        let result = detector.check(me: me, friends: friends, memory: memory, now: Date().epoch, active: active, speech: speech)
        if let mem = result.second { memory = mem }
        let alerts = (result.first as? [NearbyAlert]) ?? []
        if let first = alerts.first, !skiing, Date().timeIntervalSince(lastSpoken) >= 600 {
            lastSpoken = Date()
            speak(alerts.count == 1 ? first.spoken
                  : speech.t(en: "\(alerts.count) friends are nearby.", ro: "\(alerts.count) prieteni sunt în apropiere."))
        }
        for a in alerts {
            last = a
            let content = UNMutableNotificationContent()
            content.title = a.title
            content.body = a.text
            UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "pistio.nearby.\(a.friendId)", content: content, trigger: nil))
        }
    }
}

/// "Report a problem" outbox: kept on the phone until the backend accepts reports.
@MainActor
@Observable
final class ProblemStore {
    private(set) var all: [ProblemReport] = []
    private var url: URL { FileStore.directory("community").appendingPathComponent("problems.json") }

    func load() { all = FileStore.read(url) { try PistioJson.shared.decodeProblems(s: $0) } ?? [] }

    func submit(_ r: ProblemReport) {
        all.append(r)
        FileStore.writeText(PistioJson.shared.encodeProblems(list: all), to: url)
    }
}
