import Foundation
import Shared

/// The day being recorded, on disk (Shared `TrackLog`): each save adds the fixes since the last one. Everything runs in
/// order on one queue, so a save still under way when the day ends is over before the file goes.
final class RecordingFile: @unchecked Sendable {
    private let url: URL
    private let log = TrackLog()
    /// Not lower: the shared code runs on it (`TaskPriority.sharedCode`).
    private let queue = DispatchQueue(label: "app.pistio.recording", qos: .userInitiated)

    init(_ url: URL) { self.url = url }

    /// The recording an ended app left behind; empty when there's none.
    func resume() -> [TrackPoint] {
        queue.sync {
            guard let text = FileStore.readText(url), let points = try? PistioJson.shared.decodePoints(s: text) else { return [] }
            log.resume(text: text, points: points)
            return points
        }
    }

    /// Says that a day was started, until it has fixes to save. Not for a demo morning or a day that's over ([start]).
    private var begun: URL { url.deletingLastPathComponent().appendingPathComponent("begun") }

    /// A new day.
    func begin() {
        queue.sync { log.start(); FileStore.remove(url); _ = FileStore.writeText("\(Date().timeIntervalSince1970)", to: begun) }
    }

    /// A day began in the last hour, and the app ended without a single fix saved (updated right after START, say).
    var begunLately: Bool {
        queue.sync {
            guard let t = FileStore.readText(begun).flatMap({ Double($0) }) else { return false }
            return (0...3_600).contains(Date().timeIntervalSince1970 - t)
        }
    }

    /// The recording's points were replaced: the next save writes all of them.
    func start() { queue.sync { log.start(); FileStore.remove(begun) } }

    /// [wait]: written before this returns, for when iOS may end the app any moment.
    func save(_ points: [TrackPoint], wait: Bool = false) {
        if wait { queue.sync { write(points) } } else { queue.async { self.write(points) } }
    }

    private func write(_ points: [TrackPoint]) {
        guard let w = log.next(points: points) else { return }
        log.written(w: w, ok: w.whole ? FileStore.writeText(w.text, to: url) : FileStore.append(w.text, to: url))
    }

    func remove() { queue.sync { log.start(); FileStore.remove(url); FileStore.remove(begun) } }
}
