import Foundation
import UIKit
import Shared

/// Diagnostic logging: structured events kept on disk and sent in batches every minute and when the app goes
/// to the background. Offline, or before the server knows /api/logs (404), they simply wait. No GPS tracks
/// (positions only rounded to ~100 m), no tokens or emails (see `Telemetry`). A crash is written to disk as
/// it happens and sent on the next launch.
enum Diag {
    private static let buffer = LogBuffer(max: 5000)
    private static let queue = DispatchQueue(label: "app.pistio.diag")
    private static var server: PistioServer?
    private static var deviceId = "unknown"
    /// The ski area the app is at, for every event.
    static var area: () -> String? = { nil }
    /// The app is on screen. In the pocket, logs go up every 15 minutes instead of every minute (battery).
    static var foreground = true
    private static var lastFlush = Date.distantPast

    private static var file: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("diag-buffer.json")
    }
    fileprivate static var crashFile: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("diag-crash.txt")
    }
    private static var version: String { Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "?" }
    private static var build: String { Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "?" }

    /// The build that crashed, first line of the crash file: the next launch may be a newer one.
    fileprivate static let runBuild = "build \(build) (\(version))"
    fileprivate static var exceptionWritten = false

    static func start(server: PistioServer, deviceId: String) {
        self.server = server
        self.deviceId = deviceId
        try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        queue.sync { buffer.load(s: try? String(contentsOf: file, encoding: .utf8)) }
        if let crash = try? String(contentsOf: crashFile, encoding: .utf8) {
            log("crash", "previous_run", ["trace": crash], level: "error")
            try? FileManager.default.removeItem(at: crashFile)
        }
        _ = runBuild // worked out now, not inside a crash
        NSSetUncaughtExceptionHandler { e in
            Diag.exceptionWritten = true
            let text = "\(Diag.runBuild)\n\(e.name.rawValue): \(e.reason ?? "")\n" + e.callStackSymbols.joined(separator: "\n")
            try? text.write(to: Diag.crashFile, atomically: true, encoding: .utf8)
            Diag.save()
        }
        for sig in [SIGABRT, SIGILL, SIGSEGV, SIGFPE, SIGBUS, SIGTRAP] {
            signal(sig) { s in
                // An uncaught exception ends in SIGABRT: what it wrote (its reason and stack) says more than this.
                if !Diag.exceptionWritten {
                    let text = "\(Diag.runBuild)\nsignal \(s)\n" + Thread.callStackSymbols.joined(separator: "\n")
                    try? text.write(to: Diag.crashFile, atomically: true, encoding: .utf8)
                }
                signal(s, SIG_DFL); raise(s)
            }
        }
        log("app", "start", ["device": UIDevice.current.model, "ios": UIDevice.current.systemVersion])
        Task.detached(priority: .background) {
            while true {
                try? await Task.sleep(nanoseconds: 60_000_000_000)
                if foreground || Date().timeIntervalSince(lastFlush) > 15 * 60 { await flush() }
            }
        }
        NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { _ in
            log("app", "background")
            Task { await flush() }
        }
        NotificationCenter.default.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { _ in
            log("app", "foreground")
        }
    }

    static func log(_ category: String, _ event: String, _ data: [String: Any?] = [:], level: String = "info") {
        let clean = data.mapValues { v -> Any in
            switch v {
            case nil: return "null"
            case let b as KotlinBoolean: return b // from the shared code: a yes stays a yes, not 1.0
            case let i as KotlinInt: return i
            case let d as Double: return KotlinDouble(value: d.isFinite ? d : 0)
            case let i as Int: return KotlinInt(value: Int32(clamping: i))
            case let b as Bool: return KotlinBoolean(value: b)
            case let c as Coordinate: return Telemetry.shared.rounded(c: c) ?? ""
            case let some?: return "\(some)"
            }
        }
        let e = Telemetry.shared.event(ts: Date().timeIntervalSince1970, level: level, category: category, event: event,
                                       area: area(), data: clean)
        queue.async {
            buffer.add(e: e)
            // On disk within a few seconds, so what led up to a crash or a kill isn't lost with the process.
            guard !saveScheduled else { return }
            saveScheduled = true
            queue.asyncAfter(deadline: .now() + 5) {
                saveScheduled = false
                try? buffer.encode().write(to: file, atomically: true, encoding: .utf8)
            }
        }
    }
    private static var saveScheduled = false

    static func error(_ category: String, _ event: String, _ error: Error, _ data: [String: Any?] = [:]) {
        var d = data
        d["error"] = String(describing: error)
        log(category, event, d, level: "error")
    }

    /// On the diag queue, so saves never overwrite a newer copy with an older one.
    static func save() {
        queue.sync { try? buffer.encode().write(to: file, atomically: true, encoding: .utf8) }
    }

    /// Sends what's waiting, one batch at a time. A batch leaves the buffer only after a 2xx, and the buffer is
    /// saved right after each one, so neither a retry nor a relaunch sends it again (the server drops repeats by id too).
    static func flush() async {
        guard let server else { return }
        lastFlush = Date()
        while true {
            // Empty when nothing waits or another flush has a batch out: never two sends at once.
            let batch = queue.sync { buffer.claim(n: 100) }
            if batch.isEmpty { break }
            let body = Telemetry.shared.logsBody(events: batch, deviceId: deviceId, platform: "ios", appVersion: version, build: build)
            let ok = await server.postLogs(body)
            queue.sync { ok ? buffer.sent(batch: batch) : buffer.failed(batch: batch) }
            save()
            if !ok { break }
        }
    }
}
