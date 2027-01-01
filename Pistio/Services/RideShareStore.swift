import Foundation
import Observation
import UserNotifications
import Shared

/// Share a ride: while navigating, "Share ride" tells friends live at this ski area where I'm heading;
/// they get one card ("Bogdan is heading to Rifugio Graffer · Follow?") and at most one quiet
/// notification. Following routes them there their own way. My share ends when I arrive, stop or head
/// elsewhere (or after 30 min on the server). Polled in the live-locations loop, never on its own.
@MainActor
@Observable
final class RideShareStore {
    private(set) var view: RideShareView
    @ObservationIgnored private unowned let model: AppModel
    @ObservationIgnored private var followingId: String?
    @ObservationIgnored private var followedAt = Date.distantPast
    @ObservationIgnored private var memory: RideShareMemory {
        didSet { UserDefaults.standard.set(PistioJson.shared.encodeRideShareMemory(m: memory), forKey: Self.memoryKey) }
    }
    private static let memoryKey = "rideShareMemory"
    /// Server down or restarting: skip polls for a while and log once per streak.
    @ObservationIgnored private let backoff = Backoff(baseS: 15, maxS: 600)

    init(model: AppModel) {
        self.model = model
        let m = PistioJson.shared.decodeRideShareMemory(s: UserDefaults.standard.string(forKey: Self.memoryKey) ?? "{}")
        memory = m
        view = RideShareView(offer: nil, following: nil, mine: nil, notify: [], memory: m)
    }

    /// Signed out: friends' rides (and mine) go.
    func clear() {
        followingId = nil
        memory = RideShareMemory(notified: [], dismissed: [])
        setView(offer: nil, following: nil, mine: nil)
    }

    var offer: RideShare? { view.offer }
    var following: RideShare? { view.following }
    var mine: RideShare? { view.mine }
    /// The friend whose ride I follow, while it's going: their marker stands out on the map.
    var leaderId: String? { view.following.flatMap { $0.ended ? nil : $0.owner.id } }

    /// Signed in with a server session; guests and the demo have nobody to share with.
    var canShare: Bool { !model.friends.isDemo && model.server.hasSession }

    /// Called right after friends' locations are fetched.
    func poll() async {
        guard canShare, backoff.ready(now: Date().epoch) else { return }
        do {
            let reply = try await model.server.shares()
            let ended = backoff.succeeded()
            if ended > 0 { Diag.log("share", "poll_recovered", ["failures": Int(ended)]) }
            model.meetUps.took(reply.meetUps)
            apply(reply)
        } catch {
            let status = PistioServer.status(of: error)
            if !Backoff.companion.isSignedOut(status: Int32(status)), backoff.failed(now: Date().epoch) {
                Diag.error("share", "poll_failed", error, ["status": status, "retryInS": Int(backoff.waitS(now: Date().epoch))])
            }
        }
    }

    private func apply(_ reply: RideSharesReply) {
        let v = RideShares.shared.view(reply: reply, memory: memory, now: Date().epoch, followingId: followingId, previous: view.following)
        followingId = v.following?.id
        memory = v.memory
        view = v
        v.notify.forEach(notifyOnce)
    }

    private func setView(offer: RideShare?, following: RideShare?, mine: RideShare?) {
        view = RideShareView(offer: offer, following: following, mine: mine, notify: [], memory: memory)
    }

    /// "Share ride" on the nav card.
    func share() {
        let nav = model.navigator
        guard canShare, let r = nav.route, let title = nav.title, let map = model.map,
              Int(r.destinationNode) < map.nodes.count else { return }
        let at = map.nodes[Int(r.destinationNode)]
        let dest = ShareDestination(lat: at.latitude, lon: at.longitude, name: title, kind: nil, ref: nil)
        let area = map.id
        Task {
            do {
                let s = try await model.server.createShare(dest, area: area)
                Diag.log("share", "create", ["id": s.id])
                setView(offer: view.offer, following: view.following, mine: s)
                model.navigator.reply(model.speech.texts.sharedWithFriendsHereThey)
            } catch {
                Diag.error("share", "create_failed", error)
                model.navigator.reply(model.speech.texts.couldntShareTheRideCheck)
            }
        }
    }

    /// "Stop sharing" on the nav card, or my route ended.
    func endMine(reason: String = "stopped") {
        guard let m = view.mine else { return }
        setView(offer: view.offer, following: view.following, mine: nil)
        Diag.log("share", "end", ["id": m.id, "reason": reason])
        guard !RideShares.shared.isLocal(id: m.id) else { return }
        Task { try? await model.server.endShare(m.id) }
    }

    /// "Follow" on the card: my own route there, with my own preferences and ETA.
    func follow(_ s: RideShare) {
        if model.navigator.navigate(to: s.destination.coordinate, name: s.destination.name, announce: false, then: { [weak self] in self?.followed(s) }) { followed(s) }
    }

    private func followed(_ s: RideShare) {
        followingId = s.id
        followedAt = Date()
        Diag.log("share", "follow", ["id": s.id])
        setView(offer: nil, following: s, mine: view.mine)
        guard !RideShares.shared.isLocal(id: s.id) else { return }
        Task {
            do { _ = try await model.server.followShare(s.id) } catch { Diag.error("share", "follow_failed", error) }
        }
    }

    /// "Not now" on the card: this share's card doesn't come back.
    func dismiss(_ s: RideShare) {
        memory = RideShares.shared.dismiss(memory: memory, id: s.id)
        setView(offer: nil, following: view.following, mine: view.mine)
    }

    private func unfollow() {
        guard let id = followingId else { return }
        followingId = nil
        setView(offer: view.offer, following: nil, mine: view.mine)
        guard !RideShares.shared.isLocal(id: id) else { return }
        Task { try? await model.server.unfollowShare(id) }
    }

    /// Called when navigation changes: end my share when I arrive, stop or head elsewhere; closing my route stops following.
    func routeChanged() {
        let nav = model.navigator
        let arrived = nav.state == .arrived && nav.route != nil
        if let m = view.mine, RideShares.shared.shouldEnd(mine: m, navigatingTo: nav.title, arrived: arrived, now: Date().epoch) {
            endMine(reason: arrived ? "arrived" : nav.title == nil ? "stopped" : "elsewhere")
        }
        if let f = view.following, Date().timeIntervalSince(followedAt) > 2, nav.title != f.destination.name { unfollow() }
    }

    /// One quiet notification per share, ever: no sound while recording, never spoken.
    private func notifyOnce(_ s: RideShare) {
        guard !RideShares.shared.isLocal(id: s.id) else { return }
        let sp = model.speech
        let content = UNMutableNotificationContent()
        content.title = RideShares.shared.notificationTitle(s: s, sp: sp)
        content.body = RideShares.shared.notificationText(sp: sp)
        content.sound = model.recorder.isRecording ? nil : .default
        content.interruptionLevel = model.recorder.isRecording ? .passive : .active
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "share-\(s.id)", content: content, trigger: nil))
    }
}
