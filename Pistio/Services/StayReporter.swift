import Foundation
import UIKit
import UserNotifications
import Shared

/// Tells the server which ski area I'm staying at (never where I am), so the 7 AM weather briefing reaches this iPhone
/// while I'm there; and that I've left. Uses the fixes the app has anyway (presence checks, the open app): it asks for
/// none. The rules are shared (`Stays`). Android: data/StayReporter.kt.
@MainActor
final class StayReporter {
    private unowned let model: AppModel
    private static let key = "stayMemory"
    private var tried: (Coordinate, Date)?
    /// One at a time, in order: a "left" never overtakes the "staying" before it.
    private var last: Task<Void, Never>?

    init(model: AppModel) { self.model = model }

    private(set) var memory: StayMemory? {
        get { UserDefaults.standard.string(forKey: Self.key).flatMap { PistioJson.shared.decodeStay(s: $0) } }
        set {
            if let newValue { UserDefaults.standard.set(PistioJson.shared.encodeStay(m: newValue), forKey: Self.key) }
            else { UserDefaults.standard.removeObject(forKey: Self.key) }
        }
    }

    private var ready: Bool { model.server.hasSession && model.serverPushToken != nil }

    /// A real account (no guest, no store reviewer), briefings on, notifications allowed.
    private func wanted() async -> Bool {
        guard !model.isGuest, !model.userId.hasPrefix("review:"), model.notificationSettings.prefs.briefing else { return false }
        let s = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        return s == .authorized || s == .provisional || s == .ephemeral
    }

    /// A fix from the open app: looked at every 10 minutes or 2 km.
    func passing(_ c: Coordinate, at: Double) {
        if let (p, t) = tried, Date().timeIntervalSince(t) < 600, p.distanceTo(other: c) < 2_000 { return }
        guard ready else { return }
        tried = (c, Date())
        seen(c, at: at)
    }

    func seen(_ c: Coordinate, at: Double) {
        guard ready, Date().epoch - at <= Stays.shared.MAX_FIX_AGE_S else { return }
        queue { [self] in
            guard let token = model.serverPushToken else { return }
            // A new push token counts as a new phone: the server is told again.
            let m = memory, user = model.userId + "|" + token.suffix(8), monitored = model.presence.monitoring
            let area = model.presence.stayArea(at: c, current: m?.area)
            let point = area.map {
                Stays.shared.point(ask: ConditionsAsk.companion.of(info: $0, map: model.resorts.loadedMap($0.id)), m: m, area: $0.id)
            } ?? ""
            let step = Stays.shared.step(m: m, user: user, area: area?.id, point: point, monitored: monitored, at: at, wanted: await wanted())
            if step == .send, let area {
                await send(token, area, StayMemory(user: user, area: area.id, point: point, monitored: monitored, seenAt: at, leaving: false))
            } else if step == .leave { await leave(token) }
        }
    }

    /// A setting or permission changed, or the server is reachable again: what no longer holds is taken back.
    func refresh() {
        guard ready, memory != nil else { return }
        queue { [self] in
            guard let m = memory, let token = model.serverPushToken else { return }
            let on = await wanted()
            if m.leaving || !on || (m.monitored && !model.presence.monitoring) { tried = nil; await leave(token) }
        }
    }

    private func queue(_ work: @escaping @MainActor () async -> Void) {
        let before = last
        let bg = UIApplication.shared.beginBackgroundTask(withName: "stay")
        last = Task { @MainActor in
            defer { UIApplication.shared.endBackgroundTask(bg) }
            await before?.value
            await work()
        }
    }

    private func send(_ token: String, _ area: ResortInfo, _ m: StayMemory) async {
        guard let p = Stays.shared.parse(point: m.point) else { return }
        do {
            try await model.server.putStay(token, area: area, top: p, fahrenheit: Self.fahrenheit, monitored: m.monitored, seenAt: m.seenAt)
            memory = m
            Diag.log("briefing", "stay", ["area": area.id, "monitored": m.monitored, "alt": p.alt?.doubleValue ?? -1])
        } catch {
            // Not told: nothing kept, so the next fix tries again.
            Diag.log("briefing", "stay_failed", ["status": PistioServer.status(of: error)], level: "warn")
        }
    }

    private func leave(_ token: String) async {
        guard let m = memory else { return }
        memory = StayMemory(user: m.user, area: m.area, point: m.point, monitored: m.monitored, seenAt: m.seenAt, leaving: true)
        do {
            try await model.server.deleteStay(token)
            memory = nil
            Diag.log("briefing", "left", ["area": m.area])
        } catch {
            Diag.log("briefing", "left_failed", ["status": PistioServer.status(of: error)], level: "warn")
        }
    }

    /// Settings > General > Language & Region > Temperature.
    static var fahrenheit: Bool { UnitTemperature(forLocale: .current) == .fahrenheit }
}
