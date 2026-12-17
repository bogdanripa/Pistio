import Foundation
import Observation
import Shared

/// "Waiting for the group": started by whoever gets to the bottom first. Checks everyone's shared
/// position every few seconds against the way they should come, and speaks only when something
/// changes (someone arrives, takes a different way, stops for long, goes silent). Ends by itself
/// a couple of minutes after everyone is together.
@MainActor
@Observable
final class RegroupController {
    private(set) var summary: RegroupSummary?

    @ObservationIgnored private unowned let model: AppModel
    @ObservationIgnored private var regroup: Regroup?
    @ObservationIgnored private var demo: DemoGroup?
    @ObservationIgnored private var timer: Timer?
    @ObservationIgnored private var togetherSince: Date?

    init(model: AppModel) { self.model = model }

    var isActive: Bool { regroup != nil }

    /// Starts waiting here. Returns the opening summary, or why it can't start.
    @discardableResult
    func start() -> String {
        guard let map = model.map, let router = model.router else { return "Choose a ski area first." }
        guard let me = model.recorder.lastPoint?.coordinate else { return "I don't know where you are yet. Wait for GPS." }
        stop()
        let now = Date().epoch
        let r = Regroup(router: router, meetingPoint: me, meetingName: placeName(map, me), startedAt: now)
        regroup = r
        demo = model.friends.isDemo ? DemoGroup(router: router, meetingPoint: me, start: now, conditions: model.conditions) : nil
        guard let first = tick() else { stop(); return "Nobody is sharing their location with you." }
        timer = Timer.scheduledTimer(withTimeInterval: 10, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.step() }
        }
        model.watch?.push()
        return "Waiting for the group at \(r.meetingName). \(first.spoken)"
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        regroup = nil
        demo = nil
        summary = nil
        togetherSince = nil
        model.watch?.push()
    }

    /// "Where is everyone?": starts waiting if not yet, otherwise reports.
    func status() -> String {
        guard isActive else { return start() }
        return tick()?.spoken ?? summary?.spoken ?? "Nobody is sharing their location with you."
    }

    private func step() {
        guard let s = tick() else { return }
        for n in s.news { model.navigator.announce(n, important: true) }
        if s.everyoneHere {
            let since = togetherSince ?? Date()
            togetherSince = since
            if Date().timeIntervalSince(since) > 120 { stop() }
        } else {
            togetherSince = nil
        }
        model.watch?.push()
    }

    @discardableResult
    private func tick() -> RegroupSummary? {
        guard let r = regroup else { return nil }
        let now = Date().epoch
        let fixes: [FriendFix] = demo?.fixes(now: now) ?? model.friends.friends.map {
            FriendFix(id: $0.id, name: $0.name, position: $0.position, profile: $0.ability.profile, updatedAt: $0.updatedAt.epoch)
        }
        guard !fixes.isEmpty else { return nil }
        let s = r.update(friends: fixes, now: now, conditions: model.conditions)
        summary = s
        return s
    }

    private func placeName(_ map: ResortMap, _ p: Coordinate) -> String {
        if let poi = map.pointsOfInterest.filter({ $0.coordinate.distanceTo(other: p) < 80 })
            .min(by: { $0.coordinate.distanceTo(other: p) < $1.coordinate.distanceTo(other: p) }) {
            return poi.displayName
        }
        let lifts = map.catalog.filter { $0.isLift && ($0.geometry.first?.distanceTo(other: p) ?? .infinity) < 100 }
        if let lift = lifts.min(by: { $0.geometry.first!.distanceTo(other: p) < $1.geometry.first!.distanceTo(other: p) }) {
            return "the bottom of \(lift.displayName)"
        }
        return "your position"
    }
}
