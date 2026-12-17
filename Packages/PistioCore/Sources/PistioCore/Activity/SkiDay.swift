import Foundation

public enum TrackSource: String, Codable, Sendable { case recorded, gpx, skiz }

/// One day of skiing: the original points are kept verbatim, derived data can be recomputed.
public struct SkiDay: Codable, Identifiable, Hashable, Sendable {
    public var id: UUID
    public var name: String?
    public var source: TrackSource
    /// Original file name for imported days, to show in import reports.
    public var originalFileName: String?
    public var points: [TrackPoint]
    public var segments: [ActivitySegment]
    public var stats: SkiDayStats
    /// Resort id if matched (see `ResortCatalog`), nil when unknown.
    public var resortID: String?
    public var importedAt: Date?

    public var start: Date { points.first?.time ?? .distantPast }
    public var end: Date { points.last?.time ?? .distantPast }

    /// Stable content fingerprint used to detect duplicate imports regardless of file name.
    public var fingerprint: String { Self.fingerprint(points) }

    public init(id: UUID = UUID(), name: String? = nil, source: TrackSource, originalFileName: String? = nil,
                points: [TrackPoint], resortID: String? = nil, importedAt: Date? = nil) {
        self.id = id
        self.name = name
        self.source = source
        self.originalFileName = originalFileName
        self.points = points
        self.resortID = resortID
        self.importedAt = importedAt
        let segmenter = ActivitySegmenter()
        self.segments = segmenter.segment(points)
        self.stats = StatsCalculator.compute(points: points, segments: segments, segmenter: segmenter)
    }

    /// Re-derive segments and stats (e.g. after the algorithm improves) without touching points.
    public mutating func recompute() {
        let segmenter = ActivitySegmenter()
        segments = segmenter.segment(points)
        stats = StatsCalculator.compute(points: points, segments: segments, segmenter: segmenter)
    }

    static func fingerprint(_ points: [TrackPoint]) -> String {
        guard let f = points.first, let l = points.last else { return "empty" }
        // Round to tolerate re-encoding differences between formats.
        func r(_ x: Double) -> String { String(format: "%.4f", x) }
        return "\(Int(f.time.timeIntervalSince1970 / 60))-\(Int(l.time.timeIntervalSince1970 / 60))-"
            + "\(r(f.coordinate.latitude)),\(r(f.coordinate.longitude))"
    }
}
