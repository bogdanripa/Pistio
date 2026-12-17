import Foundation

/// Builds a `ResortMap` from OpenStreetMap data returned by the Overpass API (`[out:json]`).
///
/// Seed data is © OpenStreetMap contributors, ODbL. Any redistribution of derived map data must
/// keep attribution and the share-alike terms — see https://www.openstreetmap.org/copyright.
public enum OSMImporter {
    /// Overpass QL for all downhill pistes, lifts and restaurants in a bounding box.
    public static func overpassQuery(for box: BoundingBox) -> String {
        let b = "\(box.minLatitude),\(box.minLongitude),\(box.maxLatitude),\(box.maxLongitude)"
        return """
        [out:json][timeout:60];
        (
          way["piste:type"~"^(downhill|connection|skitour)$"](\(b));
          way["aerialway"](\(b));
          relation["route"="piste"]["piste:type"="downhill"](\(b));
          node["amenity"~"^(restaurant|cafe|bar|fast_food)$"](\(b));
          node["aerialway"="station"](\(b));
        );
        (._;>;);
        out body;
        """
    }

    struct Element: Decodable {
        let type: String
        let id: Int64
        let lat: Double?
        let lon: Double?
        let nodes: [Int64]?
        let members: [Member]?
        let tags: [String: String]?
    }
    struct Member: Decodable { let type: String; let ref: Int64; let role: String? }
    struct Response: Decodable { let elements: [Element] }

    public struct Options: Sendable {
        /// Max gap bridged between a piste/lift end and another feature that don't share a node.
        public var snapRadius: Double = 40
        /// Walking distance considered around lift stations (top-station exits are often long).
        public var stationRadius: Double = 250
        public init() {}
    }

    public static func build(id: String, name: String, overpassJSON: Data, options: Options = Options()) throws -> ResortMap {
        let response = try JSONDecoder().decode(Response.self, from: overpassJSON)
        var osmNodes: [Int64: Coordinate] = [:]
        var nodeTags: [Int64: [String: String]] = [:]
        var rawWays: [Element] = []
        var relations: [Element] = []
        for e in response.elements {
            switch e.type {
            case "node":
                if let lat = e.lat, let lon = e.lon { osmNodes[e.id] = Coordinate(latitude: lat, longitude: lon) }
                if let t = e.tags, !t.isEmpty { nodeTags[e.id] = t }
            case "way": rawWays.append(e)
            case "relation": relations.append(e)
            default: break
            }
        }

        // Piste route relations often carry the name/ref that member ways lack.
        var inherited: [Int64: [String: String]] = [:]
        for r in relations {
            let tags = r.tags ?? [:]
            for m in r.members ?? [] where m.type == "way" {
                inherited[m.ref, default: [:]].merge(tags) { old, _ in old }
            }
        }

        var builder = GraphBuilder()
        var ways: [String: MapWay] = [:]
        var lifts: [(wayID: String, nodes: [Int])] = []
        var pistes: [(wayID: String, nodes: [Int])] = []

        for w in rawWays {
            var tags = w.tags ?? [:]
            if let parent = inherited[w.id] {
                for key in ["name", "ref", "piste:name", "piste:ref", "piste:difficulty"] where tags[key] == nil {
                    tags[key] = parent[key]
                }
            }
            guard let kind = wayKind(tags), let refs = w.nodes else { continue }
            // Closed areas describe piste surfaces, not routable lines.
            if tags["area"] == "yes" || (refs.first == refs.last && tags["aerialway"] == nil) { continue }
            let coords = refs.compactMap { osmNodes[$0] }
            guard coords.count == refs.count, coords.count >= 2 else { continue }

            let wayID = "osm-way-\(w.id)"
            let pisteName = tags["piste:name"] ?? tags["name"]
            let pisteRef = tags["piste:ref"] ?? tags["ref"]
            let status: OperatingStatus = (tags["piste:status"] == "closed" || tags["disused"] == "yes") ? .closed : .unknown
            var way = MapWay(id: wayID, kind: kind, name: pisteName, ref: pisteRef, status: status,
                             provenance: .openStreetMap, geometry: coords)
            if case .connector = kind { way.bidirectional = true }
            if tags["piste:oneway"] == "no" { way.bidirectional = true }
            ways[wayID] = way

            let ids = refs.map { builder.node(osm: $0, at: osmNodes[$0]!) }
            for i in 1..<ids.count {
                let len = coords[i - 1].distance(to: coords[i])
                let boards: Bool
                if case .lift = kind { boards = i == 1 } else { boards = false }
                builder.edges.append(MapEdge(from: ids[i - 1], to: ids[i], wayID: wayID, length: len, boardsLift: boards))
                if way.bidirectional {
                    builder.edges.append(MapEdge(from: ids[i], to: ids[i - 1], wayID: wayID, length: len, boardsLift: false))
                }
            }
            if case .lift = kind { lifts.append((wayID, ids)) } else { pistes.append((wayID, ids)) }
        }

        // Bridge small gaps: OSM pistes frequently stop a few metres short of the lift or the
        // slope they flow into. Connectors are flagged `.inferred` so the UI can show them as such.
        let grid = SpatialGrid(points: builder.coords, cell: options.snapRadius)
        var connectorCount = 0
        func connect(_ a: Int, _ b: Int) {
            guard a != b else { return }
            let d = builder.coords[a].distance(to: builder.coords[b])
            guard d > 0.5 else { return }
            connectorCount += 1
            let wid = "connector-\(connectorCount)"
            ways[wid] = MapWay(id: wid, kind: .connector, name: nil, ref: nil, status: .unknown,
                               provenance: .inferred, geometry: [builder.coords[a], builder.coords[b]])
            builder.edges.append(MapEdge(from: a, to: b, wayID: wid, length: d, boardsLift: false))
        }
        let pisteNodeSet = Set(pistes.flatMap(\.nodes))
        let liftBottoms = Set(lifts.compactMap(\.nodes.first))
        let liftTops = Set(lifts.compactMap(\.nodes.last))
        func nearest(to n: Int, in allowed: (Int) -> Bool, excludingWay wayNodes: Set<Int>) -> Int? {
            grid.neighbours(of: builder.coords[n], radius: options.snapRadius)
                .filter { $0 != n && !wayNodes.contains($0) && allowed($0) }
                .min { builder.coords[$0].distance(to: builder.coords[n]) < builder.coords[$1].distance(to: builder.coords[n]) }
        }
        for (_, nodes) in pistes {
            let own = Set(nodes)
            // Piste end flows into a lift bottom or another piste.
            if let end = nodes.last, !builder.hasOutgoing(end, otherThan: own) {
                if let t = nearest(to: end, in: { liftBottoms.contains($0) || pisteNodeSet.contains($0) }, excludingWay: own) {
                    connect(end, t)
                }
            }
            // Piste start is reached from a lift top or another piste.
            if let start = nodes.first, !builder.hasIncoming(start, otherThan: own) {
                if let s = nearest(to: start, in: { pisteNodeSet.contains($0) || liftTops.contains($0) }, excludingWay: own) {
                    connect(s, start)
                }
            }
        }
        // Lift stations: skiers walk or skate out of a top station to whichever slopes start
        // nearby, and in to a bottom station from slopes that pass nearby. Link each nearby slope
        // (not just the single nearest node), since stations usually serve several runs.
        func nearestPerPiste(to n: Int) -> [Int] {
            let here = builder.coords[n]
            let near = Set(grid.neighbours(of: here, radius: options.stationRadius))
            return pistes.compactMap { piste -> Int? in
                if piste.nodes.contains(n) { return nil } // already shares the node
                return piste.nodes.filter(near.contains)
                    .min { builder.coords[$0].distance(to: here) < builder.coords[$1].distance(to: here) }
            }
        }
        for (_, nodes) in lifts {
            if let top = nodes.last { for t in nearestPerPiste(to: top) { connect(top, t) } }
            if let bottom = nodes.first { for s in nearestPerPiste(to: bottom) { connect(s, bottom) } }
        }

        // Points of interest: restaurants and lift stations.
        var pois: [PointOfInterest] = []
        for (osmID, tags) in nodeTags {
            guard let c = osmNodes[osmID] else { continue }
            let kind: PointOfInterest.Kind
            if let a = tags["amenity"], ["restaurant", "cafe", "bar", "fast_food"].contains(a) { kind = .restaurant }
            else if tags["aerialway"] == "station" { kind = .liftStation }
            else { continue }
            let node: Int
            if let existing = builder.index[osmID] { node = existing }
            else if let near = grid.neighbours(of: c, radius: 150).min(by: { builder.coords[$0].distance(to: c) < builder.coords[$1].distance(to: c) }) { node = near }
            else { continue }
            pois.append(PointOfInterest(id: "osm-node-\(osmID)", kind: kind, name: tags["name"], coordinate: c, nodeID: node))
        }
        // Every lift bottom is a natural meeting point even without a station node.
        for (wayID, nodes) in lifts {
            guard let b = nodes.first, !pois.contains(where: { $0.nodeID == b }) else { continue }
            let w = ways[wayID]!
            pois.append(PointOfInterest(id: "lift-bottom-\(wayID)", kind: .liftStation,
                                        name: "\(w.displayName) (bottom)", coordinate: builder.coords[b], nodeID: b))
        }

        return ResortMap(id: id, name: name, nodes: builder.coords, edges: builder.edges, ways: ways,
                         pointsOfInterest: pois.sorted { $0.id < $1.id },
                         attribution: "Map data © OpenStreetMap contributors (ODbL)")
    }

    static func wayKind(_ tags: [String: String]) -> WayKind? {
        if let a = tags["aerialway"] {
            if let t = LiftType(rawValue: a) { return .lift(t) }
            return nil // station, pylon, goods, zip_line...
        }
        if tags["railway"] == "funicular" { return .lift(.funicular) }
        switch tags["piste:type"] {
        case "downhill":
            return .piste(tags["piste:difficulty"].flatMap(PisteDifficulty.init(rawValue:)))
        case "connection":
            return .connector
        default:
            return nil
        }
    }

    struct GraphBuilder {
        var coords: [Coordinate] = []
        var index: [Int64: Int] = [:]
        var edges: [MapEdge] = []

        mutating func node(osm: Int64, at c: Coordinate) -> Int {
            if let i = index[osm] { return i }
            coords.append(c)
            index[osm] = coords.count - 1
            return coords.count - 1
        }

        func hasOutgoing(_ n: Int, otherThan own: Set<Int>) -> Bool {
            edges.contains { $0.from == n && !own.contains($0.to) }
        }
        func hasIncoming(_ n: Int, otherThan own: Set<Int>) -> Bool {
            edges.contains { $0.to == n && !own.contains($0.from) }
        }
    }
}

/// Uniform grid for radius queries over coordinates.
struct SpatialGrid {
    private var cells: [Int64: [Int]] = [:]
    private let points: [Coordinate]
    private let latStep: Double
    private let lonStep: Double

    init(points: [Coordinate], cell metres: Double) {
        self.points = points
        let lat0 = points.first?.latitude ?? 45
        latStep = metres / 110_540
        lonStep = metres / (111_320 * max(0.1, cos(lat0 * .pi / 180)))
        for (i, p) in points.enumerated() { cells[key(p), default: []].append(i) }
    }

    private func cellXY(_ c: Coordinate) -> (Int64, Int64) {
        (Int64((c.latitude / latStep).rounded(.down)), Int64((c.longitude / lonStep).rounded(.down)))
    }
    private func key(_ c: Coordinate) -> Int64 { let (x, y) = cellXY(c); return x &* 1_000_003 &+ y }

    func neighbours(of c: Coordinate, radius: Double) -> [Int] {
        let (cx, cy) = cellXY(c)
        let r = Int64((radius / (latStep * 110_540)).rounded(.up))
        var out: [Int] = []
        for dx in -r...r {
            for dy in -r...r {
                for i in cells[(cx + dx) &* 1_000_003 &+ (cy + dy)] ?? [] where points[i].distance(to: c) <= radius {
                    out.append(i)
                }
            }
        }
        return out
    }
}
