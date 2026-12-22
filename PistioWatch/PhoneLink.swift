import Foundation
import Observation
import WatchConnectivity
import WatchKit

@MainActor
@Observable
final class PhoneLink: NSObject {
    private(set) var state = WatchSnapshot()
    private(set) var reachable = false
    private(set) var sending = false
    @ObservationIgnored private var lastAnnouncement: Int64 = 0

    override init() {
        super.init()
        guard WCSession.isSupported() else { return }
        WCSession.default.delegate = self
        WCSession.default.activate()
    }

    func sendVoice(_ text: String) { send([WatchSnapshot.voiceKey: text]) }

    func send(_ action: WatchAction) { send([WatchSnapshot.actionKey: action.rawValue]) }

    private func send(_ message: [String: Any]) {
        let session = WCSession.default
        guard session.activationState == .activated else { return }
        if session.isReachable {
            sending = true
            session.sendMessage(message, replyHandler: { _ in
                Task { @MainActor in self.sending = false }
            }, errorHandler: { _ in
                Task { @MainActor in self.sending = false }
            })
        } else {
            // Delivered when the iPhone app next wakes.
            session.transferUserInfo(message)
        }
    }

    fileprivate func apply(_ payload: [String: Any]) {
        guard let json = payload[WatchSnapshot.stateKey] as? String, let s = WatchSnapshot.decode(json) else { return }
        state = s
        if s.announcementId < lastAnnouncement { lastAnnouncement = 0 } // iPhone app restarted
        if s.announcementId > lastAnnouncement, s.lastAnnouncement != nil {
            lastAnnouncement = s.announcementId
            Haptics.play(turn: s.nextTurn, arrived: s.arrived ?? (s.lastAnnouncement?.hasPrefix("You've arrived") == true))
        }
    }

    fileprivate func setReachable(_ r: Bool) { reachable = r }
}

extension PhoneLink: WCSessionDelegate {
    nonisolated func session(_ session: WCSession, activationDidCompleteWith state: WCSessionActivationState, error: Error?) {
        let context = session.receivedApplicationContext.compactMapValues { $0 as? String }
        let reachable = session.isReachable
        Task { @MainActor in
            self.apply(context)
            self.setReachable(reachable)
        }
    }

    nonisolated func sessionReachabilityDidChange(_ session: WCSession) {
        let r = session.isReachable
        Task { @MainActor in self.setReachable(r) }
    }

    nonisolated func session(_ session: WCSession, didReceiveApplicationContext context: [String: Any]) {
        let copy = context.compactMapValues { $0 as? String }
        Task { @MainActor in self.apply(copy) }
    }

    nonisolated func session(_ session: WCSession, didReceiveMessage message: [String: Any]) {
        let copy = message.compactMapValues { $0 as? String }
        Task { @MainActor in self.apply(copy) }
    }
}

/// Patterns you can tell apart without looking: two taps left, three right, one long for
/// straight on or a lift, a flourish on arrival. Matches the Wear OS app.
enum Haptics {
    @MainActor
    static func play(turn: String?, arrived: Bool) {
        let device = WKInterfaceDevice.current()
        if arrived { device.play(.success); return }
        let taps: Int
        switch turn {
        case "LEFT", "KEEP_LEFT": taps = 2
        case "RIGHT", "KEEP_RIGHT": taps = 3
        default: device.play(.directionUp); return
        }
        Task {
            for i in 0..<taps {
                if i > 0 { try? await Task.sleep(for: .milliseconds(220)) }
                device.play(.click)
            }
        }
    }
}
