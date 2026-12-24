import Foundation
import Shared

/// The Pistio friends server (server/ in the repo, on the same host as the website). It turns an
/// opened invite into a friendship on both phones and passes live locations between friends. What each call says and how
/// its answer reads is shared with Android (`ServerApi`, `ServerReply`); here are the calls themselves and the session.
///
/// Signing in trades a Google ID token (valid an hour) for a Pistio session token kept on the phone.
@MainActor
final class PistioServer {
    /// Same host as the website and the invite links.
    static let base = URL(string: "https://pistioapp.com")!

    private let api = ServerApi.shared
    private let replies = ServerReply.shared

    struct ServerError: Error { let status: Int; let code: String }

    private static let tokenKey = "serverToken"
    private var token: String? {
        get { UserDefaults.standard.string(forKey: Self.tokenKey) }
        set { UserDefaults.standard.set(newValue, forKey: Self.tokenKey) }
    }
    var hasSession: Bool { token != nil }

    /// The server said this phone's session is no longer valid (401 on a call that sent one). The token is
    /// already forgotten, so every poll stops on its own; the app re-establishes the session once or shows
    /// signed-out.
    /// True when it was signed out from another phone.
    var onSessionLost: ((Bool) -> Void)?
    /// The session is gone and only signing in again brings it back; kept across launches. The app shows the
    /// sign-in screen as soon as no ski day is being recorded.
    private(set) var signInNeeded: SignInNeeded? {
        get { UserDefaults.standard.string(forKey: "signInNeeded").flatMap(SignInNeeded.init) }
        set { UserDefaults.standard.set(newValue?.rawValue, forKey: "signInNeeded") }
    }
    enum SignInNeeded: String { case expired, elsewhere }
    func needSignIn(_ why: SignInNeeded) { signInNeeded = why }
    private var deletingAccount = false

    /// [used]: the token the failed call went out with; a late answer about an older one changes nothing.
    private func sessionLost(_ used: String?, _ reply: String) {
        guard let used, token == used else { return }
        token = nil
        let code = replies.error(s: reply)
        // While the account is being deleted, a new session would only bring it back.
        if !deletingAccount { onSessionLost?(code == SignOut.shared.SIGNED_OUT) }
    }

    /// The HTTP status behind a failed call: the server's, 0 when there was no answer at all (timeout,
    /// offline, DNS), -1 for anything else (a reply we couldn't read).
    static func status(of error: Error) -> Int {
        if let e = error as? ServerError { return e.status }
        if error is URLError { return 0 }
        return -1
    }

    /// The name friends already know this account by, from the sign-in that just happened; nil for a new account.
    /// Taken once.
    private var knownName: String?
    func takeKnownName() -> String? {
        defer { knownName = nil }
        return knownName
    }

    /// Signs in with [call] and keeps the session. Throws ServerError or a network error.
    private func openSession(_ call: ServerCall) async throws -> SignedIn {
        await sendSignOuts()
        guard let s = replies.signedIn(s: try await ask(call)) else { throw ServerError(status: 0, code: "bad_response") }
        knownName = s.knownName
        token = s.token
        signInNeeded = nil
        return s
    }

    func signIn(idToken: String, name: String?) async -> Bool {
        (try? await openSession(api.signIn(idToken: idToken, name: name))) != nil
    }

    /// Sign in with Apple: same session as Google. [fullName] only exists on the first sign-in.
    func signInApple(identityToken: String, authorizationCode: String?, fullName: String?) async -> Bool {
        (try? await openSession(api.signInApple(identityToken: identityToken, authorizationCode: authorizationCode, fullName: fullName))) != nil
    }

    /// Store reviewer sign-in (App/Play reviewers can't always use Google). Returns the server's user id and name.
    func signInReview(email: String, password: String) async throws -> (id: String, name: String) {
        let s = try await openSession(api.signInReview(email: email, password: password))
        guard let id = s.id else { throw ServerError(status: 0, code: "bad_response") }
        return (id, s.name ?? "Play Reviewer")
    }

    #if DEBUG
    /// The build Mac's test accounts. Debug builds only; the key never ships in an app.
    func signInTest(key: String, slot: String) async throws -> (id: String, name: String) {
        let s = try await openSession(api.signInTest(key: key, slot: slot))
        guard let id = s.id else { throw ServerError(status: 0, code: "bad_response") }
        return (id, s.name ?? "Test")
    }
    #endif

    // MARK: Signing out (server/sessions.js)

    private var signOuts: [PendingSignOut] {
        get { SignOut.shared.decode(s: UserDefaults.standard.string(forKey: "pendingSignOuts")) }
        set {
            if newValue.isEmpty { UserDefaults.standard.removeObject(forKey: "pendingSignOuts") }
            else { UserDefaults.standard.set(SignOut.shared.encode(pending: newValue), forKey: "pendingSignOuts") }
        }
    }
    private var sendingSignOuts: Task<Void, Never>?

    /// At once on this phone, signal or not; the server hears it now or at the next chance.
    func signOut(pushToken: String?) {
        signInNeeded = nil
        knownName = nil
        guard let t = token else { return }
        token = nil
        signOuts = SignOut.shared.add(pending: signOuts, token: t, push: pushToken)
        Task { await sendSignOuts() }
    }

    /// Tells the server about sign-outs it hasn't confirmed. Nothing waiting: no call.
    func sendSignOuts() async {
        if let running = sendingSignOuts { await running.value; return }
        guard !signOuts.isEmpty else { return }
        let task = Task {
            for p in signOuts {
                guard SignOut.shared.done(status: Int32(await endSession(p.token, push: p.push))) else { break }
                signOuts = SignOut.shared.remove(pending: signOuts, token: p.token)
            }
        }
        sendingSignOuts = task
        await task.value
        sendingSignOuts = nil
    }

    /// Every phone of this account, this one included. The HTTP status (0: no answer); only a 200 signed anything out.
    func signOutEverywhere() async -> Int {
        guard let t = token else { return 401 }
        let status = await endSession(t, everywhere: true)
        if status == 200, token == t { token = nil }
        return status
    }

    private func endSession(_ t: String, push: String? = nil, everywhere: Bool = false) async -> Int {
        guard let (status, reply) = await send(api.endSession(push: push, everywhere: everywhere), bearer: t) else { return 0 }
        // A success that isn't the server's (a Wi-Fi login page) signed nothing out.
        if status == 200, !replies.ok(s: reply) { return -1 }
        return status
    }

    func setName(_ name: String) async throws { _ = try await ask(api.setName(name: name)) }

    /// Asks the server to forget the account. The session is dropped only once it confirmed (or was gone already).
    /// [renew] opens a new session when this one isn't valid any more; the deletion is then asked once more.
    func deleteAccount(renew: @MainActor () async -> Bool) async -> AccountDeletion.Outcome {
        deletingAccount = true
        defer { deletingAccount = false }
        var r = await askDeletion()
        if r == .signedOut, await renew() { r = await askDeletion() }
        if r == .confirmed { token = nil }
        Diag.log("account", "delete", ["result": r.name], level: r == .confirmed ? "info" : "warn")
        return r
    }

    private func askDeletion() async -> AccountDeletion.Outcome {
        do {
            return AccountDeletion.shared.result(status: 200, ok: replies.ok(s: try await ask(api.deleteAccount())))
        } catch { return AccountDeletion.shared.result(status: Int32(Self.status(of: error)), ok: false) }
    }

    func founderBadge() async throws -> FounderBadge {
        if Self.demoBadge { return FounderBadge.companion.demo() }
        return try replies.founderBadge(s: try await ask(api.badges()))
    }

    /// `-demoBadge YES`, debug builds only: an earned badge without the server, for the screen tour.
    static var demoBadge: Bool {
        #if DEBUG
        UserDefaults.standard.bool(forKey: "demoBadge")
        #else
        false
        #endif
    }

    func prepareBadgeShare(_ invite: Invite) async throws {
        if Self.demoBadge { return }
        try await register(invite)
        _ = try await ask(api.shareBadge(inviteId: invite.id))
    }

    // MARK: Friends and friend requests

    func register(_ i: Invite) async throws { _ = try await ask(api.registerInvite(i: i)) }

    /// Friends and groups as the server knows them (a SocialGraph with no sent invites).
    func accept(inviteId: String) async throws -> SocialGraph { try replies.social(s: try await ask(api.acceptInvite(id: inviteId))) }

    func social() async throws -> SocialGraph { try replies.social(s: try await ask(api.social(chat: false))) }

    /// Friends, groups, friend requests and messages in one call, as it came.
    func socialSync() async throws -> String { try await ask(api.social(chat: true)) }

    func messageReceipts(_ chat: String) async throws -> String { try await ask(api.messageReceipts(chat: chat)) }

    func nearbyPeople(query: String) async throws -> [NearbyPerson] {
        PistioJson.shared.decodeNearbyPeople(s: try await ask(api.nearbyPeople(query: query)))
    }

    /// A request to someone from the list ([toId]) or by exact sign-in email.
    func sendFriendRequest(toId: String? = nil, email: String? = nil) async throws -> (reply: SendRequestReply, raw: String) {
        let s = try await ask(api.sendFriendRequest(toId: toId, email: email))
        return (try PistioJson.shared.decodeSendRequest(s: s), s)
    }

    /// The raw reply carries friends, groups and the requests left.
    func answerFriendRequest(_ id: String, accept: Bool) async throws -> String { try await ask(api.answerFriendRequest(id: id, accept: accept)) }

    func seenAcceptedRequest(_ id: String) async throws -> String { try await ask(api.seenAcceptedRequest(id: id)) }

    func cancelFriendRequest(_ id: String) async throws -> String { try await ask(api.cancelFriendRequest(id: id)) }

    /// This iPhone's APNs token, with this build and its channel (App Store or TestFlight).
    func putPushToken(_ token: String, sandbox: Bool, lang: String) async throws {
        _ = try await ask(api.putPushToken(token: token, platform: "ios", env: sandbox ? "sandbox" : "production", lang: lang,
                                           build: Int32(AppUpdate.build), channel: AppUpdate.channel, receipts: true, tz: TimeZone.current.identifier))
        if !signOuts.isEmpty { signOuts = SignOut.shared.keepPush(pending: signOuts) }
    }

    func deletePushToken(_ token: String) async { _ = try? await ask(api.deletePushToken(token: token)) }

    /// The newest build on [channel] (appstore, testflight), or nil. No sign-in needed.
    func latestBuild(channel: String) async -> LatestBuild? {
        guard let (status, reply) = await send(api.latestBuild(channel: channel), bearer: nil), status == 200 else { return nil }
        return replies.latestBuild(s: reply)
    }

    func removeFriend(_ id: String) async throws { _ = try await ask(api.removeFriend(id: id)) }

    /// The raw reply lists who I blocked.
    func block(_ userId: String) async throws -> String { try await ask(api.block(userId: userId)) }

    func unblock(_ userId: String) async throws -> String { try await ask(api.unblock(userId: userId)) }

    func reportMessages(id: String, userId: String) async throws { _ = try await ask(api.reportMessages(id: id, userId: userId)) }

    // MARK: Groups

    func createGroup(id: String, name: String, memberIds: [String]) async throws -> SocialGraph {
        try replies.social(s: try await ask(api.createGroup(id: id, name: name, memberIds: memberIds)))
    }

    func addGroupMembers(_ groupId: String, memberIds: [String]) async throws -> SocialGraph {
        try replies.social(s: try await ask(api.addGroupMembers(groupId: groupId, memberIds: memberIds)))
    }

    func removeGroupMember(_ groupId: String, userId: String) async throws -> SocialGraph {
        try replies.social(s: try await ask(api.removeGroupMember(groupId: groupId, userId: userId)))
    }

    func renameGroup(_ groupId: String, name: String) async throws -> SocialGraph {
        try replies.social(s: try await ask(api.renameGroup(groupId: groupId, name: name)))
    }

    func leaveGroup(_ id: String) async throws { _ = try await ask(api.leaveGroup(id: id)) }

    func groupLink(_ groupId: String, reset: Bool = false) async throws -> Invite {
        try replies.groupLink(s: try await ask(api.groupLink(groupId: groupId, reset: reset)), groupId: groupId, now: Date().epoch)
    }

    func turnOffGroupLink(_ groupId: String) async throws { _ = try await ask(api.turnOffGroupLink(groupId: groupId)) }

    // MARK: The ski area: slope reports, conditions, webcams

    func wayReports(area: String, vote: WayVote?) async throws -> String { try await ask(api.wayReports(area: area, vote: vote)) }

    func conditions(_ q: ConditionsAsk) async throws -> ResortConditions {
        guard let c = PistioJson.shared.decodeConditions(s: try await ask(api.conditions(q: q))) else {
            throw ServerError(status: 0, code: "bad_reply")
        }
        return c
    }

    func reportCondition(_ kind: ReportKind) async throws { _ = try await ask(api.reportCondition(kind: kind)) }

    func suggestWebcam(name: String, at c: Coordinate, url: String, isImage: Bool) async throws {
        _ = try await ask(api.suggestWebcam(name: name, at: c, url: url, isImage: isImage))
    }

    func reportWebcam(_ id: String, _ problem: WebcamProblem) async throws { _ = try await ask(api.reportWebcam(id: id, problem: problem)) }

    // MARK: Events

    func events() async throws -> String { try await ask(api.events()) }
    func event(_ slug: String) async throws -> String { try await ask(api.event(slug: slug)) }
    func savedEvents() async throws -> String { try await ask(api.savedEvents()) }
    func reportEventMessage(_ id: String) async throws { _ = try await ask(api.reportEventMessage(id: id)) }
    func saveEvent(_ id: String, _ on: Bool, friends: Bool) async throws { _ = try await ask(api.saveEvent(id: id, on: on, friends: friends)) }
    func sawEvents(_ ids: [String]) async throws { _ = try await ask(api.sawEvents(ids: ids)) }
    func homeCountry() async throws -> String? { replies.country(s: try await ask(api.homeCountry())) }
    func setHomeCountry(_ code: String?) async throws { _ = try await ask(api.setHomeCountry(code: code)) }
    func connectionCountry() async -> String? { (try? await ask(api.connectionCountry())).flatMap { replies.country(s: $0) } }

    // MARK: Notifications

    func notificationPrefs() async throws -> NotifyPrefs { try prefs(await ask(api.notificationPrefs())) }

    func setNotificationPref(_ key: String, _ on: Bool) async throws -> NotifyPrefs { try prefs(await ask(api.setNotificationPref(key: key, on: on))) }

    private func prefs(_ s: String) throws -> NotifyPrefs {
        guard let p = PistioJson.shared.decodeNotificationPrefs(s: s) else { throw ServerError(status: 0, code: "bad_reply") }
        return p
    }

    func putStay(_ token: String, area: ResortInfo, top: StayPoint, monitored: Bool, seenAt: Double) async throws {
        _ = try await ask(api.putStay(token: token, area: area, top: top, tz: TimeZone.current.identifier, monitored: monitored, seenAt: seenAt))
    }

    func deleteStay(_ token: String) async throws { _ = try await ask(api.deleteStay(token: token)) }

    func arrival(area: String, at c: Coordinate) async throws -> [ArrivalFriend] {
        PistioJson.shared.decodeArrival(s: try await ask(api.arrival(area: area, at: c)))
    }

    // MARK: Live locations and shared rides

    /// Friends at the same ski area as me. [here]: where I am now and which ski area, for before my day starts.
    func locations(here: (Coordinate, String?)? = nil, live: Bool = false) async throws -> [FriendSpot] {
        try replies.locations(s: try await ask(api.locations(here: here?.0, area: here?.1, live: live)))
    }

    func createShare(_ d: ShareDestination, area: String?) async throws -> RideShare {
        try PistioJson.shared.decodeRideShare(s: try await ask(api.createShare(d: d, area: area)))
    }

    func shares() async throws -> RideSharesReply { try PistioJson.shared.decodeRideShares(s: try await ask(api.shares())) }

    func followShare(_ id: String) async throws -> RideShare { try PistioJson.shared.decodeRideShare(s: try await ask(api.followShare(id: id))) }

    func unfollowShare(_ id: String) async throws { _ = try await ask(api.unfollowShare(id: id)) }

    func endShare(_ id: String) async throws { _ = try await ask(api.endShare(id: id)) }

    // MARK: Photo

    /// A picture as the server gives it (an https URL, or a path to a photo someone uploaded) as a URL.
    static func pictureURL(_ picture: String?) -> URL? {
        guard let picture, !picture.isEmpty else { return nil }
        return URL(string: picture, relativeTo: base)?.absoluteURL
    }

    func me() async throws -> MyPicture { replies.me(s: try await ask(api.me())) }

    /// Uploads my own photo (JPEG, ≤400 KB) instead of Google's; returns the new picture.
    func uploadPhoto(_ jpeg: Data) async throws -> String? {
        replies.picture(s: try await ask(api.uploadPhoto(base64: jpeg.base64EncodedString())))
    }

    /// Back to the Google photo; returns it (nil if there's none).
    func deletePhoto() async throws -> String? { replies.picture(s: try await ask(api.deletePhoto())) }

    // MARK: Shake to add a friend

    /// I shook my phone: who else shook at the same moment nearby (any platform). Waits up to ~10 s.
    func shake(lat: Double?, lon: Double?, accuracy: Double?) async throws -> [ShakePerson] {
        let call = api.shake(lat: lat.map { KotlinDouble(value: $0) }, lon: lon.map { KotlinDouble(value: $0) },
                             accuracy: accuracy.map { KotlinDouble(value: $0) })
        return replies.shakePeople(s: try await ask(call))
    }

    /// I confirmed them. Friends (the new graph) once they confirm me too within ~30 s, else nil.
    func pickShake(_ id: String) async throws -> SocialGraph? {
        let s = try await ask(api.pickShake(id: id))
        return try replies.pickedShake(s: s)
    }

    // MARK: Offline-tolerant sends (live channel, upload queue)

    /// A JSON body to [path]: the HTTP status, 0 when there was no answer (offline, timeout), 401 without a session.
    func post(path: String, body: String, method: String = "POST") async -> Int {
        guard let token else { return 401 }
        let call = ServerCall(method: method, path: path, body: body, auth: true, timeoutS: 15)
        guard let (status, reply) = await send(call, bearer: token) else { return 0 }
        if status == 401 { sessionLost(token, reply) }
        return status
    }

    // MARK: Backup of ski days (server/backup.js). Statuses: the server's, 0 when there was no answer, 401 without a session.

    func backupListing() async -> (status: Int, listing: BackupListing?) {
        let (s, data) = await bytes("GET", "/api/backup")
        guard let data, let text = String(data: data, encoding: .utf8) else { return (s, nil) }
        return (s, BackupMemory.companion.decodeListing(s: text))
    }

    func backupPut(_ id: String, _ rev: String, _ body: Data) async -> Int { await bytes("PUT", api.backupPath(id: id, rev: rev), body).status }

    func backupGet(_ id: String, _ rev: String) async -> (status: Int, data: Data?) { await bytes("GET", api.backupPath(id: id, rev: rev)) }

    func backupDelete(_ id: String, _ rev: String) async -> Int { await bytes("DELETE", api.backupPath(id: id, rev: rev)).status }

    /// Data only with a 2xx.
    private func bytes(_ method: String, _ path: String, _ body: Data? = nil) async -> (status: Int, data: Data?) {
        guard let token else { return (401, nil) }
        if Connectivity.forcedOffline { return (0, nil) }
        var req = URLRequest(url: URL(string: path, relativeTo: Self.base)!)
        req.httpMethod = method
        req.timeoutInterval = 60
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        #if !DEBUG
        if method == "PUT", UserDefaults.standard.string(forKey: "replayTrack") == nil {
            req.setValue("1", forHTTPHeaderField: "X-Pistio-Badges")
        }
        #endif
        if let body { req.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type"); req.httpBody = body }
        guard let (data, resp) = try? await URLSession.shared.data(for: req) else { return (0, nil) }
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if status == 401 { sessionLost(token, String(decoding: data, as: UTF8.self)) }
        return (status, (200..<300).contains(status) ? data : nil)
    }

    // MARK: Telemetry

    /// Diagnostic logs: with the session when there is one, without before sign-in. True once stored.
    func postLogs(_ body: String) async -> Bool { await stored("/api/logs", body, bearer: token) != nil }

    /// Lift waits measured from my track. True once stored.
    func postQueues(_ body: String) async -> Bool {
        guard let token else { return false }
        return await stored("/api/queues", body, bearer: token) != nil
    }

    /// My pace (`PaceSync.body`); the answer is the median skier. Nil when it didn't get through.
    func postPace(_ body: String) async -> String? {
        guard let token else { return nil }
        return await stored("/api/pace", body, bearer: token)
    }

    /// Live waits at [area]: the HTTP status and the raw JSON (status 0 when there was no answer:
    /// offline, timeout). Nil without a session.
    func liveQueues(area: String) async -> (status: Int, body: String)? {
        guard let token else { return nil }
        guard let (status, reply) = await send(api.liveQueues(area: area), bearer: token) else { return (0, "") }
        if status == 401 { sessionLost(token, reply) }
        return (status, reply)
    }

    /// What the resort says is open at [area] (`ServerApi.liveBoard`). Statuses as in `liveQueues`.
    func liveBoard(area: String, here: Bool) async -> (status: Int, body: String)? {
        guard let token else { return nil }
        guard let (status, reply) = await send(api.liveBoard(area: area, here: here), bearer: token) else { return (0, "") }
        if status == 401 { sessionLost(token, reply) }
        return (status, reply)
    }

    /// The answer when the server took it (2xx).
    private func stored(_ path: String, _ body: String, bearer: String?) async -> String? {
        let call = ServerCall(method: "POST", path: path, body: body, auth: true, timeoutS: 15)
        guard let (status, reply) = await send(call, bearer: bearer), (200..<300).contains(status) else { return nil }
        return reply
    }

    // MARK: HTTP

    /// The HTTP status and the answer; nil when there was none.
    private func send(_ call: ServerCall, bearer: String?) async -> (Int, String)? { try? await exchange(call, bearer) }

    /// One call, as it is. Throws without an answer.
    private func exchange(_ call: ServerCall, _ bearer: String?) async throws -> (Int, String) {
        if Connectivity.forcedOffline { throw URLError(.notConnectedToInternet) }
        guard let url = URL(string: call.path, relativeTo: Self.base) else { throw URLError(.badURL) }
        var req = URLRequest(url: url)
        req.httpMethod = call.method
        req.timeoutInterval = TimeInterval(call.timeoutS)
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        if let bearer { req.setValue("Bearer \(bearer)", forHTTPHeaderField: "Authorization") }
        if let body = call.body {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = Data(body.utf8)
        }
        let (data, resp) = try await URLSession.shared.data(for: req)
        return ((resp as? HTTPURLResponse)?.statusCode ?? 0, String(decoding: data, as: UTF8.self))
    }

    /// The answer to [call]. Throws ServerError when the server refuses it, URLError when there's no answer.
    private func ask(_ call: ServerCall) async throws -> String {
        let token = call.auth ? self.token : nil
        if call.auth && token == nil { throw ServerError(status: 401, code: "no_session") }
        let status: Int, reply: String
        do { (status, reply) = try await exchange(call, token) } catch {
            // Not when the screen that asked is gone.
            if let e = error as? URLError, e.code != .cancelled, !Connectivity.forcedOffline { report(call, 0, "url_\(e.code.rawValue)") }
            throw error
        }
        if status == 401 { sessionLost(token, reply) }
        if status >= 400 {
            let code = replies.error(s: reply) ?? "http_\(status)"
            report(call, status, code)
            throw ServerError(status: status, code: code)
        }
        // Signed out while it was on its way: the answer is about an account that's no longer on this phone.
        if call.auth && self.token != token { throw ServerError(status: 401, code: SignOut.shared.SIGNED_OUT) }
        return reply
    }

    private let failedCalls = FailedCalls()
    private func report(_ call: ServerCall, _ status: Int, _ code: String) {
        guard let l = failedCalls.failed(call: call, status: Int32(status), code: code, now: Date().epoch) else { return }
        Diag.log("server", "call_failed", ["method": l.method, "path": l.path, "status": status, "code": l.code], level: l.level)
    }
}
