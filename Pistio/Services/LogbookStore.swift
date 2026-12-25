import Foundation
import Observation
import Shared

/// The ski-day logbook: a small index of `DaySummary` entries plus one JSON file per day, so
/// 15 seasons stay fast. Seasons, totals and GPX export come from `Shared.Logbook`.
@MainActor
@Observable
final class LogbookStore {
    private(set) var days: [DaySummary] = []
    /// The backup follows what the skier adds and deletes here (DayBackupStore).
    @ObservationIgnored var onAdded: (([DaySummary]) -> Void)?
    @ObservationIgnored var onDeleted: ((DaySummary) -> Void)?
    /// The index was read (or there was none). Until then nothing writes it: an index with only the newest day would
    /// hide all the others.
    @ObservationIgnored private var loaded = false

    private var dir: URL { FileStore.directory("logbook") }
    private var indexURL: URL { dir.appendingPathComponent("index.json") }
    private func url(for id: String) -> URL { dir.appendingPathComponent("\(id).json") }

    /// Reads the index; harmless to call again. The day files are the truth: a day whose file isn't in the index (or
    /// all of them, when the index can't be read) is listed again from its file.
    func load() {
        guard !loaded else { return }
        let fm = FileManager.default
        var saved: [DaySummary] = []
        var broken = false
        if fm.fileExists(atPath: indexURL.path) {
            // Unreadable as a file: the phone hasn't been unlocked since it started. Later.
            guard let text = FileStore.readText(indexURL) else {
                Diag.log("logbook", "index_locked", level: "warn"); return
            }
            if let list = try? PistioJson.shared.decodeSummaries(s: text) { saved = list } else { broken = true }
        }
        let known = Set(saved.map(\.id))
        let ids = ((try? fm.contentsOfDirectory(atPath: dir.path)) ?? [])
            .filter { $0.hasSuffix(".json") && $0 != "index.json" }.map { String($0.dropLast(5)) }
        let found = ids.filter { !known.contains($0) }.compactMap { day($0).map { DaySummary.companion.of(day: $0) } }
        loaded = true
        days = (saved + found).sorted { $0.start > $1.start }
        if broken || !found.isEmpty {
            Diag.log("logbook", "index_repaired", ["unreadable": broken, "recovered": found.count], level: "warn")
            saveIndex()
        }
    }

    var fingerprints: Set<String> { Set(days.map(\.fingerprint)) }

    var lifetime: SkiDayStats { Logbook.shared.lifetime(days: days) }

    var seasons: [Logbook.Season] { PistioCore.shared.seasons(days: days) }

    /// Files new days. False when one couldn't be saved: the caller keeps its copy and tries again.
    @discardableResult
    func add(_ new: [SkiDay]) -> Bool {
        load()
        guard loaded else { return false }
        var ok = true
        var added: [DaySummary] = []
        for d in new where !fingerprints.contains(d.fingerprint) {
            // A recording started again after a restart continues the day (and the run) it was cut from.
            let prev = Logbook.shared.continued(days: days, next: d).flatMap { day($0.id) }
            let full = prev.map { Logbook.shared.join(a: $0, b: d) } ?? d
            guard FileStore.writeText(PistioJson.shared.encodeDay(day: full), to: url(for: full.id)) else { ok = false; continue }
            let summary = DaySummary.companion.of(day: full)
            days = (days.filter { $0.id != full.id } + [summary]).sorted { $0.start > $1.start }
            added.append(summary)
        }
        if !added.isEmpty { saveIndex(); onAdded?(added) }
        return ok
    }

    /// A day from the backup, exactly as it was saved (replaces a shorter version of itself).
    func restore(_ d: SkiDay) -> Bool {
        load()
        guard loaded, FileStore.writeText(PistioJson.shared.encodeDay(day: d), to: url(for: d.id)) else { return false }
        days = (days.filter { $0.id != d.id } + [DaySummary.companion.of(day: d)]).sorted { $0.start > $1.start }
        saveIndex()
        return true
    }

    /// The day's file as it is on disk (JSON), and whether it's there at all.
    func fileURL(_ id: String) -> URL { url(for: id) }
    func hasFile(_ id: String) -> Bool { FileManager.default.fileExists(atPath: url(for: id).path) }

    func day(_ id: String) -> SkiDay? {
        FileStore.read(url(for: id)) { try PistioJson.shared.decodeDay(s: $0) }
    }

    func delete(_ id: String) {
        let gone = days.first { $0.id == id }
        remove(id)
        if let gone { onDeleted?(gone) }
    }

    /// Takes a day off this phone without telling the backup (it was deleted on another phone).
    func remove(_ id: String) {
        FileStore.remove(url(for: id))
        days.removeAll { $0.id == id }
        saveIndex()
    }

    /// Re-derive stats for every day with the current algorithms; original points untouched. Days in
    /// `map`'s ski area also get their lift queues measured again. A day that can't be read stays as it is.
    func recomputeAll(map: ResortMap? = nil) async {
        for before in days {
            let u = url(for: before.id)
            let fresh: (json: String, summary: DaySummary)? = await Task.detached(priority: .sharedCode) {
                guard let day = FileStore.read(u, { try PistioJson.shared.decodeDay(s: $0) }) else { return nil }
                let d = PistioCore.shared.withLiftQueues(day: day.recomputed(), map: map)
                return (PistioJson.shared.encodeDay(day: d), DaySummary.companion.of(day: d))
            }.value
            // Deleted, or grown by a recording that went on, meanwhile: leave it.
            guard let fresh, let i = days.firstIndex(where: { $0.id == before.id }), days[i].fingerprint == before.fingerprint,
                  FileStore.writeText(fresh.json, to: u) else { continue }
            days[i] = fresh.summary
        }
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
        guard loaded else { return }
        FileStore.writeText(PistioJson.shared.encodeSummaries(list: days), to: indexURL)
    }
}
