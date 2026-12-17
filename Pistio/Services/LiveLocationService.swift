import Foundation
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
    /// Battery % at `updatedAt`, if they share it.
    var battery: Int? = nil
    /// They paused sharing on purpose (Life360's "location paused"), as opposed to losing signal.
    var sharingPaused = false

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

    func publish(_ point: TrackPoint, activity: ActivityKind) {}

    /// Places three demo friends on slopes/lifts of the loaded resort.
    func refresh(around map: ResortMap?) {
        guard enabled(), let map, !map.catalog.isEmpty else { demoFriends = []; return }
        let catalog = map.catalog
        let names: [(String, AppSettings.Ability)] = [("Ana", .advanced), ("Mihai", .intermediate), ("Ioana", .beginner)]
        demoFriends = names.enumerated().map { i, entry in
            let way = catalog[(i * 7 + 3) % catalog.count]
            let pos = way.geometry[way.geometry.count / 2]
            return Friend(id: "demo-\(i)", name: "\(entry.0) (demo)", ability: entry.1, position: pos,
                          updatedAt: Date().addingTimeInterval(i == 2 ? -400 : -20),
                          activity: way.isLift ? .lift : (i == 1 ? .stopped : .skiing),
                          currentWay: way.displayName)
        }
    }
}
