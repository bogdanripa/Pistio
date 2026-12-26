import BackgroundTasks
import Foundation
import Shared
import UIKit

/// The Logbook's backup (server/backup.js, Cloudflare R2): once a day, and right after sign-in, days the server lacks
/// go up and days this phone lacks come down. What to do is decided by Shared `DayBackup`; this does it. Days stay on
/// the phone either way, so nothing here ever blocks or fails in front of the skier.
@MainActor
final class DayBackupStore {
    private let server: PistioServer
    private let logbook: LogbookStore
    /// The signed-in account, nil for guests, developers and the store reviewer (they share one account).
    var user: () -> String? = { nil }
    var recording: () -> Bool = { false }

    private var file: URL { FileStore.directory("sync").appendingPathComponent("backup.json") }
    private var memory: BackupMemory {
        didSet { FileStore.writeText(memory.encode(), to: file) }
    }
    private let backoff = Backoff(baseS: 300, maxS: 6 * 3600)
    private var running = false

    init(server: PistioServer, logbook: LogbookStore) {
        self.server = server
        self.logbook = logbook
        memory = BackupMemory.companion.decode(s: FileStore.readText(FileStore.directory("sync").appendingPathComponent("backup.json")))
        logbook.onAdded = { [weak self] days in
            guard let self, let me = self.user() else { return }
            self.memory = self.memory.claim(ids: days.map(\.id), user: me)
        }
        logbook.onDeleted = { [weak self] day in
            guard let self else { return }
            self.memory = self.memory.deleted(day: day, user: self.user())
        }
        Connectivity.shared.onBackOnline.append { [weak self] in Task { await self?.syncIfDue("online") } }
    }

    /// The daily sync, if today's hasn't happened yet.
    func syncIfDue(_ trigger: String) async {
        guard let me = user(), backoff.ready(now: Date().epoch),
              DayBackup.shared.isDue(memory: memory, user: me, now: Date().epoch, recording: recording(),
                                     metered: Connectivity.shared.expensive) else { return }
        await sync(trigger)
    }

    /// Now, whatever the time (right after sign-in).
    func sync(_ trigger: String) async {
        guard !running, let me = user(), server.hasSession, Connectivity.shared.online, !recording() else { return }
        logbook.load()
        running = true
        let bg = UIApplication.shared.beginBackgroundTask(withName: "backup")
        defer { running = false; UIApplication.shared.endBackgroundTask(bg) }
        let started = Date()

        let (status, listing) = await server.backupListing()
        guard let listing else { failed("list", status, trigger); return }
        memory = memory.claim(ids: logbook.days.map(\.id), user: me)
        // A day listed without its file (lost once) counts as missing: the backup brings it back.
        let full = DayBackup.shared.plan(memory: memory, user: me, local: logbook.days.filter { logbook.hasFile($0.id) }, remote: listing)
        let metered = Connectivity.shared.expensive
        let plan = metered ? full.limited(maxTransfers: DayBackup.shared.MOBILE_MAX) : full
        memory = plan.matched.reduce(memory) { $0.synced(id: $1.id, rev: $1.rev, user: me) }

        for d in plan.deletes {
            let s = await server.backupDelete(d.id, d.rev)
            guard (200..<300).contains(s) else { failed("delete", s, trigger); return }
            memory = memory.deleteSent(d: d)
        }
        for id in plan.removals {
            logbook.remove(id)
            memory = memory.forgotten(id: id)
        }

        var up = 0, down = 0, skipped = 0, bytes = 0
        for d in plan.uploads {
            if stopped(me) { interrupted(trigger, up, down); return }
            let url = logbook.fileURL(d.id)
            guard let data = await Self.deflated(url) else { skipped += 1; continue }
            let s = await server.backupPut(d.id, d.rev, data)
            if (200..<300).contains(s) {
                up += 1; bytes += data.count
                // Deleted while it was going up: the pending deletion takes it off the server at the next sync.
                if logbook.days.contains(where: { $0.id == d.id }) { memory = memory.synced(id: d.id, rev: d.rev, user: me) }
            } else if Self.wait(s) { failed("put", s, trigger); return } else { skipped += 1 }
        }
        for d in plan.downloads {
            if stopped(me) { interrupted(trigger, up, down); return }
            let (s, data) = await server.backupGet(d.id, d.rev)
            guard let data else {
                if Self.wait(s) { failed("get", s, trigger); return }
                skipped += 1; continue
            }
            bytes += data.count
            // Only the very day that was asked for.
            guard let day = await Self.inflated(data), day.id == d.id,
                  DayBackup.shared.rev(day: DaySummary.companion.of(day: day)) == d.rev else { skipped += 1; continue }
            guard logbook.restore(day) else { failed("save", -1, trigger); return }
            memory = memory.synced(id: d.id, rev: d.rev, user: me)
            down += 1
        }
        _ = backoff.succeeded()
        let left = Int(full.transfers - plan.transfers)
        memory = memory.finished(user: me, now: Date().epoch, partial: left > 0)
        Diag.log("backup", "synced", ["trigger": trigger, "days": logbook.days.count, "up": up, "down": down, "removed": plan.removals.count,
            "deletes": plan.deletes.count, "skipped": skipped, "waitingForWifi": left, "bytes": bytes, "metered": metered,
            "ms": Int(Date().timeIntervalSince(started) * 1000)], level: skipped > 0 ? "warn" : "info")
    }

    /// A recording started, the task ran out of time, or someone else signed in: the rest goes next time.
    private func stopped(_ me: String) -> Bool { recording() || Task.isCancelled || user() != me }

    private func interrupted(_ trigger: String, _ up: Int, _ down: Int) {
        Diag.log("backup", "interrupted", ["trigger": trigger, "up": up, "down": down, "recording": recording()])
    }

    private func failed(_ step: String, _ status: Int, _ trigger: String) {
        // 503 backup_off (no bucket yet) lands here too: quiet, and tried again later.
        let first = backoff.failed(now: Date().epoch)
        if first {
            Diag.log("backup", "failed", ["step": step, "status": status, "trigger": trigger, "retryInS": Int(backoff.waitS(now: Date().epoch))],
                     level: Backoff.companion.isTransient(status: Int32(status)) ? "debug" : "warn")
        }
    }

    /// No answer, a busy server or a lost session: stop here. Anything else is about this one day only.
    private static func wait(_ status: Int) -> Bool {
        Backoff.companion.isTransient(status: Int32(status)) || Backoff.companion.isSignedOut(status: Int32(status)) || status == 403
    }

    /// Raw deflate, which both phones and the server speak.
    private nonisolated static func deflated(_ url: URL) async -> Data? {
        await Task.detached(priority: .utility) {
            guard let d = try? Data(contentsOf: url) else { return nil }
            return try? (d as NSData).compressed(using: .zlib) as Data
        }.value
    }

    private nonisolated static func inflated(_ data: Data) async -> SkiDay? {
        await Task.detached(priority: .sharedCode) {
            guard let d = try? (data as NSData).decompressed(using: .zlib) as Data, let s = String(data: d, encoding: .utf8) else { return nil }
            return try? PistioJson.shared.decodeDay(s: s)
        }.value
    }

    // MARK: In the background, in the evening

    static let task = "app.pistio.backup"

    /// Registered once at launch (before it finishes), as BGTaskScheduler requires.
    static func registerTask() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: task, using: nil) { t in
            Task { @MainActor in
                DayBackupStore.schedule()
                let work = Task { await AppModel.shared.backup.syncIfDue("background") }
                t.expirationHandler = { work.cancel() }
                await work.value
                await Diag.flush()
                t.setTaskCompleted(success: !work.isCancelled)
            }
        }
    }

    /// iOS picks the moment (usually while charging), with a connection, from 18:00 on.
    static func schedule() {
        let r = BGProcessingTaskRequest(identifier: task)
        r.requiresNetworkConnectivity = true
        r.earliestBeginDate = Calendar.current.nextDate(after: Date(), matching: DateComponents(hour: 18), matchingPolicy: .nextTime)
        do { try BGTaskScheduler.shared.submit(r) } catch { Diag.log("backup", "schedule_failed", ["error": "\(error)"], level: "warn") }
    }
}
