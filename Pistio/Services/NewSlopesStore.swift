import Foundation
import Shared

/// Stretches skied where the map has nothing (Shared `NewSlopes`), sent once the day is finished so that missing slopes
/// get found. The very first one waits here until they've been told about it.
@MainActor
@Observable
final class NewSlopesStore {
    private static let key = "newSlopesWaiting"
    private let settings: AppSettings
    private let uploads: UploadStore
    /// What the first note is about: nil once it was answered.
    var waiting: String? = UserDefaults.standard.string(forKey: key)

    init(settings: AppSettings, uploads: UploadStore) {
        self.settings = settings
        self.uploads = uploads
    }

    func learn(_ day: SkiDay, on map: ResortMap) {
        guard settings.shareNewSlopes else { return }
        Task {
            guard let body = await Task.detached(priority: .sharedCode, operation: { NewSlopes.shared.body(day: day, map: map) }).value,
                  settings.shareNewSlopes else { return }
            Diag.log("map", "off_map_runs", ["told": settings.newSlopesTold])
            if settings.newSlopesTold { send(body) } else { keep(body) }
        }
    }

    /// The first note was closed: with OK, or with "Don't send".
    func answer(send yes: Bool) {
        let body = waiting
        settings.newSlopesTold = true
        turn(yes)
        if yes, let body { send(body) }
        keep(nil)
    }

    /// The switch in Settings. Off: what still waits isn't sent either.
    func turn(_ on: Bool) {
        settings.shareNewSlopes = on
        Diag.log("map", "find_new_slopes", ["on": on])
        if !on {
            uploads.drop(kinds: [UploadQueue.companion.KIND_FOUND_RUNS])
            keep(nil)
        }
    }

    /// Signed out: what waits was that account's, and the next one is told too.
    func forget() {
        uploads.drop(kinds: [UploadQueue.companion.KIND_FOUND_RUNS])
        keep(nil)
        settings.newSlopesTold = false
    }

    private func send(_ body: String) {
        if !body.isEmpty { uploads.add(kind: UploadQueue.companion.KIND_FOUND_RUNS, body: body, urgent: true) }
    }

    private func keep(_ body: String?) {
        waiting = body
        UserDefaults.standard.set(body, forKey: Self.key)
    }
}
