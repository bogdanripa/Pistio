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

    /// The recording begins, or its points were replaced: the next save writes all of them.
    func start() { queue.sync { log.start() } }

    /// [wait]: written before this returns, for when iOS may end the app any moment.
    func save(_ points: [TrackPoint], wait: Bool = false) {
        if wait { queue.sync { write(points) } } else { queue.async { self.write(points) } }
    }

    private func write(_ points: [TrackPoint]) {
        guard let w = log.next(points: points) else { return }
        log.written(w: w, ok: w.whole ? FileStore.writeText(w.text, to: url) : FileStore.append(w.text, to: url))
    }

    func remove() { queue.sync { log.start(); FileStore.remove(url) } }
}
