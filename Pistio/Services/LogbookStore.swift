import Foundation
import Observation
import Shared

/// The ski-day logbook: a small index of `DaySummary` entries plus one JSON file per day, so
/// 15 seasons stay fast. Seasons, totals and GPX export come from `Shared.Logbook`.
@MainActor
@Observable
final class LogbookStore {
    private(set) var days: [DaySummary] = []

    private var dir: URL { FileStore.directory("logbook") }
    private var indexURL: URL { dir.appendingPathComponent("index.json") }
    private func url(for id: String) -> URL { dir.appendingPathComponent("\(id).json") }

    func load() {
        let saved = FileStore.read(indexURL) { try PistioJson.shared.decodeSummaries(s: $0) } ?? []
        days = saved.sorted { $0.start > $1.start }
    }

    var fingerprints: Set<String> { Set(days.map(\.fingerprint)) }

    var lifetime: SkiDayStats { Logbook.shared.lifetime(days: days) }

    var seasons: [Logbook.Season] { PistioCore.shared.seasons(days: days) }

    func add(_ new: [SkiDay]) {
        var known = fingerprints
        // A recording started again after a restart continues the day (and the run) it was cut from.
        let fresh = new.filter { known.insert($0.fingerprint).inserted }.map { d -> SkiDay in
            guard let prev = Logbook.shared.continued(days: days, next: d), let saved = day(prev.id) else { return d }
            days.removeAll { $0.id == prev.id }
            return Logbook.shared.join(a: saved, b: d)
        }
        guard !fresh.isEmpty else { return }
        for d in fresh { FileStore.writeText(PistioJson.shared.encodeDay(day: d), to: url(for: d.id)) }
        days = (days + fresh.map { DaySummary.companion.of(day: $0) }).sorted { $0.start > $1.start }
        saveIndex()
    }

    func day(_ id: String) -> SkiDay? {
        FileStore.read(url(for: id)) { try PistioJson.shared.decodeDay(s: $0) }
    }

    func delete(_ id: String) {
        FileStore.remove(url(for: id))
        days.removeAll { $0.id == id }
        saveIndex()
    }

    /// Re-derive stats for every day with the current algorithms; original points untouched. Days in
    /// `map`'s ski area also get their lift queues measured again.
    func recomputeAll(map: ResortMap? = nil) async {
        let urls = days.map { url(for: $0.id) }
        let updated: [DaySummary] = await Task.detached(priority: .utility) {
            urls.compactMap { u -> DaySummary? in
                guard let day = FileStore.read(u, { try PistioJson.shared.decodeDay(s: $0) }) else { return nil }
                let fresh = PistioCore.shared.withLiftQueues(day: day.recomputed(), map: map)
                FileStore.writeText(PistioJson.shared.encodeDay(day: fresh), to: u)
                return DaySummary.companion.of(day: fresh)
            }
        }.value
        days = updated.sorted { $0.start > $1.start }
        saveIndex()
    }

    /// Everything the user has, as GPX files in a temp folder, for export.
    func exportAll() async throws -> URL {
        let out = FileManager.default.temporaryDirectory.appendingPathComponent("Pistio export", isDirectory: true)
        try? FileManager.default.removeItem(at: out)
        try FileManager.default.createDirectory(at: out, withIntermediateDirectories: true)
        let f = ISO8601DateFormatter()
        for summary in days {
            guard let day = day(summary.id) else { continue }
            let name = f.string(from: day.start.date).replacingOccurrences(of: ":", with: "-")
            try Logbook.shared.toGpx(day: day)
                .write(to: out.appendingPathComponent("\(name).gpx"), atomically: true, encoding: .utf8)
        }
        return out
    }

    private func saveIndex() {
        FileStore.writeText(PistioJson.shared.encodeSummaries(list: days), to: indexURL)
    }
}
