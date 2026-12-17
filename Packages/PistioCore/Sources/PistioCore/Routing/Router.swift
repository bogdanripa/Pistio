import Foundation

/// How a skier moves: which slopes they accept and how fast they ski them.
public struct SkierProfile: Codable, Hashable, Sendable {
    public var maxDifficulty: PisteDifficulty
    /// Average speed (m/s, along the slope, incl. turns and short pauses) on a slope at their level.
    public var cruisingSpeed: Double
    /// Whether to route over slopes whose difficulty is unknown in the map.
    public var allowUnknownDifficulty: Bool

    public init(maxDifficulty: PisteDifficulty, cruisingSpeed: Double, allowUnknownDifficulty: Bool = true) {
        self.maxDifficulty = maxDifficulty
        self.cruisingSpeed = cruisingSpeed
        self.allowUnknownDifficulty = allowUnknownDifficulty
    }

    public static let beginner = SkierProfile(maxDifficulty: .easy, cruisingSpeed: 3.5, allowUnknownDifficulty: false)
    public static let intermediate = SkierProfile(maxDifficulty: .intermediate, cruisingSpeed: 6)
    public static let advanced = SkierProfile(maxDifficulty: .expert, cruisingSpeed: 9)

    func accepts(_ d: PisteDifficulty?) -> Bool {
        guard let d else { return allowUnknownDifficulty }
        return d <= maxDifficulty && d != .freeride
    }

    /// Slower on slopes close to the skier's limit.
    func speed(on d: PisteDifficulty?) -> Double {
        guard let d else { return cruisingSpeed * 0.85 }
        let headroom = maxDifficulty.rank - d.rank
        switch headroom {
        case ..<1: return cruisingSpeed * 0.75
        case 1: return cruisingSpeed
        default: return cruisingSpeed * 1.1
        }
    }
}

/// Live conditions that affect routing.
public struct RoutingConditions: Sendable {
    public var now: Date
    /// Lifts stop boarding at this time (nil: no limit).
    public var liftsCloseAt: Date?
    /// Estimated extra queue time per lift way id.
    public var queueDelay: [String: TimeInterval]
    /// Ways closed by official status or verified reports, on top of `MapWay.status`.
    public var closedWays: Set<String>

    public init(now: Date = Date(), liftsCloseAt: Date? = nil, queueDelay: [String: TimeInterval] = [:],
                closedWays: Set<String> = []) {
        self.now = now
        self.liftsCloseAt = liftsCloseAt
        self.queueDelay = queueDelay
        self.closedWays = closedWays
    }
}

/// One instruction: "Take Red 53 — 1.2 km, ~4 min".
public struct RouteStep: Codable, Hashable, Sendable {
    public var wayID: String
    public var title: String
    public var kind: WayKind
    public var distance: Double
    public var duration: TimeInterval
    /// Where this step ends, for "until the bottom of Fortini" style hints.
    public var endCoordinate: Coordinate
}

public struct Route: Codable, Hashable, Sendable {
    public var steps: [RouteStep]
    public var duration: TimeInterval
    public var distance: Double
    public var geometry: [Coordinate]
    public var destinationNode: Int

    /// Short form: "Red 53 → Chairlift Fortini → Blue 12".
    public var summary: String {
        steps.filter { if case .connector = $0.kind { return false }; return true }
            .map(\.title).joined(separator: " → ")
    }
}

/// Dijkstra router over the directed piste/lift graph. Costs are travel times in seconds.
public final class Router: @unchecked Sendable {
    public let map: ResortMap
    private var outgoing: [[Int]]

    /// Walking / skating speed on connectors (m/s).
    public var connectorSpeed = 1.5

    public init(map: ResortMap) {
        self.map = map
        outgoing = Array(repeating: [], count: map.nodes.count)
        for (i, e) in map.edges.enumerated() { outgoing[e.from].append(i) }
    }

    public struct Tree: Sendable {
        public var cost: [Double]
        var viaEdge: [Int]
        var startNode: [Int: Int] // node seeded from a partial edge -> that edge index
        public func reachable(_ n: Int) -> Bool { cost[n].isFinite }
    }

    /// Time to traverse an edge for this skier, or nil if not allowed.
    public func edgeCost(_ e: MapEdge, profile: SkierProfile, conditions: RoutingConditions, elapsed: TimeInterval) -> Double? {
        guard let way = map.ways[e.wayID] else { return nil }
        if way.status == .closed || conditions.closedWays.contains(way.id) { return nil }
        switch way.kind {
        case .piste(let d):
            guard profile.accepts(d) else { return nil }
            return e.length / profile.speed(on: d)
        case .lift(let t):
            var cost = e.length / t.lineSpeed
            if e.boardsLift {
                if let close = conditions.liftsCloseAt, conditions.now.addingTimeInterval(elapsed) > close { return nil }
                cost += t.boardingTime + (conditions.queueDelay[way.id] ?? 0)
            }
            return cost
        case .connector:
            return e.length / connectorSpeed
        }
    }

    /// Shortest-time tree from a GPS position. The skier is snapped onto nearby graph edges.
    public func tree(from position: Coordinate, profile: SkierProfile, conditions: RoutingConditions = RoutingConditions(),
                     snapRadius: Double = 150) -> Tree {
        var seeds: [(node: Int, cost: Double, edge: Int?)] = []
        // Nearest node of any kind within a short walk.
        if let (n, d) = map.nearestNode(to: position), d <= snapRadius {
            seeds.append((n, d / connectorSpeed, nil))
        }
        // Partway along the nearest edge: finish that edge first.
        var bestEdge: (Int, Double, Double)? // edge, distance, fraction remaining
        for (i, e) in map.edges.enumerated() {
            let a = map.nodes[e.from], b = map.nodes[e.to]
            let d = ResortMap.distance(from: position, toSegment: a, b)
            if d <= 40, bestEdge == nil || d < bestEdge!.1 {
                let total = a.distance(to: b)
                let remaining = total > 0 ? min(1, position.distance(to: b) / total) : 0
                bestEdge = (i, d, remaining)
            }
        }
        if let (i, _, frac) = bestEdge {
            var e = map.edges[i]
            // Standing at a lift's bottom station is not riding it: board normally from the node.
            if e.boardsLift, map.nodes[e.from].distance(to: position) < 50 { bestEdge = nil }
            e.boardsLift = false // already on it
        }
        if let (i, _, frac) = bestEdge {
            var e = map.edges[i]
            e.boardsLift = false
            if let c = edgeCost(e, profile: profile, conditions: conditions, elapsed: 0) {
                seeds.append((e.to, c * frac, i))
            }
        }
        return dijkstra(seeds: seeds, profile: profile, conditions: conditions)
    }

    public func tree(fromNode node: Int, profile: SkierProfile, conditions: RoutingConditions = RoutingConditions()) -> Tree {
        dijkstra(seeds: [(node, 0, nil)], profile: profile, conditions: conditions)
    }

    private func dijkstra(seeds: [(node: Int, cost: Double, edge: Int?)], profile: SkierProfile,
                          conditions: RoutingConditions) -> Tree {
        var cost = [Double](repeating: .infinity, count: map.nodes.count)
        var via = [Int](repeating: -1, count: map.nodes.count)
        var startEdge: [Int: Int] = [:]
        var heap = MinHeap()
        for s in seeds where s.cost < cost[s.node] {
            cost[s.node] = s.cost
            if let e = s.edge { startEdge[s.node] = e } else { startEdge.removeValue(forKey: s.node) }
            heap.push(s.cost, s.node)
        }
        while let (c, n) = heap.pop() {
            if c > cost[n] { continue }
            for ei in outgoing[n] {
                let e = map.edges[ei]
                guard let w = edgeCost(e, profile: profile, conditions: conditions, elapsed: c) else { continue }
                let nc = c + w
                if nc < cost[e.to] {
                    cost[e.to] = nc
                    via[e.to] = ei
                    startEdge.removeValue(forKey: e.to)
                    heap.push(nc, e.to)
                }
            }
        }
        return Tree(cost: cost, viaEdge: via, startNode: startEdge)
    }

    /// Reconstructs a route to `node` from a tree, merging consecutive edges of the same way.
    public func route(to node: Int, in tree: Tree, profile: SkierProfile,
                      conditions: RoutingConditions = RoutingConditions()) -> Route? {
        guard tree.reachable(node) else { return nil }
        var edgeIDs: [Int] = []
        var n = node
        var guardCount = 0
        while tree.viaEdge[n] >= 0, guardCount < map.edges.count {
            let ei = tree.viaEdge[n]
            edgeIDs.append(ei)
            n = map.edges[ei].from
            guardCount += 1
        }
        let partialStart = tree.startNode[n]
        if let first = partialStart { edgeIDs.append(first) }
        edgeIDs.reverse()

        var steps: [RouteStep] = []
        var geometry: [Coordinate] = []
        var elapsed = 0.0
        var distance = 0.0
        for (k, ei) in edgeIDs.enumerated() {
            let e = map.edges[ei]
            let way = map.ways[e.wayID]!
            // The partially travelled first edge costs what the seed charged (no boarding).
            let dt = (k == 0 && partialStart != nil)
                ? tree.cost[e.to]
                : edgeCost(e, profile: profile, conditions: conditions, elapsed: elapsed) ?? 0
            elapsed += dt
            distance += e.length
            if geometry.isEmpty { geometry.append(map.nodes[e.from]) }
            geometry.append(map.nodes[e.to])
            if var last = steps.last, last.wayID == e.wayID {
                last.distance += e.length
                last.duration += dt
                last.endCoordinate = map.nodes[e.to]
                steps[steps.count - 1] = last
            } else {
                steps.append(RouteStep(wayID: e.wayID, title: way.displayName, kind: way.kind, distance: e.length,
                                       duration: dt, endCoordinate: map.nodes[e.to]))
            }
        }
        // Collapse connector + connector, and fold tiny connectors into neighbours' timing.
        steps = steps.reduce(into: []) { acc, s in
            if case .connector = s.kind, var last = acc.last, case .connector = last.kind {
                last.distance += s.distance; last.duration += s.duration; last.endCoordinate = s.endCoordinate
                acc[acc.count - 1] = last
            } else { acc.append(s) }
        }
        return Route(steps: steps, duration: tree.cost[node], distance: distance, geometry: geometry,
                     destinationNode: node)
    }

    public func route(from position: Coordinate, toNode node: Int, profile: SkierProfile,
                      conditions: RoutingConditions = RoutingConditions()) -> Route? {
        route(to: node, in: tree(from: position, profile: profile, conditions: conditions),
              profile: profile, conditions: conditions)
    }
}

/// Binary min-heap keyed by Double.
struct MinHeap {
    private var items: [(Double, Int)] = []
    mutating func push(_ k: Double, _ v: Int) {
        items.append((k, v))
        var i = items.count - 1
        while i > 0 {
            let p = (i - 1) / 2
            if items[p].0 <= items[i].0 { break }
            items.swapAt(p, i)
            i = p
        }
    }
    mutating func pop() -> (Double, Int)? {
        guard !items.isEmpty else { return nil }
        let top = items[0]
        let last = items.removeLast()
        if !items.isEmpty {
            items[0] = last
            var i = 0
            while true {
                let l = 2 * i + 1, r = l + 1
                var m = i
                if l < items.count, items[l].0 < items[m].0 { m = l }
                if r < items.count, items[r].0 < items[m].0 { m = r }
                if m == i { break }
                items.swapAt(i, m)
                i = m
            }
        }
        return top
    }
}
