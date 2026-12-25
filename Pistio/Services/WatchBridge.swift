import Foundation
import WatchConnectivity
import Shared

/// Keeps the Apple Watch up to date and takes its requests. The phone does GPS, routing and speech;
/// the watch shows the next instruction, taps the wrist and sends dictated requests back.
@MainActor
final class WatchBridge: NSObject {
    private unowned let model: AppModel
    private var last = WatchSnapshot()
    private var lastSent = Date.distantPast

    init(model: AppModel) {
        self.model = model
        super.init()
        guard WCSession.isSupported() else { return }
        WCSession.default.delegate = self
        WCSession.default.activate()
    }

    /// Called on every GPS fix and state change; sends at most every 2 s, except new announcements.
    func push() {
        guard WCSession.isSupported(), WCSession.default.activationState == .activated,
              WCSession.default.isPaired, WCSession.default.isWatchAppInstalled else { return }
        let s = snapshot()
        guard s != last else { return }
        let urgent = s.announcementId != last.announcementId
        guard urgent || Date().timeIntervalSince(lastSent) > 2 else { return }
        last = s
        lastSent = Date()
        let payload = [WatchSnapshot.stateKey: s.json]
        // Context survives the watch app being closed; a live message arrives at once if it's open.
        try? WCSession.default.updateApplicationContext(payload)
        if urgent, WCSession.default.isReachable {
            WCSession.default.sendMessage(payload, replyHandler: nil)
        }
    }

    private func snapshot() -> WatchSnapshot {
        let nav = model.navigator
        let rec = model.recorder
        var s = WatchSnapshot()
        s.signedIn = model.account.account != nil
        s.resort = model.map?.name
        s.navigating = nav.isNavigating
        s.destination = nav.title
        s.nextShort = nav.next?.short_
        s.nextText = nav.next?.text
        s.nextTurn = nav.next?.turn.name
        // Rounded so the watch isn't woken for every metre.
        s.distanceToNext = nav.distanceToNext.map { ($0 / 10).rounded() * 10 }
        s.remainingSeconds = nav.route == nil ? nil : (nav.remainingSeconds / 30).rounded() * 30
        s.offRoute = nav.state == .offRoute
        s.rerouting = nav.rerouting
        s.upcoming = nav.upcoming
        s.recording = rec.isRecording
        s.paused = rec.isPaused
        s.activity = rec.currentActivity.name
        s.status = LiveStatus.shared.label(mode: rec.liveMode, sp: model.speech)
        s.lift = rec.isRecording ? LiveStatus.shared.liftKind(activity: rec.liveState, pause: rec.pauseReason, map: model.map,
                                                              at: rec.lastPoint?.coordinate)?.key : nil
        s.runs = Int(rec.liveStats.runs)
        s.verticalMetres = rec.liveStats.verticalDescent
        s.skiedMetres = (rec.liveStats.downhillDistance / 100).rounded() * 100
        s.topSpeed = rec.liveStats.topSpeed
        if let g = model.regroupIfReady?.summary {
            s.groupWaiting = true
            s.groupHere = g.members.filter { $0.status == .here }.count
            s.groupTotal = g.members.count
            s.groupTogetherIn = g.allTogetherIn.map { ($0.doubleValue / 30).rounded() * 30 }
            s.groupConcern = WatchGroup.shared.concern(summary: g, lang: model.speech.lang)
        }
        s.lastAnnouncement = nav.lastSpoken?.text
        s.arrived = nav.lastSpoken?.kind == .arrive
        s.announcementId = nav.spokenId
        s.lang = model.speech.lang.tag
        if let f = model.rideSharesIfReady?.following {
            s.following = f.ended ? RideShares.shared.endedLine(s: f, sp: model.speech) : RideShares.shared.followingLine(s: f, sp: model.speech)
        }
        return s
    }

    fileprivate func received(_ message: [String: Any]) {
        if let text = message[WatchSnapshot.voiceKey] as? String {
            Diag.log("watch", "voice")
            model.navigator.handleVoice(text)
        }
        if let raw = message[WatchSnapshot.actionKey] as? String, let action = WatchAction(rawValue: raw) {
            Diag.log("watch", "action", ["action": UsageTrail.companion.snake(s: raw)])
            switch action {
            case .stopNavigation: model.navigator.stop()
            case .startRecording: if !model.recorder.isRecording { model.recorder.startRecording() }
            case .stopRecording: if model.recorder.isRecording { model.recorder.stopRecording() }
            case .pauseRecording: model.recorder.pause()
            case .resumeRecording: model.recorder.resumeRecording()
            case .repeatInstruction: model.navigator.handleVoice("repeat")
            case .groupStart: model.navigator.handleVoice("where is everyone")
            case .groupStop: model.regroup.stop()
            }
        }
        push()
    }
}

extension WatchBridge: WCSessionDelegate {
    nonisolated func session(_ session: WCSession, activationDidCompleteWith state: WCSessionActivationState, error: Error?) {
        Task { @MainActor in self.push() }
    }

    nonisolated func sessionDidBecomeInactive(_ session: WCSession) {}

    nonisolated func sessionDidDeactivate(_ session: WCSession) {
        // Switched to another watch.
        session.activate()
    }

    /// Requests queued by the watch while the iPhone app wasn't reachable.
    nonisolated func session(_ session: WCSession, didReceiveUserInfo userInfo: [String: Any]) {
        let copy = userInfo.compactMapValues { $0 as? String }
        Task { @MainActor in self.received(copy) }
    }

    nonisolated func session(_ session: WCSession, didReceiveMessage message: [String: Any]) {
        let copy = message.compactMapValues { $0 as? String }
        Task { @MainActor in self.received(copy) }
    }

    nonisolated func session(_ session: WCSession, didReceiveMessage message: [String: Any],
                             replyHandler: @escaping ([String: Any]) -> Void) {
        let copy = message.compactMapValues { $0 as? String }
        replyHandler([:])
        Task { @MainActor in self.received(copy) }
    }
}
