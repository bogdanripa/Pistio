import Foundation

/// Outcome for one file in a bulk import, for the preview/report screen.
public struct ImportItemResult: Sendable, Identifiable {
    public enum Status: Sendable, Equatable {
        case imported(days: Int)
        case duplicate
        case failed(String)
    }
    public let id = UUID()
    public var fileName: String
    public var status: Status
    public var days: [SkiDay]

    public init(fileName: String, status: Status, days: [SkiDay]) {
        self.fileName = fileName
        self.status = status
        self.days = days
    }
}

/// Turns GPX / SKIZ files into `SkiDay`s, splitting multi-day files and skipping duplicates.
public struct TrackImporter: Sendable {
    /// Gap that splits one file into separate days.
    public var dayGap: TimeInterval = 6 * 3600
    /// Days shorter than this are discarded as noise.
    public var minimumDayPoints = 20

    public init() {}

    public func parse(fileName: String, data: Data) throws -> (name: String?, points: [TrackPoint], source: TrackSource) {
        let ext = (fileName as NSString).pathExtension.lowercased()
        switch ext {
        case "gpx":
            let r = try GPXParser.parse(data)
            return (r.name, r.points, .gpx)
        case "skiz":
            let r = try SkizParser.parse(data)
            return (r.name, r.points, .skiz)
        default:
            // Sniff content for files with odd extensions.
            if ZipArchive.isZip(data) {
                let r = try SkizParser.parse(data)
                return (r.name, r.points, .skiz)
            }
            if String(decoding: data.prefix(512), as: UTF8.self).contains("<gpx") {
                let r = try GPXParser.parse(data)
                return (r.name, r.points, .gpx)
            }
            throw ImportError.unsupportedFormat(ext.isEmpty ? fileName : ext)
        }
    }

    /// Splits points into days at long gaps.
    public func splitDays(_ points: [TrackPoint]) -> [[TrackPoint]] {
        var days: [[TrackPoint]] = []
        var current: [TrackPoint] = []
        for p in points {
            if let last = current.last, p.time.timeIntervalSince(last.time) > dayGap {
                days.append(current)
                current = []
            }
            current.append(p)
        }
        if !current.isEmpty { days.append(current) }
        return days.filter { $0.count >= minimumDayPoints }
    }

    /// Imports a batch. `existingFingerprints` are days already in the logbook; duplicates
    /// across the batch itself are also caught, so re-running an import is safe.
    public func importFiles(_ files: [(name: String, data: Data)],
                            existingFingerprints: Set<String>, now: Date = Date()) -> [ImportItemResult] {
        var seen = existingFingerprints
        var results: [ImportItemResult] = []
        for file in files {
            do {
                let parsed = try parse(fileName: file.name, data: file.data)
                var days: [SkiDay] = []
                var dupes = 0
                for chunk in splitDays(parsed.points) {
                    let day = SkiDay(name: parsed.name, source: parsed.source, originalFileName: file.name,
                                     points: chunk, importedAt: now)
                    if seen.contains(day.fingerprint) { dupes += 1; continue }
                    seen.insert(day.fingerprint)
                    days.append(day)
                }
                let status: ImportItemResult.Status
                if days.isEmpty && dupes > 0 { status = .duplicate }
                else if days.isEmpty { status = .failed("No ski day long enough to import") }
                else { status = .imported(days: days.count) }
                results.append(ImportItemResult(fileName: file.name, status: status, days: days))
            } catch {
                results.append(ImportItemResult(fileName: file.name, status: .failed("\(error)"), days: []))
            }
        }
        return results
    }
}
