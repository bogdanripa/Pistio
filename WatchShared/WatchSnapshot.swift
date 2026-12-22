import Foundation

/// Phone → watch state, compiled into both the iPhone and the Apple Watch app.
/// Mirrors the Kotlin `WatchState` (shared/…/watch/WatchLink.kt) field for field, so the
/// JSON is the same on Wear OS and watchOS.
struct WatchSnapshot: Codable, Equatable {
    var signedIn = false
    var resort: String?
    var navigating = false
    var destination: String?
    var nextShort: String?
    var nextText: String?
    /// "STRAIGHT", "KEEP_LEFT", "KEEP_RIGHT", "LEFT", "RIGHT".
    var nextTurn: String?
    var distanceToNext: Double?
    var remainingSeconds: Double?
    var offRoute = false
    /// Just replanned after a wrong turn: "Rerouting…" for a few seconds. Optional: older phones don't send it.
    var rerouting: Bool?
    /// What's left of the itinerary, current line first; passed lines are gone. Optional for older phones.
    var upcoming: [String]?
    var recording = false
    /// The recording is paused (by hand or after standing still).
    var paused = false
    /// "SKIING", "LIFT", "STOPPED".
    var activity: String?
    /// The phone's live status word, as on its Lock Screen ("Skiing", "Stopped", "Paused"); nil from older phones.
    var status: String?
    /// On a lift that's on the map: its kind ("gondola", "chair", "cable_car", "drag", "generic"), for its icon
    /// (asset `lift_<kind>`); nil off a lift and from older phones.
    var lift: String?
    var runs = 0
    var verticalMetres = 0.0
    /// Ski distance (SkiDayStats.downhillDistance), the phone's "Skied". Optional: an older phone doesn't send it.
    var skiedMetres: Double?
    var topSpeed = 0.0
    /// Waiting for the group.
    var groupWaiting = false
    var groupHere = 0
    var groupTotal = 0
    var groupTogetherIn: Double?
    var groupConcern: String?
    var lastAnnouncement: String?
    var announcementId: Int64 = 0
    /// Following a friend's shared ride: "Following Bogdan → Rifugio Graffer" (or its "ended" line).
    var following: String?
    /// The app's language ("en", "ro"), so the watch speaks it too; nil from older phones (then the watch's own).
    var lang: String?
    /// `lastAnnouncement` says the skier has arrived: the watch taps differently. Optional for older phones.
    var arrived: Bool?

    static let stateKey = "state"
    /// Watch → phone message keys.
    static let voiceKey = "voice"
    static let actionKey = "action"

    var json: String { (try? JSONEncoder().encode(self)).flatMap { String(data: $0, encoding: .utf8) } ?? "{}" }

    static func decode(_ s: String) -> WatchSnapshot? {
        s.data(using: .utf8).flatMap { try? JSONDecoder().decode(WatchSnapshot.self, from: $0) }
    }
}

enum WatchAction: String {
    case stopNavigation = "STOP_NAVIGATION"
    case startRecording = "START_RECORDING"
    case stopRecording = "STOP_RECORDING"
    case pauseRecording = "PAUSE_RECORDING"
    case resumeRecording = "RESUME_RECORDING"
    case repeatInstruction = "REPEAT"
    case groupStart = "GROUP_START"
    case groupStop = "GROUP_STOP"
}
