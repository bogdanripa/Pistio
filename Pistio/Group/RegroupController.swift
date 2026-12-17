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
        let sp = model.speech
        guard let map = model.map, let router = model.router else { return sp.t(en: "That works once you're at a ski area.", ro: "Merge când sunteți într-o zonă de schi.") }
        guard let me = model.recorder.lastPoint?.coordinate else { return sp.t(en: "I don't know where you are yet. Wait for GPS.", ro: "Încă nu știu unde sunteți. Așteptați semnalul GPS.") }
        stop()
        let now = Date().epoch
        let r = Regroup(router: router, meetingPoint: me, meetingName: placeName(map, me, sp), startedAt: now, speech: sp)
        regroup = r
        demo = model.friends.isDemo ? DemoGroup(router: router, meetingPoint: me, start: now, conditions: model.conditions) : nil
        guard let first = tick() else { stop(); return sp.t(en: "Nobody is sharing their location with you.", ro: "Niciun prieten nu își partajează locația cu tine.") }
        timer = Timer.scheduledTimer(withTimeInterval: 10, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.step() }
        }
        model.watchIfReady?.push()
        return sp.t(en: "Waiting for the group at \(r.meetingName). ", ro: "Așteptăm grupul la \(r.meetingName). ") + first.spoken
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        regroup = nil
        demo = nil
        summary = nil
        togetherSince = nil
        model.watchIfReady?.push()
    }

    /// "Where is everyone?": starts waiting if not yet, otherwise reports.
    func status() -> String {
        guard isActive else { return start() }
        return tick()?.spoken ?? summary?.spoken
            ?? model.speech.t(en: "Nobody is sharing their location with you.", ro: "Niciun prieten nu își partajează locația cu tine.")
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
        model.watchIfReady?.push()
    }

    @discardableResult
    private func tick() -> RegroupSummary? {
        guard let r = regroup else { return nil }
        let now = Date().epoch
        let fixes: [FriendFix] = demo?.fixes(now: now) ?? model.friends.friends.map {
            FriendFix(id: $0.id, name: $0.name, position: $0.position, profile: $0.ability.profile, updatedAt: $0.updatedAt.epoch,
                      battery: $0.battery.map { KotlinInt(value: Int32($0)) }, sharingPaused: $0.sharingPaused)
        }
        guard !fixes.isEmpty else { return nil }
        let s = r.update(friends: fixes, now: now, conditions: model.conditions)
        summary = s
        return s
    }

    private func placeName(_ map: ResortMap, _ p: Coordinate, _ sp: Speech) -> String {
        if let poi = map.pointsOfInterest.filter({ $0.coordinate.distanceTo(other: p) < 80 })
            .min(by: { $0.coordinate.distanceTo(other: p) < $1.coordinate.distanceTo(other: p) }) {
            return poi.displayName
        }
        let lifts = map.catalog.filter { $0.isLift && ($0.geometry.first?.distanceTo(other: p) ?? .infinity) < 100 }
        if let lift = lifts.min(by: { $0.geometry.first!.distanceTo(other: p) < $1.geometry.first!.distanceTo(other: p) }) {
            return sp.t(en: "the bottom of \(sp.nickname(way: lift) ?? sp.shortName(way: lift))",
                        ro: "baza \(sp.nickname(way: lift) ?? sp.officialName(way: lift))")
        }
        return sp.t(en: "your position", ro: "poziția dumneavoastră")
    }
}
