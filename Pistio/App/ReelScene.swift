#if DEBUG
import UserNotifications
import Shared

/// `-reel YES` (debug builds, ad pictures): made-up friends with English names, skiing around Idalp in Ischgl.
@MainActor
enum ReelScene {
    nonisolated static var on: Bool { UserDefaults.standard.bool(forKey: "reel") }

    struct Person { let id, name: String; let ability: AppSettings.Ability; let lat, lon: Double; let activity: ActivityKind; let battery: Int }

    /// `-reelPlace campiglio`: Spinale in Madonna di Campiglio instead of Idalp in Ischgl.
    nonisolated static var campiglio: Bool { UserDefaults.standard.string(forKey: "reelPlace") == "campiglio" }
    /// `-reelPlace sinaia`: three friends in Sinaia, for a Romanian ad: Romanian names and messages.
    nonisolated static var sinaia: Bool { UserDefaults.standard.string(forKey: "reelPlace") == "sinaia" }
    /// `-reelPlace poiana`: the same three in Poiana Brașov, in Romanian or English (`-tourLang`), for the ad and a hotel poster.
    nonisolated static var poiana: Bool { UserDefaults.standard.string(forKey: "reelPlace") == "poiana" }
    nonisolated private static var english: Bool { UserDefaults.standard.string(forKey: "tourLang") == "en" }
    nonisolated static var town: String { poiana ? "Poiana Brașov" : sinaia ? "Sinaia" : campiglio ? "Madonna di Campiglio" : "Ischgl" }
    nonisolated static var crew: String { poiana ? (english ? "Poiana crew" : "Gașca din Poiana") : sinaia ? "Gașca de la Sinaia" : campiglio ? "Campiglio crew" : "Ischgl crew" }
    /// Where they meet.
    nonisolated static var spot: String { sinaia ? "Apres Ski" : campiglio ? "Chalet Fiat" : "Idalp" }

    /// What the notifications say, and what I say out loud.
    static var fromFriend: String { sinaia ? "Ne vedem? Sunt pe pârtia de sub tine 🎿" : "Let's meet up! I'm on the slope below you 🎿" }
    static var fromCrew: String { sinaia ? "Ultimul la \(spot) dă un ceai 🍵" : "Last one to \(spot) buys the drinks 🍻" }
    static var said: String { sinaia ? "Du-mă la Bistro Carp" : "Take me to Folgarida" }

    static let people = sinaia || poiana ? [
        Person(id: "demo-ioana", name: "Ioana", ability: .advanced, lat: 45.36715, lon: 25.49050, activity: .skiing, battery: 82),
        Person(id: "demo-andrei", name: "Andrei", ability: .advanced, lat: 45.36115, lon: 25.48485, activity: .lift, battery: 64),
        Person(id: "demo-mihai", name: "Mihai", ability: .intermediate, lat: 45.35747, lon: 25.47479, activity: .stopped, battery: 76),
    ] : campiglio ? [
        Person(id: "demo-emma", name: "Emma", ability: .advanced, lat: 46.2242, lon: 10.8572, activity: .skiing, battery: 82),
        Person(id: "demo-jack", name: "Jack", ability: .advanced, lat: 46.2244, lon: 10.8437, activity: .lift, battery: 64),
        Person(id: "demo-olivia", name: "Olivia", ability: .intermediate, lat: 46.2299, lon: 10.8502, activity: .skiing, battery: 71),
        Person(id: "demo-ryan", name: "Ryan", ability: .intermediate, lat: 46.2226, lon: 10.8483, activity: .stopped, battery: 57),
        Person(id: "demo-chloe", name: "Chloe", ability: .intermediate, lat: 46.2256, lon: 10.8399, activity: .skiing, battery: 90),
        // At Rifugio Graffer: a real way to go from Spinale.
        Person(id: "demo-george", name: "George", ability: .advanced, lat: 46.2198, lon: 10.8892, activity: .stopped, battery: 76),
    ] : [
        Person(id: "demo-emma", name: "Emma", ability: .advanced, lat: 46.97843, lon: 10.32630, activity: .skiing, battery: 82),
        Person(id: "demo-jack", name: "Jack", ability: .advanced, lat: 46.98054, lon: 10.33027, activity: .lift, battery: 64),
        Person(id: "demo-olivia", name: "Olivia", ability: .intermediate, lat: 46.98506, lon: 10.32562, activity: .skiing, battery: 71),
        Person(id: "demo-ryan", name: "Ryan", ability: .intermediate, lat: 46.98182, lon: 10.31690, activity: .stopped, battery: 57),
        Person(id: "demo-chloe", name: "Chloe", ability: .intermediate, lat: 46.97732, lon: 10.31441, activity: .skiing, battery: 90),
    ]

    /// In Poiana, Ioana is on the Lupului chair.
    private static func doing(_ p: Person) -> ActivityKind { poiana && p.id == "demo-ioana" ? .lift : p.activity }

    static func friends(on map: ResortMap) -> [Friend] {
        // `-reelOnly "demo-george"` (or "none"): a picture far out, where everyone together would be one heap.
        let only = UserDefaults.standard.string(forKey: "reelOnly")?.components(separatedBy: ",")
        // `-reelPeople "demo-emma:46.1:10.2;..."`: where they are in this picture; whoever isn't named isn't there.
        let spots = UserDefaults.standard.string(forKey: "reelPeople").map { all in
            Dictionary(all.split(separator: ";").compactMap { one -> (String, Coordinate)? in
                let n = one.split(separator: ":")
                guard n.count == 3, let lat = Double(n[1]), let lon = Double(n[2]) else { return nil }
                return (String(n[0]), Coordinate(latitude: lat, longitude: lon))
            }, uniquingKeysWith: { a, _ in a })
        }
        return people.filter { (only?.contains($0.id) ?? true) && (spots == nil || spots?[$0.id] != nil) }.enumerated().map { i, p in
            let at = spots?[p.id] ?? Coordinate(latitude: p.lat, longitude: p.lon)
            return Friend(id: p.id, name: p.name, ability: p.ability, position: at, updatedAt: Date().addingTimeInterval(-15), activity: doing(p),
                          currentWay: p.activity == .stopped ? nil : map.nearestWay(to: at, maxDistance: 60)?.displayName, battery: p.battery, charging: false,
                          skiing: true, stillSince: p.activity == .stopped ? Date().addingTimeInterval(-120) : nil)
        }
    }

    /// Which of `-pinCamera "a|b"` the map stays on.
    static var pin = 0 { didSet { NotificationCenter.default.post(name: pinned, object: nil) } }
    nonisolated static let pinned = Notification.Name("app.pistio.reel.pin")

    /// `-reelMorning "Lift|Lift"`: the day so far, by those lifts, down to [here].
    static func morning(on map: ResortMap, to here: Coordinate) -> [TrackPoint]? {
        guard let lifts = UserDefaults.standard.string(forKey: "reelMorning")?.components(separatedBy: "|") else { return nil }
        let day = DemoDay.shared.byLifts(map: map, names: lifts, to: here, end: Date().epoch, altitude: poiana ? 1_580 : sinaia ? 2_060 : campiglio ? 2_090 : 2_430, queue: 270, coffee: 900)
        return day.count > 10 ? day : nil
    }

    /// `-reelWeather <file>`: the resort's forecast as the server would answer it, read on the build Mac from the same public source.
    static func weather() -> ResortConditions? { file("reelWeather").flatMap { PistioJson.shared.decodeConditions(s: $0) } }
    /// `-reelBoard <file>`: what the resort itself says is open, as GET /api/live would answer it.
    static func board(for area: String) -> LiveBoardCache? { file("reelBoard").map { LiveBoardCache(area: area, body: $0, at: Date().epoch) } }
    private static func file(_ key: String) -> String? {
        guard on, let path = UserDefaults.standard.string(forKey: key) else { return nil }
        return try? String(contentsOfFile: path, encoding: .utf8)
    }

    /// The same notification a friend's message brings, shown while Pistio is open.
    static func push(_ n: Int, from: Person, to me: String, _ text: String, group: Bool = false) {
        let c = UNMutableNotificationContent()
        c.title = group ? crew : from.name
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
