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
    private static var flushing = false
    /// The ski area the app is at, for every event.
    static var area: () -> String? = { nil }

    private static var file: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("diag-buffer.json")
    }
    fileprivate static var crashFile: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("diag-crash.txt")
    }
    private static var version: String { Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "?" }
    private static var build: String { Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "?" }

    static func start(server: PistioServer, deviceId: String) {
        self.server = server
        self.deviceId = deviceId
        try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        queue.sync { buffer.load(s: try? String(contentsOf: file, encoding: .utf8)) }
        if let crash = try? String(contentsOf: crashFile, encoding: .utf8) {
            log("crash", "previous_run", ["trace": String(crash.prefix(3000))], level: "error")
            try? FileManager.default.removeItem(at: crashFile)
        }
        NSSetUncaughtExceptionHandler { e in
            let text = "\(e.name.rawValue): \(e.reason ?? "")\n" + e.callStackSymbols.prefix(40).joined(separator: "\n")
            try? text.write(to: Diag.crashFile, atomically: true, encoding: .utf8)
            Diag.save()
        }
        for sig in [SIGABRT, SIGILL, SIGSEGV, SIGFPE, SIGBUS, SIGTRAP] {
            signal(sig) { s in
                let text = "signal \(s)\n" + Thread.callStackSymbols.prefix(40).joined(separator: "\n")
                try? text.write(to: Diag.crashFile, atomically: true, encoding: .utf8)
                signal(s, SIG_DFL); raise(s)
            }
        }
        log("app", "start", ["device": UIDevice.current.model, "ios": UIDevice.current.systemVersion])
        Task.detached(priority: .background) {
            while true {
                try? await Task.sleep(nanoseconds: 60_000_000_000)
                await flush()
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
            case let d as Double: return KotlinDouble(value: d.isFinite ? d : 0)
            case let i as Int: return KotlinInt(value: Int32(clamping: i))
            case let b as Bool: return KotlinBoolean(value: b)
            case let c as Coordinate: return Telemetry.shared.rounded(c: c) ?? ""
            case let some?: return "\(some)"
            }
        }
        let e = Telemetry.shared.event(ts: Date().timeIntervalSince1970, level: level, category: category, event: event,
                                       area: area(), data: clean)
        queue.async { buffer.add(e: e) }
    }

    static func error(_ category: String, _ event: String, _ error: Error, _ data: [String: Any?] = [:]) {
        var d = data
        d["error"] = String(describing: error)
        log(category, event, d, level: "error")
    }

    static func save() {
        let text = queue.sync { buffer.encode() }
        try? text.write(to: file, atomically: true, encoding: .utf8)
    }

    static func flush() async {
        guard let server else { return }
        let go: Bool = queue.sync { if flushing { return false }; flushing = true; return true }
        guard go else { return }
        defer { queue.sync { flushing = false }; save() }
        while true {
            let batch = queue.sync { buffer.batch(n: 100) }
            if batch.isEmpty { break }
            let body = Telemetry.shared.logsBody(events: batch, deviceId: deviceId, platform: "ios", appVersion: version, build: build)
            guard await server.postLogs(body) else { break }
            queue.sync { buffer.sent(n: Int32(batch.count)) }
        }
    }
}
