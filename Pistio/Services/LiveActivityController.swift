import ActivityKit
import Foundation
import Shared

/// Starts, updates and ends the ski day's Live Activity (Lock Screen + Dynamic Island).
/// Updates only when what it shows changes: stats (every ~10 s), altitude in 10 m steps, the
/// slope or lift I'm on, or the next guidance instruction. Duration ticks on its own (`Text(timerInterval:)`).
@MainActor
final class LiveActivityController {
    private unowned let model: AppModel
    private var activity: Activity<SkiDayAttributes>?
    private var lastState: SkiDayAttributes.ContentState?

    init(model: AppModel) {
        self.model = model
        StopSkiDayIntent.onStop = { [weak model] in
            guard let recorder = model?.recorder, recorder.isRecording else { return }
            recorder.stopRecording()
        }
        // A recording resumed after the app was killed may still have its activity.
        activity = Activity<SkiDayAttributes>.activities.first
    }

    func start() {
        guard ActivityAuthorizationInfo().areActivitiesEnabled, activity == nil else { return }
        let sp = model.speech
        let now = Date()
        let attributes = SkiDayAttributes(
            dayTitle: dayTitle(now, sp),
            resortName: model.map?.name,
            startedAt: model.recorder.points.first.map { Date(timeIntervalSince1970: $0.time) } ?? now,
            labels: .init(altitude: sp.t(en: "Altitude", ro: "Altitudine"), duration: sp.t(en: "Duration", ro: "Durată"),
                          distance: sp.t(en: "Distance", ro: "Distanță"), runs: sp.t(en: "Runs", ro: "Coborâri"),
                          top: sp.t(en: "Top", ro: "Maxim"), finish: "STOP"))
        let state = currentState()
        activity = try? Activity.request(attributes: attributes, content: .init(state: state, staleDate: nil))
        lastState = state
    }

    /// Call on every fix; cheap when nothing visible changed.
    func refresh() {
        guard let activity else { return }
        let state = currentState()
        guard state != lastState else { return }
        lastState = state
        Task { await activity.update(.init(state: state, staleDate: nil)) }
    }

    func end() {
        guard let activity else { return }
        let final = currentState()
        self.activity = nil
        lastState = nil
        Task { await activity.end(.init(state: final, staleDate: nil), dismissalPolicy: .immediate) }
    }

    private func currentState() -> SkiDayAttributes.ContentState {
        let r = model.recorder
        let sp = model.speech
        let s = r.liveStats
        let place = r.lastPoint.flatMap { p in model.map?.nearestWay(to: p.coordinate, maxDistance: 40) }.map { sp.shortName(way: $0) }
        let activity: String
        switch r.currentActivity {
        case .skiing: activity = "skiing"
        case .lift: activity = "lift"
        default: activity = "stopped"
        }
        return .init(
            altitude: r.lastPoint?.altitude.map { Int(($0.doubleValue / 10).rounded()) * 10 },
            // Ski distance (runs only), the same value as the drawer's "Skied": never lifts or walks.
            distanceKm: (s.downhillDistance / 100).rounded() / 10,
            verticalM: Int(s.verticalDescent.rounded()),
            runs: Int(s.runs),
            topSpeedKmh: Int((s.topSpeed * 3.6).rounded()),
            activity: activity,
            activityLabel: activity == "skiing" ? sp.t(en: "Skiing", ro: "Schiezi")
                : activity == "lift" ? sp.t(en: "On a lift", ro: "Pe instalație")
                : r.liveState == nil ? sp.t(en: "Recording", ro: "Înregistrez") : sp.t(en: "Stopped", ro: "Oprit"),
            place: place,
            guidance: model.navigator.route != nil ? model.navigator.lastSpoken?.text : nil)
    }

    /// "Day 14 · 2026/27": this season's day count, seasons starting in July.
    private func dayTitle(_ now: Date, _ sp: Speech) -> String {
        let cal = Calendar.current
        func seasonStart(_ d: Date) -> Int {
            let y = cal.component(.year, from: d)
            return cal.component(.month, from: d) >= 7 ? y : y - 1
        }
        let season = seasonStart(now)
        let n = model.logbook.days.filter { seasonStart(Date(timeIntervalSince1970: $0.start)) == season }.count + 1
        return sp.t(en: "Day \(n)", ro: "Ziua \(n)") + " · \(season)/\(String(format: "%02d", (season + 1) % 100))"
    }
}
