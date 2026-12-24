import Foundation
import Observation
import CoreLocation
import UserNotifications
import UIKit
import Shared

/// App-wide state. Each service is itself @Observable so views can observe what they read.
@MainActor
@Observable
final class AppModel {
    /// The map is home; friends, the logbook and everything else are one tap away.
    enum Tab: Hashable { case ski, friends, logbook, events, more }

    var selectedTab: Tab = .ski
    /// The day just finished on the screen, for the Logbook to open; nil once it has.
    var finishedDay: String?
    @ObservationIgnored private var finishedByHand = false

    /// "Finish" on the live day: saved, then shown. (The watch, Siri and automatic finishes only save.)
    func finishByHand() {
        finishedByHand = true
        recorder.stopRecording()
        finishedByHand = false
    }
    /// "Show on map" from a friend's sheet: the Ski map frames this friend, then clears it.
    var showFriendOnMap: String?
    /// A tapped message notification: the Ski tab opens this friend's sheet (their conversation), then clears it.
    var openFriendSheet: String?
    /// A tapped group message: Friends opens this group's chat, then clears it.
    var openGroupChat: String?
    /// The chat on screen (`ChatKey`): its messages need no banner.
    @ObservationIgnored var visibleChat: String?
    /// The slope or lift whose details are open on the Ski tab.
    var selectedWay: MapWay?

    let settings = AppSettings()
    let recorder = LocationRecorder()
    let logbook = LogbookStore()
    /// Ski days backed up once a day, and brought back after sign-in.
    let backup: DayBackupStore
    /// The skier routes are planned for: level and colours from Settings, speed from the last recorded days (PersonalPace).
    var routingProfile: SkierProfile {
        let recent = logbook.days.sorted { $0.start > $1.start }.prefix(10).map(\.stats)
        return PaceBook.companion.profile(base: settings.profile, book: pace, days: Array(recent))
    }

    /// Your own pace per colour, walking and at lifts (Waze-style), learned from every recorded day.
    private(set) var pace: PaceBook = PaceBook.companion.decode(s: UserDefaults.standard.string(forKey: "paceBook"))

    func setPace(_ b: PaceBook) {
        pace = b
        UserDefaults.standard.set(b.encode(), forKey: "paceBook")
    }

    func resetPace() {
        // Keep the list of days already seen, so a reset doesn't relearn them all at once.
        setPace(PaceBook(slopes: [:], walk: PaceStat(factor: 1, runs: 0, seconds: 0), liftWaits: [:], learnedDays: pace.learnedDays))
        Diag.log("pace", "reset")
    }

    /// The median skier your pace is shown against: the server's weekly one, kept on the phone for offline.
    private(set) var paceReference = PaceReference.companion.decode(body: UserDefaults.standard.string(forKey: "paceReference"))
    @ObservationIgnored private var paceSyncing = false

    /// Sends my pace (when shared) and brings the median skier back: once a day, or when my pace or the switch changed.
    func syncPace() async {
        guard server.hasSession, Connectivity.shared.online, !paceSyncing else { return }
        paceSyncing = true
        defer { paceSyncing = false }
        let d = UserDefaults.standard
        let body = PaceSync.shared.body(book: pace, base: settings.profile, share: settings.sharePace)
        let sent = userId + body
        guard PaceSync.shared.due(body: sent, lastBody: d.string(forKey: "paceSync.body"), lastAt: d.double(forKey: "paceSync.at"), now: Date().epoch),
              let reply = await server.postPace(body), let ref = PaceReference.companion.parse(body: reply) else { return }
        d.set(sent, forKey: "paceSync.body")
        d.set(Date().epoch, forKey: "paceSync.at")
        d.set(reply, forKey: "paceReference")
        paceReference = ref
        Diag.log("pace", "reference", ["skiers": ref.skiers])
    }

    /// Learns your pace from a recorded day at the current map's ski area.
    func learnPace(_ day: SkiDay) {
        guard let map, day.resortId == nil || day.resortId == map.id else { return }
        let before = pace, base = settings.profile
        Task.detached(priority: .utility) { [weak self] in
            let after = before.learn(day: day, map: map, base: base)
            await MainActor.run {
                guard let self, after != before else { return }
                self.setPace(after)
                Diag.log("pace", "learned", ["day": day.id, "slopes": after.slopes.mapValues { "\(String(format: "%.2f", $0.factor)) x\($0.runs)" }.description,
                                            "walk": after.walk.factor, "liftWaits": after.liftWaits.mapValues { $0.count }.description])
            }
        }
    }

    /// Live lift waits from everyone at this ski area: area id, lift id → seconds, when fetched.
    /// Kept on the phone too, so routing keeps the usual waits and ride times with no signal on the mountain.
    @ObservationIgnored private var liveWaits: (area: String, body: String, at: Date)? = AppModel.cachedLiveWaits() {
        didSet { if let w = liveWaits { AppModel.cacheLiveWaits(w) } }
    }
    let resorts = ResortStore()
    let contributions = ContributionStore()
    /// The friends server: invites, friendships and live locations.
    let server = PistioServer()
    /// Weather, reports and webcams per ski area (asked when a panel or page opens, never polled).
    let weather: ConditionsStore
    /// What the resorts say is open.
    let boards: LiveBoardStore
    /// The Events tab: what's on, what I saved, and the country I live in.
    let events: EventsStore
    /// More > Notifications.
    let notificationSettings: NotificationSettings
    /// A resort page to show (Explore, the Conditions panel, a snow or season notification).
    var resortPage: ResortInfo?
    /// Explore (search any ski area), from the away card.
    var showExplore = false
    /// I'm at the open ski area (or a day is recording): only then the actions that need me there — START, "Take me
    /// to", directions, nearby toilets/food, waiting for the group, sending a report. Exploring from afar hides them.
    var onLocation: Bool {
        recorder.isRecording || (resorts.currentInfo != nil && !autoResort.away && !autoResort.browsing)
    }

    /// My own GPS puts me at the open ski area: only then can I report there or vote on others' reports. Stricter than
    /// `onLocation`, which stays true while a day records and I browse another resort.
    var canReport: Bool {
        guard let p = recorder.lastPoint else { return false }
        return PistioCore.shared.liveReportOnSite(map: map, at: p.coordinate, fixTime: p.time, now: Date().epoch)
    }

    /// Explore opens with its search field focused (the top bar's "Search ski areas", away from the slopes).
    var exploreSearch = false
    let friends: ServerFriendsService
    /// Uploads that wait for a connection (lift waits measured today): hourly, at Finish day, or at once when live.
    let uploads: UploadStore
    let newSlopes: NewSlopesStore
    /// One-tap messages with friends ("You OK?", "Wait for me"): sent through `uploads`, received by push.
    let messages: QuickMessageStore
    /// Guests (no Google account) get demo friends to try regrouping; signed-in users never do.
    var isGuest: Bool { account.account.map { $0.id.hasPrefix("guest-") || $0.id.hasPrefix("dev-") } ?? false }
    let importer: ImportCoordinator

    let account = AccountStore()
    let social: SocialStore
    let problems = ProblemStore()
    /// Where you ski is picked from where you are.
    @ObservationIgnored private var _autoResort: AutoResort?
    var autoResort: AutoResort { _autoResort! }
    /// "George is nearby".
    @ObservationIgnored private var _nearby: NearbyAnnouncer?
    var nearby: NearbyAnnouncer { _nearby! }
    /// Ski-day reminders ("Skiing at Campiglio? Start recording"); set up in init (needs `self`).
    @ObservationIgnored private var _presence: PresenceMonitor?
    var presence: PresenceMonitor { _presence! }
    /// The recording on the Lock Screen and in the Dynamic Island.
    @ObservationIgnored private var _liveActivity: LiveActivityController?
    var liveActivity: LiveActivityController { _liveActivity! }
    /// An invite opened before sign-in; handled once the Google account is known.
    @ObservationIgnored private var pendingInvite: String?
    /// Voice guidance and voice requests; set up in init (needs `self`).
    @ObservationIgnored private var _navigator: Navigator?
    var navigator: Navigator { _navigator! }
    /// A route between two places on the map, planned from afar.
    @ObservationIgnored private var _previews: Previews?
    var previews: Previews { _previews! }
    @ObservationIgnored private var _watch: WatchBridge?
    var watch: WatchBridge { _watch! }
    /// nil while AppModel is still being set up.
    var watchIfReady: WatchBridge? { _watch }
    /// Share a ride / follow a friend's (observable itself).
    @ObservationIgnored private var _rideShares: RideShareStore?
    var rideShares: RideShareStore { _rideShares! }
    var rideSharesIfReady: RideShareStore? { _rideShares }
    /// "Waiting for the group" (observable itself).
    @ObservationIgnored private var _regroup: RegroupController?
    var regroup: RegroupController { _regroup! }
    var regroupIfReady: RegroupController? { _regroup }
    /// "Skiing is better with friends": the card, the after-day prompt and the weekly-at-most notification.
    @ObservationIgnored private var _friendNudge: FriendNudgeController?
    var friendNudge: FriendNudgeController { _friendNudge! }
    var friendNudgeIfReady: FriendNudgeController? { _friendNudge }

    /// One model per app: Siri / Shortcuts intents reach it too.
    static let shared = AppModel()

    /// Author id for contributions and live location: the Google account.
    var userId: String { account.account?.userId ?? "device:\(settings.deviceID)" }

    private init() {
        importer = ImportCoordinator(logbook: logbook)
        // Before anything can finish a day: a background relaunch may file one without the UI ever starting.
        logbook.load()
        backup = DayBackupStore(server: server, logbook: logbook)
        weather = ConditionsStore(server: server)
        boards = LiveBoardStore(server: server)
        notificationSettings = NotificationSettings(server: server)
        let resorts = self.resorts
        events = EventsStore(server: server) { await resorts.keep($0) }
        friends = ServerFriendsService(server: server)
        uploads = UploadStore(server: server)
        newSlopes = NewSlopesStore(settings: settings, uploads: uploads)
        messages = QuickMessageStore(uploads: uploads, server: server)
        social = SocialStore(server: server)
        account.server = server
        let account = self.account
        backup.user = {
            account.account.flatMap { a in ["guest-", "dev-", "review:"].contains { a.id.hasPrefix($0) } ? nil : a.userId }
        }
        backup.recording = { [weak self] in self?.recorder.isRecording ?? false }
        // The server forgot this phone's session (expired, or revoked by an account change elsewhere).
        // Polls have stopped already (no token). The store reviewer has no Google or Apple account behind
        // the session, so they see the sign-in screen again; so does a phone signed out from another one, or
        // with Apple (no quiet way back), once no day is being recorded. Everyone else gets one quiet attempt to
        // open a new session with the token at hand (the next launch tries again).
        var retried = false
        server.onSessionLost = { [weak self] elsewhere in
            let review = account.account?.id.hasPrefix("review:") ?? false
            Diag.log("auth", "session_lost", ["review": review, "elsewhere": elsewhere], level: "warn")
            if review { account.signOut() } else if elsewhere || account.isApple {
                self?.server.needSignIn(elsewhere ? .elsewhere : .expired)
                Task { await self?.connectServer() }
            } else if !retried {
                retried = true
                Task { await self?.connectServer() }
            }
        }
        friends.isGuest = { account.account.map { $0.id.hasPrefix("guest-") || $0.id.hasPrefix("dev-") } ?? false }
        recorder.mapWantsLocation = { account.account != nil }
        _autoResort = AutoResort(resorts: resorts)
        recorder.mapAtSkiArea = { [weak self] in
            guard let self else { return true }
            return self.resorts.currentInfo != nil && !self.autoResort.away && !self.autoResort.browsing
        }
        _navigator = Navigator(model: self)
        _previews = Previews(model: self)
        _regroup = RegroupController(model: self)
        _rideShares = RideShareStore(model: self)
        _watch = WatchBridge(model: self)
        _presence = PresenceMonitor(model: self)
        #if DEBUG
        _presence?.debugArrival()
        #endif
        _friendNudge = FriendNudgeController(model: self)
        _liveActivity = LiveActivityController(model: self)
        _nearby = NearbyAnnouncer { [weak self] text in self?.navigator.announce(text, important: true) }
        recorder.onStop = { [weak self] in
            self?.liveActivity.end()
            self?.friendNudge.refresh()
        }
        recorder.onLocation = { [weak self] point in self?.handle(point) }
        recorder.onStateChange = { [weak self] in
            self?.watch.push()
            self?.liveActivity.refresh()
        }
        recorder.onFinishDay = { [weak self] day, track in
            self?.presence.clearNotifications()
            let byHand = self?.finishedByHand ?? false
            // The day is over: whatever waited for a connection goes now (or as soon as there is one).
            self?.uploads.finishDay()
            Task { await Diag.flush() }
            let map = self?.map
            if let map, self?.recorder.isDemo == false { self?.newSlopes.learn(day, on: map) }
            if let map, self?.recorder.isDemo == false { Task { await self?.contributions.drawAdded(day.points, on: map) } }
            // Measure the day's lift queues on the resort map off the main thread, then file it.
            Task.detached(priority: .utility) {
                let measured = PistioCore.shared.withLiftQueues(day: day, map: map)
                await MainActor.run {
                    // The recorder's copy goes only once the Logbook has the day on disk.
                    let filed = self?.logbook.add([measured]) ?? false
                    if filed { FileStore.remove(track) }
                    Diag.log("recording", "day_finished", ["filed": filed, "points": day.points.count, "runs": Int(day.stats.runs),
                        "queues": measured.liftQueues.count, "skiing": day.stats.skiingTime, "lift": day.stats.liftTime, "top": day.stats.topSpeed])
                    if self?.recorder.isDemo == false { self?.learnPace(measured) }
                    // The Logbook opens it (and asks about friends once it's closed). A day continued after a restart
                    // is filed under the first part's id.
                    if filed, byHand, let self, let saved = self.logbook.days.first(where: { $0.start <= measured.start + 1 && $0.end >= measured.end - 1 }) {
                        self.finishedDay = saved.id
                        self.selectedTab = .logbook
                    } else {
                        self?.friendNudge.dayFinished()
                    }
                    Task { await self?.backup.syncIfDue("finish") }
                }
            }
        }
        Diag.start(server: server, deviceId: settings.deviceID)
        Diag.area = { [weak self] in self?.map?.id }
        recorder.onStart = { [weak self] resumed in
            guard let self else { return }
            if resumed {
                // Relaunched mid-recording (a crash, or iOS ending and relaunching the app): the same day goes on.
                let gap = self.recorder.points.last.map { Date().epoch - $0.time }
                Diag.log("recording", "resume", ["points": self.recorder.points.count, "gap": gap.map { Int($0) }])
            } else {
                Diag.log("recording", "start")
                self.lastQueue = nil
                self.todayQueues = []
            }
            self.liveActivity.start()
            // Not chatty while skiing: no friend nudge goes off during a recording.
            self.friendNudge.refresh()
        }
        recorder.currentMap = { [weak self] in self?.map }
        autoResort.recording = { [weak self] in self?.recorder.isRecording ?? false }
        // Resume right away, not when the first view appears: a background relaunch may show none.
        recorder.resume()
        resorts.onChange = { [weak self] in self?.refreshMap() }
        resorts.inUse = { [weak self] in self?.onLocation ?? false }
        contributions.onChange = { [weak self] in self?.refreshMap() }
        // A map correction goes to the team, who check it before the map changes for everyone.
        contributions.onSubmit = { [weak self] c in
            let map = self?.map.flatMap { $0.id == c.resortId ? $0 : nil }
            if let r = ProblemReport.companion.correction(c: c, client: ProblemReport.client, map: map) { self?.problems.submit(r) }
        }
        problems.post = { [weak self] path, body in await self?.server.post(path: path, body: body) ?? 0 }
        // The name on this phone is the account's: someone else signing in starts with theirs (and confirms it).
        if let id = account.account?.id { settings.nameOwner = id }
        account.onSigningIn = { [weak self] a in
            guard let self else { return }
            if !SignOut.shared.keepsName(owner: self.settings.nameOwner, id: a.id) {
                self.settings.displayName = "Me"
                self.settings.nameConfirmed = false
            }
            self.settings.nameOwner = a.id
            self.serverName = nil
            if !self.settings.nameConfirmed, !a.id.hasPrefix("dev-") {
                self.checkingName = true
                Task { [weak self] in
                    try? await Task.sleep(for: .seconds(5))
                    self?.checkingName = false
                }
            }
        }
        account.onSignedOut = { [weak self] in
            self?.forgetPeople()
            // Friends' names and messages in Notification Center.
            UNUserNotificationCenter.current().removeAllDeliveredNotifications()
        }
        social.onNewFriends = { [weak self] in self?.announceNewFriends($0) }
        social.onChange = { [weak self] in self?.friendNudgeIfReady?.refresh() }
        social.onSocialReply = { [weak self] raw in self?.messages.merge(socialReply: raw) }
        messages.meId = { [weak self] in self?.userId ?? "" }
        messages.friendIds = { [weak self] in self?.social.linkedIds ?? [] }
        messages.groupIds = { [weak self] in Set(self?.social.activeGroups.map(\.id) ?? []) }
        messages.onRead = { [weak self] in self?.chatsRead(stillUnread: $0) }
        messages.onSend = { [weak self] in self?.askForNotificationsIfNeeded() }
        // Friends mode or group mode: what the map shows of who the server sent.
        friends.shows = { [weak self] f in
            SkiMode.shared.shows(id: f.id, isFriend: f.isFriend, group: self?.social.skiGroup)
        }
        social.onModeChange = { [weak self] in self?.friends.modeTick += 1 }
        friends.sharing = { [weak self] in self?.settings.shareLiveLocation ?? false }
        friends.recording = { [weak self] in self?.recorder.isRecording ?? false }
        friends.pausedAt = { [weak self] in
            guard let r = self?.recorder, r.isRecording, r.isPaused, !r.isDemo else { return nil }
            return r.lastPoint
        }
        friends.hasAudience = { [weak self] in
            guard let self else { return false }
            return LiveSharing.shared.hasAudience(graph: self.social.graph, meId: self.userId, now: Date().epoch)
        }
        friends.areaAt = { [weak self] c in self?.autoResort.areaAt(c) }
        friends.checkFriends = { [weak self] in await self?.social.sync(meName: nil) }
        // Before my day starts: where I am now, so friends already skiing here show up (no extra fixes asked).
        friends.here = { [weak self] in
            guard let self, !self.recorder.isRecording else { return nil }
            return self.autoResort.hereInArea(other: self.presence.lastFix).map { ($0.0, $0.1) }
        }
        friends.dayStart = { [weak self] in
            guard let r = self?.recorder, r.isRecording, !r.isDemo else { return nil }
            return r.points.first?.time
        }
        friends.afterPoll = { [weak self] in
            await self?.rideShares.poll()
        }
        friends.everyRound = { [weak self] in
            await self?.syncReports()
        }
        friends.heading = { [weak self] in self?.headingTo }
        friends.currentWay = { [weak self] in
            guard let self, let p = self.recorder.lastPoint else { return nil }
            return self.map?.nearestWay(to: p.coordinate, maxDistance: 40)?.displayName
        }
    }

    private func syncReports() async {
        guard let map = resorts.current else { return }
        await contributions.syncReports(map: map, currentUser: { self.userId }, server: server, foreground: friends.foreground)
    }

    /// Pull to refresh on Friends: friends, groups and their live locations.
    func refreshFriends() async {
        await connectServer()
        friends.refresh(around: map)
    }

    /// "Daniel accepted your invite": a notification, since it happens on their phone.
    private func announceNewFriends(_ fresh: [Shared.Friend]) {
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

    /// Makes sure this phone has a friends-server session (trading the Google ID token from sign-in
    /// or the silent restore at launch for one), then syncs friends and groups.
    func connectServer() async {
        guard let a = account.account, !isGuest else { await server.sendSignOuts(); return }
        // Never mid-day: the recording and the map go on without the server, and this is asked again after.
        if let why = server.signInNeeded, !server.hasSession, account.apple == nil || why == .elsewhere {
            if !recorder.isRecording { account.signInAgain(why, speech: speech) }
            return
        }
        let fresh = !server.hasSession
        if fresh {
            let name = settings.displayName == "Me" ? a.firstName : settings.displayName
            if account.isApple {
                guard let ap = account.apple,
                      await server.signInApple(identityToken: ap.identityToken, authorizationCode: ap.authorizationCode,
                                               fullName: ap.fullName ?? name) else { return }
            } else {
                guard let token = account.idToken else { return }
                guard await server.signIn(idToken: token, name: name) else { return }
            }
        }
        // Just signed in: this account's ski days come back (not waited for).
        if fresh {
            askedForPushToken = false
            Task { await backup.sync("sign_in") }
            Task { await syncPace() }
            // The open area's conditions were asked for before there was a session: ask now.
            if let info = resorts.currentInfo { Task { await weather.load(conditionsQuery(info)) } }
        }
        // An account that has a name already keeps it, and isn't asked for it again.
        if let known = server.takeKnownName(), !settings.nameConfirmed, DisplayName.shared.problem(raw: known) == nil {
            settings.displayName = known
            settings.nameConfirmed = true
            serverName = known
            Diag.log("onboarding", "name_from_server")
        }
        checkingName = false
        await server.sendSignOuts()
        problems.flush()
        await social.sync(meName: settings.displayName == "Me" ? nil : settings.displayName)
        // Friend requests reach this iPhone while Pistio is closed (when the server has an APNs key).
        if server.hasSession, !askedForPushToken {
            askedForPushToken = true
            UIApplication.shared.registerForRemoteNotifications()
        }
        await syncFriendDaysSetting()
        stays.refresh()
        await events.syncAccount()
    }

    /// "When friends start skiing" changed since the server last heard: tell it (one call, only after a change).
    func syncFriendDaysSetting() async {
        guard server.hasSession, !UserDefaults.standard.bool(forKey: "notifyFriendDaysSynced") else { return }
        if (try? await server.setNotificationPref("friendDays", settings.notifyFriendDays)) != nil {
            UserDefaults.standard.set(true, forKey: "notifyFriendDaysSynced")
        }
    }

    /// Friends who started skiing that the server couldn't push to me, shown together once (not mid-run).
    var friendDaysToShow: [FriendSkiing] {
        guard account.account != nil, social.welcome == nil, friendRequestToAsk == nil, acceptedToShow == nil else { return [] }
        return FriendDayStart.shared.toShow(requests: social.requests, seen: social.seenFriendDays, recording: recorder.isRecording,
                                            paused: recorder.isPaused, activity: recorder.liveState)
    }

    // MARK: Friend requests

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

    /// The app came to the front: requests put off with "Later" are asked about again, and fresh ones fetched.
    func cameToFront() {
        social.putOff = []
        Task { await connectServer() }
        Task { await update.check(server) }
        // Not on a run: the list is for before and after skiing.
        if !recorder.isRecording { Task { await events.load(); placeEvents() } }
        Task { await backup.syncIfDue("open") }
        Task { await syncPace() }
        // At a ski area: its conditions, once (fresh for 20 minutes; never polled).
        if let info = resorts.currentInfo, !autoResort.away, !autoResort.browsing {
            Task { await weather.load(conditionsQuery(info)) }
        }
    }

    /// Where to ask about [info]: with its map's top and base lift stations when that map is open.
    func conditionsQuery(_ info: ResortInfo) -> ConditionsAsk {
        if let m = resorts.current, m.id == info.id { return ConditionsAsk.companion.of(info: info, map: m) }
        return ConditionsAsk.companion.of(info: info)
    }

    /// "Open slope map" on a resort page: a read-only visit (no START), the camera on the area.
    func visit(_ info: ResortInfo) {
        resortPage = nil
        showExplore = false
        selectedTab = .ski
        autoResort.explore(info)
        frameArea = info.box
    }

    /// A fix from the last 15 minutes (the map's).
    var hasFreshFix: Bool { recorder.lastPoint.map { Date().epoch - $0.time < 15 * 60 } ?? false }

    /// I'm physically in the open ski area: a fresh fix inside it. Not how the area was opened (Explore, search,
    /// Logbook, a friend): only this shows START.
    var atShownArea: Bool {
        guard let info = resorts.currentInfo, let p = recorder.lastPoint, Date().epoch - p.time < 15 * 60 else { return false }
        return info.box.expanded(metres: ResortFinder.shared.MARGIN).contains(c: p.coordinate)
    }

    /// How far the open area is from where I was last seen (km, rounded); nil when unknown.
    var kmFromShownArea: Int? {
        guard let info = resorts.currentInfo, let me = lastKnownPlace else { return nil }
        if info.box.contains(c: me) { return 0 }
        return Int((me.distanceTo(other: info.box.center) / 1000).rounded())
    }

    /// Just signed in, and the server hasn't said yet whether the account has a name: the name step waits (5 s at most).
    private(set) var checkingName = false
    /// The name the account already had, once the server said so after signing in.
    private(set) var serverName: String?

    /// The name step's suggestion: "Bogdan R." from the sign-in name (nothing for an email or a handle).
    var suggestedName: String { DisplayName.shared.suggest(signInName: account.account?.name) }

    /// Onboarding's "Your name": cleaned, kept, sent to the server (PUT /api/me) so friends see it. A name that
    /// isn't one (empty, an email) keeps the current one.
    func confirmName(_ raw: String) {
        let clean = DisplayName.shared.clean(raw: raw)
        let ok = DisplayName.shared.problem(raw: clean) == nil
        let before = settings.displayName
        if ok { settings.displayName = clean }
        settings.nameConfirmed = true
        Diag.log("onboarding", "name_confirmed", ["edited": ok && clean != suggestedName, "valid": ok])
        if ok, clean != before { Task { try? await server.setName(clean) } }
    }

    /// Explore's location button: one fix, then the map frames me and the area.
    var fitMeAndArea: Date?
    func locateMe() {
        // Location is asked for here ("Find me", the map's button), never at launch.
        guard recorder.allowed else { recorder.askForLocation(then: { [weak self] in self?.locateMe() }); return }
        fitMeAndArea = Date()
        recorder.locateOnce()
    }

    /// The app went to the background: is any location service still on, and why. GPS may stay on only while a day
    /// records or during a lift-base burst (the status-bar arrow otherwise means a bug). Logged every time, so real
    /// phones can be checked; DEBUG builds also keep it for the UI tests.
    func logBackgroundState() {
        let recording = recorder.isRecording, burst = presence.bursting
        let updating = recorder.updating || burst
        let reason = recording ? "recording" : burst ? "lift_burst" : updating ? "BUG" : "none"
        Diag.log("location", "bg_state", ["updating": updating, "slc": false, "recording": recording, "burst": burst, "reason": reason],
                 level: reason == "BUG" ? "error" : "info")
        #if DEBUG
        UserDefaults.standard.set("updating=\(updating) recording=\(recording) burst=\(burst) reason=\(reason)", forKey: "lastBgState")
        #endif
    }

    /// Where I was last seen: the map's GPS, else the presence checks' last fix.
    var lastKnownPlace: Coordinate? { recorder.lastPoint?.coordinate ?? presence.lastKnown }
    /// When [lastKnownPlace] was taken (epoch s).
    var lastKnownPlaceAt: Double? { recorder.lastPoint?.time ?? presence.lastFix?.1 }

    /// Set to frame an area on the Ski map once (Explore's "Open slope map").
    var frameArea: BoundingBox?

    /// A newer build on this install's channel (asked on open only).
    let update = AppUpdate()

    @ObservationIgnored private var pushToken: String?
    /// registerForRemoteNotifications once per launch (iOS hands the token back; it rarely changes).
    @ObservationIgnored private var askedForPushToken = false

    /// The token the server has for this iPhone (kept: background launches don't ask APNs again).
    var serverPushToken: String? { UserDefaults.standard.string(forKey: "serverPushToken") }
    /// The ski area I'm staying at, for the 7 AM weather briefing.
    @ObservationIgnored private(set) lazy var stays = StayReporter(model: self)

    /// APNs gave this iPhone a token (UIApplicationDelegate): the server keeps it for my account.
    func pushTokenReceived(_ data: Data) {
        let token = data.map { String(format: "%02x", $0) }.joined()
        pushToken = token
        guard server.hasSession else { return }
        #if DEBUG
        let sandbox = true
        #else
        let sandbox = false
        #endif
        let server = self.server, lang = speech.lang.texts.en
        // Battery: sent once per token, account and language, not every time the app comes to the front.
        let key = "\(userId)|\(lang)|\(token)|\(AppUpdate.build)|\(TimeZone.current.identifier)"
        guard UserDefaults.standard.string(forKey: "pushTokenSent") != key else { return }
        Task {
            do {
                try await server.putPushToken(token, sandbox: sandbox, lang: lang)
                UserDefaults.standard.set(key, forKey: "pushTokenSent")
                UserDefaults.standard.set(token, forKey: "serverPushToken")
                Diag.log("push", "registered")
            }
            catch { Diag.log("push", "register_failed", ["status": PistioServer.status(of: error)], level: "warn") }
        }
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
                    Diag.log("push", "permission", ["granted": granted])
                    if granted { UIApplication.shared.registerForRemoteNotifications() }
                }
            }
        }
    }

    /// On the app's icon and the Friends tab: messages I haven't seen and requests to answer (the server counts the same
    /// for its pushes).
    var waiting: Int { social.requests.incoming.count + messages.unreadTotal }

    /// No notifications left from chats I've read since, here or on another phone.
    private func chatsRead(stillUnread: Set<String>) {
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

    @ObservationIgnored private var started = false

    /// The last lift queue measured today (shown on the live panel, shared as a live queue time).
    private(set) var lastQueue: LiftQueue?
    /// Every lift queue measured today, for a tapped lift's "your rides today" (LiftWaitInfo).
    private(set) var todayQueues: [LiftQueue] = []
    /// Remembers across launches which waits it already shared, so a relaunch mid-day doesn't send them again.
    @ObservationIgnored private let queueWatcher: LiveQueueWatcher = {
        let w = PistioCore.shared.liveQueueWatcher()
        w.restore(saved: UserDefaults.standard.string(forKey: AppModel.queuesSentKey))
        return w
    }()
    private static let queuesSentKey = "queues.sent"
    @ObservationIgnored private var queueCheck: Task<Void, Never>?
    @ObservationIgnored private var lastQueueCheck = Date.distantPast
    @ObservationIgnored private var lastDrawCheck = Date.distantPast

    static let privacyURL = URL(string: "https://pistioapp.com/privacy.html")!
    static let termsURL = URL(string: "https://pistioapp.com/terms.html")!

    /// No account on this phone: friends, groups, chats and shared rides go. Ski days, maps and settings stay.
    private func forgetPeople() {
        social.clear()
        messages.clear()
        newSlopes.forget()
        friends.clear()
        rideShares.clear()
        nearby.clear()
        events.clear()
        openFriendSheet = nil
        // The next account hears about "When friends start skiing" again.
        UserDefaults.standard.removeObject(forKey: "notifyFriendDaysSynced")
    }

    /// "Delete account" (App Store 5.1.1(v)): the friends server forgets the account (friendships,
    /// groups, shared location), Google access is revoked, everything running stops, and all data on
    /// this iPhone is erased (logbook, friends, crew, outbox, contributions, settings, caches).
    /// Nothing here stops or goes until the server confirmed (AccountStore.deletionProblem says why not).
    func deleteAccount() async {
        guard await account.deleteOnServer(name: settings.displayName == "Me" ? account.account?.firstName : settings.displayName)
        else { return }
        navigator.stop()
        // Everything on this phone goes, today's track too.
        if recorder.isRecording { recorder.discardRecording() }
        liveActivity.end()
        presence.clearNotifications()
        await account.finishDeletion()
        let fm = FileManager.default
        for dir in [FileManager.SearchPathDirectory.applicationSupportDirectory, .cachesDirectory, .documentDirectory] {
            for url in fm.urls(for: dir, in: .userDomainMask) {
                for item in (try? fm.contentsOfDirectory(at: url, includingPropertiesForKeys: nil)) ?? [] {
                    try? fm.removeItem(at: item)
                }
            }
        }
        if let id = Bundle.main.bundleIdentifier { UserDefaults.standard.removePersistentDomain(forName: id) }
        UNUserNotificationCenter.current().removeAllPendingNotificationRequests()
        UNUserNotificationCenter.current().removeAllDeliveredNotifications()
    }

    /// Once per launch (the UI and Siri intents both call it).
    func start() async {
        guard !started else { return }
        started = true
        pollLiveWaits()
        recorder.startMonitoring()
        observePlace()
        logbook.load()
        fileUnfiledDays()
        #if DEBUG || PISTIO_REPLAY
        // `-importTrack <.skiz|.gpx>`: imports a day into the Logbook (screenshots of past days, tools/replay).
        if let path = UserDefaults.standard.string(forKey: "importTrack") { importer.enqueue(urls: [URL(fileURLWithPath: path)]) }
        // `-devSignIn YES -openLatestDay YES`: signed in as the developer, straight to the newest Logbook day.
        // `-onboarding YES`: with the first screen's questions still to answer.
        if UserDefaults.standard.bool(forKey: "devSignIn") {
            if account.account == nil { account.continueAsDeveloper() }
            settings.askedLevel = !UserDefaults.standard.bool(forKey: "onboarding")
        }
        #if DEBUG
        // `-testAccount <slot> -testKey <key>`: the build Mac's server test account (server/testaccounts.js).
        if let slot = UserDefaults.standard.string(forKey: "testAccount"), let key = UserDefaults.standard.string(forKey: "testKey"),
           account.account?.id != "pistio-test-\(slot)" {
            Task { await account.signInTest(key: key, slot: slot); settings.askedLevel = true }
        }
        // `-discardDay YES` (UI tests): drop a day restored from the checkpoint, so tests start clean.
        if UserDefaults.standard.bool(forKey: "discardDay"), recorder.isRecording { recorder.discardRecording() }
        // `-demoPace YES`: Settings > Your pace with a season behind it.
        if UserDefaults.standard.bool(forKey: "demoPace") { pace = PaceBook.companion.sample() }
        // `-demoBriefing YES`: Madonna di Campiglio's page as the 7 AM briefing opens it, with made-up weather.
        if UserDefaults.standard.bool(forKey: "demoBriefing"),
           let area = SkiAreas.catalog.near(c: Coordinate(latitude: 46.23, longitude: 10.82), radius: 15_000).first {
            weather.debugBriefing(conditionsQuery(area))
            Task { try? await Task.sleep(for: .seconds(2)); self.resortPage = area }
        }
        // `-exploreArea Sinaia` (debug builds): Explore's "Open slope map" on that area, for screenshots.
        if let name = UserDefaults.standard.string(forKey: "exploreArea"),
           let area = SkiAreas.catalog.areas.first(where: { $0.name == name || $0.id == name }) {
            Task { try? await Task.sleep(for: .seconds(3)); self.autoResort.explore(area); self.frameArea = area.box }
        }
        #endif
        if UserDefaults.standard.bool(forKey: "openLatestDay") { selectedTab = .logbook }
        #endif
        contributions.load()
        social.load()
        // Signed out with a version that left them here.
        if account.account == nil { forgetPeople() }
        #if DEBUG || PISTIO_REPLAY
        // `-demoGroup YES`: a group with two friends and one member who isn't a friend, for screenshots.
        if UserDefaults.standard.bool(forKey: "demoGroup") { social.debugGroup(meId: userId, meName: settings.displayName); messages.seedDemoGroup(); selectedTab = .friends }
        #endif
        #if DEBUG
        // Screenshots: -fakeFriendRequests YES -fakeFriendScene friends|day (see SocialStore.load).
        if UserDefaults.standard.string(forKey: "fakeFriendScene") == "friends" { selectedTab = .friends }
        #endif
        problems.load()
        presence.refresh()
        await account.restore()
        await connectServer()
        friendNudge.refresh()
        openPendingInvite()
        // While the app is open, pick up friends who accepted my invites: every 20 s for half an hour after I
        // send one, else every 5 min (SocialPoll; coming back to the app syncs as well).
        Task { [weak self] in
            var last = Date()
            while true {
                try? await Task.sleep(for: .seconds(SocialPoll.shared.QUICK_S))
                guard let self else { return }
                let wait = SocialPoll.shared.intervalS(graph: self.social.graph, now: Date().epoch)
                if self.friends.foreground, Date().timeIntervalSince(last) >= wait - 1 {
                    last = Date()
                    await self.social.sync(meName: nil)
                }
            }
        }
    }

    /// Days that were finished but never reached the Logbook (the app was ended, or the disk was full): filed now.
    private func fileUnfiledDays() {
        for (file, points) in recorder.unfiledDays() {
            Task.detached(priority: .utility) { [weak self] in
                let day = PistioCore.shared.recordedDay(points: points)
                await MainActor.run {
                    let filed = self?.logbook.add([day]) ?? false
                    if filed { FileStore.remove(file) }
                    Diag.log("logbook", "unfiled_day", ["filed": filed, "points": points.count], level: "warn")
                }
            }
        }
    }

    // MARK: Language, nicknames, invites

    /// How Pistio talks to this skier: their language and their (and their groups') names for lifts.
    var speech: Speech {
        PistioCore.shared.speech(langTag: settings.languageTag, aliases: social.aliases, me: userId,
                                 groupIds: social.activeGroups.map(\.id))
    }

    /// pistioapp.com/i/… (or the old pistio-coolify.bogdanripa.com/i/…) or pistio://invite/…: friends straight away. Returns false if it isn't an invite.
    func openInvite(_ url: URL) -> Bool {
        guard Invites.shared.parse(text: url.absoluteString) != nil else { return false }
        pendingInvite = url.absoluteString
        openPendingInvite()
        return true
    }

    /// pistioapp.com/events/… or pistio://events/…: that event, on its tab. False for any other link.
    func openEvent(_ url: URL) -> Bool {
        guard let slug = EventLinks.shared.slug(link: url.absoluteString) else { return false }
        openEvent(slug: slug)
        return true
    }

    /// The event [slug] (nil: the list). Before signing in it waits: the tab opens on it after.
    func openEvent(slug: String?) {
        events.toOpen = slug
        selectedTab = .events
    }

    /// Where I am, for what's on around me: the last fix the app has anyway, on this phone only.
    func placeEvents() {
        if let p = recorder.lastPoint { events.place(p.coordinate, accuracy: p.horizontalAccuracy?.doubleValue, at: p.time) }
        else if let (c, at) = presence.lastFix { events.place(c, accuracy: nil, at: at) }
    }

    func openPendingInvite() {
        guard account.account != nil, let link = pendingInvite else { return }
        pendingInvite = nil
        if social.open(link, meId: userId, lang: speech.lang) { selectedTab = .friends }
    }

    /// Saves a nickname for `way` (or the lift/slope I'm on) and says what was understood.
    /// "The toilets here are at slope level / up or down stairs / there are none" (nil level: none).
    func reportToilets(at poi: PointOfInterest, level: ToiletLevel?) {
        guard let map else { return }
        contributions.submit(Contribution.companion.toilets(poi: poi, level: level, resortId: map.id, authorId: userId, now: Date().epoch))
    }

    /// A quick report or correction about `way` ("closed", "long queue", "it's called …").
    func submit(_ kind: ContributionKind, way: MapWay?, value: String) {
        guard let map else { return }
        let p = recorder.lastPoint
        let coord = p?.coordinate ?? way?.geometry.first ?? map.boundingBox?.center ?? Coordinate(latitude: 0, longitude: 0)
        contributions.submit(Contribution.companion.create(
            kind: kind, resortId: map.id, wayId: way?.id, coordinate: coord, value: value,
            authorId: userId, now: Date().epoch, reporterAccuracy: p?.horizontalAccuracy, poiId: nil))
    }

    /// "Closed for good?" about `way`, from anywhere. It goes to the server at once if it can, else with the next round.
    func closedForGood(_ way: MapWay, _ answer: ClosedAnswer) {
        guard let map else { return }
        // One I added myself is only on my map: it goes by taking it back, and nobody else has it to vote on.
        if let mine = MapFixes.shared.added(way: way, all: contributions.items(for: map.id)) {
            if answer == .closed { undoFix(mine) }
            return
        }
        contributions.closedForGood(way, answer, on: map, by: userId)
        Diag.log("report", "closed_for_good", ["answer": answer.name, "way": way.id])
        Task { await syncReports() }
    }

    /// `way` doesn't start at `spot` (the end of `from`): my routes don't send me onto it there, and the team hears.
    func notHere(_ way: MapWay, at spot: Coordinate, from: MapWay) {
        guard let map else { return }
        contributions.submit(MapFixes.shared.notHere(way: way, spot: spot, from: from, resortId: map.id, user: userId, now: Date().epoch))
        Diag.log("map_fix", "not_here", ["way": way.id, "from": from.id])
    }

    /// The same about a line of the route's steps: the way there is planned again without it.
    func notHere(_ leg: ItineraryLeg, on route: Route) {
        guard let map, let c = MapFixes.shared.notHere(leg: leg, route: route, map: map, user: userId, now: Date().epoch) else { return }
        contributions.submit(c)
        Diag.log("map_fix", "not_here", ["way": c.wayId, "from": "route"])
    }

    /// A slope or lift the map doesn't have. `start` nil: they aren't there and said where in words.
    func addMissing(_ m: MissingWay, start: Coordinate?) {
        guard let map, let at = start ?? map.boundingBox?.center else { return }
        contributions.submit(MapFixes.shared.missing(m: m, start: at, resortId: map.id, user: userId, now: Date().epoch))
        Diag.log("map_fix", "missing", ["lift": m.lift, "placed": m.placed, "named": !m.label.isEmpty])
    }

    /// A restaurant, bar or toilets the map doesn't have, right where I'm standing.
    func addPlace(_ m: MissingPlace, at spot: Coordinate) {
        guard let map else { return }
        contributions.submit(MapPlaces.shared.missing(m: m, at: spot, resortId: map.id, user: userId, now: Date().epoch))
        Diag.log("map_fix", "place", ["kind": m.kind.name, "named": !m.name.isEmpty, "toilets": m.toilets?.name])
    }

    /// Undo of [notHere], [addMissing] or [addPlace]. `replan`: said next to a route, which may go that way again.
    func undoFix(_ c: Contribution, replan: Bool = false) {
        if replan { navigator.replanOnNextMap() }
        contributions.remove(c)
        problems.takeBack(c)
        Diag.log("map_fix", "undo", ["kind": c.kind.name, "way": c.wayId])
    }

    /// One-tap live report ("crowded", "accident", …) where I am, about `way` (the lift or slope I'm on, or the one
    /// picked instead; nil: just the spot).
    /// Never silent: `problem` says why nothing was sent (no ski area or position yet, or already reported).
    func report(_ kind: ContributionKind, way: MapWay?) -> (sent: Bool, way: MapWay?, problem: String?) {
        let sp = speech
        guard let map else {
            Diag.log("report", "no_area", ["kind": kind.name], level: "warn")
            return (false, nil, sp.texts.reportsWorkOnceYoureAt)
        }
        guard let p = recorder.lastPoint else {
            Diag.log("report", "no_position", ["kind": kind.name], level: "warn")
            return (false, nil, sp.texts.waitingForYourPositionTry)
        }
        guard canReport else {
            Diag.log("report", "not_on_site", ["kind": kind.name], level: "warn")
            return (false, nil, sp.texts.youCanReportOnceYoure)
        }
        // The same report twice in ten minutes is a double tap, not news.
        if LiveReports.shared.mine(contributions: contributions.all, user: userId, resortId: map.id, wayId: way?.id, kind: kind, now: Date().epoch) != nil {
            Diag.log("report", "duplicate", ["kind": kind.name, "way": way?.id])
            return (false, way, sp.texts.alreadyReportedThanks)
        }
        contributions.submit(Contribution.companion.create(
            kind: kind, resortId: map.id, wayId: way?.id, coordinate: p.coordinate, value: "",
            authorId: userId, now: Date().epoch, reporterAccuracy: p.horizontalAccuracy, poiId: nil))
        Diag.log("report", "saved", ["kind": kind.name, "way": way?.id])
        return (true, way, nil)
    }

    /// While recording: measure lift queues as they happen and share each wait once, after the ride up has ended.
    private func checkQueues() {
        // A demo morning is made up: nothing from it is measured or shared.
        guard recorder.isRecording, !recorder.isDemo, let map, queueCheck == nil, Date().timeIntervalSince(lastQueueCheck) > 10 else { return }
        lastQueueCheck = Date()
        let points = recorder.points
        // A slope I said is missing, skied now: drawn once a minute at most.
        if Date().timeIntervalSince(lastDrawCheck) >= 60 {
            lastDrawCheck = Date()
            Task { await contributions.drawAdded(points, on: map) }
        }
        let watcher = queueWatcher
        let accuracy = recorder.lastPoint?.horizontalAccuracy
        queueCheck = Task.detached(priority: .utility) { [weak self] in
            let fresh = watcher.update(points: points, map: map)
            await MainActor.run {
                guard let self else { return }
                self.queueCheck = nil
                if !fresh.isEmpty { UserDefaults.standard.set(watcher.saved(), forKey: AppModel.queuesSentKey) }
                for q in fresh {
                    self.contributions.submit(Contribution.companion.queueTime(queue: q, resortId: map.id, authorId: self.userId,
                                                                               reporterAccuracy: accuracy))
                    self.lastQueue = q
                    self.todayQueues.append(q)
                    Diag.log("queues", "measured", ["lift": q.liftId, "wait": q.wait])
                }
                // Everyone's live waits come from these: sent right away when "Help improve tracks" is on.
                // Queued on the phone first: with no signal they go up when it's back (or at Finish day).
                if !fresh.isEmpty, self.settings.contributeTraces {
                    let body = Telemetry.shared.queuesBody(area: map.id, queues: fresh)
                    self.uploads.add(kind: UploadQueue.companion.KIND_QUEUES, body: body, urgent: true)
                    Diag.log("queues", "queued", ["n": fresh.count, "online": Connectivity.shared.online])
                }
            }
        }
    }

    func teach(phrase: String, way: MapWay?, scope: AliasScope, groupId: String?) -> String {
        let target = way ?? recorder.lastPoint.flatMap { p in map?.nearestWay(to: p.coordinate, maxDistance: 40) }
        if let target, let map {
            social.addAlias(resortId: map.id, wayId: target.id, phrase: phrase, scope: scope, groupId: groupId,
                            meId: userId, meName: settings.displayName)
        }
        return VoiceCommands.shared.taught(phrase: phrase, way: target, scope: scope, speech: speech)
    }

    // MARK: Routing

    /// Routing conditions including fresh community reports for the current resort.
    var conditions: RoutingConditions {
        let c = PistioCore.shared.conditions(now: Date().epoch,
                                     map: map,
                                     contributions: contributions.items(for: resorts.current?.id),
                                     board: boards.of(resorts.current?.id))
        // Live waits fade by themselves; usual waits, today's factor and ride times stay good for hours.
        guard let live = liveWaits, live.area == resorts.current?.id, Date().timeIntervalSince(live.at) < 6 * 3600 else { return c }
        return c.withServerQueues(body: live.body, now: Date().epoch)
    }

    /// The resort map with verified community corrections applied (rebuilt when either changes).
    private(set) var map: ResortMap?
    private(set) var router: Router?
    /// Piste-map labels for [map] (numbers, lift names, areas, huts, WCs), before decluttering.
    private(set) var mapLabels: [MapLabel] = []

    private func refreshMap() {
        guard let base = resorts.current else { map = nil; router = nil; mapLabels = []; _previews?.preview.refresh(); return }
        let m = Perf.time("area.applyCorrections") { PistioCore.shared.applyCorrections(map: base, contributions: contributions.items(for: base.id),
                                                   now: Date().epoch) }
        if map?.id != m.id {
            let hours = LiftHours.companion.today(map: m, now: Date().epoch, board: boards.of(m.id))
            Diag.log("area", "loaded", ["id": m.id, "name": m.name, "ways": m.ways.count, "nodes": m.nodes.count, "pois": m.pointsOfInterest.count,
                                        "hours": hours.resort.source.key, "liftsWithHours": Int(hours.ownCount)])
            backfillPace(areaId: m.id)
        }
        map = m
        router = Perf.time("area.router") { Router(map: m) }
        router?.speech = speech
        mapLabels = Perf.time("area.labels") { PisteMapStyle.shared.labels(map: m) }
        // Slopes, lifts and labels pre-built for the map, off the main thread.
        #if DEBUG
        // Screenshots: launch with -demoBoard YES for a resort that says what's open.
        if UserDefaults.standard.bool(forKey: "demoBoard") {
            boards.show(LiveBoardCache(area: m.id, body: PistioCore.shared.demoBoard(map: m, now: Date().epoch), at: Date().epoch))
        }
        #endif
        drawnClosed = closedToday(on: m)
        MapLayerCache.shared.prepare(m, labels: mapLabels, closed: drawnClosed)
        friends.refresh(around: m)
        _navigator?.mapChanged()
        _previews?.preview.refresh()
    }

    @ObservationIgnored private var drawnClosed: Set<String> = []

    /// What the resort says is open, asked with the live waits. That I'm there goes only with sharing on: the area's name,
    /// never where in it. When a closure came, ended or ran out, the map is drawn again.
    private func refreshBoard(looking: Bool) async {
        guard let id = map?.id else { return }
        let here = settings.shareLiveLocation && !recorder.isDemo && autoResort.hereInArea(other: presence.lastFix)?.1 == id
        await boards.refresh(id, here: here, looking: looking, keep: true)
        if let m = map, closedToday(on: m) != drawnClosed { refreshMap() }
    }

    /// The slopes and lifts drawn dotted. A report that changes or runs out makes a new map ([refreshMap]), so this is up to date.
    private func closedToday(on map: ResortMap) -> Set<String> {
        #if DEBUG
        // Screenshots: launch with -demoClosed YES for some closed slopes and lifts.
        if UserDefaults.standard.bool(forKey: "demoClosed") { return PistioCore.shared.demoClosed(map: map) }
        #endif
        return PistioCore.shared.closedToday(map: map, contributions: contributions.items(for: map.id), now: Date().epoch, board: boards.of(map.id))
    }

    /// Your pace from days recorded before this version: learned once per day.
    private func backfillPace(areaId: String) {
        let todo = logbook.days.filter { $0.resortId == areaId && pace.needsLearning(dayId: $0.id) }.sorted { $0.start < $1.start }.suffix(10)
        Task { @MainActor in
            for d in todo { if let day = logbook.day(d.id) { learnPace(day); try? await Task.sleep(nanoseconds: 300_000_000) } }
        }
    }

    /// Live lift waits at this ski area, every 2 minutes. An empty answer is not an error (nobody measured
    /// a queue lately). When the server is down or restarting it backs off and says so once per streak
    /// (debug: the server's problem, not this phone's); a real error (4xx) is a warning, also once per streak.
    func pollLiveWaits() {
        Task { @MainActor in
            let backoff = Backoff(baseS: 120, maxS: 900)
            while true {
                // Battery: every 2 min while looking or navigating, every 10 min in the pocket, never offline.
                let busy = friends.foreground || navigator.isNavigating
                await refreshBoard(looking: busy)
                if !busy, let last = liveWaits?.at, Date().timeIntervalSince(last) < 600 {
                    try? await Task.sleep(nanoseconds: 120_000_000_000); continue
                }
                if let id = map?.id, server.hasSession, Connectivity.shared.online, backoff.ready(now: Date().epoch),
                   let reply = await server.liveQueues(area: id) {
                    let (status, body) = reply
                    if (200..<300).contains(status) {
                        _ = backoff.succeeded()
                        let waits = Telemetry.shared.parseLiveWaits(body: body)
                        liveWaits = (id, body, Date())
                        Diag.log("queues", "live_fetched", ["lifts": waits.count,
                            "waits": waits.map { "\($0.key):\(Int($0.value.doubleValue))" }.joined(separator: ", ")])
                    } else if status != 401, backoff.failed(now: Date().epoch) {
                        let transient = Backoff.companion.isTransient(status: Int32(status))
                        Diag.log("queues", "live_unavailable", ["status": status], level: transient ? "debug" : "warn")
                    }
                }
                let wait = max(120, backoff.waitS(now: Date().epoch))
                try? await Task.sleep(nanoseconds: UInt64(wait * 1_000_000_000))
            }
        }
    }

    /// Where I'm navigating to, for friends who tap my icon: the destination and when I should be there.
    var headingTo: HeadingTo? {
        guard let nav = _navigator, nav.isNavigating, !nav.awaitingStart, let r = nav.route, let title = nav.title,
              let map, Int(r.destinationNode) < map.nodes.count else { return nil }
        let at = map.nodes[Int(r.destinationNode)]
        let eta = nav.remainingSeconds > 0 ? KotlinDouble(value: Date().epoch + nav.remainingSeconds) : nil
        return HeadingTo(name: title, lat: at.latitude, lon: at.longitude, kind: nil, ref: nil, etaAt: eta)
    }

    private static let liveWaitsKey = "liveWaits.cache"
    private static func cacheLiveWaits(_ w: (area: String, body: String, at: Date)) {
        UserDefaults.standard.set(["area": w.area, "body": w.body, "at": w.at.timeIntervalSince1970], forKey: liveWaitsKey)
    }
    private static func cachedLiveWaits() -> (area: String, body: String, at: Date)? {
        guard let d = UserDefaults.standard.dictionary(forKey: liveWaitsKey), let area = d["area"] as? String,
              let body = d["body"] as? String, let at = d["at"] as? Double else { return nil }
        return (area, body, Date(timeIntervalSince1970: at))
    }

    /// The group I'm skiing with (group mode); empty in friends mode (then every friend counts).
    var crewIds: Set<String> {
        Set(social.skiGroup?.memberIds ?? [])
    }

    /// Arriving at or leaving a ski area (an area opens, or the away card comes up): the map's GPS follows.
    private func observePlace() {
        withObservationTracking {
            _ = resorts.currentInfo?.id
            _ = autoResort.away
        } onChange: { [weak self] in
            Task { @MainActor in
                self?.recorder.placeChanged()
                self?.observePlace()
            }
        }
    }

    /// Picks a ski area by hand (pauses the automatic choice for a while).
    func selectResort(_ info: ResortInfo) async {
        autoResort.pickedByHand()
        await resorts.select(info)
    }

    private func handle(_ point: TrackPoint) {
        autoResort.onLocation(point.coordinate)
        if events.placeIsOld { placeEvents() }
        stays.passing(point.coordinate, at: point.time)
        checkNearby(point.coordinate)
        if settings.shareLiveLocation { friends.publish(point, activity: recorder.currentActivity) }
        if recorder.isRecording { social.skied() }
        navigator.update(point)
        checkQueues()
        watch.push()
        liveActivity.refresh()
    }

    /// Only real friends in the crew (or everyone without a crew), only while I'm out skiing.
    private func checkNearby(_ me: Coordinate) {
        let crew = crewIds
        let known = social.linkedIds
        let sightings = friends.friends
            .filter { !$0.sharingPaused && known.contains($0.id) && (crew.isEmpty || crew.contains($0.id)) }
            .map { Sighting(id: $0.id, name: $0.name, position: $0.position, updatedAt: $0.updatedAt.epoch, place: $0.currentWay) }
        let active = recorder.isRecording || (map?.boundingBox?.contains(c: me) ?? false)
        nearby.check(me: me, friends: sightings, active: active, skiing: recorder.currentActivity == .skiing, speech: speech)
    }
}

/// User preferences persisted in UserDefaults.
@MainActor
@Observable
final class AppSettings {
    enum Ability: String, CaseIterable, Identifiable {
        case beginner, intermediate, advanced
        var id: String { rawValue }
        @MainActor var label: String {
            switch self {
            case .beginner: return texts.beginner
            case .intermediate: return texts.intermediate
            case .advanced: return texts.advanced
            }
        }
        var profile: SkierProfile {
            switch self {
            case .beginner: return SkierProfile.companion.BEGINNER
            case .intermediate: return SkierProfile.companion.INTERMEDIATE
            case .advanced: return SkierProfile.companion.ADVANCED
            }
        }
    }

    var ability: Ability {
        didSet { UserDefaults.standard.set(ability.rawValue, forKey: "ability") }
    }
    /// "Avoid black slopes", "prefer red over black": per colour, used for every new itinerary.
    var routePrefs: RoutePreferences {
        didSet {
            let d = UserDefaults.standard
            d.set(routePrefs.green.name, forKey: "prefGreen")
            d.set(routePrefs.blue.name, forKey: "prefBlue"); d.set(routePrefs.red.name, forKey: "prefRed")
            d.set(routePrefs.black.name, forKey: "prefBlack")
        }
    }
    /// Onboarding's "How do you ski?" answered (or skipped).
    var askedLevel: Bool {
        didSet { UserDefaults.standard.set(askedLevel, forKey: "askedLevel") }
    }

    /// A level comes with sensible colours (a beginner avoids blacks); the skier can change them after.
    func setLevel(_ a: Ability) {
        ability = a
        switch a {
        case .beginner: routePrefs = RoutePreferences.companion.BEGINNER
        case .intermediate: routePrefs = RoutePreferences.companion.INTERMEDIATE
        case .advanced: routePrefs = RoutePreferences.companion.ADVANCED
        }
    }
    /// The name was confirmed (onboarding, or once for people who signed up before build 29).
    var nameConfirmed: Bool {
        didSet { UserDefaults.standard.set(nameConfirmed, forKey: "nameConfirmed") }
    }
    /// Agreed to the rules for typed messages (asked once, before the first one).
    var messageRulesAgreed: Bool {
        didSet { UserDefaults.standard.set(messageRulesAgreed, forKey: "messageRulesAgreed") }
    }
    /// The account `displayName` belongs to; kept after signing out, so the same person gets it back.
    var nameOwner: String? {
        get { UserDefaults.standard.string(forKey: "nameOwner") }
        set { UserDefaults.standard.set(newValue, forKey: "nameOwner") }
    }
    var displayName: String {
        didSet { UserDefaults.standard.set(displayName, forKey: "displayName") }
    }
    var shareLiveLocation: Bool {
        didSet { UserDefaults.standard.set(shareLiveLocation, forKey: "shareLiveLocation") }
    }
    /// A notification when a friend at the same ski area starts skiing (kept on the server too).
    var notifyFriendDays: Bool {
        didSet {
            UserDefaults.standard.set(notifyFriendDays, forKey: "notifyFriendDays")
            UserDefaults.standard.set(false, forKey: "notifyFriendDaysSynced")
        }
    }
    /// Separate opt-in for using (de-identified) traces for map discovery.
    /// "Count my pace in the median": off until the skier turns it on.
    var sharePace: Bool {
        didSet { UserDefaults.standard.set(sharePace, forKey: "sharePace") }
    }
    var contributeTraces: Bool {
        didSet { UserDefaults.standard.set(contributeTraces, forKey: "contributeTraces") }
    }
    /// "Find new slopes from my ski days": stretches skied off the map are sent (NewSlopes).
    var shareNewSlopes: Bool {
        didSet { UserDefaults.standard.set(shareNewSlopes, forKey: "shareNewSlopes") }
    }
    /// They know that these are sent: said once, before the first one goes.
    var newSlopesTold: Bool {
        didSet { UserDefaults.standard.set(newSlopesTold, forKey: "newSlopesTold") }
    }
    /// Pilot moderators can verify/reject community edits directly.
    var moderatorMode: Bool {
        didSet { UserDefaults.standard.set(moderatorMode, forKey: "moderatorMode") }
    }
    /// Spoken turn-by-turn guidance (answers to voice requests are always spoken).
    var voiceGuidance: Bool {
        didSet { UserDefaults.standard.set(voiceGuidance, forKey: "voiceGuidance") }
    }
    /// Remind me to start (and finish) recording when I'm at a ski area.
    var skiDayReminders: Bool {
        didSet { UserDefaults.standard.set(skiDayReminders, forKey: "skiDayReminders") }
    }
    /// Start recording by itself once it's clearly a ski day (a lift ride or a run at the ski area). Off: it only asks.
    var autoStartDay: Bool {
        didSet { UserDefaults.standard.set(autoStartDay, forKey: "autoStartDay") }
    }
    /// "system" (follow the phone), "en" or "ro".
    var language: String {
        didSet { UserDefaults.standard.set(language, forKey: "language") }
    }
    /// Language for speech: the chosen one, or the phone's.
    var languageTag: String {
        language == "system" ? phoneLanguageTag : language
    }
    /// Install id, used only before sign-in.
    let deviceID: String

    init() {
        let d = UserDefaults.standard
        ability = Ability(rawValue: d.string(forKey: "ability") ?? "") ?? .intermediate
        displayName = d.string(forKey: "displayName") ?? "Me"
        nameConfirmed = d.bool(forKey: "nameConfirmed")
        messageRulesAgreed = d.bool(forKey: "messageRulesAgreed")
        shareLiveLocation = d.object(forKey: "shareLiveLocation") as? Bool ?? true  // on by default: the point is finding your friends
        notifyFriendDays = d.object(forKey: "notifyFriendDays") as? Bool ?? true
        sharePace = d.bool(forKey: "sharePace")
        contributeTraces = d.object(forKey: "contributeTraces") as? Bool ?? true
        // Whoever turned off "Help improve the map with my tracks" said no to this too.
        shareNewSlopes = d.object(forKey: "shareNewSlopes") as? Bool ?? d.object(forKey: "contributeTraces") as? Bool ?? true
        newSlopesTold = d.bool(forKey: "newSlopesTold")
        moderatorMode = d.bool(forKey: "moderatorMode")
        voiceGuidance = d.object(forKey: "voiceGuidance") as? Bool ?? true
        skiDayReminders = d.object(forKey: "skiDayReminders") as? Bool ?? true
        autoStartDay = d.object(forKey: "autoStartDay") as? Bool ?? true
        language = d.string(forKey: "language") ?? "system"
        func choice(_ k: String, _ fallback: SlopeChoice) -> SlopeChoice {
            d.string(forKey: k).flatMap { n in SlopeChoice.entries.first { $0.name == n } } ?? fallback
        }
        let lvl = Ability(rawValue: d.string(forKey: "ability") ?? "") ?? .intermediate
        let base: RoutePreferences = lvl == .beginner ? .companion.BEGINNER : lvl == .intermediate ? .companion.INTERMEDIATE : .companion.ADVANCED
        routePrefs = RoutePreferences(green: choice("prefGreen", base.green), blue: choice("prefBlue", base.blue), red: choice("prefRed", base.red), black: choice("prefBlack", base.black))
        askedLevel = d.bool(forKey: "askedLevel") || d.string(forKey: "ability") != nil
        if let id = d.string(forKey: "userID") { deviceID = id } else {
            deviceID = UUID().uuidString
            d.set(deviceID, forKey: "userID")
        }
    }

    var profile: SkierProfile { routePrefs.applyTo(base: ability.profile) }
}
