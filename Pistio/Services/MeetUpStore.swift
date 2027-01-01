import Foundation
import Observation
import Shared

/// Meet-ups everyone gets (the shared `MeetUpBook` has the rules): I pick a place and my friends' phones each guide them
/// there; theirs reach me the same way. They come with friends' rides, and what I do waits for a signal in `actions`.
@MainActor
@Observable
final class MeetUpStore {
    private(set) var view = MeetUpNow(offer: nil, active: nil, waiting: false, open: [])
    @ObservationIgnored private unowned let model: AppModel
    @ObservationIgnored private let phone = Phone()
    @ObservationIgnored private var book: MeetUpBook!
    private static let memoryKey = "meetUpMemory"

    init(model: AppModel) {
        self.model = model
        phone.model = model
        book = MeetUpBook(saved: UserDefaults.standard.string(forKey: Self.memoryKey), phone: phone)
        phone.store = self
        view = book.view
    }

    /// The one I'm in and that's still going.
    var active: MeetUp? { view.active.flatMap { $0.isLive(now: Date().epoch) ? $0 : nil } }

    func place(_ m: MeetUp) -> String { MeetUps.shared.place(m: m, map: model.map, sp: model.speech) }

    /// A line of a group's chat that is a meet-up still going: a tap on it guides me there.
    func fromChat(_ line: QuickMessage) -> MeetUp? { MeetUps.shared.fromChat(v: view, line: line, now: Date().epoch) }

    /// "Guide everyone there": the plan goes to `people`, and my own guidance starts. `groupId`: into that group's chat too.
    func guideEveryone(_ plan: MeetUpPlan, people: [MeetUpPerson], groupId: String?) {
        guard let map = model.map else { return }
        book.make(id: QuickMessages.shared.doNewId(), me: SharePerson(id: model.userId, name: model.settings.displayName, picture: nil),
                  destination: MeetUps.shared.destination(plan: plan, map: map), area: map.id, people: people, groupId: groupId, local: model.friends.isDemo)
    }

    /// "Take me there": my own way there, with my own preferences.
    func go(_ m: MeetUp) {
        let joined = { [book] in if !m.joined { book?.answer(m: m, status: MeetUps.shared.GOING) } }
        if model.navigator.navigate(to: m.destination.coordinate, name: place(m), announce: false, then: joined) { joined() }
    }

    func cantMakeIt(_ m: MeetUp) { book.answer(m: m, status: MeetUps.shared.DECLINED) }
    func end(_ m: MeetUp) { book.end(m: m) }

    func took(_ list: [MeetUp]) { book.took(list: list, recording: model.recorder.isRecording) }

    /// With every position.
    func moved(_ p: TrackPoint) {
        let rec = model.recorder
        book.round(me: p.coordinate, fixAt: p.time, onRun: rec.isRecording && !rec.isPaused && rec.currentActivity == .skiing)
    }

    /// The server has a meet-up of mine.
    func sent(_ body: String) { book.sent(body: body) }

    /// The server's answer to a meet-up of mine that it won't take.
    func refused(_ body: String) { book.refused(body: body) }

    func clear() { book.clear() }

    /// The screen tour: a made-up friend's meet-up. Never sent.
    func demoOffer() { book.demoOffer(name: "Ana", me: model.recorder.lastPoint?.coordinate) }

    /// What the shared `MeetUpBook` asks of the phone. Only ever used on the main thread.
    private final class Phone: NSObject, MeetUpPhone {
        weak var model: AppModel?
        weak var store: MeetUpStore?

        private func main<T>(_ use: @MainActor (AppModel) -> T) -> T { MainActor.assumeIsolated { use(model ?? AppModel.shared) } }

        var now: Double { Date().epoch }
        var sayingIn: Speech { main { $0.speech } }
        var openMap: ResortMap? { main { $0.map } }
        func keep(memory: String) { UserDefaults.standard.set(memory, forKey: "meetUpMemory") }
        func send(call: ServerCall) { main { $0.actions.add(call) } }
        func say(text: String) { main { $0.navigator.announce(text, important: true) } }
        func reply(text: String) { main { $0.navigator.reply(text) } }
        func changed(view: MeetUpNow) { MainActor.assumeIsolated { store?.view = view } }
        func post(line: QuickMessage) { main { $0.messages.post(line) } }
        func posted(lineId: String, sent: Bool) { main { $0.messages.posted(lineId, sent: sent) } }
        func log(event: String, about: [String: Any]) { Diag.log("meetup", event, about) }
    }
}
