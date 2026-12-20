import SwiftUI
import MapKit
import Shared

/// The visible part of the map, for culling lines and labels outside it.
struct ViewBox: Equatable {
    var minLat, minLon, maxLat, maxLon: Double

    init(_ r: MKCoordinateRegion, grow: Double = 1) {
        let h = r.span.latitudeDelta * (0.5 + grow), w = r.span.longitudeDelta * (0.5 + grow)
        minLat = r.center.latitude - h; maxLat = r.center.latitude + h
        minLon = r.center.longitude - w; maxLon = r.center.longitude + w
    }

    /// [r] is inside, and this box isn't more than ~4 screens wide around it (zoomed in since).
    func covers(_ r: MKCoordinateRegion) -> Bool {
        let h = r.span.latitudeDelta / 2, w = r.span.longitudeDelta / 2
        return minLat <= r.center.latitude - h && maxLat >= r.center.latitude + h
            && minLon <= r.center.longitude - w && maxLon >= r.center.longitude + w
            && maxLon - minLon <= r.span.longitudeDelta * 4
    }

    func intersects(_ l: MapLayers.Line) -> Bool {
        l.maxLat >= minLat && l.minLat <= maxLat && l.maxLon >= minLon && l.minLon <= maxLon
    }
    func contains(_ c: CLLocationCoordinate2D) -> Bool {
        c.latitude >= minLat && c.latitude <= maxLat && c.longitude >= minLon && c.longitude <= maxLon
    }
}

/// A ski area's slopes, lifts and labels, pre-built once per area ([PisteLayers]) and converted to Swift values
/// with small integer ids, so that SwiftUI's Map never walks Kotlin geometry or hashes Kotlin strings while
/// panning or when a GPS fix arrives. Zoomed out, lines are drawn simplified; zoomed in, only near the view.
final class MapLayers: @unchecked Sendable {
    struct Line: Identifiable {
        let id: Int
        let lift: Bool
        let color: Color
        let levels: [[CLLocationCoordinate2D]]
        let minLat, minLon, maxLat, maxLon: Double
    }

    /// One label of the piste map, as plain values (see [MapLabel]).
    struct Label: Identifiable {
        let id: Int
        let symbol: MapSymbol
        let text: String
        let at: CLLocationCoordinate2D
        let difficulty: PisteDifficulty?
        let angle: Double
        let wayId: String?
        let poiId: String?
        let toilets: ToiletLevel?
        let offsetY: CGFloat
        /// Lift names: the lift's kind, for its icon.
        var liftKind: LiftKind? = nil
    }

    let pistes: [Line]
    let lifts: [Line]
    let pointCount: Int
    let labelSet: LabelSet

    init(map: ResortMap, labels: [MapLabel]) {
        let built = PisteLayers.companion.build(map: map)
        func convert(_ l: LayerLine) -> Line {
            Line(id: Int(l.index), lift: l.kind == .lift, color: Color(argb: l.color),
                 levels: l.levels.map { $0.map(\.cl) },
                 minLat: l.box.minLatitude, minLon: l.box.minLongitude, maxLat: l.box.maxLatitude, maxLon: l.box.maxLongitude)
        }
        pistes = built.pistes.map(convert)
        lifts = built.lifts.map(convert)
        pointCount = Int(built.pointCount(level: Int32(PisteLayers.companion.LEVEL_MAX_ZOOM.size - 1)))
        labelSet = LabelSet(labels)
    }

    /// Lines to draw at [zoom]: simplified for it, and (zoomed in) only those near [view].
    func lines(_ all: [Line], zoom: Double, view: ViewBox?) -> [(id: Int, coords: [CLLocationCoordinate2D])] {
        let level = Int(PisteLayers.companion.level(zoom: zoom))
        let cull = level >= 2 ? view : nil
        return all.compactMap { l in
            if let cull, !cull.intersects(l) { return nil }
            return (l.id, l.levels[min(level, l.levels.count - 1)])
        }
    }

    /// Labels that fit at [zoom], near [view]. Main thread only.
    func labels(zoom: Double, view: ViewBox?) -> [Label] { labelSet.labels(zoom: zoom, view: view) }
}

/// Piste-map labels ([MapLabel]) as Swift values, decluttered once per zoom. The live map uses its area's; a past
/// day's map ([PisteMapStyle.dayLabels]) has its own, with the runs and lifts of that day named from further out.
final class LabelSet: @unchecked Sendable {
    typealias Label = MapLayers.Label
    private let rawLabels: [MapLabel]
    private var labelIds: [String: Int] = [:]
    /// Decluttered labels by zoom (quarter steps): placing them is quadratic, so done once per zoom.
    private var visibleByZoom: [Int: [Label]] = [:]

    init(_ labels: [MapLabel]) {
        rawLabels = labels
        for (i, l) in labels.enumerated() { labelIds[l.id] = i }
    }

    /// Labels that fit at [zoom], near [view]. Main thread only.
    func labels(zoom: Double, view: ViewBox?) -> [Label] {
        let key = Int((zoom * 4).rounded())
        let all: [Label]
        if let cached = visibleByZoom[key] { all = cached } else {
            all = Perf.time("labels.declutter") {
                PisteMapStyle.shared.visible(labels: rawLabels, zoom: Double(key) / 4).map { l in
                    Label(id: labelIds[l.id] ?? 0, symbol: l.symbol, text: l.text, at: l.at.cl, difficulty: l.difficulty, angle: l.angle,
                          wayId: l.wayId, poiId: l.poiId, toilets: l.toilets, offsetY: CGFloat(PisteMapStyle.shared.offsetY(symbol: l.symbol)),
                          liftKind: l.symbol == .lift ? LiftKind.of(l.liftType) : nil)
                }
            }
            visibleByZoom[key] = all
        }
        guard let view else { return all }
        return all.filter { view.contains($0.at) }
    }
}

/// Builds [MapLayers] off the main thread, once per map (a community correction makes a new map), and keeps
/// the last few. Views read [layers(for:)]; they redraw when a build finishes.
@MainActor @Observable
final class MapLayerCache {
    static let shared = MapLayerCache()

    private var built: [ObjectIdentifier: MapLayers] = [:]
    @ObservationIgnored private var maps: [ObjectIdentifier: ResortMap] = [:]
    @ObservationIgnored private var inFlight: Set<ObjectIdentifier> = []
    @ObservationIgnored private var order: [ObjectIdentifier] = []

    func layers(for map: ResortMap) -> MapLayers? { built[ObjectIdentifier(map)] }

    /// Starts building [map]'s layers (with its piste-map [labels]) unless they're ready or on their way.
    func prepare(_ map: ResortMap, labels: [MapLabel] = []) {
        let key = ObjectIdentifier(map)
        guard built[key] == nil, !inFlight.contains(key) else { return }
        inFlight.insert(key)
        maps[key] = map // Keeps the identifier unique while cached.
        Task {
            let layers = await Task.detached(priority: .userInitiated) {
                Perf.time("area.layers") { MapLayers(map: map, labels: labels) }
            }.value
            inFlight.remove(key)
            built[key] = layers
            order.append(key)
            Perf.log.info("layers: \(layers.pistes.count + layers.lifts.count, privacy: .public) lines, \(layers.pointCount, privacy: .public) points")
            while order.count > 3 { let old = order.removeFirst(); built[old] = nil; maps[old] = nil }
        }
    }
}
