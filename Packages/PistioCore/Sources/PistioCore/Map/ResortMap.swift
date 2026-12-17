import Foundation

/// Piste difficulty following OSM `piste:difficulty`. European colour mapping in `displayColorName`.
public enum PisteDifficulty: String, Codable, CaseIterable, Comparable, Sendable {
    case novice, easy, intermediate, advanced, expert, freeride

    var rank: Int { Self.allCases.firstIndex(of: self)! }
    public static func < (a: Self, b: Self) -> Bool { a.rank < b.rank }

    /// European convention: green (novice, where used), blue, red, black, double black / orange.
    public var displayColorName: String {
        switch self {
        case .novice: return "green"
        case .easy: return "blue"
        case .intermediate: return "red"
        case .advanced: return "black"
        case .expert: return "double black"
        case .freeride: return "freeride"
        }
    }

    /// Parses OSM values and common user input ("red", "53 red", "albastra").
    public static func parse(_ s: String) -> PisteDifficulty? {
        let v = s.lowercased()
        if let d = PisteDifficulty(rawValue: v) { return d }
        let table: [(String, PisteDifficulty)] = [
            ("green", .novice), ("verde", .novice), ("blue", .easy), ("albastr", .easy), ("blau", .easy),
            ("red", .intermediate), ("roși", .intermediate), ("rosi", .intermediate), ("rot", .intermediate),
            ("rouge", .intermediate), ("black", .advanced), ("neagr", .advanced), ("schwarz", .advanced),
            ("noir", .advanced), ("extreme", .freeride), ("off-piste", .freeride),
        ]
        return table.first { v.contains($0.0) }?.1
    }
}

public enum LiftType: String, Codable, CaseIterable, Sendable {
    case chairLift = "chair_lift", gondola, cableCar = "cable_car", mixedLift = "mixed_lift"
    case dragLift = "drag_lift", tBar = "t-bar", jBar = "j-bar", platter, ropeTow = "rope_tow"
    case magicCarpet = "magic_carpet", funicular

    public var displayName: String {
        switch self {
        case .chairLift: return "chairlift"
        case .gondola: return "gondola"
        case .cableCar: return "cable car"
        case .mixedLift: return "chair/gondola"
        case .dragLift, .tBar, .jBar, .platter: return "drag lift"
        case .ropeTow: return "rope tow"
        case .magicCarpet: return "magic carpet"
        case .funicular: return "funicular"
        }
    }

    /// Typical line speed in m/s.
    var lineSpeed: Double {
        switch self {
        case .gondola, .cableCar, .mixedLift: return 5.0
        case .chairLift: return 4.0
        case .funicular: return 6.0
        case .dragLift, .tBar, .jBar, .platter: return 3.0
        case .ropeTow, .magicCarpet: return 1.0
        }
    }

    /// Typical wait to board without a queue (s).
    var boardingTime: TimeInterval {
        switch self {
        case .cableCar, .funicular: return 300
        default: return 60
        }
    }
}

public enum WayKind: Codable, Hashable, Sendable {
    case piste(PisteDifficulty?)
    case lift(LiftType)
    /// Walk / skate / flat traverse joining features that don't share map nodes.
    case connector
}

public enum OperatingStatus: String, Codable, Sendable { case open, closed, unknown }

public enum Provenance: String, Codable, Sendable { case openStreetMap, official, community, inferred }

/// A named feature in the resort catalog: a slope or a lift.
public struct MapWay: Codable, Identifiable, Hashable, Sendable {
    public var id: String
    public var kind: WayKind
    public var name: String?
    /// Official number / reference, e.g. "53".
    public var ref: String?
    public var status: OperatingStatus
    public var provenance: Provenance
    public var geometry: [Coordinate]
    /// Ski both ways (rare; e.g. traverses flagged `piste:oneway=no`).
    public var bidirectional: Bool = false

    public var length: Double { geometry.pathLength }

    public var isLift: Bool { if case .lift = kind { return true }; return false }

    public var difficulty: PisteDifficulty? { if case .piste(let d) = kind { return d }; return nil }

    /// "Red 53 Fortini", "Chairlift Fortini", "Unnamed blue slope".
    public var displayName: String {
        switch kind {
        case .piste(let d):
            let label = [ref, name].compactMap { $0 }.joined(separator: " ")
            let colour = d?.displayColorName ?? "slope"
            if label.isEmpty { return "Unnamed \(colour) slope" }
            return d == nil ? "Slope \(label)" : "\(colour.capitalizedFirst) \(label)"
        case .lift(let t):
            let label = [ref, name].compactMap { $0 }.joined(separator: " ")
            return label.isEmpty ? "Unnamed \(t.displayName)" : "\(t.displayName.capitalizedFirst) \(label)"
        case .connector:
            return name ?? "Walk / skate"
        }
    }

    public var isNamed: Bool { name != nil || ref != nil }
}

/// A place where a group can meet: lift station, restaurant, junction.
public struct PointOfInterest: Codable, Identifiable, Hashable, Sendable {
    public enum Kind: String, Codable, Sendable { case restaurant, liftStation, meetingPoint, junction, other }
    public var id: String
    public var kind: Kind
    public var name: String?
    public var coordinate: Coordinate
    public var nodeID: Int

    public var displayName: String { name ?? kind.rawValue }
}

/// Directed edge of the routing graph: a short stretch of one `MapWay`.
public struct MapEdge: Codable, Hashable, Sendable {
    public var from: Int
    public var to: Int
    public var wayID: String
    public var length: Double
    /// True on the first edge of a lift, where boarding/queue time is charged.
    public var boardsLift: Bool
}

/// The directed piste/lift network of one resort.
public struct ResortMap: Codable, Sendable {
    public var id: String
    public var name: String
    public var nodes: [Coordinate]
    public var edges: [MapEdge]
    public var ways: [String: MapWay]
    public var pointsOfInterest: [PointOfInterest]
    /// Seed-data attribution that must be shown in the UI (e.g. "© OpenStreetMap contributors").
    public var attribution: String

    public init(id: String, name: String, nodes: [Coordinate], edges: [MapEdge], ways: [String: MapWay],
                pointsOfInterest: [PointOfInterest] = [], attribution: String) {
        self.id = id
        self.name = name
        self.nodes = nodes
        self.edges = edges
        self.ways = ways
        self.pointsOfInterest = pointsOfInterest
        self.attribution = attribution
    }

    public var boundingBox: BoundingBox? { BoundingBox.enclosing(nodes) }

    /// Searchable catalog of slopes and lifts.
    public var catalog: [MapWay] {
        ways.values.filter { if case .connector = $0.kind { return false }; return true }
            .sorted { $0.displayName.localizedStandardCompare($1.displayName) == .orderedAscending }
    }

    public func search(_ query: String) -> [MapWay] {
        let q = query.trimmingCharacters(in: .whitespaces).lowercased()
        guard !q.isEmpty else { return catalog }
        let terms = q.split(separator: " ").map(String.init)
        return catalog.filter { way in
            let hay = [way.displayName, way.name ?? "", way.ref ?? "", way.difficulty?.rawValue ?? ""]
                .joined(separator: " ").lowercased()
            return terms.allSatisfy { term in
                hay.contains(term) || (PisteDifficulty.parse(term).map { $0 == way.difficulty } ?? false)
            }
        }
    }

    /// Share of catalog entries that carry a name or number: shown as "coverage" in the UI.
    public var namedCoverage: Double {
        let c = catalog
        guard !c.isEmpty else { return 0 }
        return Double(c.filter(\.isNamed).count) / Double(c.count)
    }

    /// Nearest graph node to a coordinate (linear scan; resorts have a few thousand nodes).
    public func nearestNode(to c: Coordinate, where predicate: (Int) -> Bool = { _ in true }) -> (node: Int, distance: Double)? {
        var best: (Int, Double)?
        for (i, n) in nodes.enumerated() where predicate(i) {
            let d = n.distance(to: c)
            if best == nil || d < best!.1 { best = (i, d) }
        }
        return best.map { ($0.0, $0.1) }
    }

    /// The way whose geometry passes closest to a coordinate.
    public func nearestWay(to c: Coordinate, maxDistance: Double = 50) -> MapWay? {
        var best: (MapWay, Double)?
        for e in edges {
            guard let way = ways[e.wayID] else { continue }
            if case .connector = way.kind { continue }
            let d = Self.distance(from: c, toSegment: nodes[e.from], nodes[e.to])
            if d <= maxDistance, best == nil || d < best!.1 { best = (way, d) }
        }
        return best?.0
    }

    /// Approximate point-to-segment distance using a local equirectangular projection.
    public static func distance(from p: Coordinate, toSegment a: Coordinate, _ b: Coordinate) -> Double {
        let k = cos(p.latitude * .pi / 180) * 111_320.0
        let ax = (a.longitude - p.longitude) * k, ay = (a.latitude - p.latitude) * 110_540
        let bx = (b.longitude - p.longitude) * k, by = (b.latitude - p.latitude) * 110_540
        let dx = bx - ax, dy = by - ay
        let len2 = dx * dx + dy * dy
        var t = len2 > 0 ? -(ax * dx + ay * dy) / len2 : 0
        t = max(0, min(1, t))
        let x = ax + t * dx, y = ay + t * dy
        return sqrt(x * x + y * y)
    }
}

extension String {
    var capitalizedFirst: String { prefix(1).uppercased() + dropFirst() }
}
