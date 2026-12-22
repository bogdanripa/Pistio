import SwiftUI
import MetricKit
import Shared

/// Product analytics on top of Diag (same batches, same ids, no positions): which screens people open and for how
/// long, the controls they use, one summary per visit, and crash/hang reports from MetricKit.
@MainActor
enum Analytics {
    private static var current: String?
    private static var sessionStart = Date()
    private static var screens = 0

    static func opened(_ name: String) {
        Diag.log("ui", "screen", ["name": name, "from": current ?? ""])
        current = name
        screens += 1
    }

    static func closed(_ name: String, after seconds: TimeInterval) {
        Diag.log("ui", "screen_close", ["name": name, "duration_s": Int(seconds)])
    }

    static func tap(_ control: String, _ data: [String: Any?] = [:]) {
        var d = data
        d["control"] = control
        Diag.log("ui", "tap", d)
    }

    static func foreground() { sessionStart = Date(); screens = 0 }

    static func background() {
        Diag.log("ui", "session", ["duration_s": Int(Date().timeIntervalSince(sessionStart)), "screens": screens, "last": current ?? ""])
    }
}

private struct Tracked: ViewModifier {
    let name: String
    @State private var since: Date?

    func body(content: Content) -> some View {
        content
            .onAppear { since = Date(); Analytics.opened(name) }
            .onDisappear { if let s = since { Analytics.closed(name, after: Date().timeIntervalSince(s)) }; since = nil }
    }
}

extension View {
    /// Logs this screen's open (with the one before it) and close (with how long it was on screen).
    func tracked(_ name: String) -> some View { modifier(Tracked(name: name)) }
}

/// Crash and hang reports iOS collects (delivered at most daily, on a later launch): the essentials go to Diag.
final class CrashReports: NSObject, MXMetricManagerSubscriber {
    static let shared = CrashReports()
    func start() { MXMetricManager.shared.add(self) }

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
