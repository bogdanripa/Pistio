import SwiftUI
import MapKit
import Shared

/// The visible part of the map, for leaving out labels outside it.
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

/// Many separate lines as ONE map overlay. SwiftUI's Map has no multi-line, and an overlay per line is what made
/// zooming a huge area freeze (Les 3 Vallées: 2,300 overlays restyled at every zoom step). A polygon can have any
/// number of rings, so each line is a ring that runs to its end and back: it has no inside, and its outline is the line.
final class LineNet: MKPolygon {
    /// The outline widths ([stretch]) are measured on iOS 27 only. Older versions keep one overlay per line
    /// ([MapLayers.Line]): slow in a huge area, but known to look right.
    static let supported: Bool = { if #available(iOS 27, *) { true } else { false } }()

    /// Around all the lines: MapKit would take the first ring's box and clip the rest.
    private var whole = MKMapRect.null
    override var boundingMapRect: MKMapRect { whole }
    override var coordinate: CLLocationCoordinate2D { MKMapPoint(x: whole.midX, y: whole.midY).coordinate }

    static func of(_ lines: [[CLLocationCoordinate2D]]) -> LineNet? {
        var box = MKMapRect.null
        let rings = lines.filter { $0.count >= 2 }.map { line -> MKPolygon in
            // MapKit doesn't draw a ring of two points (most lifts): those get their middle too.
            let l = line.count > 2 ? line : [line[0], middle(line[0], line[1]), line[1]]
            let ring = l + l.dropFirst().dropLast().reversed()
            let p = MKPolygon(coordinates: ring, count: ring.count)
            box = box.union(p.boundingMapRect)
            return p
        }
        guard let first = rings.first else { return nil }
        let net = LineNet(points: first.points(), count: first.pointCount, interiorPolygons: Array(rings.dropFirst()))
        net.whole = box
        return net
    }

    private static func middle(_ a: CLLocationCoordinate2D, _ b: CLLocationCoordinate2D) -> CLLocationCoordinate2D {
        let p = MKMapPoint(a), q = MKMapPoint(b)
        return MKMapPoint(x: (p.x + q.x) / 2, y: (p.y + q.y) / 2).coordinate
    }

    /// How much wider than asked MapKit shows a polygon's outline at [zoom] (exact, not rounded to quarters). Unlike
    /// a polyline's, it's painted on tiles made for whole zoom levels at 2 pixels a point, then stretched to the
    /// screen: 1.5 times on a 3x iPhone at zoom 13.0, almost 3 times at 12.98. Measured in the simulator on 3x and 2x
    /// screens. In steps of 1/8 level, so a pan (same zoom, give or take rounding) seldom changes it.
    @MainActor static func stretch(zoom: Double) -> Double {
        let z = zoom + 0.015 // The next level's tiles come in just before the whole zoom.
        let past = ((z - floor(z)) * 8).rounded(.down) / 8 + 1.0 / 16
        return UIScreen.main.scale / 2 * pow(2, past)
    }
}

/// A ski area's slopes, lifts and labels, pre-built once per area ([PisteLayers]) and converted to Swift values
/// with small integer ids, so that SwiftUI's Map never walks Kotlin geometry or hashes Kotlin strings while
/// panning or when a GPS fix arrives. The lines are a handful of overlays ([LineNet]) however big the area is.
final class MapLayers: @unchecked Sendable {
    /// One line as an overlay of its own, where [LineNet] isn't [LineNet.supported].
    struct Line: Identifiable {
        let id: Int
        let color: Color
        /// See-through, for the dots when it's closed ([PisteMapStyle.closedColor]).
        let quiet: Color
        let closed: Bool
        let levels: [[CLLocationCoordinate2D]]
        let minLat, minLon, maxLat, maxLon: Double
    }

    /// All slopes of one colour, as one overlay.
    struct Slopes: Identifiable {
        let id: String
        let color: Color
        let net: LineNet
    }

    /// A slope or lift that's closed today, drawn dotted: a line of its own on every iOS, because a [LineNet] runs
    /// there and back, which would fill the gaps between the dots. All are drawn, near the view or
    /// not: one added later would land on top of what's open.
    struct Closed: Identifiable {
        let id: Int
        let color: Color
        /// See-through, for its dots ([PisteMapStyle.closedColor]).
        let quiet: Color
        let coords: [CLLocationCoordinate2D]
    }

    /// Everything drawn at one simplification level ([PisteLayers.LEVEL_MAX_ZOOM]).
    struct Level {
        /// Changes with what's closed, so that all lines are then added again in drawing order.
        let id: String
        /// Every slope, for the white edge under all the colours.
        let slopes: LineNet?
        /// In drawing order: easy runs first, harder ones on top.
        let colors: [Slopes]
        let lifts: LineNet?
        /// The light edge under all the dots of closed slopes, and of closed lifts: one overlay each.
        let closedSlopeEdge: LineNet?
        let closedLiftEdge: LineNet?
        let closedSlopes: [Closed]
        let closedLifts: [Closed]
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
        /// A slope or lift that's closed today.
        var closed = false
    }

    let levels: [Level]
    /// Empty where [LineNet] is supported.
    let pistes: [Line]
    let lifts: [Line]
    let lineCount: Int
    let pointCount: Int
    let labelSet: LabelSet

    init(map: ResortMap, labels: [MapLabel], closed: Set<String>) {
        let built = PisteLayers.companion.build(map: map, closed: closed)
        func convert(_ l: LayerLine) -> Line {
            Line(id: Int(l.index), color: Color(argb: l.color), quiet: Color(argb: PisteMapStyle.shared.closedColor(color: l.color)), closed: l.closed, levels: l.levels.map { $0.map(\.cl) },
                 minLat: l.box.minLatitude, minLon: l.box.minLongitude, maxLat: l.box.maxLatitude, maxLon: l.box.maxLongitude)
        }
        pistes = LineNet.supported ? [] : built.pistes.map(convert)
        lifts = LineNet.supported ? [] : built.lifts.map(convert)
        // Slopes come in drawing order, so the colours do too.
        var colors: [Int64] = []
        for p in built.pistes where !colors.contains(p.color) { colors.append(p.color) }
        func shut(_ all: [LayerLine], _ level: Int) -> [Closed] {
            all.filter(\.closed).map {
                Closed(id: Int($0.index), color: Color(argb: $0.color), quiet: Color(argb: PisteMapStyle.shared.closedColor(color: $0.color)),
                       coords: $0.levels[level].map(\.cl))
            }
        }
        let closedKey = (built.pistes + built.lifts).filter(\.closed).flatMap(\.wayIds).sorted().joined(separator: ",")
        levels = !LineNet.supported ? [] : (0..<Int(PisteLayers.companion.LEVEL_MAX_ZOOM.size)).map { i in
            let slopes = built.pistes.filter { !$0.closed }.map { (color: $0.color, line: $0.levels[i].map(\.cl)) }
            return Level(
                id: "\(i)/\(closedKey)",
                slopes: .of(slopes.map(\.line)),
                colors: colors.compactMap { c in
                    LineNet.of(slopes.filter { $0.color == c }.map(\.line)).map { Slopes(id: "\(i)-\(c)", color: Color(argb: c), net: $0) }
                },
                lifts: .of(built.lifts.filter { !$0.closed }.map { $0.levels[i].map(\.cl) }),
                closedSlopeEdge: .of(built.pistes.filter(\.closed).map { $0.levels[i].map(\.cl) }),
                closedLiftEdge: .of(built.lifts.filter(\.closed).map { $0.levels[i].map(\.cl) }),
                closedSlopes: shut(built.pistes, i), closedLifts: shut(built.lifts, i))
        }
        lineCount = Int(built.lineCount)
        pointCount = Int(built.pointCount(level: Int32(PisteLayers.companion.LEVEL_MAX_ZOOM.size - 1)))
        labelSet = LabelSet(PisteMapStyle.shared.markClosed(labels: labels, closed: closed))
    }

    /// One overlay per line: those to draw at [zoom], simplified for it, and (zoomed in) only those near [view].
    func lines(_ all: [Line], zoom: Double, view: ViewBox?) -> [(id: Int, color: Color, quiet: Color, closed: Bool, coords: [CLLocationCoordinate2D])] {
        let level = Int(PisteLayers.companion.level(zoom: zoom))
        let cull = level >= 2 ? view : nil
        return all.compactMap { l in
            if let cull, !cull.intersects(l) { return nil }
            return (l.id, l.color, l.quiet, l.closed, l.levels[min(level, l.levels.count - 1)])
        }
    }

    /// The lines to draw at [zoom]. Only where [LineNet] is supported.
    func level(zoom: Double) -> Level { levels[min(Int(PisteLayers.companion.level(zoom: zoom)), levels.count - 1)] }

    /// Labels that fit at [zoom], near [view]. Main thread only.
    func labels(zoom: Double, view: ViewBox?, areas: [ResortInfo] = []) -> [Label] { labelSet.labels(zoom: zoom, view: view, areas: areas) }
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

    /// Labels that fit at [zoom], near [view]; a town gives way to the names of other ski [areas]. Main thread only.
    func labels(zoom: Double, view: ViewBox?, areas: [ResortInfo] = []) -> [Label] {
        let key = Int((zoom * 4).rounded())
        let all: [Label]
        if let cached = visibleByZoom[key] { all = cached } else {
            all = Perf.time("labels.declutter") {
                PisteMapStyle.shared.visible(labels: rawLabels, zoom: Double(key) / 4).map { l in
                    Label(id: labelIds[l.id] ?? 0, symbol: l.symbol, text: l.text, at: l.at.cl, difficulty: l.difficulty, angle: l.angle,
                          wayId: l.wayId, poiId: l.poiId, toilets: l.toilets, offsetY: CGFloat(PisteMapStyle.shared.offsetY(symbol: l.symbol)),
                          liftKind: l.symbol == .lift ? LiftKind.of(l.liftType) : nil, closed: l.closed)
                }
            }
            visibleByZoom[key] = all
        }
        let shown = view.map { v in all.filter { v.contains($0.at) } } ?? all
        guard !areas.isEmpty else { return shown }
        return shown.filter { l in
            l.symbol != .town || !areas.contains {
                PisteMapStyle.shared.underAreaName(l: rawLabels[l.id], pill: $0.box.center, pillName: $0.name, zoom: Double(key) / 4)
            }
        }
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

    /// Starts building [map]'s layers (with its piste-map [labels], and what's [closed] today) unless they're ready or on their way.
    func prepare(_ map: ResortMap, labels: [MapLabel] = [], closed: Set<String> = []) {
        let key = ObjectIdentifier(map)
        guard built[key] == nil, !inFlight.contains(key) else { return }
        inFlight.insert(key)
        maps[key] = map // Keeps the identifier unique while cached.
        Task {
            let layers = await Task.detached(priority: .userInitiated) {
                Perf.time("area.layers") { MapLayers(map: map, labels: labels, closed: closed) }
            }.value
            inFlight.remove(key)
            built[key] = layers
            order.append(key)
            Perf.log.info("layers: \(layers.lineCount, privacy: .public) lines, \(layers.pointCount, privacy: .public) points")
            while order.count > 3 { let old = order.removeFirst(); built[old] = nil; maps[old] = nil }
        }
    }
}
