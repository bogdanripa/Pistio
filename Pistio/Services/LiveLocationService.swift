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
    /// Their phone was plugged in at `updatedAt`, when known.
    var charging: Bool? = nil
    /// They paused sharing on purpose (Life360's "location paused"), as opposed to losing signal.
    var sharingPaused = false
    /// Recording a day right now, as the server says (nil: an older server, or demo friends).
    var skiing: Bool? = nil
    /// Where they're navigating to and when they should get there, while it can still be true.
    var heading: HeadingTo? = nil
    /// Standing on the same spot since (the server's `stillSince`), nil while moving.
    var stillSince: Date? = nil
    /// A friend, or someone only in a group with me (shown in group mode only).
    var isFriend = true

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

    @ObservationIgnored private var map: ResortMap?
    @ObservationIgnored private var placedAt: Coordinate?

    /// My fixes (replays included): once I'm on the map, the demo friends stand around me (see DemoFriendSpots).
    func publish(_ point: TrackPoint, activity: ActivityKind) {
        guard enabled(), let map else { return }
        if let at = placedAt, at.distanceTo(other: point.coordinate) < DemoFriendSpots.shared.REPLACE_AFTER_M { return }
        place(map, me: point.coordinate)
    }

    /// Places three demo friends on slopes/lifts of the loaded resort.
    func refresh(around map: ResortMap?) {
        self.map = map
        place(map, me: placedAt)
    }

    private func place(_ map: ResortMap?, me: Coordinate?) {
        guard enabled(), let map, !map.catalog.isEmpty else { demoFriends = []; return }
        let catalog = map.catalog
        let spots = DemoFriendSpots.shared.around(map: map, me: me)
        if spots != nil { placedAt = me }
        let names: [(String, AppSettings.Ability)] = [("Ana", .advanced), ("Mihai", .intermediate), ("Ioana", .beginner)]
        demoFriends = names.enumerated().map { i, entry in
            let way = catalog[(i * 7 + 3) % catalog.count]
            let spot = spots?.at(i: Int32(i))
            let pos = spot?.position ?? way.geometry[way.geometry.count / 2]
            return Friend(id: "demo-\(i)", name: "\(entry.0) (demo)", ability: entry.1, position: pos,
                          updatedAt: Date().addingTimeInterval(i == 2 && spot == nil ? -400 : -20),
                          activity: spot?.activity ?? (way.isLift ? .lift : (i == 1 ? .stopped : .skiing)),
                          currentWay: spot != nil ? spot?.way?.displayName : way.displayName,
                          // Demo batteries: one charging, one in the amber band, one low and old.
                          battery: [64, 38, 12][i], charging: i == 0 ? true : false,
                          // Ana is navigating somewhere, so tapping her shows "Heading to … · ETA ~7 min".
                          heading: i == 0 ? {
                              let d = catalog[(i * 7 + 14) % catalog.count], end = d.geometry[d.geometry.count - 1]
                              return HeadingTo(name: d.displayName, lat: end.latitude, lon: end.longitude, kind: nil, ref: nil,
                                               etaAt: KotlinDouble(value: Date().epoch + 420))
                          }() : nil,
                          // Mihai has stood on his slope for 4 minutes: his sheet offers "You OK?".
                          stillSince: spot?.stillForS.map { Date().addingTimeInterval(-$0.doubleValue) }
                              ?? (i == 1 ? Date().addingTimeInterval(-240) : nil))
        }
    }
}

/// Live locations through the friends server. Built for no signal on the slopes and for the battery:
///
/// - My position goes through a Shared `LiveChannel`: at most every 30 s while moving, every 5 min standing still,
///   with where I'm heading and my ETA while navigating. Offline, only the latest fix waits, and it goes (with the
///   time it was taken) as soon as the connection is back.
/// - Friends' positions come down every 15 s while the app is on screen, every minute while recording in the
///   pocket, every 2 minutes otherwise, and not at all offline. When the server is down or restarting, polls back
///   off (15 s doubling to 10 min, with jitter) and the failure is logged once per streak.
/// - Guests get the demo friends instead. Nothing is asked without a session.
@MainActor
@Observable
final class ServerFriendsService: LiveLocationService {
    @ObservationIgnored let demo = DemoFriendsService()
    @ObservationIgnored private let server: PistioServer
    @ObservationIgnored var isGuest: () -> Bool = { false }
    @ObservationIgnored var sharing: () -> Bool = { false }
    @ObservationIgnored var recording: () -> Bool = { false }
    /// While the recording is paused, the last fix: re-shared every 5 min so friends see "paused", not "last seen".
    @ObservationIgnored var pausedAt: () -> TrackPoint? = { nil }
    @ObservationIgnored var currentWay: () -> String? = { nil }
    /// The ski area you're in: friends see you only when they're at the same one (the server compares).
    @ObservationIgnored var currentArea: () -> String? = { nil }
    /// Where I am now and the ski area I'm in, when the app knows (nil while recording, browsing another
    /// area, or sharing is off). Lets the poll find friends already skiing before my own day starts.
    @ObservationIgnored var here: () -> (Coordinate, String?)? = { nil }
    /// Where I'm navigating to, with my ETA, for friends who tap my icon.
    @ObservationIgnored var heading: () -> HeadingTo? = { nil }
    @ObservationIgnored var currentAreaName: () -> String? = { nil }
    /// When today's recording started (nil when not recording a real day).
    @ObservationIgnored var dayStart: () -> Double? = { nil }
    /// Set by the app: polling is quicker while someone is looking.
    @ObservationIgnored var foreground = true { didSet { Diag.foreground = foreground } }
    /// When the server last answered (the list above is what it said then).
    private(set) var loadedAt: Date?

    private var serverFriends: [Friend] = []
    /// Friends mode or group mode (see SkiMode): who to show of what the server sent.
    @ObservationIgnored var shows: (Friend) -> Bool = { $0.isFriend }
    /// Bumped when the mode changes, so views re-read `friends`.
    var modeTick = 0
    var friends: [Friend] {
        _ = modeTick
        return isGuest() ? demo.friends : serverFriends.filter(shows)
    }
    var isDemo: Bool { isGuest() }
    /// When friends' positions last came from the server (nil: not yet this launch).
    private(set) var fetchedAt: Date?

    @ObservationIgnored private var lastPoll = Date.distantPast
    @ObservationIgnored private let backoff = Backoff(baseS: 15, maxS: 600)
    @ObservationIgnored let channel = LiveChannel(movingIntervalS: 30, idleIntervalS: 300, sameSpotM: 25, maxAgeS: 12 * 3600)
    @ObservationIgnored private var pausedSent = false
    @ObservationIgnored private var loop: Task<Void, Never>?

    init(server: PistioServer) {
        self.server = server
        demo.enabled = { [weak self] in self?.isGuest() ?? false }
        Connectivity.shared.onBackOnline.append { [weak self] in
            guard let self else { return }
            self.flush()
            self.refresh(around: nil)
        }
        loop = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                let online = Connectivity.shared.online
                let every: TimeInterval = self.foreground ? 15 : self.recording() ? 60 : 120
                if !self.isGuest() && self.server.hasSession && online {
                    if Date().timeIntervalSince(self.lastPoll) >= every - 1 && self.backoff.ready(now: Date().epoch) {
                        await self.poll()
                    }
                    // Turned sharing off: friends see "location paused" instead of a stale dot.
                    if !self.sharing() && !self.pausedSent {
                        self.channel.clear()
                        if (try? await self.server.pauseLocation()) != nil { self.pausedSent = true }
                    }
                    if self.sharing() { self.pausedSent = false }
                    // Paused: low-power fixes come rarely (only after moving 50 m); the channel re-sends every 5 min.
                    if let p = self.pausedAt() { self.publish(p, activity: .stopped) }
                    self.flush()
                }
                try? await Task.sleep(for: .seconds(self.foreground ? 15 : 60))
            }
        }
    }

    func publish(_ point: TrackPoint, activity: ActivityKind) {
        if isGuest() { demo.publish(point, activity: activity); return }
        guard server.hasSession, sharing() else { return }
        let battery: Int? = {
            UIDevice.current.isBatteryMonitoringEnabled = true
            let level = UIDevice.current.batteryLevel
            return level >= 0 ? Int((level * 100).rounded()) : nil
        }()
        let charging: Bool? = {
            switch UIDevice.current.batteryState {
            case .charging, .full: return true
            case .unplugged: return false
            default: return nil
            }
        }()
        let c = point.coordinate
        channel.offer(fix: LiveFix(lat: c.latitude, lon: c.longitude, alt: point.altitude, activity: activity.name,
                                   way: currentWay(), battery: battery.map { KotlinInt(value: Int32($0)) }, area: currentArea(),
                                   at: point.time, heading: heading(), charging: charging.map { KotlinBoolean(value: $0) },
                                   dayStart: dayStart().map { KotlinDouble(value: $0) }, areaName: currentAreaName()))
        flush()
    }

    /// Sends the waiting fix, if the channel says it's time (online, not too soon, not backing off).
    func flush() {
        guard !isGuest(), server.hasSession, sharing(),
              let fix = channel.next(now: Date().epoch, online: Connectivity.shared.online) else { return }
        Task {
            let status = await server.post(path: "/api/location", body: LiveChannel.companion.body(fix: fix), method: "PUT")
            if (200..<300).contains(status) {
                let late = Date().epoch - fix.at
                channel.sent(fix: fix, now: Date().epoch)
                if late > 120 { Diag.log("friends", "location_flushed_late", ["lateS": Int(late)]) }
            } else if channel.failed(fix: fix, status: Int32(status), now: Date().epoch) {
                Diag.log("friends", "location_send_failed", ["status": status], level: status == 0 ? "debug" : "warn")
            }
        }
    }

    func refresh(around map: ResortMap?) {
        if isGuest() { demo.refresh(around: map); return }
        guard server.hasSession, Connectivity.shared.online, backoff.ready(now: Date().epoch) else { return }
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
        fetchedAt = Date()
        let now = Date().epoch
        serverFriends = list.map { l in
            Friend(id: l.id, name: l.name, ability: .intermediate,
                   position: l.position ?? Coordinate(latitude: 0, longitude: 0), updatedAt: l.updatedAt,
                   activity: l.activity ?? .stopped, currentWay: l.way, battery: l.battery, charging: l.charging,
                   sharingPaused: l.paused || l.position == nil, skiing: l.skiing,
                   heading: FriendLive.shared.headingCurrent(h: l.heading, fixAt: l.updatedAt.epoch, now: now) ? l.heading : nil,
                   stillSince: l.stillSince, isFriend: l.isFriend)
        }
        loadedAt = Date()
        return true
    }
}
