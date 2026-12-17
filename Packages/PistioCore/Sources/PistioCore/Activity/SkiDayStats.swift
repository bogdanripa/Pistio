import Foundation

public struct SkiDayStats: Codable, Hashable, Sendable {
    public var downhillDistance: Double = 0     // m, while skiing
    public var totalDistance: Double = 0        // m, all movement incl. lifts
    public var topSpeed: Double = 0             // m/s, while skiing
    public var averageSpeed: Double = 0         // m/s, while skiing
    public var maxAltitude: Double?
    public var minAltitude: Double?
    public var verticalDescent: Double = 0      // m, while skiing
    public var runs: Int = 0
    public var liftRides: Int = 0
    public var skiingTime: TimeInterval = 0
    public var liftTime: TimeInterval = 0
    public var breakTime: TimeInterval = 0

    public init() {}

    public var activeTime: TimeInterval { skiingTime + liftTime }

    /// Sums totals for lifetime/season views. Maxima are taken, averages weighted by time.
    public static func combine(_ all: [SkiDayStats]) -> SkiDayStats {
        var s = SkiDayStats()
        for d in all {
            s.downhillDistance += d.downhillDistance
            s.totalDistance += d.totalDistance
            s.topSpeed = max(s.topSpeed, d.topSpeed)
            s.verticalDescent += d.verticalDescent
            s.runs += d.runs
            s.liftRides += d.liftRides
            s.skiingTime += d.skiingTime
            s.liftTime += d.liftTime
            s.breakTime += d.breakTime
            if let m = d.maxAltitude { s.maxAltitude = max(s.maxAltitude ?? m, m) }
            if let m = d.minAltitude { s.minAltitude = min(s.minAltitude ?? m, m) }
        }
        s.averageSpeed = s.skiingTime > 0 ? s.downhillDistance / s.skiingTime : 0
        return s
    }
}

public enum StatsCalculator {
    /// Speeds above this are treated as GPS spikes and ignored for top speed.
    public static let maxPlausibleSpeed = 45.0 // m/s ≈ 162 km/h

    public static func compute(points: [TrackPoint], segments: [ActivitySegment],
                               segmenter: ActivitySegmenter = ActivitySegmenter()) -> SkiDayStats {
        var s = SkiDayStats()
        guard points.count >= 2 else { return s }
        let alt = segmenter.smoothedAltitudes(points)
        if points.contains(where: { $0.altitude != nil }) {
            s.maxAltitude = alt.max()
            s.minAltitude = alt.min()
        }

        for seg in segments {
            switch seg.kind {
            case .stopped:
                s.breakTime += seg.duration
            case .lift:
                s.liftRides += 1
                s.liftTime += seg.duration
                s.totalDistance += distance(points, seg)
            case .skiing:
                let d = distance(points, seg)
                s.downhillDistance += d
                s.totalDistance += d
                s.skiingTime += seg.duration
                var descent = 0.0
                if seg.endIndex > seg.startIndex {
                    for i in (seg.startIndex + 1)...seg.endIndex where alt[i] < alt[i - 1] {
                        descent += alt[i - 1] - alt[i]
                    }
                }
                s.verticalDescent += descent
                // Count a run only if it actually descended a meaningful amount.
                if descent >= 30 { s.runs += 1 }
                s.topSpeed = max(s.topSpeed, topSpeed(points, seg))
            }
        }
        s.averageSpeed = s.skiingTime > 0 ? s.downhillDistance / s.skiingTime : 0
        return s
    }

    static func distance(_ p: [TrackPoint], _ seg: ActivitySegment) -> Double {
        guard seg.endIndex > seg.startIndex else { return 0 }
        var d = 0.0
        for i in (seg.startIndex + 1)...seg.endIndex { d += p[i - 1].coordinate.distance(to: p[i].coordinate) }
        return d
    }

    /// Top speed over a ~3 s window, rejecting implausible spikes.
    static func topSpeed(_ p: [TrackPoint], _ seg: ActivitySegment) -> Double {
        var best = 0.0
        var a = seg.startIndex
        var dist = 0.0
        guard seg.endIndex > seg.startIndex else { return 0 }
        for b in (seg.startIndex + 1)...seg.endIndex {
            dist += p[b - 1].coordinate.distance(to: p[b].coordinate)
            while a < b, p[b].time.timeIntervalSince(p[a].time) > 3 {
                dist -= p[a].coordinate.distance(to: p[a + 1].coordinate)
                a += 1
            }
            let dt = p[b].time.timeIntervalSince(p[a].time)
            var v = dt >= 1 ? dist / dt : 0
            if let reported = p[b].speed, reported >= 0 { v = max(v, reported) }
            if v <= maxPlausibleSpeed { best = max(best, v) }
        }
        return best
    }
}
