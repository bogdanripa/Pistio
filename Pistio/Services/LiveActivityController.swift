import ActivityKit
import Foundation
import Shared
import UIKit

/// Starts, updates and ends the ski day's Live Activity (Lock Screen + Dynamic Island).
/// Updates only when what it shows changes: stats (every ~10 s), altitude in 10 m steps, the
/// slope or lift I'm on, or the next guidance instruction. Duration ticks on its own (`Text(timerInterval:)`).
@MainActor
final class LiveActivityController {
    private unowned let model: AppModel
    private var activity: Activity<SkiDayAttributes>?
    private var lastState: SkiDayAttributes.ContentState?
    private var lastSent = Date.distantPast
    /// Not heard from the app for this long: the Lock Screen says it isn't recording (iOS ended the app without a word).
    private static let staleAfter: TimeInterval = 15 * 60
    /// While nothing changes, tell it this often that the day still records.
    private static let renewEvery: TimeInterval = 4 * 60

    init(model: AppModel) {
        self.model = model
        StopSkiDayIntent.onStop = { [weak model] in
            guard let recorder = model?.recorder, recorder.isRecording else { return }
            recorder.stopRecording()
        }
        // A recording resumed after the app was killed may still have its activity. Without a recording, one is a leftover.
        let left = Activity<SkiDayAttributes>.activities
        if model.recorder.isRecording {
            activity = left.first { $0.activityState == .active || $0.activityState == .stale }
        } else if !left.isEmpty {
            Task { for a in Activity<SkiDayAttributes>.activities where a.id != self.activity?.id { await a.end(nil, dismissalPolicy: .immediate) } }
        }
    }

    func start() {
        if activity != nil { refresh(); return }
        guard ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        let sp = model.speech
        let now = Date()
        let attributes = SkiDayAttributes(
            dayTitle: dayTitle(now, sp),
            resortName: model.map?.name,
            startedAt: model.recorder.points.first.map { Date(timeIntervalSince1970: $0.time) } ?? now,
            labels: .init(altitude: sp.texts.altitudeTitle, duration: sp.texts.duration,
                          distance: sp.texts.distance, runs: sp.texts.runs,
                          top: sp.texts.highestPoint, finish: "STOP", notRecording: sp.texts.notRecordingTap))
        let state = currentState()
        activity = try? Activity.request(attributes: attributes, content: Self.content(state))
        lastState = state
        lastSent = now
    }

    /// Call on every fix; cheap when nothing visible changed.
    func refresh() {
        guard let activity else {
            // iOS starts one only for an app on screen: a day that went on in the background gets its own once opened.
            if model.recorder.isRecording, UIApplication.shared.applicationState == .active { start() }
            return
        }
        let state = currentState()
        guard state != lastState || Date().timeIntervalSince(lastSent) > Self.renewEvery else { return }
        lastState = state
        lastSent = Date()
        Task { await activity.update(Self.content(state)) }
    }

    /// iOS ends the app while a day records: the Lock Screen says so instead of counting on. It stays there, so one tap
    /// opens Pistio and the day goes on. The process is gone once this returns, so it waits for the update.
    func appWillTerminate() {
        guard model.recorder.isRecording, activity != nil else { return }
        var state = currentState()
        state.activity = SkiDayAttributes.ContentState.ended
        state.activityLabel = model.speech.texts.notRecordingTap
        state.liftKind = nil
        state.guidance = nil
        let final = state, demo = model.recorder.isDemo
        let done = DispatchSemaphore(value: 0)
        Task.detached {
            for a in Activity<SkiDayAttributes>.activities {
                // A demo morning isn't kept: nothing to go on with.
                if demo { await a.end(nil, dismissalPolicy: .immediate) } else { await a.update(.init(state: final, staleDate: nil)) }
            }
            done.signal()
        }
        _ = done.wait(timeout: .now() + 1.5)
    }

    private static func content(_ state: SkiDayAttributes.ContentState) -> ActivityContent<SkiDayAttributes.ContentState> {
        .init(state: state, staleDate: Date().addingTimeInterval(staleAfter))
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
        // The same state as the drawer and the watch (LiveStatus): a pause shows as paused, not "Stopped".
        let mode = r.liveMode
        return .init(
            // The barometer-smoothed altitude when there is one; never a bogus 0 m (mock or no-altitude fixes).
            altitude: (r.altitude ?? r.lastPoint?.altitude?.doubleValue).flatMap { abs($0) >= 0.5 ? Int(($0 / 10).rounded()) * 10 : nil },
            // Ski distance (runs only), the same value as the drawer's "Skied": never lifts or walks.
            distanceKm: (s.downhillDistance / 100).rounded() / 10,
            verticalM: Int(s.verticalDescent.rounded()),
            runs: Int(s.runs),
            topSpeedKmh: Int((s.topSpeed * 3.6).rounded()),
            activity: mode.key,
            activityLabel: LiveStatus.shared.label(mode: mode, sp: sp),
            place: place,
            // Changes only with the lift you're on, so it adds no updates of its own.
            liftKind: LiveStatus.shared.liftKind(activity: r.liveState, pause: r.pauseReason, map: model.map,
                                                 at: r.lastPoint?.coordinate)?.key,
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
        return sp.texts.day(n: n) + " · \(season)/\(String(format: "%02d", (season + 1) % 100))"
    }
}
