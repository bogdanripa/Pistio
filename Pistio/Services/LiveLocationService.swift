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
    /// When their phone was last in touch, if that's after `updatedAt`. Only for the words "last seen": the position is
    /// as old as `updatedAt`.
    var seenAt: Date? = nil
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

/// Live locations through the friends server: my position to friends, theirs to the map. What goes when, and when to
/// ask, is decided in the shared `LiveFriends`, the same for Android; here are the calls and the phone's side of it.
/// Guests get the demo friends instead. Nothing is asked without a session.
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
    /// Someone could see me: a friend, or somebody else in a group of mine.
    @ObservationIgnored var hasAudience: () -> Bool = { false }
    /// The ski area this place is in (nil: none), not one I'm exploring from elsewhere. Friends see you only when
    /// they're at the same one (the server compares).
    @ObservationIgnored var areaAt: (Coordinate) -> ResortInfo? = { _ in nil }
    /// Friends, groups and requests from the server: a first friend may be waiting (see `LiveSharing.FRIEND_CHECK_S`).
    @ObservationIgnored var checkFriends: () async -> Void = {}
    /// Where I am now and the ski area I'm in, when the app knows (nil while recording, browsing another
    /// area, or sharing is off). Lets the poll find friends already skiing before my own day starts.
    @ObservationIgnored var here: () -> (Coordinate, String?)? = { nil }
    /// Where I'm navigating to, with my ETA, for friends who tap my icon.
    @ObservationIgnored var heading: () -> HeadingTo? = { nil }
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
    #if DEBUG
    /// The screen tour's made-up friends in one place (TourSwitches).
    var tourTogether: [Friend]?
    #endif
    var friends: [Friend] {
        _ = modeTick
        #if DEBUG
        if let tourTogether { return tourTogether }
        #endif
        return isGuest() ? demo.friends : serverFriends.filter(shows)
    }
    var isDemo: Bool { isGuest() }

    /// Signed out: nobody's place stays on the map, and none of mine waits to be sent.
    func clear() {
        serverFriends = []
        loadedAt = nil
        live.clear()
    }


    @ObservationIgnored private let live: LiveFriends
    @ObservationIgnored private var loop: Task<Void, Never>?

    init(server: PistioServer) {
        self.server = server
        let store = UserDefaults.standard
        live = LiveFriends(sentDay: store.string(forKey: "dayPosition.sent"), placed: store.bool(forKey: "livePosition.placed")) { day, placed in
            UserDefaults.standard.set(day, forKey: "dayPosition.sent")
            UserDefaults.standard.set(placed.boolValue, forKey: "livePosition.placed")
        }
        demo.enabled = { [weak self] in self?.isGuest() ?? false }
        Connectivity.shared.onBackOnline.append { [weak self] in
            guard let self else { return }
            Task { await self.flush() }
            if !self.isGuest() { self.refresh(around: nil) }
        }
        loop = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                let round = self.live.round(now: self.now)
                if round.again, let p = self.live.lastPoint { self.publish(p, activity: self.live.lastActivity) }
                if round.poll { await self.poll() }
                if round.checkFriends { await self.checkFriends() }
                // Paused: low-power fixes come rarely (only after moving 50 m); friends are told again every 5 min.
                if let p = self.pausedAt() { self.publish(p, activity: .stopped) }
                await self.flush()
                try? await Task.sleep(for: .seconds(LiveFriends.companion.tickS(foreground: self.foreground)))
            }
        }
    }

    private var now: LiveFriends.Now {
        LiveFriends.Now(time: Date().epoch, online: Connectivity.shared.online, signedIn: !isGuest() && server.hasSession, sharing: sharing(),
                        audience: hasAudience(), recording: recording(), foreground: foreground,
                        dayStart: dayStart().map { KotlinDouble(value: $0) })
    }

    func publish(_ point: TrackPoint, activity: ActivityKind) {
        if isGuest() { demo.publish(point, activity: activity); return }
        guard server.hasSession, sharing() else { return }
        // Built only when it's wanted; outside a ski area it never is.
        let area = areaAt(point.coordinate)
        live.publish(point: point, activity: activity, inArea: area != nil, now: now) { self.liveFix(point, activity, area!) }
        Task { await flush() }
    }

    /// Before "How is it?": the server takes a report only from where I'm skiing now, which it doesn't know when
    /// nobody sees me live. One position, for this report.
    func locateForReport() async {
        guard live.wantsReport(now: now), let p = live.lastPoint, let area = areaAt(p.coordinate) else { return }
        let status = await server.post(path: "/api/location", body: LiveChannel.companion.body(fix: liveFix(p, live.lastActivity, area)), method: "PUT")
        live.reported(status: Int32(status))
    }

    /// Where I am, for "How is it?". Nil when the server wouldn't take it: not skiing now, or not sharing my place.
    var reportFrom: TrackPoint? { live.reportFrom(now: now) }

    private func liveFix(_ point: TrackPoint, _ activity: ActivityKind, _ area: ResortInfo) -> LiveFix {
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
        return LiveFix(lat: c.latitude, lon: c.longitude, alt: point.altitude, activity: activity.name,
                       way: currentWay(), battery: battery.map { KotlinInt(value: Int32($0)) }, area: area.id,
                       at: point.time, heading: heading(), charging: charging.map { KotlinBoolean(value: $0) },
                       dayStart: dayStart().map { KotlinDouble(value: $0) }, areaName: area.name)
    }

    /// Sends what's due, one after the other.
    private func flush() async {
        while let send = live.next(now: now) {
            let status = await server.post(path: "/api/location", body: send.body, method: "PUT")
            if let l = live.answered(send: send, status: Int32(status), time: Date().epoch) { log(l) }
            guard (200..<300).contains(status) else { return }
        }
    }

    private func log(_ l: LiveFriends.Log) { Diag.log("friends", l.event, l.data, level: l.level) }

    func refresh(around map: ResortMap?) {
        if isGuest() { demo.refresh(around: map); return }
        guard live.mayPoll(now: now) else { return }
        Task { await poll() }
    }

    /// Rides friends share (and mine), fetched in the same loop right after their locations.
    @ObservationIgnored var afterPoll: (() async -> Void)?
    /// The rest of the loop's round, friends or not: slope and lift reports.
    @ObservationIgnored var everyRound: (() async -> Void)?

    private func poll() async {
        // Nobody whose place I could see: nothing to ask. (Once more after the last one is gone, to empty the map.)
        guard hasAudience() || !serverFriends.isEmpty else {
            live.polling(time: Date().epoch)
            await everyRound?()
            return
        }
        // Same server: when it can't answer for locations, shares wait for the next round too.
        if await pollLocations() {
            await afterPoll?()
            await everyRound?()
        }
    }

    /// True when the server answered.
    private func pollLocations() async -> Bool {
        guard server.hasSession else { return false }
        live.polling(time: Date().epoch)
        let list: [FriendSpot]
        let checksIn = live.checksIn(now: self.now)
        do { list = try await server.locations(here: sharing() ? here() : nil, live: checksIn) } catch {
            let status = PistioServer.status(of: error)
            if live.pollFailed(status: Int32(status), time: Date().epoch) {
                Diag.error("friends", "locations_failed", error,
                           ["status": status, "retryInS": Int(live.backoff.waitS(now: Date().epoch))])
            }
            return false
        }
        if let l = live.polled() { log(l) }
        if checksIn, let l = live.checkedIn(time: Date().epoch) { log(l) }
        // Signed out while it was on its way.
        guard server.hasSession else { return false }
        let now = Date().epoch
        serverFriends = list.map { l in
            Friend(id: l.id, name: l.name, ability: .intermediate,
                   position: l.position ?? Coordinate(latitude: 0, longitude: 0), updatedAt: Date(timeIntervalSince1970: l.updatedAt),
                   activity: l.kind, currentWay: l.way, seenAt: l.seenAt.map { Date(timeIntervalSince1970: $0.doubleValue) }, battery: l.battery?.intValue, charging: l.charging?.boolValue,
                   sharingPaused: l.sharingPaused, skiing: l.skiing?.boolValue,
                   heading: l.headingAt(now: now),
                   stillSince: l.stillSince.map { Date(timeIntervalSince1970: $0.doubleValue) }, isFriend: l.isFriend)
        }
        loadedAt = Date()
        return true
    }
}
