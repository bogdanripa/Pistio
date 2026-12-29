import SwiftUI
import MetricKit
import Shared

/// Product analytics on top of Diag (same batches, same ids, no positions): which screens people open and for how
/// long, the controls they use, one summary per visit, and crash/hang reports from MetricKit.
@MainActor
enum Analytics {
    /// Which screens are open and what is used on them: the same names and fields as on Android.
    private static let trail = UsageTrail()
    private static var lastMove = Date.distantPast

    static func opened(_ name: String) { Diag.log("ui", "screen", trail.opened(name: name, now: Date().epoch, from: nil)) }

    static func closed(_ name: String) {
        if let d = trail.closed(name: name, now: Date().epoch) { Diag.log("ui", "screen_close", d) }
    }

    /// A control used, with the screen it's on. Every button, row and tap area says so (tools/usage/check.py).
    static func tap(_ control: String, _ data: [String: Any?] = [:]) {
        Diag.log("ui", "tap", data.merging(trail.tap(control: control)) { _, new in new })
    }

    /// The same in a route preview: under its own name, which never carries the ski area.
    static func previewTap(_ control: String, _ data: [String: Any?] = [:]) {
        Diag.log(RoutePreview.companion.LOG, "tap", data.merging(trail.tap(control: control)) { _, new in new })
    }

    /// A setting changed: what it is now, never a name or another text of theirs.
    static func setting(_ name: String, _ value: Any?) { Diag.log("ui", "setting", ["name": UsageTrail.companion.snake(s: name), "value": value]) }

    /// The map moved by hand: at most every 20 seconds, and how far in, not where.
    static func mapMoved(metresAcross: Double) {
        guard Date().timeIntervalSince(lastMove) > 20 else { return }
        lastMove = Date()
        Diag.log("ui", "map_moved", ["across_km": metresAcross / 1000])
    }

    /// The screen on top.
    static var screen: String { trail.screen }

    static func foreground() { trail.sessionStarted(now: Date().epoch) }

    static func background() {
        if let d = trail.sessionEnded(now: Date().epoch) { Diag.log("app", "session", d) }
    }
}

private struct Tracked: ViewModifier {
    let name: String
    @State private var on = false

    func body(content: Content) -> some View {
        content
            .onAppear { if !on { on = true; Analytics.opened(name) } }
            .onDisappear { if on { on = false; Analytics.closed(name) } }
    }
}

extension View {
    /// Logs this screen's open (with the one before it) and close (with how long it was on screen).
    func tracked(_ name: String) -> some View { modifier(Tracked(name: name)) }
}

/// Crash and hang reports iOS collects (delivered at most daily, on a later launch): the essentials go to Diag.
final class CrashReports: NSObject, MXMetricManagerSubscriber {
    static let shared = CrashReports()
    func start() {
        MXMetricManager.shared.add(self)
        NotificationCenter.default.addObserver(forName: UIApplication.didReceiveMemoryWarningNotification, object: nil, queue: .main) { _ in
            Task { @MainActor in
                Diag.log("app", "memory_warning", Memory.log.merging(["on_screen": UIApplication.shared.applicationState == .active]) { a, _ in a }, level: "warn")
            }
        }
    }

    /// How often iOS ended the app in the background in the last day, and why: a ski day stops recording then.
    func didReceive(_ payloads: [MXMetricPayload]) {
        for p in payloads {
            guard let b = p.applicationExitMetrics?.backgroundExitData else { continue }
            let counts = ["normal": b.cumulativeNormalAppExitCount, "abnormal": b.cumulativeAbnormalExitCount,
                          "memory_limit": b.cumulativeMemoryResourceLimitExitCount, "memory_pressure": b.cumulativeMemoryPressureExitCount,
                          "cpu_limit": b.cumulativeCPUResourceLimitExitCount, "watchdog": b.cumulativeAppWatchdogExitCount,
                          "bad_access": b.cumulativeBadAccessExitCount, "locked_file": b.cumulativeSuspendedWithLockedFileExitCount,
                          "task_timeout": b.cumulativeBackgroundTaskAssertionTimeoutExitCount].filter { $0.value > 0 }
            guard !counts.isEmpty else { continue }
            let hours = Int(p.timeStampEnd.timeIntervalSince(p.timeStampBegin) / 3600)
            let peak = Int(p.memoryMetrics?.peakMemoryUsage.converted(to: .megabytes).value ?? -1)
            Task { @MainActor in Diag.log("app", "background_exits", counts.merging(["hours": hours, "peak_mb": peak]) { a, _ in a }) }
        }
    }

    func didReceive(_ payloads: [MXDiagnosticPayload]) {
        for p in payloads {
            for c in p.crashDiagnostics ?? [] {
                let tree = String(data: c.callStackTree.jsonRepresentation(), encoding: .utf8) ?? ""
                Task { @MainActor in
                    Diag.log("crash", "metrickit", ["exception": c.exceptionType?.intValue ?? -1, "signal": c.signal?.intValue ?? -1,
                                                    "reason": c.terminationReason ?? "", "build": c.metaData.applicationBuildVersion,
                                                    "stack": CrashTrace.shared.metricKit(json: tree, max: CrashTrace.shared.MAX)], level: "error")
                }
            }
            for h in p.hangDiagnostics ?? [] {
                let tree = String(data: h.callStackTree.jsonRepresentation(), encoding: .utf8) ?? ""
                Task { @MainActor in
                    Diag.log("crash", "hang", ["duration_s": h.hangDuration.converted(to: .seconds).value,
                                               "build": h.metaData.applicationBuildVersion, "stack": CrashTrace.shared.metricKit(json: tree, max: CrashTrace.shared.MAX)], level: "error")
                }
            }
        }
    }
}
