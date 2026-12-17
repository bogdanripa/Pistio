import Foundation

public struct Participant: Codable, Hashable, Identifiable, Sendable {
    public var id: String
    public var displayName: String
    public var position: Coordinate
    public var profile: SkierProfile
    /// When the position was last updated; stale positions are flagged, not silently trusted.
    public var updatedAt: Date

    public init(id: String, displayName: String, position: Coordinate, profile: SkierProfile, updatedAt: Date = Date()) {
        self.id = id
        self.displayName = displayName
        self.position = position
        self.profile = profile
        self.updatedAt = updatedAt
    }
}

public struct MeetUpPlan: Sendable {
    public var meetingNode: Int
    public var meetingName: String
    public var routes: [String: Route]       // participant id -> route
    public var unreachable: [String]         // participants who can't get there
    /// Arrival of the last person, in seconds from now. This is what the planner minimises.
    public var latestArrival: TimeInterval
    public var totalTravel: TimeInterval

    public func eta(for participantID: String, from now: Date) -> Date? {
        routes[participantID].map { now.addingTimeInterval($0.duration) }
    }
}

/// Smart Meet Up: individual routes for a whole group to one meeting point.
public struct MeetUpPlanner: Sendable {
    public let router: Router
    public var conditions: RoutingConditions
    /// Positions older than this are reported as stale.
    public var staleAfter: TimeInterval = 180

    public init(router: Router, conditions: RoutingConditions = RoutingConditions()) {
        self.router = router
        self.conditions = conditions
    }

    /// Routes everyone to a chosen meeting point (MVP flow).
    public func plan(_ group: [Participant], to node: Int, name: String) -> MeetUpPlan {
        let trees = group.map { router.tree(from: $0.position, profile: $0.profile, conditions: conditions) }
        return makePlan(group, trees, node: node, name: name)
    }

    /// Recommends meeting points that minimise the latest arrival, then total travel time.
    /// Candidates default to the map's points of interest (lift stations, restaurants).
    /// Returns up to `limit` options at least `minSeparation` metres apart.
    public func recommend(_ group: [Participant], candidates: [PointOfInterest]? = nil,
                          limit: Int = 3, minSeparation: Double = 250) -> [MeetUpPlan] {
        let map = router.map
        let pois = candidates ?? map.pointsOfInterest
        guard !group.isEmpty, !pois.isEmpty else { return [] }
        let trees = group.map { router.tree(from: $0.position, profile: $0.profile, conditions: conditions) }

        var scored: [(poi: PointOfInterest, worst: Double, sum: Double)] = []
        for poi in pois {
            var worst = 0.0, sum = 0.0, ok = true
            for t in trees {
                let c = t.cost[poi.nodeID]
                if !c.isFinite { ok = false; break }
                worst = max(worst, c)
                sum += c
            }
            if ok { scored.append((poi, worst, sum)) }
        }
        // Prefer the smallest worst-case arrival; break near-ties (within 60 s) on total travel,
        // which avoids sending everyone on detours to save a few seconds for one person.
        scored.sort { a, b in
            if abs(a.worst - b.worst) > 60 { return a.worst < b.worst }
            return a.sum < b.sum
        }
        var picked: [PointOfInterest] = []
        for s in scored where picked.count < limit {
            if picked.allSatisfy({ $0.coordinate.distance(to: s.poi.coordinate) >= minSeparation }) {
                picked.append(s.poi)
            }
        }
        return picked.map { makePlan(group, trees, node: $0.nodeID, name: $0.displayName) }
    }

    public func staleParticipants(_ group: [Participant], now: Date = Date()) -> [Participant] {
        group.filter { now.timeIntervalSince($0.updatedAt) > staleAfter }
    }

    private func makePlan(_ group: [Participant], _ trees: [Router.Tree], node: Int, name: String) -> MeetUpPlan {
        var routes: [String: Route] = [:]
        var unreachable: [String] = []
        for (p, t) in zip(group, trees) {
            if let r = router.route(to: node, in: t, profile: p.profile, conditions: conditions) { routes[p.id] = r }
            else { unreachable.append(p.id) }
        }
        let durations = routes.values.map(\.duration)
        return MeetUpPlan(meetingNode: node, meetingName: name, routes: routes, unreachable: unreachable,
                          latestArrival: durations.max() ?? 0, totalTravel: durations.reduce(0, +))
    }
}

/// Tracks a skier along their planned route to detect wrong turns and changed ETAs.
public struct RouteProgress: Sendable {
    public enum State: Equatable, Sendable { case onRoute, offRoute, arrived }

    public var route: Route
    public var offRouteThreshold: Double = 60
    /// Consecutive off-route fixes before we declare a deviation (filters GPS jitter).
    public var offRouteFixesRequired = 3
    private var offRouteCount = 0

    public init(route: Route) { self.route = route }

    public mutating func update(position: Coordinate) -> State {
        guard let dest = route.geometry.last else { return .arrived }
        if position.distance(to: dest) < 40 { return .arrived }
        var best = Double.infinity
        for i in 1..<max(route.geometry.count, 2) where i < route.geometry.count {
            best = min(best, ResortMap.distance(from: position, toSegment: route.geometry[i - 1], route.geometry[i]))
        }
        if best > offRouteThreshold { offRouteCount += 1 } else { offRouteCount = 0 }
        return offRouteCount >= offRouteFixesRequired ? .offRoute : .onRoute
    }

    /// Whether an ETA change is big enough to notify the group.
    public static func isMaterialChange(old: TimeInterval, new: TimeInterval) -> Bool {
        abs(new - old) >= max(120, old * 0.2)
    }
}
