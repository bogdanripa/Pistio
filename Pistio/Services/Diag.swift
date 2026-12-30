import Foundation
import UIKit
import Shared

/// Diagnostic logging: structured events kept on disk and sent in batches every minute and when the app goes
/// to the background. Offline, or before the server knows /api/logs (404), they simply wait. No GPS tracks
/// (positions only rounded to ~100 m), no tokens or emails (see `Telemetry`). A crash is written to disk as
/// it happens and sent on the next launch. The main thread never waits for any of it: it notes the time and hands the event
/// to `queue`, which does the rest (Bogdan, 30 Dec 2026: "all logs should be async. Should not impact performance").
enum Diag {
    private static let buffer = LogBuffer(max: 5000)
    /// Every event is made and kept here, in the order they happened. Little work, but never at a low priority: see `TaskPriority.sharedCode`.
    private static let queue = DispatchQueue(label: "app.pistio.diag", qos: .userInitiated)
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
        // Whatever is logged from here on waits its turn behind this.
        queue.async {
            try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
            buffer.load(s: try? String(contentsOf: file, encoding: .utf8))
            if let crash = try? String(contentsOf: crashFile, encoding: .utf8) {
                add(Date().timeIntervalSince1970, "error", "crash", "previous_run", nil, ["trace": crash])
                try? FileManager.default.removeItem(at: crashFile)
            }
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
        let known = UserDefaults.standard
        let fresh = known.object(forKey: firstOpenKey) == nil && known.string(forKey: "account") == nil && known.string(forKey: "ability") == nil
        if known.object(forKey: firstOpenKey) == nil { known.set(Date().epoch, forKey: firstOpenKey); known.set(fresh, forKey: freshKey) }
        log("app", "start", ["device": UIDevice.current.model, "ios": UIDevice.current.systemVersion, "fresh": fresh,
                             "signed_in": known.string(forKey: "account") != nil, "language": phoneLanguageTag,
                             "low_power": ProcessInfo.processInfo.isLowPowerModeEnabled])
        Task.detached(priority: .sharedCode) {
            while true {
                try? await Task.sleep(nanoseconds: 60_000_000_000)
                if foreground || Date().timeIntervalSince(lastFlush) > 15 * 60 { await flush(slowly: foreground) }
            }
        }
        NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { _ in
            log("app", "background", later: { Load.sample(onScreen: true).merging(["screen": Analytics.screen]) { a, _ in a } })
            // iOS stops the app within seconds: this asks for the time to send, so someone who never comes back still reports.
            Task { @MainActor in
                var id = UIBackgroundTaskIdentifier.invalid
                let end = { UIApplication.shared.endBackgroundTask(id); id = .invalid }
                id = UIApplication.shared.beginBackgroundTask(withName: "logs") { end() }
                try? await Task.sleep(for: .milliseconds(300)) // the visit's own summary is logged just after this
                await flush()
                if id != .invalid { end() }
            }
        }
        NotificationCenter.default.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { _ in
            log("app", "foreground", later: { Load.sample(onScreen: false) }) // since it left the screen
        }
    }

    static func log(_ category: String, _ event: String, _ data: [String: Any?] = [:], level: String = "info") {
        let data = plain(data)
        log(category, event, level: level, later: { data })
    }

    /// The same with [data] worked out on the log thread, for what takes a moment to measure or put together. Nil: nothing to
    /// log after all. What it holds must be fine to read there: numbers, texts, or passed through `plain`.
    static func log(_ category: String, _ event: String, level: String = "info", later data: @escaping @Sendable () -> [String: Any?]?) {
        let ts = Date().timeIntervalSince1970, place = Diag.area()
        queue.async {
            guard let data = data() else { return }
            add(ts, level, category, event, place, data)
        }
    }

    /// Runs [work] on the log thread, after everything logged so far.
    static func onThread(_ work: @escaping @Sendable () -> Void) { queue.async(execute: work) }

    /// [data] as it is now: numbers and texts stay as they are, anything else becomes text here, since it may change
    /// or belong to the main thread.
    static func plain(_ data: [String: Any?]) -> [String: Any?] {
        data.mapValues { v -> Any? in
            switch v {
            case nil: return nil
            case is String, is NSNumber, is Double, is Int, is Bool, is Coordinate: return v
            case let some?: return "\(some)"
            }
        }
    }

    /// On `queue`.
    private static func add(_ ts: Double, _ level: String, _ category: String, _ event: String, _ place: String?, _ data: [String: Any?]) {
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
        if let step = FirstSteps.shared.of(category: category, event: event, data: clean) { first(step) }
        buffer.add(e: Telemetry.shared.event(ts: ts, level: level, category: category, event: event, area: place, data: clean))
        saveSoon()
    }

    /// On disk within a few seconds, so what led up to a crash or a kill isn't lost with the process. On `queue`.
    private static func saveSoon() {
        guard !saveScheduled else { return }
        saveScheduled = true
        queue.asyncAfter(deadline: .now() + Double(LogBuffer.companion.saveDelay(size: buffer.size))) {
            saveScheduled = false
            try? buffer.encode().write(to: file, atomically: true, encoding: .utf8)
        }
    }
    private static var saveScheduled = false
    private static let firstOpenKey = "firstOpenAt", freshKey = "firstOpenFresh", stepsKey = "firstSteps"

    /// The first time this install gets this far (`FirstSteps`): once, with how long it took. `fresh`: installed with this,
    /// not updated from a build that didn't count yet.
    private static func first(_ step: String) {
        queue.async {
            let known = UserDefaults.standard
            let done = known.stringArray(forKey: stepsKey) ?? []
            guard !done.contains(step) else { return }
            known.set(done + [step], forKey: stepsKey)
            let since = Date().epoch - known.double(forKey: firstOpenKey)
            DispatchQueue.main.async {
                log(FirstSteps.shared.CATEGORY, "step", ["step": step, "since_open_s": Int(since), "fresh": known.bool(forKey: freshKey), "nth": done.count + 1])
            }
        }
    }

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
    /// saved after it, so neither a retry nor a relaunch sends it again (the server drops repeats by id too).
    /// [slowly], while the app is on screen: a few at a time, with a rest in between. In the background all at once, so
    /// the phone can go back to sleep.
    static func flush(slowly: Bool = false) async {
        guard let server else { return }
        lastFlush = Date()
        var waited = 0
        while true {
            // The app may leave the screen half way: the rest then goes without a pause.
            let slow = slowly && foreground
            // Empty when nothing waits or another flush has a batch out: never two sends at once.
            let (batch, left) = queue.sync { (buffer.claim(n: slow ? LogBuffer.companion.SLOW_BATCH : 100), buffer.size) }
            if batch.isEmpty {
                // Leaving the app while a small batch is out: wait for it (at most 10 s), then send what's left.
                guard !slowly, left > 0, waited < 20 else { break }
                waited += 1
                try? await Task.sleep(for: .milliseconds(500))
                continue
            }
            let body = Telemetry.shared.logsBody(events: batch, deviceId: deviceId, platform: "ios", appVersion: version, build: build)
            let ok = await server.postLogs(body)
            queue.sync {
                if ok { buffer.sent(batch: batch) } else { buffer.failed(batch: batch) }
                if slow { saveSoon() }
            }
            if !slow { save() }
            if !ok { break }
            if slow { try? await Task.sleep(for: .seconds(Int(LogBuffer.companion.SLOW_REST))) }
        }
    }
}
