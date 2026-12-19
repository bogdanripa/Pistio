import ActivityKit
import AppIntents
import Foundation

/// The ski day on the Lock Screen and in the Dynamic Island while recording.
/// Compiled into the app and the widget extension (no Kotlin types here: the extension doesn't link Shared).
struct SkiDayAttributes: ActivityAttributes {
    /// "Day 14 · 2026/27"
    var dayTitle: String
    var resortName: String?
    var startedAt: Date
    /// Localised labels, fixed for the day.
    var labels: Labels

    struct Labels: Codable, Hashable {
        var altitude = "Altitude"
        var duration = "Duration"
        var distance = "Distance"
        var runs = "Runs"
        var top = "Top"
        var finish = "STOP"
    }

    struct ContentState: Codable, Hashable {
        var altitude: Int?
        /// Ski distance in km (SkiDayStats.downhillDistance: runs only, like the drawer's "Skied").
        var distanceKm: Double
        var verticalM: Int
        var runs: Int
        var topSpeedKmh: Int
        /// "starting", "skiing", "lift", "stopped" or "paused" (LiveMode.key in Shared).
        var activity: String
        /// Localised activity label ("Skiing", "Pe instalație").
        var activityLabel: String
        /// The slope or lift I'm on ("Red 53", "Fortini").
        var place: String?
        /// On a lift that's on the map: its kind ("gondola", "chair", "cable_car", "drag", "generic"; LiftKind.key in
        /// Shared), for its icon (asset `lift_<kind>`). Nil off a lift; an unknown kind shows the generic lift.
        var liftKind: String? = nil
        /// While guiding: the next instruction ("Keep left, then take the Fortini chair").
        var guidance: String?
    }
}

/// The STOP button on the Lock Screen. Runs in the app's process; the app sets `onStop` at launch.
struct StopSkiDayIntent: LiveActivityIntent {
    static var title: LocalizedStringResource = "Finish ski day"
    static var openAppWhenRun = false

    @MainActor static var onStop: (() -> Void)?

    func perform() async throws -> some IntentResult {
        await MainActor.run { Self.onStop?() }
        return .result()
    }
}
