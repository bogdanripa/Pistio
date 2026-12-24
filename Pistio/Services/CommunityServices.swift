import Foundation
import Observation
import UserNotifications
import Shared

/// Where you ski is automatic: a known area around you opens by itself, otherwise OpenStreetMap is
/// asked which ski area you're in. Far from any, no ski area is open.
@MainActor
@Observable
final class AutoResort {
    /// "Welcome to …" on the Ski tab, set when an area opens because you arrived there.
    var welcome: String?
    /// Away from the slopes: the nearest ski area, for the "You're not at a ski area" card.
    var nearest: NearestArea?
    /// Where you are isn't a ski area (the map may still show one you're looking at).
    var away = false
    /// Ski areas to name on the map, zoomed out.
    var names: [ResortInfo] = []
    /// The open area is one you zoomed into, not the one you're in: the camera stays where you put it.
    private(set) var browsing = false
    @ObservationIgnored private var lastNearestLookup: Coordinate?
    @ObservationIgnored private let resorts: ResortStore
    @ObservationIgnored private var busy = false
    @ObservationIgnored private var manualUntil: Double = 0
    @ObservationIgnored private var browseUntil: Double = 0
    /// The area being explored: until it has opened, a fix in the area I'm in isn't an arrival.
    @ObservationIgnored private var exploringId: String?
    /// The explored area the camera has been on (panning off it after that leaves it).
    @ObservationIgnored private var exploredSeen: String?
    @ObservationIgnored private var lastLookup: (Coordinate, Double)?
    /// Ski areas OpenStreetMap lists, by 1° tile, kept on the phone.
    @ObservationIgnored private var tiles: [String: [ResortInfo]] = [:]
    @ObservationIgnored private var fetching: Set<String> = []
    @ObservationIgnored private var lastView: BoundingBox?
    @ObservationIgnored private var here: Coordinate?
    @ObservationIgnored private var hereAt: Double = 0

    init(resorts: ResortStore) { self.resorts = resorts }

    /// A ski day is recording: its area's map stays open whatever happens (the day needs it).
    @ObservationIgnored var recording: () -> Bool = { false }

    /// I'm not at a ski area: the away card, and no area's map left open (its name in the top bar, its slopes,
    /// conditions and places would say I'm there). Not while exploring (that map is the point) or recording.
    private func leaveArea() {
        away = true
        welcome = nil
        if !browsing, !recording() {
            if resorts.currentInfo != nil || resorts.isLoading { Diag.log("area", "closed_away", ["id": resorts.currentInfo?.id ?? ""]) }
            resorts.close()
        }
    }

    func pickedByHand() { manualUntil = Date().epoch + 2 * 3600 }

    /// Where I am (the latest fix from the last two hours, mine or [other]'s, e.g. the presence monitor's)
    /// and the open ski area, only when I'm in it: not when exploring another area or away from the slopes.
    func hereInArea(other: (Coordinate, Double)? = nil) -> (Coordinate, String)? {
        let mine = here.map { ($0, hereAt) }
        guard let (c, at) = [mine, other].compactMap({ $0 }).max(by: { $0.1 < $1.1 }), Date().epoch - at < 2 * 3600,
              !browsing, !away, let open = resorts.currentInfo,
              open.box.expanded(metres: ResortFinder.shared.MARGIN).contains(c: c) else { return nil }
        return (c, open.id)
    }

    /// The ski area [c] is in, whatever the map shows (nil: not at one).
    func areaAt(_ c: Coordinate) -> ResortInfo? {
        LiveSharing.shared.areaAt(c: c, open: resorts.currentInfo, known: known, catalog: SkiAreas.catalog)
    }

    var known: [ResortInfo] {
        resorts.downloaded + resorts.presets.filter { p in !resorts.downloaded.contains { $0.id == p.id } }
    }

    private var listed: [ResortInfo] { tiles.values.flatMap { $0 } }

    func onLocation(_ c: Coordinate) {
        let now = Date().epoch
        here = c
        hereAt = now
        guard !busy, !resorts.isLoading else { return }
        if let open = resorts.currentInfo, open.box.expanded(metres: ResortFinder.shared.MARGIN).contains(c: c) {
            // Exploring another area from here, still loading: not an arrival (it used to cancel Explore).
            if browsing, let e = exploringId, e != open.id { return }
            away = false
            browsing = false
            exploringId = nil
            return
        }
        // Looking around another area: leave the map alone for a while.
        guard now >= manualUntil, now >= browseUntil else { return }
        if let open = resorts.currentInfo, !open.box.expanded(metres: 15_000).contains(c: c) {
            // Well away from it (driving home): the map closes, the card says you're not at a ski area.
            leaveArea()
        }
        if let k = ResortFinder.shared.known(c: c, areas: known) { open(k); return }
        // The bundled list of ski areas next (no network): the public map servers are only asked about places it lacks.
        if let k = SkiAreas.catalog.near(c: c, radius: 5_000)
            .first(where: { $0.box.expanded(metres: ResortFinder.shared.MARGIN).contains(c: c) }) { open(k); return }
        if let (at, when) = lastLookup, at.distanceTo(other: c) < 3_000, now - when < 30 * 60 { return }
        lastLookup = (c, now)
        busy = true
        Task {
            defer { busy = false }
            guard let json = try? await resorts.overpass(ResortFinder.shared.query(c: c)),
                  let found = ResortFinder.shared.parse(json: json, c: c, minWays: 8) else {
                leaveArea()
                await findNearest(c)
                return
            }
            open(found)
        }
    }

    /// Not at a ski area: which one is closest (once every 20 km).
    private func findNearest(_ c: Coordinate) async {
        if let last = lastNearestLookup, last.distanceTo(other: c) < 20_000, nearest != nil { return }
        lastNearestLookup = c
        nearest = ResortFinder.shared.nearest(json: nil, c: c, known: known)
        if let json = try? await resorts.overpass(ResortFinder.shared.nearestQuery(c: c)) {
            nearest = ResortFinder.shared.nearest(json: json, c: c, known: known)
        }
    }

    func open(_ info: ResortInfo) {
        guard resorts.currentInfo?.id != info.id else { away = false; return }
        guard !resorts.justFailed(info) else { return }
        busy = true
        Task {
            browsing = false
            await resorts.select(info, byItself: true)
            if resorts.currentInfo?.id == info.id, exploringId == nil { welcome = info.name; nearest = nil; away = false }
            busy = false
        }
    }

    /// The map came to rest on [view]. Zoomed out: name the ski areas in sight. Zoomed in over
    /// another area: open its slopes and lifts (the phone's copy, the server's, then OpenStreetMap).
    /// Until then a camera settle doesn't open the area under it (on the way home after leaving Explore).
    private var homeUntil: Double = 0

    func cameraSettled(_ view: BoundingBox) {
        lastView = view
        // Exploring, and the map moved well off the explored area: I've left it. Home (no area when I'm away, or the
        // area I'm in), the camera staying where it was put; zooming in over another area opens that one below.
        if browsing, let e = exploringId, let open = resorts.currentInfo, open.id == e, !resorts.isLoading {
            // Only after the camera has been on it (a settle on the way there, or before it framed it, isn't leaving).
            if open.box.expanded(metres: 3_000).contains(c: view.center) { exploredSeen = e }
        }
        if browsing, let e = exploringId, exploredSeen == e, let open = resorts.currentInfo, open.id == e, !resorts.isLoading,
           !open.box.expanded(metres: 3_000).contains(c: view.center) {
            Diag.log("area", "explore_left_by_pan", ["id": e])
            endExplore()
        }
        let browser = AreaBrowser.shared
        guard browser.showsNames(view: view) else { names = []; return }
        // Just sent home (the location button): the camera still settles over the area I left before it flies to me.
        // That isn't zooming in on it.
        let goingHome = Date().epoch < homeUntil
        refreshNames(view)
        if !goingHome, browser.shouldLoad(view: view), !(resorts.currentInfo?.box.contains(c: view.center) ?? false),
           let a = browser.areaAt(c: view.center, known: known, listed: listed) {
            browse(a)
        }
        let missing = browser.tiles(view: view).filter { tiles[$0] == nil && !fetching.contains($0) }.prefix(6)
        guard !missing.isEmpty else { return }
        Task {
            for tile in missing { await loadTile(tile) }
            guard lastView == view else { return }
            refreshNames(view)
            if Date().epoch >= homeUntil, browser.shouldLoad(view: view), !(resorts.currentInfo?.box.contains(c: view.center) ?? false),
               let a = browser.areaAt(c: view.center, known: known, listed: listed) {
                browse(a)
            }
        }
    }

    private func refreshNames(_ view: BoundingBox) {
        names = AreaBrowser.shared.names(view: view, known: known, listed: listed, openId: resorts.currentInfo?.id)
    }

    /// Explore's "Open slope map": look around [info] for a while (15 minutes, or until the location button takes me home).
    func explore(_ info: ResortInfo) {
        // Until I go home: a fix where I really am doesn't end it; only the location button does.
        browseUntil = .infinity
        browsing = true
        exploringId = info.id
        welcome = nil
        guard resorts.currentInfo?.id != info.id else { return }
        Task { await resorts.select(info) }
    }

    /// Home (the location button): stop exploring; the area you're in opens again (or the away card).
    func endExplore() {
        homeUntil = Date().epoch + 4
        browseUntil = 0
        // The explored area still loading, or waiting for a retry: it won't be shown when it arrives.
        if exploringId != nil, !recording() { resorts.cancelLoading() }
        exploringId = nil
        // A search pick also holds the map for 2 h: going home means where I am, now.
        manualUntil = 0
        browsing = false
        guard let here else { leaveArea(); return }
        lastLookup = nil
        // The explored map may still be opening: then this check would be dropped and its map kept. Check again once
        // it has opened (seen in a test: location tapped right after Explore opened Poiana, from Sinaia).
        if busy || resorts.isLoading {
            Task { @MainActor in
                for _ in 0..<60 where self.busy || self.resorts.isLoading { try? await Task.sleep(for: .milliseconds(500)) }
                guard !self.browsing, let c = self.here else { return }
                self.lastLookup = nil
                self.onLocation(c)
            }
        }
        onLocation(here)
        // Still showing the explored area (an area lookup is under way, or none is near): I'm not there.
        if let open = resorts.currentInfo, !open.box.expanded(metres: ResortFinder.shared.MARGIN).contains(c: here) {
            leaveArea()
        }
    }

    private func browse(_ info: ResortInfo) {
        // Explore's pick is still opening: the camera settling over where I am (on its way there) isn't a choice.
        if browseUntil == .infinity, let e = exploringId, resorts.currentInfo?.id != e { return }
        browseUntil = Date().epoch + 15 * 60
        // Back over the area you're in: that's not exploring.
        let mine = here.map { info.box.expanded(metres: ResortFinder.shared.MARGIN).contains(c: $0) } ?? false
        guard resorts.currentInfo?.id != info.id, !resorts.isLoading else { browsing = !mine && browsing; return }
        browsing = !mine
        exploringId = browsing ? info.id : nil
        Task { await resorts.select(info) }
    }

    private func loadTile(_ tile: String) async {
        fetching.insert(tile)
        defer { fetching.remove(tile) }
        let file = FileStore.directory("areas").appendingPathComponent("\(tile).json")
        if let text = try? String(contentsOf: file, encoding: .utf8) {
            tiles[tile] = AreaBrowser.shared.parse(json: text)
            return
        }
        guard let text = try? await resorts.overpass(AreaBrowser.shared.tileQuery(tile: tile)),
              text.contains("\"elements\"") else { return }
        try? Data(text.utf8).write(to: file, options: .atomic)
        tiles[tile] = AreaBrowser.shared.parse(json: text)
    }
}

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
