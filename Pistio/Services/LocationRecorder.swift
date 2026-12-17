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
    private(set) var currentActivity: ActivityKind = .stopped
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
    /// Recording started (or resumed after the app was killed).
    var onStart: (() -> Void)?
    /// Recording stopped, whether or not the day was long enough to keep.
    var onStop: (() -> Void)?

    @ObservationIgnored private let manager = CLLocationManager()
    @ObservationIgnored private var lastStatsUpdate = Date.distantPast
    @ObservationIgnored private var lastCheckpoint = Date.distantPast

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
        // Resume a recording interrupted by the app being killed.
        if let saved = FileStore.read(Self.checkpointURL, { try PistioJson.shared.decodePoints(s: $0) }), !saved.isEmpty {
            points = saved
            isRecording = true
        }
    }

    func requestAuthorization() {
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
    }

    /// Location for the map, without recording.
    func startMonitoring() {
        manager.startUpdatingLocation()
        if isRecording { beginBackgroundUpdates(); startAltimeter(); onStart?() }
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
        isDemo = false
        isRecording = true
        beginBackgroundUpdates()
        manager.startUpdatingLocation()
        startAltimeter()
        onStart?()
    }

    /// Developer demo: pretend the morning so far was [demo] (see DemoDay).
    func loadDemo(_ demo: [TrackPoint]) {
        guard isRecording, demo.count > 10 else { return }
        isDemo = true
        points = demo
        let analysis = PistioCore.shared.analyse(points: points)
        liveStats = analysis.stats
        currentActivity = analysis.activity
        liveSegments = analysis.segments
        liveRuns = analysis.runs
    }

    func stopRecording() {
        isRecording = false
        stopAltimeter()
        manager.allowsBackgroundLocationUpdates = false
        manager.showsBackgroundLocationIndicator = false
        FileStore.remove(Self.checkpointURL)
        let recorded = points
        points = []
        onStop?()
        guard recorded.count >= 20 else { return }
        onFinishDay?(PistioCore.shared.recordedDay(points: recorded))
    }

    private func beginBackgroundUpdates() {
        manager.allowsBackgroundLocationUpdates = true
        manager.showsBackgroundLocationIndicator = true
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
        if now.timeIntervalSince(lastStatsUpdate) > 10, points.count > 10 {
            lastStatsUpdate = now
            let analysis = PistioCore.shared.analyse(points: points)
            liveStats = analysis.stats
            currentActivity = analysis.activity
            liveSegments = analysis.segments
            liveRuns = analysis.runs
        }
        // A demo morning is never written down: after a restart it would pass for a real one.
        if now.timeIntervalSince(lastCheckpoint) > 60, !isDemo {
            lastCheckpoint = now
            FileStore.writeText(PistioJson.shared.encodePoints(list: points), to: Self.checkpointURL)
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
