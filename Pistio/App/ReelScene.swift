#if DEBUG
import UserNotifications
import Shared

/// `-reel YES` (debug builds, ad pictures): made-up friends with English names, skiing around Idalp in Ischgl.
@MainActor
enum ReelScene {
    nonisolated static var on: Bool { UserDefaults.standard.bool(forKey: "reel") }

    struct Person { let id, name: String; let ability: AppSettings.Ability; let lat, lon: Double; let activity: ActivityKind; let battery: Int }

    static let people = [
        Person(id: "demo-emma", name: "Emma", ability: .advanced, lat: 46.97843, lon: 10.32630, activity: .skiing, battery: 82),
        Person(id: "demo-jack", name: "Jack", ability: .advanced, lat: 46.98054, lon: 10.33027, activity: .lift, battery: 64),
        Person(id: "demo-olivia", name: "Olivia", ability: .intermediate, lat: 46.98506, lon: 10.32562, activity: .skiing, battery: 71),
        Person(id: "demo-ryan", name: "Ryan", ability: .intermediate, lat: 46.98182, lon: 10.31690, activity: .stopped, battery: 57),
        Person(id: "demo-chloe", name: "Chloe", ability: .intermediate, lat: 46.97732, lon: 10.31441, activity: .skiing, battery: 90),
    ]

    static func friends(on map: ResortMap) -> [Friend] {
        people.enumerated().map { i, p in
            let at = Coordinate(latitude: p.lat, longitude: p.lon)
            return Friend(id: p.id, name: p.name, ability: p.ability, position: at, updatedAt: Date().addingTimeInterval(-15), activity: p.activity,
                          currentWay: p.activity == .stopped ? nil : map.nearestWay(to: at, maxDistance: 60)?.displayName, battery: p.battery, charging: false,
                          skiing: true, stillSince: p.activity == .stopped ? Date().addingTimeInterval(-120) : nil)
        }
    }

    /// The same notification a friend's message brings, shown while Pistio is open.
    static func push(_ n: Int, from: Person, to me: String, _ text: String, group: Bool = false) {
        let c = UNMutableNotificationContent()
        c.title = group ? "Ischgl crew" : from.name
        c.body = group ? "\(from.name): \(text)" : text
        let t = String(Date().epoch)
        var info = ["kind": group ? "group_message" : "friend_message", "name": from.name, "id": "demo-reel-\(n)", "fromId": from.id, "toId": group ? "" : me,
                    "code": "text", "text": text, "at": t, "createdAt": t]
        if group { info["groupId"] = "demo-group" }
        c.userInfo = info
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "reel-\(n)", content: c, trigger: nil))
    }
}
#endif
