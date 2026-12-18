import Foundation
import CoreLocation
import CoreMotion
import Observation
import Shared

/// Background GPS recording. Keeps working without reception (GPS needs no network) and
/// saves in-progress points to disk so a crash or force-quit doesn't lose the day.
@MainActor
@Observable
final class LocationRecorder: NSObject {
    private(set) var authorization: CLAuthorizationStatus = .notDetermined
    private(set) var isRecording = false
    private(set) var lastPoint: TrackPoint?
    private(set) var points: [TrackPoint] = []
    /// Live statistics for the current recording (refreshed every few fixes).
    private(set) var liveStats = SkiDayStats.empty
    /// What the skier is doing now (see LiveActivityDetector); nil until there's enough data ("Starting…").
    private(set) var liveState: ActivityKind?
    /// [liveState], or stopped while it isn't known (friends' map, the watch, the Lock Screen).
    var currentActivity: ActivityKind { liveState ?? .stopped }
    /// The ski area map, for matching a climb to a lift line.
    @ObservationIgnored var currentMap: () -> ResortMap? = { nil }
    /// Today's skiing / lift stretches (track on the map) and runs (the drawer's list), refreshed with the stats.
    private(set) var liveSegments: [ActivitySegment] = []
    private(set) var liveRuns: [RunSummary] = []
    /// This recording started from a made-up demo morning: never shared, never saved.
    private(set) var isDemo = false
    /// Barometric altitude, which iOS anchors with GPS (iPhone 12 and later); nil elsewhere, where GPS altitude stands.
    private(set) var altitude: Double?
    @ObservationIgnored private let altimeter = CMAltimeter()
    @ObservationIgnored private var altimeterOn = false

    var onLocation: ((TrackPoint) -> Void)?
    var onFinishDay: ((SkiDay) -> Void)?
    /// Recording started (false) or resumed from the checkpoint after the app was killed or relaunched (true).
    var onStart: ((_ resumed: Bool) -> Void)?
    /// Recording stopped, whether or not the day was long enough to keep.
    var onStop: (() -> Void)?

    @ObservationIgnored private let manager = CLLocationManager()
    @ObservationIgnored private var lastStatsUpdate = Date.distantPast
    @ObservationIgnored private var lastCheckpoint = Date.distantPast
    @ObservationIgnored private var analysing = false
    @ObservationIgnored private var writingCheckpoint = false
    /// Keeps a recording alive in the background, and lets iOS resume it after relaunching the app (iOS 17).
    @ObservationIgnored private var backgroundSession: CLBackgroundActivitySession?
    /// Restored from the checkpoint at launch; `resume()` picks it up.
    @ObservationIgnored private(set) var restoredFromCheckpoint = false

    private static var checkpointURL: URL {
        FileStore.directory("recording").appendingPathComponent("in-progress.json")
    }

    override init() {
        super.init()
        manager.delegate = self
        manager.activityType = .otherNavigation
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.distanceFilter = 3
        manager.pausesLocationUpdatesAutomatically = false
        authorization = manager.authorizationStatus
        // A recording interrupted by the app being killed (or relaunched by iOS): the same day goes on.
        if let saved = FileStore.read(Self.checkpointURL, { try PistioJson.shared.decodePoints(s: $0) }), !saved.isEmpty {
            points = saved
            lastPoint = saved.last
            isRecording = true
            restoredFromCheckpoint = true
        }
    }

    /// Picks up the recording restored from the checkpoint: GPS straight away (the app may have been relaunched
    /// in the background, where no view appears to start it), then the day's stats and state from the saved track.
    func resume() {
        guard isRecording, restoredFromCheckpoint else { return }
        restoredFromCheckpoint = false
        beginBackgroundUpdates()
        manager.startUpdatingLocation()
        startAltimeter()
        onStart?(true)
        analyse(force: true)
    }

    func requestAuthorization() {
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
    }

    /// Location for the map, without recording.
    func startMonitoring() {
        if isRecording { beginBackgroundUpdates(); startAltimeter() }
        manager.startUpdatingLocation()
    }

    private func startAltimeter() {
        guard !altimeterOn, CMAltimeter.isAbsoluteAltitudeAvailable() else { return }
        altimeterOn = true
        altimeter.startAbsoluteAltitudeUpdates(to: .main) { [weak self] data, _ in
            if let d = data, d.accuracy < 30 { self?.altitude = d.altitude }
        }
    }

    private func stopAltimeter() {
        guard altimeterOn else { return }
        altimeter.stopAbsoluteAltitudeUpdates()
        altimeterOn = false
        altitude = nil
    }

    func startRecording() {
        // "Always" lets iOS relaunch us; when-in-use plus the background indicator also works.
        if manager.authorizationStatus == .authorizedWhenInUse { manager.requestAlwaysAuthorization() }
        points = []
        liveStats = .empty
        liveSegments = []
        liveRuns = []
        setState(nil)
        isDemo = false
        isRecording = true
        restoredFromCheckpoint = false
        beginBackgroundUpdates()
        manager.startUpdatingLocation()
        startAltimeter()
        onStart?(false)
    }

    /// Developer demo: pretend the morning so far was [demo] (see DemoDay).
    func loadDemo(_ demo: [TrackPoint]) {
        guard isRecording, demo.count > 10 else { return }
        isDemo = true
        points = demo
        let analysis = PistioCore.shared.analyse(points: points)
        liveStats = analysis.stats
        setState(analysis.state)
        liveSegments = analysis.segments
        liveRuns = analysis.runs
    }

    func stopRecording() {
        isRecording = false
        stopAltimeter()
        manager.allowsBackgroundLocationUpdates = false
        manager.showsBackgroundLocationIndicator = false
        backgroundSession?.invalidate()
        backgroundSession = nil
        setState(nil)
        FileStore.remove(Self.checkpointURL)
        let recorded = points
        points = []
        onStop?()
        guard recorded.count >= 20 else { return }
        onFinishDay?(PistioCore.shared.recordedDay(points: recorded))
    }

    /// Before starting updates: set after, a session started in the background isn't a background session.
    private func beginBackgroundUpdates() {
        manager.allowsBackgroundLocationUpdates = true
        manager.showsBackgroundLocationIndicator = true
        if backgroundSession == nil { backgroundSession = CLBackgroundActivitySession() }
    }

    /// Logs a change of the live state (never every fix, never a position).
    private func setState(_ new: ActivityKind?) {
        guard new != liveState else { return }
        let from = LiveActivityDetector.shared.label(kind: liveState)
        liveState = new
        if isRecording { Diag.log("activity", "state", ["from": from, "to": LiveActivityDetector.shared.label(kind: new)]) }
    }

    /// Stats, segments, runs and the live state, worked out off the main thread (a full day is thousands of fixes).
    /// The state is only taken from a recent track: a checkpoint minutes old says nothing about now ("Starting…").
    private func analyse(force: Bool = false) {
        guard isRecording, !analysing, force || points.count > 10 else { return }
        analysing = true
        lastStatsUpdate = Date()
        let snapshot = points
        let map = currentMap()
        let previous = liveState
        Task.detached(priority: .utility) { [weak self] in
            let analysis = PistioCore.shared.analyseLive(points: snapshot, map: map, previous: previous)
            await MainActor.run {
                guard let self else { return }
                self.analysing = false
                guard self.isRecording else { return }
                self.liveStats = analysis.stats
                self.liveSegments = analysis.segments
                self.liveRuns = analysis.runs
                let recent = snapshot.last.map { Date().epoch - $0.time < 180 } ?? false
                self.setState(recent ? analysis.state : nil)
            }
        }
    }

    fileprivate func ingest(_ locations: [CLLocation]) {
        for loc in locations {
            // Discard poor fixes; they ruin speeds and run detection.
            guard loc.horizontalAccuracy >= 0, loc.horizontalAccuracy <= 50 else { continue }
            let point = TrackPoint(time: loc.timestamp.epoch,
                                   coordinate: Coordinate(latitude: loc.coordinate.latitude, longitude: loc.coordinate.longitude),
                                   altitude: loc.verticalAccuracy >= 0 ? KotlinDouble(value: loc.altitude) : nil,
                                   horizontalAccuracy: KotlinDouble(value: loc.horizontalAccuracy),
                                   speed: loc.speed >= 0 ? KotlinDouble(value: loc.speed) : nil)
            lastPoint = point
            if isRecording {
                if let last = points.last, point.time <= last.time { continue }
                points.append(point)
            }
            onLocation?(point)
        }
        guard isRecording else { return }
        let now = Date()
        if now.timeIntervalSince(lastStatsUpdate) > 10 { analyse() }
        // A demo morning is never written down: after a restart it would pass for a real one.
        // Every 30 s, encoded and written off the main thread.
        if now.timeIntervalSince(lastCheckpoint) > 30, !isDemo, !writingCheckpoint {
            lastCheckpoint = now
            writingCheckpoint = true
            let snapshot = points
            let url = Self.checkpointURL
            Task.detached(priority: .utility) { [weak self] in
                FileStore.writeText(PistioJson.shared.encodePoints(list: snapshot), to: url)
                await MainActor.run {
                    guard let self else { return }
                    self.writingCheckpoint = false
                    // Finished meanwhile: the day is filed, don't leave a stale checkpoint behind.
                    if !self.isRecording { FileStore.remove(url) }
                }
            }
        }
    }

    fileprivate func updateAuthorization(_ status: CLAuthorizationStatus) {
        authorization = status
        if status == .authorizedWhenInUse || status == .authorizedAlways { manager.startUpdatingLocation() }
    }
}

extension LocationRecorder: CLLocationManagerDelegate {
    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        Task { @MainActor in self.ingest(locations) }
    }

    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        Task { @MainActor in self.updateAuthorization(status) }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        // Transient (e.g. kCLErrorLocationUnknown in a gondola); keep going.
    }
}
