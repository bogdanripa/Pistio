import Foundation
import CoreLocation
import Observation
import PistioCore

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
    private(set) var liveStats = SkiDayStats()
    private(set) var currentActivity: ActivityKind = .stopped

    var onLocation: ((TrackPoint) -> Void)?
    var onFinishDay: ((SkiDay) -> Void)?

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
        if let saved: [TrackPoint] = FileStore.read(Self.checkpointURL), !saved.isEmpty {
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
        if isRecording { beginBackgroundUpdates() }
    }

    func startRecording() {
        // "Always" lets iOS relaunch us; when-in-use plus the background indicator also works.
        if manager.authorizationStatus == .authorizedWhenInUse { manager.requestAlwaysAuthorization() }
        points = []
        liveStats = SkiDayStats()
        isRecording = true
        beginBackgroundUpdates()
        manager.startUpdatingLocation()
    }

    func stopRecording() {
        isRecording = false
        manager.allowsBackgroundLocationUpdates = false
        manager.showsBackgroundLocationIndicator = false
        FileStore.remove(Self.checkpointURL)
        let recorded = points
        points = []
        guard recorded.count >= 20 else { return }
        onFinishDay?(SkiDay(source: .recorded, points: recorded))
    }

    private func beginBackgroundUpdates() {
        manager.allowsBackgroundLocationUpdates = true
        manager.showsBackgroundLocationIndicator = true
    }

    fileprivate func ingest(_ locations: [CLLocation]) {
        for loc in locations {
            // Discard poor fixes; they ruin speeds and run detection.
            guard loc.horizontalAccuracy >= 0, loc.horizontalAccuracy <= 50 else { continue }
            let point = TrackPoint(time: loc.timestamp,
                                   coordinate: Coordinate(latitude: loc.coordinate.latitude, longitude: loc.coordinate.longitude),
                                   altitude: loc.verticalAccuracy >= 0 ? loc.altitude : nil,
                                   horizontalAccuracy: loc.horizontalAccuracy,
                                   speed: loc.speed >= 0 ? loc.speed : nil)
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
            let segmenter = ActivitySegmenter()
            let segs = segmenter.segment(points)
            liveStats = StatsCalculator.compute(points: points, segments: segs, segmenter: segmenter)
            currentActivity = segs.last?.kind ?? .stopped
        }
        if now.timeIntervalSince(lastCheckpoint) > 60 {
            lastCheckpoint = now
            FileStore.write(points, to: Self.checkpointURL)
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
