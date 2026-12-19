import Foundation
import Observation
import UserNotifications
import Shared

/// "Skiing is better with friends": the add-friends card on Ski, the empty Friends list, the prompt after a
/// finished day, and one gentle local notification. The rules are the shared `FriendNudge` policy; this keeps
/// its state on the phone, schedules the notification and logs impressions, taps and dismissals (no names).
@MainActor
@Observable
final class FriendNudgeController {
    private unowned let model: AppModel
    @ObservationIgnored private let policy = FriendNudge()
    private(set) var state: FriendNudgeState
    /// Shows "Who did you ski with today?" once a day has been saved.
    var afterDay = false

    static let notificationId = "pistio.friendNudge"
    static let category = "pistio.friends"
    private static let key = "friendNudge"

    init(model: AppModel) {
        self.model = model
        state = FriendNudgeState.companion.decode(s: UserDefaults.standard.string(forKey: Self.key))
    }

    /// Debug builds only: launch with `-forceFriendNudge YES` to see the card and empty state whatever the friends, for screenshots.
    var forced: Bool {
        #if DEBUG
        UserDefaults.standard.bool(forKey: "forceFriendNudge")
        #else
        false
        #endif
    }

    /// Guests and the store reviewer have demo friends: no nudges for them.
    private var demo: Bool { model.isGuest || (model.account.account?.id.hasPrefix("review:") ?? false) }
    private var friendCount: Int { forced ? 0 : model.social.graph.friends.count }
    private var recording: Bool { model.recorder.isRecording }

    func shows(_ place: FriendNudgePlace) -> Bool {
        if forced { return !recording }
        return policy.showCard(state: state, place: place, friendCount: Int32(friendCount), recording: recording, demo: demo, now: Date().epoch)
    }

    func copy(_ place: FriendNudgePlace) -> FriendNudgeCopy {
        place == .afterDay ? policy.afterDayCopy(sp: model.speech) : policy.cardCopy(friendCount: Int32(friendCount), sp: model.speech)
    }

    func shown(_ place: FriendNudgePlace) {
        save(policy.shown(state: state, place: place, now: Date().epoch))
        Diag.log("friend_nudge", "impression", ["place": place.key, "friends": friendCount])
    }

    func tapped(_ action: String, _ place: FriendNudgePlace) {
        Diag.log("friend_nudge", "tap", ["place": place.key, "action": action, "friends": friendCount])
    }

    func dismissed(_ place: FriendNudgePlace) {
        save(policy.dismissed(state: state, now: Date().epoch))
        Diag.log("friend_nudge", "dismiss", ["place": place.key, "dismissals": Int(state.dismissals)])
    }

    /// A day was saved: maybe "Who did you ski with today?", once the finish has settled.
    func dayFinished() {
        refresh()
        guard shows(.afterDay) else { return }
        Task {
            try? await Task.sleep(for: .seconds(1.5))
            if !recording { afterDay = true }
        }
    }

    /// Launch, foreground, background, a day started or ended, friends changed: bring the state up to date
    /// and (re)schedule or cancel the notification.
    func refresh() {
        save(policy.update(state: state, friendCount: Int32(friendCount), now: Date().epoch))
        reschedule()
    }

    private func reschedule() {
        let center = UNUserNotificationCenter.current()
        let next = forced ? nil : policy.nextNotification(state: state, friendCount: Int32(friendCount), recording: recording, demo: demo, now: Date().epoch)?.doubleValue
        guard let at = next else {
            if state.pendingAt != nil {
                center.removePendingNotificationRequests(withIdentifiers: [Self.notificationId])
                save(policy.scheduled(state: state, at: nil))
                Diag.log("friend_nudge", "notification_cancelled", ["recording": recording])
            }
            return
        }
        if let pending = state.pendingAt?.doubleValue, abs(pending - at) < 60 { return }
        let n = Int(state.notifications)
        let words = policy.notificationCopy(n: Int32(n), sp: model.speech)
        center.getNotificationSettings { settings in
            Task { @MainActor in
                switch settings.authorizationStatus {
                case .authorized, .provisional, .ephemeral: self.schedule(at, words)
                case .notDetermined:
                    // No prompt here: a provisional ("deliver quietly") permission lands it in Notification Center,
                    // where the skier can keep or turn off Pistio's notifications. The real prompt stays in More > Reminders.
                    let ok = (try? await center.requestAuthorization(options: [.provisional, .alert, .sound])) ?? false
                    if ok { self.schedule(at, words) }
                default: break
                }
            }
        }
    }

    private func schedule(_ at: Double, _ words: FriendNudgeCopy) {
        let content = UNMutableNotificationContent()
        content.title = words.title
        content.body = words.text
        content.sound = .default
        content.categoryIdentifier = Self.category
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: max(60, at - Date().epoch), repeats: false)
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: Self.notificationId, content: content, trigger: trigger))
        save(policy.scheduled(state: state, at: KotlinDouble(value: at)))
        Diag.log("friend_nudge", "notification_scheduled", ["inHours": Int((at - Date().epoch) / 3600), "n": Int(state.notifications) + 1])
    }

    /// The notification was tapped: straight to Friends, where the empty state has the buttons.
    func opened() {
        Diag.log("friend_nudge", "notification_open", ["friends": friendCount])
        model.selectedTab = .friends
    }

    private func save(_ s: FriendNudgeState) {
        guard s != state else { return }
        state = s
        UserDefaults.standard.set(s.encode(), forKey: Self.key)
    }
}

extension FriendNudgePlace {
    /// For the diagnostic log.
    var key: String { name.lowercased() }
}
