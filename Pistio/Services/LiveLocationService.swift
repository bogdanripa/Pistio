import Foundation
import UIKit
import Observation
import Shared

/// A friend as seen on the group screen.
struct Friend: Identifiable, Hashable {
    var id: String
    var name: String
    var ability: AppSettings.Ability
    var position: Coordinate
    var updatedAt: Date
    var activity: ActivityKind
    /// Slope or lift they're on, if matched.
    var currentWay: String?
    /// Battery % at `updatedAt`, if they share it.
    var battery: Int? = nil
    /// They paused sharing on purpose (Life360's "location paused"), as opposed to losing signal.
    var sharingPaused = false
    /// Recording a day right now, as the server says (nil: an older server, or demo friends).
    var skiing: Bool? = nil

    func isStale(now: Date = Date()) -> Bool { now.timeIntervalSince(updatedAt) > 180 }

    var participant: Participant {
        Participant(id: id, displayName: name, position: position, profile: ability.profile,
                    updatedAt: updatedAt.epoch)
    }
}

/// Live location sharing. Locations are shared only while the user opts in, only with the
/// selected group. The production implementation needs a backend (see README); the demo
/// implementation lets the UI and meet-up logic be exercised on the mountain or in the simulator.
@MainActor
protocol LiveLocationService: AnyObject {
    var friends: [Friend] { get }
    var isDemo: Bool { get }
    func publish(_ point: TrackPoint, activity: ActivityKind)
    func refresh(around map: ResortMap?)
}

@MainActor
@Observable
final class DemoFriendsService: LiveLocationService {
    /// Demo friends exist only for guests ("Continue without an account"), never for a signed-in user.
    @ObservationIgnored var enabled: () -> Bool = { false }
    private var demoFriends: [Friend] = []
    var friends: [Friend] { enabled() ? demoFriends : [] }
    var isDemo: Bool { enabled() }

    func publish(_ point: TrackPoint, activity: ActivityKind) {}

    /// Places three demo friends on slopes/lifts of the loaded resort.
    func refresh(around map: ResortMap?) {
        guard enabled(), let map, !map.catalog.isEmpty else { demoFriends = []; return }
        let catalog = map.catalog
        let names: [(String, AppSettings.Ability)] = [("Ana", .advanced), ("Mihai", .intermediate), ("Ioana", .beginner)]
        demoFriends = names.enumerated().map { i, entry in
            let way = catalog[(i * 7 + 3) % catalog.count]
            let pos = way.geometry[way.geometry.count / 2]
            return Friend(id: "demo-\(i)", name: "\(entry.0) (demo)", ability: entry.1, position: pos,
                          updatedAt: Date().addingTimeInterval(i == 2 ? -400 : -20),
                          activity: way.isLift ? .lift : (i == 1 ? .stopped : .skiing),
                          currentWay: way.displayName)
        }
    }
}

/// Live locations through the friends server: my position goes up while I record (at most every
/// 10 s), my friends' come down every 15 s while the app is open or I'm recording, and every
/// minute otherwise. Guests get the demo friends instead. Nothing is asked without a session; when the
/// server is down or restarting, polls back off (15 s doubling to 10 min, with jitter) and the failure is
/// logged once per streak.
@MainActor
@Observable
final class ServerFriendsService: LiveLocationService {
    @ObservationIgnored let demo = DemoFriendsService()
    @ObservationIgnored private let server: PistioServer
    @ObservationIgnored var isGuest: () -> Bool = { false }
    @ObservationIgnored var sharing: () -> Bool = { false }
    @ObservationIgnored var recording: () -> Bool = { false }
    /// While the recording is paused, the last fix: re-shared every minute so friends see "paused", not "last seen".
    @ObservationIgnored var pausedAt: () -> TrackPoint? = { nil }
    @ObservationIgnored var currentWay: () -> String? = { nil }
    /// The ski area you're in: friends see you only when they're at the same one (the server compares).
    @ObservationIgnored var currentArea: () -> String? = { nil }
    /// Where I am now and the ski area I'm in, when the app knows (nil while recording, browsing another
    /// area, or sharing is off). Lets the poll find friends already skiing before my own day starts.
    @ObservationIgnored var here: () -> (Coordinate, String?)? = { nil }
    @ObservationIgnored var currentAreaName: () -> String? = { nil }
    /// When today's recording started (nil when not recording a real day).
    @ObservationIgnored var dayStart: () -> Double? = { nil }
    /// Set by the app: polling is quicker while someone is looking.
    @ObservationIgnored var foreground = true
    /// When the server last answered (the list above is what it said then).
    private(set) var loadedAt: Date?

    private var serverFriends: [Friend] = []
    var friends: [Friend] { isGuest() ? demo.friends : serverFriends }
    var isDemo: Bool { isGuest() }

    @ObservationIgnored private var lastSent = Date.distantPast
    @ObservationIgnored private var lastPoll = Date.distantPast
    @ObservationIgnored private let backoff = Backoff(baseS: 15, maxS: 600)
    @ObservationIgnored private var pausedSent = false
    @ObservationIgnored private var loop: Task<Void, Never>?

    init(server: PistioServer) {
        self.server = server
        demo.enabled = { [weak self] in self?.isGuest() ?? false }
        loop = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                let busy = self.foreground || self.recording()
                if !self.isGuest() && self.server.hasSession {
                    if (busy || Date().timeIntervalSince(self.lastPoll) > 120) && self.backoff.ready(now: Date().epoch) {
                        await self.poll()
                    }
                    // Turned sharing off: friends see "location paused" instead of a stale dot.
                    if !self.sharing() && !self.pausedSent {
                        if (try? await self.server.pauseLocation()) != nil { self.pausedSent = true }
                    }
                    if self.sharing() { self.pausedSent = false }
                    // Paused: low-power fixes come rarely (only after moving 50 m).
                    if let p = self.pausedAt(), Date().timeIntervalSince(self.lastSent) > 60 { self.publish(p, activity: .stopped) }
                }
                try? await Task.sleep(for: .seconds(busy ? 15 : 60))
            }
        }
    }

    func publish(_ point: TrackPoint, activity: ActivityKind) {
        guard !isGuest(), server.hasSession, sharing(), Date().timeIntervalSince(lastSent) >= 10 else { return }
        lastSent = Date()
        let way = currentWay()
        let area = currentArea()
        let areaName = currentAreaName()
        let dayStart = dayStart()
        let battery: Int? = {
            UIDevice.current.isBatteryMonitoringEnabled = true
            let level = UIDevice.current.batteryLevel
            return level >= 0 ? Int((level * 100).rounded()) : nil
        }()
        Task {
            do {
                try await server.putLocation(point.coordinate, altitude: point.altitude?.doubleValue,
                                             activity: activity, way: way, battery: battery, area: area,
                                             dayStart: dayStart, areaName: areaName)
            } catch { lastSent = .distantPast }
        }
    }

    func refresh(around map: ResortMap?) {
        if isGuest() { demo.refresh(around: map); return }
        guard server.hasSession, backoff.ready(now: Date().epoch) else { return }
        Task { await poll() }
    }

    /// Rides friends share (and mine), fetched in the same loop right after their locations.
    @ObservationIgnored var afterPoll: (() async -> Void)?

    private func poll() async {
        // Same server: when it can't answer for locations, shares wait for the next round too.
        if await pollLocations() { await afterPoll?() }
    }

    /// True when the server answered.
    private func pollLocations() async -> Bool {
        guard server.hasSession else { return false }
        lastPoll = Date()
        let list: [PistioServer.Location]
        do { list = try await server.locations(here: sharing() ? here() : nil) } catch {
            let status = PistioServer.status(of: error)
            // Signed out on the server: the token is gone, so polling stops by itself (see onSessionLost).
            if Backoff.companion.isSignedOut(status: Int32(status)) { return false }
            if backoff.failed(now: Date().epoch) {
                Diag.error("friends", "locations_failed", error,
                           ["status": status, "retryInS": Int(backoff.waitS(now: Date().epoch))])
            }
            return false
        }
        let ended = backoff.succeeded()
        if ended > 0 { Diag.log("friends", "locations_recovered", ["failures": Int(ended)]) }
        serverFriends = list.map { l in
            Friend(id: l.id, name: l.name, ability: .intermediate,
                   position: l.position ?? Coordinate(latitude: 0, longitude: 0), updatedAt: l.updatedAt,
                   activity: l.activity ?? .stopped, currentWay: l.way, battery: l.battery,
                   sharingPaused: l.paused || l.position == nil, skiing: l.skiing)
        }
        loadedAt = Date()
        return true
    }
}
