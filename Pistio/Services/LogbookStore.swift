import Foundation
import Observation
import PistioCore

/// Lightweight listing entry; full points live in one file per day so 15 seasons stay fast.
struct DaySummary: Codable, Identifiable, Hashable {
    var id: UUID
    var name: String?
    var start: Date
    var end: Date
    var source: TrackSource
    var originalFileName: String?
    var stats: SkiDayStats
    var resortID: String?
    var fingerprint: String

    init(_ day: SkiDay) {
        id = day.id
        name = day.name
        start = day.start
        end = day.end
        source = day.source
        originalFileName = day.originalFileName
        stats = day.stats
        resortID = day.resortID
        fingerprint = day.fingerprint
    }

    /// Ski season label, e.g. "2024/25" (seasons start in July so northern winters stay together).
    var season: String {
        let c = Calendar.current.dateComponents([.year, .month], from: start)
        let y = (c.month ?? 1) >= 7 ? (c.year ?? 2000) : (c.year ?? 2000) - 1
        return "\(y)/\(String(format: "%02d", (y + 1) % 100))"
    }
}

@MainActor
@Observable
final class LogbookStore {
    private(set) var days: [DaySummary] = []

    private var dir: URL { FileStore.directory("logbook") }
    private var indexURL: URL { dir.appendingPathComponent("index.json") }
    private func url(for id: UUID) -> URL { dir.appendingPathComponent("\(id.uuidString).json") }

    func load() {
        days = (FileStore.read(indexURL, as: [DaySummary].self) ?? []).sorted { $0.start > $1.start }
    }

    var fingerprints: Set<String> { Set(days.map(\.fingerprint)) }

    var lifetime: SkiDayStats { SkiDayStats.combine(days.map(\.stats)) }

    var seasons: [(season: String, days: [DaySummary])] {
        Dictionary(grouping: days, by: \.season)
            .map { ($0.key, $0.value.sorted { $0.start > $1.start }) }
            .sorted { $0.season > $1.season }
    }

    func add(_ new: [SkiDay]) {
        let known = fingerprints
        let fresh = new.filter { !known.contains($0.fingerprint) }
        guard !fresh.isEmpty else { return }
        for d in fresh { FileStore.write(d, to: url(for: d.id)) }
        days = (days + fresh.map(DaySummary.init)).sorted { $0.start > $1.start }
        FileStore.write(days, to: indexURL)
    }

    func day(_ id: UUID) -> SkiDay? { FileStore.read(url(for: id)) }

    func delete(_ id: UUID) {
        FileStore.remove(url(for: id))
        days.removeAll { $0.id == id }
        FileStore.write(days, to: indexURL)
    }

    /// Re-derive stats for every day with the current algorithms; original points untouched.
    func recomputeAll() async {
        let ids = days.map(\.id)
        let dir = self.dir
        let updated: [DaySummary] = await Task.detached(priority: .utility) {
            ids.compactMap { id -> DaySummary? in
                let u = dir.appendingPathComponent("\(id.uuidString).json")
                guard var day: SkiDay = FileStore.read(u) else { return nil }
                day.recompute()
                FileStore.write(day, to: u)
                return DaySummary(day)
            }
        }.value
        days = updated.sorted { $0.start > $1.start }
        FileStore.write(days, to: indexURL)
    }

    /// Everything the user has, as GPX files in a temp folder, for export.
    func exportAll() async throws -> URL {
        let out = FileManager.default.temporaryDirectory.appendingPathComponent("Pistio export", isDirectory: true)
        try? FileManager.default.removeItem(at: out)
        try FileManager.default.createDirectory(at: out, withIntermediateDirectories: true)
        for summary in days {
            guard let day = day(summary.id) else { continue }
            let f = ISO8601DateFormatter()
            let name = f.string(from: day.start).replacingOccurrences(of: ":", with: "-")
            try GPXWriter.gpx(for: day).write(to: out.appendingPathComponent("\(name).gpx"), atomically: true, encoding: .utf8)
        }
        return out
    }
}

enum GPXWriter {
    static func gpx(for day: SkiDay) -> String {
        let f = ISO8601DateFormatter()
        var s = """
        <?xml version="1.0" encoding="UTF-8"?>
        <gpx version="1.1" creator="Pistio" xmlns="http://www.topografix.com/GPX/1/1">
        <trk><name>\(escape(day.name ?? "Ski day"))</name><trkseg>

        """
        for p in day.points {
            s += "<trkpt lat=\"\(p.coordinate.latitude)\" lon=\"\(p.coordinate.longitude)\">"
            if let a = p.altitude { s += "<ele>\(a)</ele>" }
            s += "<time>\(f.string(from: p.time))</time></trkpt>\n"
        }
        return s + "</trkseg></trk></gpx>\n"
    }

    private static func escape(_ s: String) -> String {
        s.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;")
    }
}
