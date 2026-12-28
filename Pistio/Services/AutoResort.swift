import Foundation
import Observation
import Shared

/// Where you ski is where you are: no picker. Which area I'm at and which one I'm exploring is the shared `AreaFinder`
/// (identical to Android); this gives it the maps, the network and the files, and the screens its answers.
@MainActor
@Observable
final class AutoResort {
    /// "Welcome to …" on the Ski tab, set when an area opens because you arrived there.
    private(set) var welcome: String?
    /// Away from the slopes: the nearest ski area, for the "You're not at a ski area" card.
    private(set) var nearest: NearestArea?
    /// Where you are isn't a ski area (the map may still show one you're looking at).
    private(set) var away = false
    /// Ski areas to name on the map, zoomed out.
    private(set) var names: [ResortInfo] = []
    /// The open area is one you're exploring, not the one you're in: the camera stays where you put it.
    private(set) var browsing = false

    /// A ski day is recording: its area's map stays open whatever happens (the day needs it).
    @ObservationIgnored var recording: () -> Bool = { false }
    @ObservationIgnored fileprivate let resorts: ResortStore
    @ObservationIgnored private let finder: AreaFinder

    init(resorts: ResortStore) {
        self.resorts = resorts
        let phone = FinderPhone()
        finder = AreaFinder(phone: phone)
        phone.auto = self
        resorts.onOpened = { [weak self] in self?.finder.opened(info: $0) }
        resorts.onNotOpened = { [weak self] in self?.finder.notOpened() }
    }

    fileprivate func publish() {
        let s = finder.state
        if nearest !== s.nearest { nearest = s.nearest }
        if away != s.away { away = s.away }
        if browsing != s.browsing { browsing = s.browsing }
        if names != s.names { names = s.names }
        if welcome != s.welcome { welcome = s.welcome }
    }

    func dismissWelcome() { finder.dismissWelcome() }
    func pickedByHand() { finder.pickedByHand() }

    /// Where I am (the latest fix from the last two hours, mine or [other]'s, e.g. the presence monitor's)
    /// and the open ski area, only when I'm in it: not when exploring another area or away from the slopes.
    func hereInArea(other: (Coordinate, Double)? = nil) -> (Coordinate, String)? {
        guard let c = finder.hereInArea(other: other?.0, otherAt: other?.1 ?? 0), let open = resorts.currentInfo else { return nil }
        return (c, open.id)
    }

    /// The ski area [c] is in, whatever the map shows (nil: not at one).
    func areaAt(_ c: Coordinate) -> ResortInfo? { finder.areaAt(c: c) }
    var known: [ResortInfo] { finder.known }
    func onLocation(_ c: Coordinate) { finder.onLocation(c: c) }

    /// I'm at [info]: downloads (if needed) and opens it.
    func open(_ info: ResortInfo) { finder.arrive(info: info) }

    func cameraSettled(_ view: BoundingBox, byHand: Bool) { finder.cameraSettled(view: view, byHand: byHand) }
    /// The next area to open doesn't move the camera (home after the map was moved away). Read once.
    func takeHoldCamera() -> Bool { finder.takeHoldCamera() }

    /// "Open slope map": look around [info] until I go home.
    func explore(_ info: ResortInfo) { finder.explore(info: info, from: "page") }

    /// Home (the location button): stop exploring; the area you're in opens again (or the away card).
    func endExplore() { finder.endExplore(reason: "back") }

    /// The ski areas OpenStreetMap lists in a 1° tile, kept on the phone.
    fileprivate func readTile(_ tile: String) async -> String? {
        let file = FileStore.directory("areas").appendingPathComponent("\(tile).json")
        if let text = FileStore.readText(file) { return text }
        guard let text = try? await resorts.overpass(AreaBrowser.shared.tileQuery(tile: tile)), text.contains("\"elements\"") else { return nil }
        FileStore.writeText(text, to: file)
        return text
    }
}

/// What the shared `AreaFinder` asks of the phone. It's only ever used on the main thread.
private final class FinderPhone: NSObject, AreaFinderPhone {
    weak var auto: AutoResort?

    @discardableResult
    private func main<T>(_ use: @MainActor (AutoResort?) -> T) -> T { MainActor.assumeIsolated { use(auto) } }

    var now: Double { Date().epoch }
    var openArea: ResortInfo? { main { $0?.resorts.currentInfo } }
    var isLoading: Bool { main { $0?.resorts.isLoading ?? false } }
    var recordingDay: Bool { main { $0?.recording() ?? false } }
    var downloaded: [ResortInfo] { main { $0?.resorts.downloaded ?? [] } }
    var catalog: SkiAreaCatalog { SkiAreas.catalog }

    func justFailed(info: ResortInfo) -> Bool { main { $0?.resorts.justFailed(info) ?? false } }
    func load(info: ResortInfo, byItself: Bool) { main { $0?.resorts.open(info, byItself: byItself) } }
    func close() { main { $0?.resorts.close() } }
    func cancelLoading() { main { $0?.resorts.cancelLoading() } }

    func ask(query: String, answer: @escaping (String?) -> Void) {
        Task { @MainActor [weak auto] in answer(try? await auto?.resorts.overpass(query)) }
    }

    func tile(tile: String, answer: @escaping (String?) -> Void) {
        Task { @MainActor [weak auto] in answer(await auto?.readTile(tile)) }
    }

    func log(category: String, event: String, data: [String: Any], level: String) {
        main { _ in Diag.log(category, event, data.mapValues { $0 is NSNull ? nil : $0 }, level: level) }
    }

    func changed() { main { $0?.publish() } }
}
