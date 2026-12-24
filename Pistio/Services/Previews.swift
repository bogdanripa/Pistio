import MapKit
import Observation
import Shared
import SwiftUI

/// A route between two places, planned from afar (issue 227): the phone's side of the shared `RoutePreview`. It gives it
/// today's map and closures, a background thread and the log, and the screens its state. Guidance isn't in it.
@MainActor
@Observable
final class Previews {
    private(set) var state: PreviewState?
    /// For the Ski screen and its map, which take long to draw again: these change only when they look different.
    private(set) var active = false
    private(set) var drawn: PreviewDrawing?
    /// Cancel goes back to the card of a slope or lift: the map stays as it was then. Read once.
    @ObservationIgnored var holdCamera = false
    @ObservationIgnored let camera = PreviewCamera()
    @ObservationIgnored let preview: RoutePreview

    init(model: AppModel) {
        let phone = PreviewPhone()
        preview = RoutePreview(phone: phone)
        phone.model = model
        phone.previews = self
    }

    fileprivate func publish() {
        state = preview.state
        if active != (state != nil) { active = state != nil }
        let now = state.map { PreviewDrawing($0, after: drawn) }
        if now != drawn { drawn = now }
    }

    /// The start is being chosen: the map moves under a pin that stays still.
    var picking: Bool { preview.state?.step == .pick }

    /// The map moves (a finger, a button, or the picker opening).
    func mapMoves(_ proxy: MapProxy, _ seen: MapCamera) {
        camera.proxy = proxy
        camera.seen = seen
        if picking, camera.moved { preview.moving() }
    }

    /// The map came to rest ([byUser]: moved by hand). Returns where the camera still has to go for the last choice to be right under the pin.
    func mapRests(_ proxy: MapProxy, _ seen: MapCamera, byUser: Bool) -> MapCameraPosition? {
        camera.proxy = proxy
        camera.seen = seen
        let moved = camera.moved
        camera.rest = seen
        guard picking, let pin = camera.pin else { return nil }
        // MapKit says so too when only what's drawn on it changed: answering that draws again, and it never ends.
        guard moved || camera.aiming || preview.state?.spot == .moving else { return nil }
        if byUser { camera.byHand() }
        if let more = camera.correction() { return more }
        if let at = camera.landed ?? camera.at(pin) { preview.settled(at: at) }
        camera.landed = nil
        return nil
    }
}

/// What a preview draws on the map.
struct PreviewDrawing: Equatable {
    let step: PreviewStep
    let wayId: String?
    let destination: Coordinate
    let route: Route?
    let start: Coordinate?
    /// Where it would really start, when the spot under the pin isn't on a slope. It stays while the map moves.
    let snap: Coordinate?

    init(_ p: PreviewState, after was: PreviewDrawing?) {
        step = p.step
        wayId = p.wayId
        destination = p.destination
        route = p.step == .show ? p.route : nil
        start = p.step == .show ? p.start?.at : nil
        snap = p.step != .pick ? nil : p.spot == .moving ? was?.snap : p.spot == .ready ? p.proposal?.at : nil
    }

    static func == (a: Self, b: Self) -> Bool {
        a.step == b.step && a.wayId == b.wayId && a.destination == b.destination && a.route === b.route && a.start == b.start && a.snap == b.snap
    }
}

/// Where things are on the screen's map, and the camera that puts them somewhere else: under the pin, or clear of the
/// panel. Points are the screen's (`.global`).
@MainActor
final class PreviewCamera {
    fileprivate var proxy: MapProxy?
    fileprivate(set) var seen: MapCamera?
    /// Where the map last came to rest.
    fileprivate var rest: MapCamera?
    /// Somewhere else than it last rested, by half a point or so.
    fileprivate var moved: Bool {
        guard let rest, let seen else { return true }
        let a = Coordinate(latitude: rest.centerCoordinate.latitude, longitude: rest.centerCoordinate.longitude)
        let b = Coordinate(latitude: seen.centerCoordinate.latitude, longitude: seen.centerCoordinate.longitude)
        return a.distanceTo(other: b) > rest.distance * 0.0005 || abs(seen.distance / max(rest.distance, 1) - 1) > 0.002
    }
    fileprivate var aiming: Bool { wanted != nil }
    /// The tip of the start pin.
    var pin: CGPoint?
    /// What the picker opens on, until it's there: the first move can land a few metres off (relief, the map's margins).
    private var wanted: Coordinate?
    private var tries = 0
    fileprivate var landed: Coordinate?

    func at(_ p: CGPoint) -> Coordinate? {
        proxy?.convert(p, from: .global).map { Coordinate(latitude: $0.latitude, longitude: $0.longitude) }
    }

    func point(_ c: Coordinate) -> CGPoint? { proxy?.convert(c.cl, to: .global) }

    /// [c] at [p], the map no wider than [widest] metres a point.
    func put(_ c: Coordinate, at p: CGPoint, widest: Double) -> MapCameraPosition? {
        guard let now = metresPerPoint else { return nil }
        return put(c, at: p, metres: min(now, widest))
    }

    /// The picker opens with [c] under the pin.
    func aim(_ c: Coordinate, at p: CGPoint) -> MapCameraPosition? {
        pin = p
        wanted = c
        tries = 0
        landed = nil
        return put(c, at: p, widest: 5)
    }

    /// The skier moves the map themselves: no more corrections.
    func byHand() { wanted = nil; landed = nil }

    fileprivate func correction() -> MapCameraPosition? {
        guard let w = wanted, let pin, let seen, let at = at(pin) else { return nil }
        if at.distanceTo(other: w) > 4, tries < 3 {
            tries += 1
            var c = seen.centerCoordinate
            c.latitude += w.latitude - at.latitude
            c.longitude += w.longitude - at.longitude
            return .camera(MapCamera(centerCoordinate: c, distance: seen.distance, heading: 0, pitch: 0))
        }
        wanted = nil
        landed = w
        return nil
    }

    /// All of [points] inside [area], with some room around them.
    func frame(_ points: [Coordinate], in area: CGRect) -> MapCameraPosition? {
        guard let b = BoundingBox.companion.enclosing(coords: points) else { return nil }
        let room = area.insetBy(dx: 44, dy: min(48, area.height / 5))
        let c = b.center
        let wide = (b.maxLongitude - b.minLongitude) * Self.degree * cos(c.latitude * .pi / 180) / max(room.width, 1)
        let high = (b.maxLatitude - b.minLatitude) * Self.degree / max(room.height, 1)
        return put(c, at: CGPoint(x: room.midX, y: room.midY), metres: max(wide, high, 1.2))
    }

    /// Closer ([by] over 1) or further, with what's under the pin staying there.
    func zoom(_ by: Double) -> MapCameraPosition? {
        guard let pin, let c = at(pin), let now = metresPerPoint else { return nil }
        byHand()
        return put(c, at: pin, metres: min(max(now / by, 0.3), 150))
    }

    func pan(_ dx: CGFloat, _ dy: CGFloat) -> MapCameraPosition? {
        guard let pin, let c = at(CGPoint(x: pin.x + dx, y: pin.y + dy)), let now = metresPerPoint else { return nil }
        byHand()
        return put(c, at: pin, metres: now)
    }

    private static let degree = 111_320.0

    /// On the ground, around the middle of the map.
    private var metresPerPoint: Double? {
        guard let seen, let m = proxy?.convert(seen.centerCoordinate, to: .global),
              let a = at(CGPoint(x: m.x - 40, y: m.y)), let b = at(CGPoint(x: m.x + 40, y: m.y)) else { return nil }
        let d = a.distanceTo(other: b) / 80
        return d > 0 ? d : nil
    }

    private func put(_ c: Coordinate, at p: CGPoint, metres: Double) -> MapCameraPosition? {
        guard let seen, let now = metresPerPoint, let middle = proxy?.convert(seen.centerCoordinate, to: .global) else { return nil }
        let center = CLLocationCoordinate2D(
            latitude: c.latitude - Double(middle.y - p.y) * metres / Self.degree,
            longitude: c.longitude + Double(middle.x - p.x) * metres / (Self.degree * cos(c.latitude * .pi / 180)))
        return .camera(MapCamera(centerCoordinate: center, distance: seen.distance * metres / now, heading: 0, pitch: 0))
    }
}

/// What the shared `RoutePreview` asks of the phone. Used on the main thread only, except the job of `work`.
private final class PreviewPhone: NSObject, RoutePreviewPhone {
    weak var model: AppModel?
    weak var previews: Previews?

    private func main<T>(_ use: @MainActor (AppModel) -> T) -> T { MainActor.assumeIsolated { use(model ?? AppModel.shared) } }

    var now: Double { Date().epoch }
    var map: ResortMap? { main { $0.map } }
    var router: Router? { main { $0.router } }
    var profile: SkierProfile { main { $0.routingProfile } }
    var conditions: RoutingConditions { main { $0.conditions } }
    var online: Bool { main { _ in Connectivity.shared.online } }
    var speech: Speech { main { $0.speech } }

    func work(job: @escaping () -> Any?, answer: @escaping (Any?) -> Void) {
        DispatchQueue.global(qos: .userInitiated).async {
            let result = job()
            DispatchQueue.main.async { answer(result) }
        }
    }

    func log(event: String, data: [String: Any], level: String) {
        Diag.log(RoutePreview.companion.LOG, event, data.mapValues { $0 is NSNull ? nil : $0 }, level: level)
    }

    func changed() { MainActor.assumeIsolated { previews?.publish() } }
}

extension AppModel {
    /// Looking at a ski area I'm not at: "Take me there" previews a route from a start picked on the map.
    var fromAfar: Bool { autoResort.browsing || !onLocation }

    /// "Take me there" on a slope's or lift's card.
    func takeMe(to way: MapWay, end: WayEnd) {
        guard fromAfar else { _ = navigator.navigate(to: way, end: end); return }
        previews.preview.open(destination: WayEnds.shared.coordinate(way: way, end: end), name: WayEnds.shared.name(way: way, end: end, sp: speech),
                              wayId: way.id, poiId: nil, placeKnown: lastKnownPlace != nil)
    }

    func takeMe(to poi: PointOfInterest) {
        let name = speech.poiName(poi: poi, map: map)
        guard fromAfar else { _ = navigator.navigate(to: poi.coordinate, name: name, overview: true); return }
        previews.preview.open(destination: poi.coordinate, name: name, wayId: nil, poiId: poi.id, placeKnown: lastKnownPlace != nil)
    }

    /// They arrived while planning, and asked for the real way there: from where they are, by today's closures.
    func navigateFromPreview() {
        guard let p = previews.preview.navigate() else { return }
        _ = navigator.navigate(to: p.destination, name: p.destinationName, overview: true)
    }
}
