import Foundation
import Observation
import UIKit
import Shared

/// Messages with friends, one-tap and typed (Shared `QuickMessages` / `QuickInbox`, server/messages.js).
///
/// Battery first: nothing polls. A message I tap goes through the offline `UploadStore` right away when there's
/// signal (one POST), or waits there until there is. Theirs arrive by push (and the app adds them from the push
/// itself, no fetch), and the conversation catches up with the `/api/social` sync the app already does when it opens.
@MainActor
@Observable
final class QuickMessageStore {
    private let inbox = QuickInbox()
    /// Bumped on every change, so views reading threads redraw.
    private(set) var version = 0
    @ObservationIgnored private let uploads: UploadStore
    @ObservationIgnored var meId: () -> String = { "" }
    @ObservationIgnored var friendIds: () -> Set<String> = { [] }
    @ObservationIgnored private var file: URL { FileStore.directory("social").appendingPathComponent("messages.json") }

    init(uploads: UploadStore) {
        self.uploads = uploads
        inbox.load(s: FileStore.readText(file))
        // The queue tells us when one of mine reached the server (or never will).
        uploads.onResult = { [weak self] u, status in
            guard let self, u.kind == QuickInbox.companion.KIND, let id = QuickMessages.shared.idOf(body: u.body) else { return }
            switch UploadQueue.companion.outcome(status: Int32(status)) {
            case .sent: self.inbox.sent(id: id)
            case .dropped: self.inbox.failed(id: id, status: Int32(status))
            default: return
            }
            self.changed()
        }
    }

    func thread(with friendId: String) -> [QuickMessage] {
        _ = version
        #if DEBUG || PISTIO_REPLAY
        if seedPending { seedPending = false; seedDemoThread(me: meId()) }
        #endif
        return inbox.thread(friendId: friendId, meId: meId(), limit: 30)
    }

    /// One tap: shown at once (pending), sent now when online, otherwise when the connection is back.
    func send(_ s: QuickSuggestion, to friendId: String) {
        send(s.message(id: QuickMessages.shared.doNewId(), fromId: meId(), toId: friendId, now: Date().epoch), to: friendId)
    }

    /// "Write your own". False when there was nothing to send.
    func sendText(_ text: String, to friendId: String) -> Bool {
        guard let m = QuickMessages.shared.typed(text: text, id: QuickMessages.shared.doNewId(), fromId: meId(), toId: friendId,
                                                 now: Date().epoch) else { return false }
        send(m, to: friendId)
        return true
    }

    private func send(_ m: QuickMessage, to friendId: String) {
        inbox.add(m: m)
        changed()
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        Diag.log("messages", "sent", ["code": m.code, "reply": m.replyTo != nil, "online": Connectivity.shared.online])
        if isDemo(friendId) { inbox.sent(id: m.id); changed(); return }
        uploads.add(kind: QuickInbox.companion.KIND, body: QuickMessages.shared.body(m: m), urgent: true)
    }

    /// A `friend_message` push (shown or tapped): into the thread without asking the server.
    @discardableResult
    func received(_ userInfo: [AnyHashable: Any]) -> QuickMessage? {
        var data: [String: String] = [:]
        for (k, v) in userInfo { if let k = k as? String { data[k] = (v as? String) ?? "\(v)" } }
        guard let m = QuickMessages.shared.fromPush(data: data) else { return nil }
        if inbox.received(m: m) {
            Diag.log("messages", "received", ["code": m.code])
            changed()
        }
        return m
    }

    /// The `messages` part of GET /api/social (the sync the app does when it opens).
    func merge(socialReply raw: String) {
        let server = QuickMessages.shared.decodeServer(s: raw)
        guard raw.contains("\"messages\"") else { return }
        inbox.merge(server: server, friendIds: friendIds(), meId: meId(), now: Date().epoch)
        changed()
    }

    /// I blocked them: the conversation goes from this phone too.
    func forget(_ friendId: String) {
        inbox.forget(friendId: friendId, meId: meId())
        changed()
    }

    /// Signed out or account deleted: nothing stays on the phone.
    func clear() {
        inbox.load(s: "[]")
        changed()
    }

    private func isDemo(_ id: String) -> Bool { id.hasPrefix("demo-") }

    private func changed() {
        version += 1
        FileStore.writeText(inbox.encode(), to: file)
    }

    #if DEBUG || PISTIO_REPLAY
    @ObservationIgnored private var seedPending = UserDefaults.standard.bool(forKey: "fakeQuickThread")

    /// Simulator screenshots (launch with -fakeQuickThread YES): a short conversation with demo friend Mihai. Never in App Store builds.
    private func seedDemoThread(me: String) {
        let now = Date().epoch, mihai = "demo-1"
        inbox.load(s: "[]")
        _ = inbox.received(m: QuickMessage(id: "demo-q1", fromId: me, toId: mihai, code: QuickCode.lunch.wire, place: nil, placeKind: nil,
                                           lat: nil, lon: nil, etaMin: nil, replyTo: nil, at: now - 1500, state: nil, text: nil))
        _ = inbox.received(m: QuickMessage(id: "demo-q2", fromId: mihai, toId: me, code: QuickCode.notYet.wire, place: nil, placeKind: nil,
                                           lat: nil, lon: nil, etaMin: nil, replyTo: "demo-q1", at: now - 1440, state: nil, text: nil))
        _ = inbox.received(m: QuickMessage(id: "demo-q3", fromId: mihai, toId: me, code: QuickCode.waitForMe.wire, place: "Fortini",
                                           placeKind: QuickPlaceKind.shared.LIFT_BOTTOM, lat: nil, lon: nil, etaMin: nil, replyTo: nil,
                                           at: now - 140, state: nil, text: nil))
    }
    #endif
}
