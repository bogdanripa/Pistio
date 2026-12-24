import Foundation
import Observation
import UserNotifications
import Shared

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

    /// Signed out: who was near me, and when, goes.
    func clear() {
        last = nil
        UserDefaults.standard.removeObject(forKey: Self.key)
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
                  : speech.texts.friendsAreNearby(count: alerts.count))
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

/// "Report a problem" and map corrections on their way to the server (Shared `ProblemOutbox`): kept on the phone
/// until it has them, however long that takes.
@MainActor
final class ProblemStore {
    private var outbox = ProblemOutbox(saved: nil)
    private var url: URL { FileStore.directory("community").appendingPathComponent("problems.json") }
    /// Set by the app: a JSON body to a path, answered with the HTTP status (0: no answer, 401: signed out).
    var post: (String, String) async -> Int = { _, _ in 401 }
    private var sending = false

    func load() {
        outbox = ProblemOutbox(saved: FileStore.readText(url))
        Connectivity.shared.onBackOnline.append { [weak self] in self?.flush() }
    }

    func submit(_ r: ProblemReport) {
        outbox.add(r: r)
        FileStore.writeText(outbox.encode(), to: url)
        Diag.log("problems", "reported", ["kind": r.kind.name, "waiting": Int(outbox.size), "online": Connectivity.shared.online])
        flush()
    }

    /// I took `c` back: what's still waiting about it isn't sent, and if it's gone already, the team hears so.
    func takeBack(_ c: Contribution) {
        if outbox.takeBack(contributionId: c.id) { FileStore.writeText(outbox.encode(), to: url) }
        else { submit(ProblemReport.companion.takenBack(c: c, client: ProblemReport.client, now: Date().epoch)) }
    }

    /// Sends what's waiting, oldest first. After a report, once signed in, and when the connection is back.
    func flush() {
        guard !sending, outbox.next() != nil, Connectivity.shared.online else { return }
        sending = true
        Task { @MainActor in
            var sent = 0
            while let r = outbox.next() {
                let status = await post(ProblemOutbox.companion.PATH, ProblemOutbox.companion.body(r: r))
                guard outbox.answered(id: r.id, status: Int32(status)) else {
                    Diag.log("problems", "send_paused", ["status": status, "waiting": Int(outbox.size)], level: status == 0 || status == 401 ? "debug" : "warn")
                    break
                }
                FileStore.writeText(outbox.encode(), to: url)
                if (200..<300).contains(status) { sent += 1 } else { Diag.log("problems", "refused", ["status": status], level: "warn") }
            }
            sending = false
            if sent > 0 { Diag.log("problems", "sent", ["n": sent, "waiting": Int(outbox.size)]) }
        }
    }
}
