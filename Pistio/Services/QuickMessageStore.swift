import Foundation
import Observation
import UIKit
import Shared

/// Where "3 new" goes in a chat, and the 3.
struct FreshMessages: Hashable {
    let first: String?
    let count: Int
}

/// Messages with friends and in groups, one-tap and typed (Shared `QuickMessages` / `QuickInbox`, server/messages.js).
///
/// Battery first: nothing polls. A message I tap goes through the offline `UploadStore` right away when there's
/// signal (one POST), or waits there until there is. Theirs arrive by push (and the app adds them from the push
/// itself, no fetch), and the conversation catches up with the `/api/social` sync the app already does when it opens.
/// What I've read is one small POST when I open a chat with something new in it. How far mine have got (the checkmarks)
/// comes with that sync and, while their chat is open, from a few checks further and further apart (`watchReceipts`).
@MainActor
@Observable
final class QuickMessageStore {
    private let inbox = QuickInbox()
    /// Bumped on every change, so views reading threads redraw.
    private(set) var version = 0
    @ObservationIgnored private let uploads: UploadStore
    @ObservationIgnored private let server: PistioServer
    @ObservationIgnored var meId: () -> String = { "" }
    @ObservationIgnored var friendIds: () -> Set<String> = { [] }
    @ObservationIgnored var groupIds: () -> Set<String> = { [] }
    /// Called after a sync and after I read a chat, with the chats that still have something unread.
    @ObservationIgnored var onRead: (Set<String>) -> Void = { _ in }
    /// Called when I send one: the answer comes as a notification.
    @ObservationIgnored var onSend: () -> Void = {}
    @ObservationIgnored private var file: URL { FileStore.directory("social").appendingPathComponent("messages.json") }

    init(uploads: UploadStore, server: PistioServer) {
        self.uploads = uploads
        self.server = server
        inbox.load(s: FileStore.readText(file))
        // The queue tells us when one of mine reached the server (or never will).
        uploads.onResult = { [weak self] u, status in
            guard let self, u.kind == QuickInbox.companion.KIND || u.kind == QuickInbox.companion.GROUP_KIND, let id = QuickMessages.shared.idOf(body: u.body) else { return }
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

    /// What was written in the group.
    func groupThread(_ groupId: String) -> [QuickMessage] {
        _ = version
        return inbox.groupThread(groupId: groupId, limit: 100)
    }

    /// `ChatKey` to how many messages I haven't seen.
    var unread: [String: Int] {
        _ = version
        return inbox.unread(meId: meId()).mapValues { $0.intValue }
    }

    var unreadTotal: Int { unread.values.reduce(0, +) }

    /// The first message of [chat] I haven't seen, and how many there are.
    func fresh(_ chat: String) -> FreshMessages {
        FreshMessages(first: inbox.firstUnread(chat: chat, meId: meId()), count: unread[chat] ?? 0)
    }

    /// I'm looking at [chat]: its red number goes, here and (through the server) on my other phones.
    func read(_ chat: String) {
        guard let upTo = inbox.read(chat: chat, meId: meId()) else { return }
        changed()
        onRead(Set(unread.keys))
        if !chat.contains(":demo-") {
            uploads.add(kind: QuickInbox.companion.READ_KIND, body: ChatKey.shared.readBody(chat: chat, at: upTo.doubleValue), urgent: true)
        }
    }

    /// Did they type something, to me or in a group, that I could report?
    func canReport(_ userId: String) -> Bool {
        _ = version
        return FriendCard.shared.canReport(messages: inbox.all, fromId: userId)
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

    /// The same to everyone in a group.
    func send(_ s: QuickSuggestion, toGroup groupId: String) {
        send(s.message(id: QuickMessages.shared.doNewId(), fromId: meId(), toId: "", now: Date().epoch).toGroup(id: groupId), to: groupId)
    }

    func sendText(_ text: String, toGroup groupId: String) -> Bool {
        guard let m = QuickMessages.shared.typed(text: text, id: QuickMessages.shared.doNewId(), fromId: meId(), toId: "",
                                                 now: Date().epoch) else { return false }
        send(m.toGroup(id: groupId), to: groupId)
        return true
    }

    private func send(_ m: QuickMessage, to friendId: String) {
        inbox.add(m: m)
        changed()
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        Diag.log("messages", "sent", ["code": m.code, "reply": m.replyTo != nil, "group": m.groupId != nil, "online": Connectivity.shared.online])
        if isDemo(friendId) { inbox.sent(id: m.id); changed(); return }
        uploads.add(kind: m.groupId != nil ? QuickInbox.companion.GROUP_KIND : QuickInbox.companion.KIND,
                    body: QuickMessages.shared.body(m: m), urgent: true)
        onSend()
    }

    /// A `friend_message` or `group_message` push (shown or tapped): into the thread without asking the server.
    @discardableResult
    func received(_ userInfo: [AnyHashable: Any]) -> QuickMessage? {
        var data: [String: String] = [:]
        for (k, v) in userInfo { if let k = k as? String { data[k] = (v as? String) ?? "\(v)" } }
        guard let m = QuickMessages.shared.fromPush(data: data) else { return nil }
        if inbox.received(m: m) {
            Diag.log("messages", "received", ["code": m.code])
            changed()
            // The sender's second checkmark.
            uploads.add(kind: QuickInbox.companion.RECEIVED_KIND, body: QuickMessages.shared.receivedBody(id: m.id), urgent: true)
        }
        return m
    }

    /// Woken for a push: until what it queued has gone out.
    func settle() async { await uploads.settle() }

    /// The newest message of [chat] that isn't waiting for signal.
    func last(_ chat: String) -> String? {
        _ = version
        let me = meId()
        return inbox.all.filter { !$0.isPending && $0.chat(meId: me) == chat }.max { $0.at < $1.at }?.id
    }

    /// [chat] is on screen: how far my messages there have got, asked at growing intervals (Shared `RECEIPT_WAITS_S`)
    /// while one isn't read yet. Cancelled when the chat closes, started over with every new message.
    func watchReceipts(_ chat: String) async {
        guard !chat.contains(":demo-") else { return }
        var checks = 0, changes = 0, failed = 0
        for s in QuickMessages.shared.RECEIPT_WAITS_S {
            guard inbox.awaitsReceipt(chat: chat, meId: meId(), now: Date().epoch) else { break }
            try? await Task.sleep(for: .seconds(s.intValue))
            if Task.isCancelled { break }
            guard Connectivity.shared.online else { continue }
            checks += 1
            guard let raw = try? await server.messageReceipts(chat) else { failed += Task.isCancelled ? 0 : 1; continue }
            let n = Int(inbox.receipts(raw: raw))
            if n > 0 { changes += n; changed() }
        }
        if checks > 0 { Diag.log("messages", "receipts", ["group": chat.hasPrefix("g:"), "checks": checks, "changed": changes, "failed": failed]) }
    }

    /// The `messages` part of GET /api/social (the sync the app does when it opens).
    func merge(socialReply raw: String) {
        guard raw.contains("\"messages\"") else { return }
        inbox.merge(raw: raw, friendIds: friendIds(), groupIds: groupIds(), meId: meId(), now: Date().epoch)
        changed()
        onRead(Set(unread.keys))
    }

    /// I blocked them: the conversation goes from this phone too.
    func forget(_ friendId: String) {
        inbox.forget(friendId: friendId, meId: meId())
        changed()
    }

    /// Signed out or account deleted: no conversation stays on the phone, and nothing still waiting to be sent goes out later.
    func clear() {
        uploads.drop(kinds: QuickInbox.companion.KINDS)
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
        inbox.add(m: QuickMessage(id: "demo-q1", fromId: me, toId: mihai, code: QuickCode.lunch.wire, place: nil, placeKind: nil,
                                           lat: nil, lon: nil, etaMin: nil, replyTo: nil, at: now - 1500, state: QuickMessage.companion.READ, text: nil, groupId: nil, createdAt: nil))
        _ = inbox.received(m: QuickMessage(id: "demo-q2", fromId: mihai, toId: me, code: QuickCode.notYet.wire, place: nil, placeKind: nil,
                                           lat: nil, lon: nil, etaMin: nil, replyTo: "demo-q1", at: now - 1440, state: nil, text: nil, groupId: nil, createdAt: nil))
        _ = inbox.received(m: QuickMessage(id: "demo-q3", fromId: mihai, toId: me, code: QuickCode.waitForMe.wire, place: "Fortini",
                                           placeKind: QuickPlaceKind.shared.LIFT_BOTTOM, lat: nil, lon: nil, etaMin: nil, replyTo: nil,
                                           at: now - 140, state: nil, text: nil, groupId: nil, createdAt: nil))
    }

    /// Screenshots and UI tests (`-demoGroup YES`): the demo group's conversation, 3 unread at every launch. Never sent anywhere.
    func seedDemoGroup() {
        // Without what the last run wrote and read there.
        inbox.forgetGroup(groupId: "demo-group")
        inbox.forget(friendId: "demo-ana", meId: meId())
        let now = Date().epoch, me = meId()
        func m(_ n: Int, _ from: String, _ code: String, _ ago: Double, place: String? = nil, kind: String? = nil, text: String? = nil, state: String = QuickMessage.companion.SENT) -> QuickMessage {
            QuickMessage(id: "demo-g\(n)", fromId: from, toId: "", code: code, place: place, placeKind: kind, lat: nil, lon: nil, etaMin: nil,
                         replyTo: nil, at: now - ago, state: state, text: text, groupId: "demo-group", createdAt: KotlinDouble(value: now - ago))
        }
        #if DEBUG
        if ReelScene.on { seedReel(me: me, now: now); return }
        #endif
        inbox.merge(raw: "{\"messages\":[],\"unreadFrom\":\(now - 500)}", friendIds: friendIds(), groupIds: ["demo-group"], meId: me, now: now)
        for message in [m(1, me, "where", 900, state: QuickMessage.companion.READ), m(2, "demo-mihai", "here", 840, place: "Fortini"),
                        m(3, "demo-george", "wait_for_me", 300, place: "Fortini", kind: QuickPlaceKind.shared.LIFT_BOTTOM),
                        m(4, "demo-george", "text", 240, text: "Lost a glove on the lift"),
                        m(5, "demo-ana", "lunch", 60, place: "Baita Rosa", kind: "hut")] { if message.fromId == me { inbox.add(m: message) } else { _ = inbox.received(m: message) } }
        if UserDefaults.standard.bool(forKey: "demoMine") { seedMine(me: me, now: now) }
        changed()
    }

    #if DEBUG
    /// `-reel YES`: the crew's chat, and one with Emma.
    private func seedReel(me: String, now: Double) {
        for p in ReelScene.people { inbox.forget(friendId: p.id, meId: me) }
        func say(_ n: Int, _ from: String, _ text: String, _ ago: Double, private friend: String? = nil) {
            let m = QuickMessage(id: "demo-r\(n)", fromId: from, toId: friend == nil ? "" : (from == me ? friend! : me), code: "text", place: nil, placeKind: nil,
                                 lat: nil, lon: nil, etaMin: nil, replyTo: nil, at: now - ago, state: from == me ? QuickMessage.companion.READ : nil, text: text,
                                 groupId: friend == nil ? "demo-group" : nil, createdAt: KotlinDouble(value: now - ago))
            if from == me { inbox.add(m: m) } else { _ = inbox.received(m: m) }
        }
        if ReelScene.sinaia {
            say(1, "demo-andrei", "Zăpada e super sus! ❄️", 900)
            say(2, "demo-ioana", "Vin și eu, sunt în telescaun", 780)
            say(3, me, "Pe unde sunteți?", 420)
            say(4, "demo-mihai", "La \(ReelScene.spot), țin o masă ☕", 360)
            say(5, "demo-andrei", "Două minute și ajung!", 200)
            say(6, "demo-ioana", "Hai, ne vedem la \(ReelScene.spot)!", 60)
            say(7, me, "Mai dăm o tură împreună?", 240, private: "demo-ioana")
            say(8, "demo-ioana", "Da! Hai după mine 🎿", 90, private: "demo-ioana")
        } else {
        say(1, "demo-jack", "Fresh snow up here! ❄️", 900)
        say(2, "demo-olivia", "On my way up", 780)
        say(3, me, "Where is everyone?", 420)
        say(4, "demo-ryan", "At \(ReelScene.spot), getting a table 🍻", 360)
        say(5, "demo-chloe", "Two more minutes!", 200)
        say(6, "demo-emma", "Let's meet up at \(ReelScene.spot)!", 60)
        say(7, me, "One more run together?", 240, private: "demo-emma")
        say(8, "demo-emma", "Yes! Come find me 🎿", 90, private: "demo-emma")
        }
        _ = inbox.read(chat: ChatKey.shared.group(id: "demo-group"), meId: me)
        for p in ReelScene.people { _ = inbox.read(chat: ChatKey.shared.person(id: p.id), meId: me) }
        changed()
    }
    #endif

    /// `-demoMine YES`, with the demo group: it and the chat with Ana end with messages of mine, one per checkmark: sent,
    /// delivered, read, "Need help" both ways, and one still waiting for signal.
    private func seedMine(me: String, now: Double) {
        func add(_ id: String, _ code: String, _ ago: Double, _ state: String, text: String? = nil, group: String? = nil) {
            inbox.add(m: QuickMessage(id: "demo-m\(id)", fromId: me, toId: group == nil ? "demo-ana" : "", code: code, place: nil, placeKind: nil,
                                      lat: nil, lon: nil, etaMin: nil, replyTo: nil, at: now - ago, state: state, text: text, groupId: group,
                                      createdAt: group == nil ? nil : KotlinDouble(value: now - ago)))
        }
        let long = "I'm at the hut by the top of the blue lift, table on the terrace"
        let state = QuickMessage.companion
        add("1", "text", 40, state.SENT, text: long, group: "demo-group")
        add("2", "need_help", 30, state.DELIVERED, group: "demo-group")
        add("3", "text", 20, state.PENDING, text: "Skis are by the door", group: "demo-group")
        add("4", "lunch", 400, state.READ)
        _ = inbox.received(m: QuickMessage(id: "demo-m5", fromId: "demo-ana", toId: me, code: "not_yet", place: nil, placeKind: nil, lat: nil, lon: nil,
                                           etaMin: nil, replyTo: "demo-m4", at: now - 340, state: nil, text: nil, groupId: nil, createdAt: nil))
        add("6", "text", 60, state.DELIVERED, text: long)
        add("7", "need_help", 50, state.READ)
        add("8", "text", 20, state.PENDING, text: "Skis are by the door")
    }
    #endif
}
