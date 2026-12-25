import Foundation
import UserNotifications
import UIKit
import Shared

/// Friends: what to ask or tell the skier now, and the notifications about them.
extension AppModel {
    /// Pull to refresh on Friends: friends, groups and their live locations.
    func refreshFriends() async {
        await connectServer()
        friends.refresh(around: map)
    }

    /// "Daniel accepted your invite": a notification, since it happens on their phone.
    func announceNewFriends(_ fresh: [Shared.Friend]) {
        guard let first = fresh.first else { return }
        let content = UNMutableNotificationContent()
        let sp = speech
        content.title = sp.texts.aNewFriendOnPistio
        content.body = fresh.count == 1
            ? sp.texts.acceptedYourInviteYoullSee(name: first.name)
            : sp.texts.andMoreAcceptedYourInvites(name: first.name, fresh: fresh.count - 1)
        // Quiet while skiing: it lands silently in the list, no sound, no voice.
        content.sound = recorder.isRecording ? nil : .default
        content.interruptionLevel = recorder.isRecording ? .passive : .active
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "friend-\(first.id)", content: content, trigger: nil))
    }

    /// Friends who started skiing that the server couldn't push to me, shown together once (not mid-run).
    var friendDaysToShow: [FriendSkiing] {
        guard account.account != nil, social.welcome == nil, friendRequestToAsk == nil, acceptedToShow == nil else { return [] }
        return FriendDayStart.shared.toShow(requests: social.requests, seen: social.seenFriendDays, recording: recorder.isRecording,
                                            paused: recorder.isPaused, activity: recorder.liveState)
    }

    /// The incoming request to ask about now ("Bogdan wants to be your friend"), or nil: none, put off
    /// with "Later", or the skier is mid-run on a recording day (asked at the next stop instead).
    var friendRequestToAsk: FriendRequest? {
        guard account.account != nil, social.welcome == nil else { return nil }
        return FriendRequestPrompt.shared.next(requests: social.requests, putOff: social.putOff, recording: recorder.isRecording,
                                               paused: recorder.isPaused, activity: recorder.liveState)
    }

    /// "Sergiu accepted your friend request" to show now (after any request waiting for my answer; not mid-run).
    var acceptedToShow: FriendRequest? {
        guard account.account != nil, social.welcome == nil, friendRequestToAsk == nil else { return nil }
        return FriendRequestPrompt.shared.nextAccepted(requests: social.requests, recording: recorder.isRecording,
                                                       paused: recorder.isPaused, activity: recorder.liveState)
    }

    /// Asks once for notification permission, at a moment it makes sense (Friends tab with someone on it, sending a request or a message).
    func askForNotificationsIfNeeded() {
        #if DEBUG
        if UserDefaults.standard.bool(forKey: "fakeFriendRequests") { return }  // screenshots: no system prompt on top
        #endif
        UNUserNotificationCenter.current().getNotificationSettings { s in
            // "Deliver quietly" counts as not asked: the friends nudge takes it without a prompt, and with it messages and
            // the morning weather would only ever land in Notification Center.
            guard s.authorizationStatus == .notDetermined || s.authorizationStatus == .provisional else { return }
            UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { granted, _ in
                Task { @MainActor in
                    Diag.log("permission", "notifications_result", ["granted": granted, "from": "friends"])
                    if granted { UIApplication.shared.registerForRemoteNotifications() }
                }
            }
        }
    }

    /// On the app's icon and the Friends tab: messages I haven't seen and requests to answer (the server counts the same
    /// for its pushes).
    var waiting: Int { social.requests.incoming.count + messages.unreadTotal }

    /// No notifications left from chats I've read since, here or on another phone.
    func chatsRead(stillUnread: Set<String>) {
        let center = UNUserNotificationCenter.current()
        center.getDeliveredNotifications { list in
            let read = list.filter { n in
                let info = n.request.content.userInfo
                switch info["kind"] as? String {
                case "friend_message": return (info["fromId"] as? String).map { !stillUnread.contains("u:\($0)") } ?? false
                case "group_message": return (info["groupId"] as? String).map { !stillUnread.contains("g:\($0)") } ?? false
                default: return false
                }
            }
            if !read.isEmpty { center.removeDeliveredNotifications(withIdentifiers: read.map(\.request.identifier)) }
        }
    }

    /// A message's push ran the app: into the thread, and the server hears that this phone has it. False when signed out.
    func messageArrived(_ userInfo: [AnyHashable: Any]) async -> Bool {
        // Signed out without signal: the server may not have heard yet.
        guard account.account != nil, messages.received(userInfo) != nil else { return false }
        await messages.settle()
        return true
    }

    /// A tapped friend-request notification: straight to Friends (the prompt shows there).
    func openedFriendNotification(kind: String = "", userInfo: [AnyHashable: Any] = [:]) {
        // A message: into the thread, and the friend's sheet opens on the map with the conversation.
        guard account.account != nil else { return }
        if kind == "friend_message", let m = messages.received(userInfo) {
            selectedTab = .ski
            openFriendSheet = m.fromId
            Task { await connectServer() }
            return
        }
        // A message in a group: its chat.
        if kind == "group_message", let g = messages.received(userInfo)?.groupId {
            selectedTab = .friends
            openGroupChat = g
            Task { await connectServer() }
            return
        }
        // "Filip started skiing": the map, where he is. Requests and answers: Friends.
        selectedTab = kind == "friend_day" ? .ski : .friends
        social.putOff = []
        Task { await connectServer() }
    }
}
