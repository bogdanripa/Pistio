import SwiftUI
import Shared

extension AppModel {
    /// Friends already skiing here today, before my own day has started (shared `FriendsSkiing` rules), from
    /// the live-locations poll the app already runs. Empty while recording, for guests and the store reviewer.
    var friendsSkiing: [Friend] {
        #if DEBUG
        // Screenshots: launch with -demoFriendsSkiing YES for two made-up friends on the open map.
        if ReelScene.on { return recorder.isRecording ? [] : Array(friends.friends.prefix(2)) }
        if UserDefaults.standard.bool(forKey: "demoFriendsSkiing"), !recorder.isRecording, let c = map?.boundingBox?.center {
            return (UserDefaults.standard.bool(forKey: "longNames")
                    ? [("demo-sergiu", "Alexandru-Constantin Popescu-Ionescu", 0.004), ("demo-daniel", "Maria-Magdalena Constantinescu-Dumitrescu", -0.006)]
                    : [("demo-sergiu", "Sergiu", 0.004), ("demo-daniel", "Daniel", -0.006)]).map { id, name, d in
                Friend(id: id, name: name, ability: .intermediate, position: Coordinate(latitude: c.latitude + d, longitude: c.longitude + d),
                       updatedAt: Date().addingTimeInterval(-90), activity: .skiing, skiing: true)
            }
        }
        #endif
        let live = friends.friends
        let seen = live.map { f in
            FriendsSkiing.Seen(id: f.id, name: f.name, skiing: f.skiing.map { KotlinBoolean(value: $0) },
                               paused: f.sharingPaused, updatedAt: f.updatedAt.epoch)
        }
        let demo = isGuest || (account.account?.id.hasPrefix("review:") ?? false)
        let loadedAt = friends.loadedAt?.epoch
        let who = FriendsSkiing.shared.who(friends: seen, loadedAt: loadedAt.map { KotlinDouble(value: $0) }, now: Date().epoch,
                                           recording: recorder.isRecording, demo: demo)
        // Only while I'm at that ski area myself (not at home, not exploring another one).
        let myArea = autoResort.hereInArea(other: recorder.lastPoint.map { ($0.coordinate, $0.time) }) != nil ? resorts.currentInfo?.box : nil
        let ids = FriendsSkiing.shared.atMyArea(friends: who, where: Dictionary(uniqueKeysWithValues: live.map { ($0.id, $0.position) }),
                                                myArea: myArea).map(\.id)
        return ids.compactMap { id in live.first { $0.id == id } }
    }
}

/// On the Start card: "Sergiu and Daniel are already skiing. Let's go!" with their pictures. Tap: the map
/// shows them (one friend: their sheet too).
struct FriendsSkiingRow: View {
    @Environment(AppModel.self) private var model
    let skiing: [Friend]
    var onTap: ([Friend]) -> Void

    var body: some View {
        let line = FriendsSkiing.shared.line(names: skiing.map(\.name), sp: model.speech)
        Button { Analytics.tap("friends_skiing"); onTap(skiing) } label: {
            HStack(spacing: 10) {
                HStack(spacing: -10) {
                    ForEach(skiing.prefix(3)) { f in
                        Avatar(name: f.name, picture: model.social.graph.friends.first { $0.id == f.id }?.picture, size: 30,
                               ring: Color.brandNavy, ringWidth: 2)
                    }
                }
                Text(line).font(.body(14, .bold)).foregroundStyle(.white).multilineTextAlignment(.leading)
                    .fitLines(3, scale: 0.85).fixedSize(horizontal: false, vertical: true)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(line)
        .accessibilityHint(model.speech.texts.showsThemOnTheMap)
    }
}
