import Foundation
import Observation
import Shared

/// What each resort says is open (Shared `LiveBoard`). The ski area on the map is asked about while the app runs, others
/// when their page opens. The last answer about the ski area on the map stays on the phone, for when there's no signal
/// on the mountain.
@MainActor
@Observable
final class LiveBoardStore {
    private(set) var byArea: [String: LiveBoardCache] = [:]
    @ObservationIgnored private let server: PistioServer
    /// A new answer about this area came: the map may need drawing again.
    @ObservationIgnored var onAnswer: (String) -> Void = { _ in }
    /// Being asked right now: an area that opens is asked about at once, and the regular round may come at the same moment.
    @ObservationIgnored private var asking: Set<String> = []
    @ObservationIgnored private let backoff = Backoff(baseS: 120, maxS: 900)
    private static let key = "liveBoard.cache"

    init(server: PistioServer) {
        self.server = server
        guard let d = UserDefaults.standard.dictionary(forKey: Self.key), let area = d["area"] as? String,
              let body = d["body"] as? String, let at = d["at"] as? Double else { return }
        byArea[area] = LiveBoardCache(area: area, body: body, at: at)
    }

    func of(_ area: String?) -> LiveBoard? { area.flatMap { byArea[$0]?.board } }

    /// Asks about [area] when it's time. [here]: I'm at that ski area, which is all the server hears about where I am.
    /// [looking]: the app is on screen or guiding. [keep]: it's the area on the map.
    func refresh(_ area: String, here: Bool, looking: Bool, keep: Bool) async {
        let now = Date().epoch, ask = "\(area) \(here)"
        guard !asking.contains(ask), server.hasSession, Connectivity.shared.online, backoff.ready(now: now),
              LiveBoardCache.companion.due(last: byArea[area], area: area, here: here, looking: looking, now: now) else { return }
        asking.insert(ask)
        defer { asking.remove(ask) }
        guard let (status, body) = await server.liveBoard(area: area, here: here) else { return }
        if (200..<300).contains(status) {
            _ = backoff.succeeded()
            show(LiveBoardCache(area: area, body: body, at: now))
            if keep { UserDefaults.standard.set(["area": area, "body": body, "at": now] as [String: Any], forKey: Self.key) }
            let board = of(area)
            Diag.log("live", "board", ["area": area, "here": here, "known": board != nil, "closed": board?.closedWays(now: now).count ?? 0])
            onAnswer(area)
        } else if status != 401, backoff.failed(now: now) {
            Diag.log("live", "board_unavailable", ["status": status], level: Backoff.companion.isTransient(status: Int32(status)) ? "debug" : "warn")
        }
    }

    /// Also for screenshots: an answer as if just fetched.
    func show(_ c: LiveBoardCache) { byArea[c.area] = c }
}
