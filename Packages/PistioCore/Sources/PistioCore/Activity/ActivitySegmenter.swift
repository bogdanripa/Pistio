import Foundation

public enum ActivityKind: String, Codable, Sendable { case skiing, lift, stopped }

public struct ActivitySegment: Codable, Hashable, Sendable {
    public var kind: ActivityKind
    /// Inclusive index range into the source point array.
    public var startIndex: Int
    public var endIndex: Int
    public var start: Date
    public var end: Date

    public var duration: TimeInterval { end.timeIntervalSince(start) }
}

/// Splits a GPS track into skiing, lift and stopped segments.
///
/// Heuristics (tunable in `Config`):
/// - **stopped**: moving slower than `stopSpeed` for at least `minStopDuration`.
/// - **lift**: a sustained climb (`minLiftClimb` metres) at a steady vertical rate.
/// - **skiing**: everything else that is moving, i.e. descents and flat traverses.
/// Altitude is smoothed first because GPS elevation is noisy.
public struct ActivitySegmenter: Sendable {
    public struct Config: Sendable {
        public var stopSpeed: Double = 0.8          // m/s
        public var minStopDuration: TimeInterval = 60
        public var minLiftClimb: Double = 40         // m
        public var minLiftDuration: TimeInterval = 90
        public var smoothingWindow: TimeInterval = 20
        public var maxGap: TimeInterval = 300        // larger gaps become "stopped"
        public init() {}
    }

    public var config: Config
    public init(config: Config = Config()) { self.config = config }

    public func segment(_ points: [TrackPoint]) -> [ActivitySegment] {
        guard points.count >= 2 else { return [] }
        let alt = smoothedAltitudes(points)
        let speed = speeds(points)

        // 1. Per-point raw classification by local trend.
        var raw = [ActivityKind](repeating: .skiing, count: points.count)
        for i in points.indices {
            if speed[i] < config.stopSpeed { raw[i] = .stopped; continue }
            let (a, b) = window(points, around: i, seconds: 30)
            let dt = points[b].time.timeIntervalSince(points[a].time)
            let climb = dt > 0 ? (alt[b] - alt[a]) / dt : 0
            raw[i] = climb > 0.4 ? .lift : .skiing
        }
        // Long time gaps (lost signal, phone off) are breaks.
        for i in 1..<points.count where points[i].time.timeIntervalSince(points[i - 1].time) > config.maxGap {
            raw[i - 1] = .stopped
        }

        // 2. Group into runs of identical kind.
        var segs = group(raw, points)

        // 3. Demote short stops and weak climbs, then merge neighbours.
        for k in segs.indices {
            switch segs[k].kind {
            case .stopped where segs[k].duration < config.minStopDuration:
                segs[k].kind = neighbourKind(segs, k)
            case .lift:
                let climb = alt[segs[k].endIndex] - alt[segs[k].startIndex]
                if climb < config.minLiftClimb || segs[k].duration < config.minLiftDuration {
                    segs[k].kind = .skiing
                }
            default: break
            }
        }
        segs = merge(segs)

        // A chairlift can pause mid-ride: stopped sandwiched between two lift parts is lift.
        if segs.count >= 3 {
            for k in 1..<(segs.count - 1)
            where segs[k].kind == .stopped && segs[k - 1].kind == .lift && segs[k + 1].kind == .lift
                && segs[k].duration < 600 {
                segs[k].kind = .lift
            }
            segs = merge(segs)
        }
        return segs
    }

    // MARK: helpers

    func smoothedAltitudes(_ p: [TrackPoint]) -> [Double] {
        // Fill missing altitudes with the last known value.
        var filled = [Double](repeating: 0, count: p.count)
        var last = p.first(where: { $0.altitude != nil })?.altitude ?? 0
        for i in p.indices { if let a = p[i].altitude { last = a }; filled[i] = last }
        var out = filled
        for i in p.indices {
            let (a, b) = window(p, around: i, seconds: config.smoothingWindow / 2)
            out[i] = filled[a...b].reduce(0, +) / Double(b - a + 1)
        }
        return out
    }

    func speeds(_ p: [TrackPoint]) -> [Double] {
        var s = [Double](repeating: 0, count: p.count)
        for i in p.indices {
            if let v = p[i].speed, v >= 0 { s[i] = v; continue }
            let (a, b) = window(p, around: i, seconds: 5)
            let dt = p[b].time.timeIntervalSince(p[a].time)
            if dt > 0 {
                var d = 0.0
                if b > a { for j in (a + 1)...b { d += p[j - 1].coordinate.distance(to: p[j].coordinate) } }
                s[i] = d / dt
            }
        }
        return s
    }

    /// Indices bounding a time window centred on `i`.
    func window(_ p: [TrackPoint], around i: Int, seconds: TimeInterval) -> (Int, Int) {
        var a = i, b = i
        while a > 0, p[i].time.timeIntervalSince(p[a - 1].time) <= seconds { a -= 1 }
        while b < p.count - 1, p[b + 1].time.timeIntervalSince(p[i].time) <= seconds { b += 1 }
        return (a, b)
    }

    func group(_ kinds: [ActivityKind], _ p: [TrackPoint]) -> [ActivitySegment] {
        var out: [ActivitySegment] = []
        var start = 0
        for i in 1...kinds.count {
            if i == kinds.count || kinds[i] != kinds[start] {
                out.append(ActivitySegment(kind: kinds[start], startIndex: start, endIndex: i - 1,
                                           start: p[start].time, end: p[min(i, kinds.count - 1)].time))
                start = i
            }
        }
        return out
    }

    func neighbourKind(_ segs: [ActivitySegment], _ k: Int) -> ActivityKind {
        let prev = k > 0 ? segs[k - 1] : nil
        let next = k < segs.count - 1 ? segs[k + 1] : nil
        switch (prev, next) {
        case let (p?, n?): return p.duration >= n.duration ? p.kind : n.kind
        case let (p?, nil): return p.kind
        case let (nil, n?): return n.kind
        default: return .skiing
        }
    }

    func merge(_ segs: [ActivitySegment]) -> [ActivitySegment] {
        var out: [ActivitySegment] = []
        for s in segs {
            if var last = out.last, last.kind == s.kind {
                last.endIndex = s.endIndex
                last.end = s.end
                out[out.count - 1] = last
            } else {
                out.append(s)
            }
        }
        return out
    }
}
