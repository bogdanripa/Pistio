import Foundation
import Observation
import Shared

/// Runs bulk imports of hundreds of .skiz / .gpx files off the main thread, in batches,
/// and keeps a report the user can review. Parsing and de-duplication are in `Shared.TrackImporter`.
@MainActor
@Observable
final class ImportCoordinator {
    struct Summary { var imported = 0; var duplicates = 0; var failed = 0 }

    private(set) var isImporting = false
    private(set) var processed = 0
    private(set) var total = 0
    private(set) var results: [ImportItemResult] = []

    private let logbook: LogbookStore
    @ObservationIgnored private var queue: [URL] = []

    init(logbook: LogbookStore) { self.logbook = logbook }

    var summary: Summary {
        results.reduce(into: Summary()) { s, r in
            switch r.status {
            case .imported: s.imported += Int(r.dayCount)
            case .duplicate: s.duplicates += 1
            default: s.failed += 1
            }
        }
    }

    /// Accepts files and folders (folders are scanned recursively for track files).
    func enqueue(urls: [URL]) {
        for url in urls {
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            var isDir: ObjCBool = false
            if FileManager.default.fileExists(atPath: url.path, isDirectory: &isDir), isDir.boolValue {
                // Copy the folder's track files into our sandbox while we have access.
                let files = (FileManager.default.enumerator(at: url, includingPropertiesForKeys: nil)?
                    .compactMap { $0 as? URL } ?? [])
                    .filter { ["skiz", "gpx"].contains($0.pathExtension.lowercased()) }
                queue.append(contentsOf: files.compactMap(copyToInbox))
            } else if let local = copyToInbox(url) {
                queue.append(local)
            }
        }
        if !isImporting { Task { await run() } }
    }

    func clearResults() { results = [] }

    /// Retry only the files that failed (duplicates are skipped automatically by fingerprint).
    func retryFailed() {
        let failed = results.filter { $0.status == .failed }.map(\.fileName)
        results.removeAll { failed.contains($0.fileName) }
        let inbox = FileStore.directory("inbox")
        enqueue(urls: failed.map { inbox.appendingPathComponent($0) })
    }

    private func copyToInbox(_ url: URL) -> URL? {
        let dest = FileStore.directory("inbox").appendingPathComponent(url.lastPathComponent)
        if dest.standardizedFileURL == url.standardizedFileURL { return url }
        try? FileManager.default.removeItem(at: dest)
        do { try FileManager.default.copyItem(at: url, to: dest); return dest } catch {
            results.append(ImportItemResult(fileName: url.lastPathComponent, status: .failed, days: [],
                                            message: "Could not read file"))
            return nil
        }
    }

    private func run() async {
        isImporting = true
        processed = 0
        total = queue.count
        let importer = PistioCore.shared.trackImporter()
        while !queue.isEmpty {
            let batch = Array(queue.prefix(10))
            queue.removeFirst(batch.count)
            total = max(total, processed + batch.count + queue.count)
            let known = logbook.fingerprints
            let batchResults = await Task.detached(priority: .userInitiated) {
                let files = batch.compactMap { url -> ImportFile? in
                    guard let data = try? Data(contentsOf: url) else { return nil }
                    return IosInterop.shared.importFile(name: url.lastPathComponent, data: data)
                }
                return importer.importFiles(files: files, existingFingerprints: known, now: Date().epoch)
            }.value
            for r in batchResults {
                logbook.add(r.days)
                // Keep failed files around for retry; clear the rest from the inbox.
                if r.status != .failed {
                    FileStore.remove(FileStore.directory("inbox").appendingPathComponent(r.fileName))
                }
            }
            // Strip points from the report to keep memory low.
            results.append(contentsOf: batchResults.map { $0.withoutPoints() })
            processed += batch.count
        }
        isImporting = false
    }
}
