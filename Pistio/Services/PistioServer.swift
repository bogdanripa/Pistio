import Foundation
import Shared

/// The Pistio friends server (server/ in the repo, on the same host as the website). It turns an
/// opened invite into a friendship on both phones and passes live locations between friends.
///
/// Signing in trades a Google ID token (valid an hour) for a Pistio session token kept on the phone.
@MainActor
final class PistioServer {
    /// Same host as the website and the invite links.
    static let base = URL(string: "https://pistioapp.com")!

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
    private func sessionLost(_ used: String?, _ reply: Data?) {
        guard let used, token == used else { return }
        token = nil
        let code = reply.flatMap { (try? JSONSerialization.jsonObject(with: $0)) as? [String: Any] }?["error"] as? String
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

    private func signedIn(_ t: String, _ reply: [String: Any]) {
        let user = reply["user"] as? [String: Any]
        knownName = user?["known"] as? Bool == true ? user?["name"] as? String : nil
        token = t
        signInNeeded = nil
    }

    func signIn(idToken: String, name: String?) async -> Bool {
        await sendSignOuts()
        var body: [String: Any] = ["idToken": idToken]
        if let name { body["name"] = name }
        guard let r = try? await call("POST", "/api/session", body, auth: false),
              let t = r["token"] as? String else { return false }
        signedIn(t, r)
        return true
    }

    /// Sign in with Apple: same session as Google. [fullName] only exists on the first sign-in.
    func signInApple(identityToken: String, authorizationCode: String?, fullName: String?) async -> Bool {
        await sendSignOuts()
        var body: [String: Any] = ["identityToken": identityToken]
        if let authorizationCode { body["authorizationCode"] = authorizationCode }
        if let fullName { body["fullName"] = fullName }
        guard let r = try? await call("POST", "/api/auth/apple", body, auth: false),
              let t = r["token"] as? String else { return false }
        signedIn(t, r)
        return true
    }

    /// Store reviewer sign-in (App/Play reviewers can't always use Google): email and password for the one
    /// review account. On success the session is kept like any other; returns the server's user id and name.
    /// Throws ServerError (401 bad_credentials, 429 too_many_requests, 404 not configured) or a network error.
    func signInReview(email: String, password: String) async throws -> (id: String, name: String) {
        await sendSignOuts()
        let r = try await call("POST", "/api/auth/review", ["email": email, "password": password], auth: false)
        guard let t = r["token"] as? String, let user = r["user"] as? [String: Any], let id = user["id"] as? String else {
            throw ServerError(status: 0, code: "bad_response")
        }
        signedIn(t, r)
        return (id, user["name"] as? String ?? "Play Reviewer")
    }

    #if DEBUG
    /// The build Mac's test accounts (server/testaccounts.js): a real server session for
    /// `google:pistio-test-<slot>`. Debug builds only; the key never ships in an app.
    func signInTest(key: String, slot: String) async throws -> (id: String, name: String) {
        await sendSignOuts()
        let r = try await call("POST", "/api/auth/test", ["key": key, "slot": slot], auth: false)
        guard let t = r["token"] as? String, let user = r["user"] as? [String: Any], let id = user["id"] as? String else {
            throw ServerError(status: 0, code: "bad_response")
        }
        signedIn(t, r)
        return (id, user["name"] as? String ?? "Test")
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
        if Connectivity.forcedOffline { return 0 }
        var body: [String: Any] = [:]
        if let push { body["pushToken"] = push }
        if everywhere { body["everywhere"] = true }
        var req = URLRequest(url: URL(string: "/api/session/end", relativeTo: Self.base)!)
        req.httpMethod = "POST"
        req.timeoutInterval = 10
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(t)", forHTTPHeaderField: "Authorization")
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        guard let (data, resp) = try? await URLSession.shared.data(for: req) else { return 0 }
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        // A success that isn't the server's (a Wi-Fi login page) signed nothing out.
        if status == 200, ((try? JSONSerialization.jsonObject(with: data)) as? [String: Any])?["ok"] as? Bool != true { return -1 }
        return status
    }

    func setName(_ name: String) async throws { _ = try await call("PUT", "/api/me", ["name": name]) }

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
            // Longer than usual: the server clears a lot, and a lost answer means asking again.
            let data = try await raw("DELETE", "/api/me", nil, auth: true, timeout: 40)
            let ok = ((try? JSONSerialization.jsonObject(with: data)) as? [String: Any])?["ok"] as? Bool ?? false
            return AccountDeletion.shared.result(status: 200, ok: ok)
        } catch { return AccountDeletion.shared.result(status: Int32(Self.status(of: error)), ok: false) }
    }

    struct Badge: Decodable {
        let kind, title: String
        let days, requiredDays, activated, requiredFriends, remaining: Int
        let badge: Int?
        let earnedOn: String?
    }

    func founderBadge() async throws -> Badge {
        if Self.demoBadge {
            return Badge(kind: "founding_skier", title: "Founding Skier", days: 3, requiredDays: 3, activated: 2, requiredFriends: 2,
                         remaining: 900, badge: 42, earnedOn: "2026-12-20")
        }
        let response = try await call("GET", "/api/badges")
        guard let list = response["badges"] as? [[String: Any]],
              let entry = list.first(where: { $0["kind"] as? String == "founding_skier" })
        else { throw ServerError(status: 0, code: "bad_response") }
        return try JSONDecoder().decode(Badge.self, from: JSONSerialization.data(withJSONObject: entry))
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
        _ = try await call("POST", "/api/badges/share", ["id": invite.id])
    }

    func register(_ i: Invite) async throws {
        var body: [String: Any] = ["id": i.id, "expiresAt": i.expiresAt]
        if let g = i.groupId { body["groupId"] = g }
        if let g = i.groupName { body["groupName"] = g }
        if let g = i.groupExpiresAt { body["groupExpiresAt"] = g.doubleValue }
        _ = try await call("POST", "/api/invites", body)
    }

    /// Friends and groups as the server knows them (a SocialGraph with no sent invites).
    func accept(inviteId: String) async throws -> SocialGraph {
        try await socialCall("POST", "/api/invites/\(Self.escape(inviteId))/accept")
    }

    func social() async throws -> SocialGraph { try await socialCall("GET", "/api/social") }

    /// Friends, groups and the friend requests waiting for an answer, in one call.
    func socialAndRequests() async throws -> (graph: SocialGraph, requests: FriendRequests, raw: String) {
        // With group messages and what I have read (server/groupchat.js).
        let s = try await text("GET", "/api/social?chat=1", nil)
        return (try PistioJson.shared.decodeServerSocial(s: s), PistioJson.shared.decodeFriendRequests(s: s), s)
    }

    /// How far my messages in [chat] have got (server/receipts.js), as it came.
    func messageReceipts(_ chat: String) async throws -> String {
        try await text("GET", "/api/message-receipts?chat=\(chat.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? "")", nil)
    }

    // MARK: Friend requests (server/friendrequests.js)

    /// People I skied near lately (or share a trip group with), not friends yet; [query] filters by name.
    func nearbyPeople(query: String) async throws -> [NearbyPerson] {
        let q = query.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        return PistioJson.shared.decodeNearbyPeople(s: try await text("GET", "/api/friend-requests/people?q=\(q)", nil))
    }

    /// A request to someone from the list ([toId]) or by exact sign-in email.
    func sendFriendRequest(toId: String? = nil, email: String? = nil) async throws -> (reply: SendRequestReply, raw: String) {
        var body: [String: Any] = [:]
        if let toId { body["toId"] = toId }
        if let email { body["email"] = email }
        let s = try await text("POST", "/api/friend-requests", body)
        return (try PistioJson.shared.decodeSendRequest(s: s), s)
    }

    /// Accept or decline one I received. The raw reply carries friends, groups and the requests left.
    func answerFriendRequest(_ id: String, accept: Bool) async throws -> String {
        try await text("POST", "/api/friend-requests/\(Self.escape(id))/\(accept ? "accept" : "decline")", nil)
    }

    /// "Sergiu accepted your friend request" was shown: the server won't list it again.
    func seenAcceptedRequest(_ id: String) async throws -> String {
        try await text("POST", "/api/friend-requests/\(Self.escape(id))/seen", nil)
    }

    func cancelFriendRequest(_ id: String) async throws -> String {
        try await text("DELETE", "/api/friend-requests/\(Self.escape(id))", nil)
    }

    /// This iPhone's APNs token, so friend requests can reach it while Pistio is closed. With this build and its
    /// channel (App Store or TestFlight), so a newer build is announced once.
    func putPushToken(_ token: String, sandbox: Bool, lang: String) async throws {
        var body: [String: Any] = ["token": token, "platform": "ios", "env": sandbox ? "sandbox" : "production", "lang": lang,
                                   "build": AppUpdate.build, "texts": true, "chat": true, "receipts": true, "tz": TimeZone.current.identifier]
        if let c = AppUpdate.channel { body["channel"] = c }
        _ = try await call("PUT", "/api/push-token", body)
        if !signOuts.isEmpty { signOuts = SignOut.shared.keepPush(pending: signOuts) }
    }

    /// The newest build on [channel] (appstore, testflight), or nil. No sign-in needed.
    static func latestBuild(channel: String) async -> (version: String, build: Int, url: URL)? {
        if Connectivity.forcedOffline { return nil }
        guard let url = URL(string: "/api/app/latest?channel=\(channel)", relativeTo: base) else { return nil }
        var req = URLRequest(url: url, timeoutInterval: 10)
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        guard let (data, resp) = try? await URLSession.shared.data(for: req), (resp as? HTTPURLResponse)?.statusCode == 200,
              let j = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              let build = j["build"] as? Int, let version = j["version"] as? String,
              let link = (j["url"] as? String).flatMap(URL.init(string:)) else { return nil }
        return (version, build, link)
    }

    func deletePushToken(_ token: String) async {
        _ = try? await call("DELETE", "/api/push-token", ["token": token])
    }

    func removeFriend(_ id: String) async throws { _ = try await call("DELETE", "/api/friends/\(Self.escape(id))") }

    // MARK: Blocking and reporting (server/moderation.js)

    /// Block someone: no longer friends, neither sees nor messages the other. The raw reply lists who I blocked.
    func block(_ userId: String) async throws -> String { try await text("POST", "/api/blocks", ["userId": userId]) }

    func unblock(_ userId: String) async throws -> String { try await text("DELETE", "/api/blocks/\(Self.escape(userId))", nil) }

    /// Report what they typed to me (the server keeps a copy of the last messages for us to read).
    func reportMessages(id: String, userId: String) async throws {
        _ = try await call("POST", "/api/message-reports", ["id": id, "userId": userId])
    }

    func leaveGroup(_ id: String) async throws { _ = try await call("POST", "/api/groups/\(Self.escape(id))/leave") }

    // MARK: Groups (server/groups.js)

    /// A lasting group with some of my friends (the id is made on the phone, so a retry is harmless).
    func createGroup(id: String, name: String, memberIds: [String]) async throws -> SocialGraph {
        try await socialCall("POST", "/api/groups", ["id": id, "name": name, "memberIds": memberIds])
    }

    /// Any member adds their friends; they're told.
    func addGroupMembers(_ groupId: String, memberIds: [String]) async throws -> SocialGraph {
        try await socialCall("POST", "/api/groups/\(Self.escape(groupId))/members", ["memberIds": memberIds])
    }

    /// The creator removes someone (they're told).
    func removeGroupMember(_ groupId: String, userId: String) async throws -> SocialGraph {
        try await socialCall("DELETE", "/api/groups/\(Self.escape(groupId))/members/\(Self.escape(userId))")
    }

    func renameGroup(_ groupId: String, name: String) async throws -> SocialGraph {
        try await socialCall("PUT", "/api/groups/\(Self.escape(groupId))", ["name": name])
    }

    /// The group's link, made once and kept for the group's life; [reset] (creator only) replaces it.
    func groupLink(_ groupId: String, reset: Bool = false) async throws -> Invite {
        let r = try await call("POST", "/api/groups/\(Self.escape(groupId))/link", reset ? ["reset": true] : [:])
        guard let o = r["invite"] as? [String: Any], let id = o["id"] as? String, let from = o["fromId"] as? String,
              let exp = o["expiresAt"] as? Double else { throw ServerError(status: 500, code: "bad_reply") }
        return Invite(id: id, fromId: from, fromName: o["fromName"] as? String ?? "", groupId: groupId,
                      groupName: o["groupName"] as? String, groupExpiresAt: nil, resortId: nil,
                      createdAt: o["createdAt"] as? Double ?? Date().epoch, expiresAt: exp, link: true)
    }

    /// The creator turns the link off: whoever has it can't join any more.
    func turnOffGroupLink(_ groupId: String) async throws { _ = try await call("DELETE", "/api/groups/\(Self.escape(groupId))/link") }

    func putLocation(_ c: Coordinate, altitude: Double?, activity: ActivityKind, way: String?, battery: Int?, area: String? = nil,
                     dayStart: Double? = nil, areaName: String? = nil) async throws {
        var body: [String: Any] = ["lat": c.latitude, "lon": c.longitude, "activity": activity.name]
        // When my recording started: the server tells friends at the same area once ("Filip started skiing").
        if let dayStart { body["dayStart"] = dayStart }
        if let areaName { body["areaName"] = areaName }
        if let altitude { body["alt"] = altitude }
        if let way { body["way"] = way }
        if let battery { body["battery"] = battery }
        if let area { body["area"] = area }
        _ = try await call("PUT", "/api/location", body)
    }

    /// Whether I hear when friends start skiing. -> the value the server keeps.
    func setNotifications(friendDays: Bool) async throws {
        _ = try await call("PUT", "/api/notifications", ["friendDays": friendDays])
    }

    func wayReports(area: String, vote: WayVote?) async throws -> String {
        if let vote {
            let body = try JSONSerialization.jsonObject(with: Data(vote.body().utf8)) as? [String: Any]
            return try await text("PUT", "/api/community/reports", body)
        }
        let id = area.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        return try await text("GET", "/api/community/reports?area=\(id)", nil)
    }

    // MARK: Conditions, webcams, notification settings, arrival (server/conditions.js, reengage.js)

    /// GET /api/conditions for one ski area (ConditionsQuery's query string). Asked only when a panel or page opens.
    func conditions(_ q: ConditionsAsk) async throws -> ResortConditions {
        guard let c = PistioJson.shared.decodeConditions(s: try await text("GET", q.path, nil)) else {
            throw ServerError(status: 0, code: "bad_reply")
        }
        return c
    }

    /// "How is it?": 403 not_on_the_slopes unless I'm recording at a ski area.
    func reportCondition(_ kind: ReportKind) async throws { _ = try await call("POST", "/api/conditions/reports", ["kind": kind.wire]) }

    func suggestWebcam(name: String, at c: Coordinate, alt: Double?, url: String, isImage: Bool) async throws {
        var body: [String: Any] = ["name": name, "lat": c.latitude, "lon": c.longitude, isImage ? "imageUrl" : "pageUrl": url]
        if let alt { body["alt"] = alt }
        _ = try await call("POST", "/api/webcams", body)
    }

    func reportWebcam(_ id: String, _ problem: WebcamProblem) async throws {
        _ = try await call("POST", "/api/webcams/\(Self.escape(id))/report", ["reason": problem.key])
    }

    // MARK: Events (server/events.js)

    /// Every listing ahead, with who it's for; and one by its address. No sign-in needed.
    func events() async throws -> String { String(decoding: try await raw("GET", "/api/events", nil, auth: false), as: UTF8.self) }
    func event(_ slug: String) async throws -> String {
        String(decoding: try await raw("GET", "/api/events/\(Self.escape(slug))", nil, auth: false), as: UTF8.self)
    }
    func savedEvents() async throws -> String { try await text("GET", "/api/event-saves", nil) }
    func reportEventMessage(_ id: String) async throws { _ = try await call("POST", "/api/event-messages/\(Self.escape(id))/report") }
    /// `friends`: "I'm going" was tapped where it says that friends see it.
    func saveEvent(_ id: String, _ on: Bool, friends: Bool) async throws { _ = try await call(on ? "PUT" : "DELETE", "/api/event-saves/\(Self.escape(id))", on && friends ? ["friends": true] : nil) }
    func sawEvents(_ ids: [String]) async throws { _ = try await call("POST", "/api/events/seen", ["ids": ids]) }
    func homeCountry() async throws -> String? { try await call("GET", "/api/home-country")["country"] as? String }
    func setHomeCountry(_ code: String?) async throws { _ = try await call("PUT", "/api/home-country", ["country": code ?? NSNull()]) }
    /// The country this phone's connection comes from, only to fill in "Where do you live?".
    func connectionCountry() async -> String? { (try? await call("GET", "/api/country-guess"))?["country"] as? String }

    func notificationPrefs() async throws -> NotifyPrefs {
        guard let p = PistioJson.shared.decodeNotificationPrefs(s: try await text("GET", "/api/notifications", nil)) else {
            throw ServerError(status: 0, code: "bad_reply")
        }
        return p
    }

    func setNotificationPref(_ key: String, _ on: Bool) async throws -> NotifyPrefs {
        guard let p = PistioJson.shared.decodeNotificationPrefs(s: try await text("PUT", "/api/notifications", [key: on])) else {
            throw ServerError(status: 0, code: "bad_reply")
        }
        return p
    }

    /// The ski area I'm staying at (not where I am), for the 7 AM weather briefing (server/briefing.js).
    func putStay(_ token: String, area: ResortInfo, top: StayPoint, monitored: Bool, seenAt: Double) async throws {
        var point: [String: Any] = ["lat": top.lat, "lon": top.lon]
        if let alt = top.alt { point["alt"] = alt.doubleValue }
        let c = area.box.center
        _ = try await call("PUT", "/api/stay", ["token": token, "area": area.id, "areaName": area.name, "lat": c.latitude, "lon": c.longitude,
                                                "top": point, "tz": TimeZone.current.identifier,
                                                "monitored": monitored, "seenAt": seenAt])
    }

    func deleteStay(_ token: String) async throws { _ = try await call("DELETE", "/api/stay", ["token": token]) }

    /// Just arrived at a ski area: friends skiing here right now. My position is used for the check only.
    func arrival(area: String, at c: Coordinate) async throws -> [ArrivalFriend] {
        PistioJson.shared.decodeArrival(s: try await text("POST", "/api/arrival", ["area": area, "lat": c.latitude, "lon": c.longitude]))
    }

    struct Location {
        let id: String, name: String
        let position: Coordinate?
        let activity: ActivityKind?
        let way: String?
        let battery: Int?
        var charging: Bool? = nil
        let paused: Bool
        /// Recording a day right now (nil from an older server).
        let skiing: Bool?
        let updatedAt: Date
        /// Where they're navigating to, with their ETA (servers from before this field send none).
        var heading: HeadingTo? = nil
        /// Standing on the same spot since, nil while moving (servers from before this field send none).
        var stillSince: Date? = nil
        /// A friend, or only in a group with me (shown in group mode only). Older servers: friends only.
        var isFriend = true
    }

    /// Friends at the same ski area as me. [here]: where I am now and which ski area, for before my day
    /// starts (my last shared position is old then); used by the server for that check only, never stored.
    func locations(here: (Coordinate, String?)? = nil) async throws -> [Location] {
        var path = "/api/locations"
        if let (c, area) = here {
            path += String(format: "?lat=%.5f&lon=%.5f", c.latitude, c.longitude)
            if let area, let a = area.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed.subtracting(CharacterSet(charactersIn: "&=+?#"))) {
                path += "&area=\(a)"
            }
        }
        let r = try await call("GET", path)
        let list = r["friends"] as? [[String: Any]] ?? []
        let kinds: [ActivityKind] = [.skiing, .lift, .stopped]
        return list.compactMap { o in
            guard let id = o["id"] as? String, let name = o["name"] as? String,
                  let updated = o["updatedAt"] as? Double else { return nil }
            let pos: Coordinate? = {
                guard let lat = o["lat"] as? Double, let lon = o["lon"] as? Double else { return nil }
                return Coordinate(latitude: lat, longitude: lon)
            }()
            return Location(id: id, name: name, position: pos,
                            activity: (o["activity"] as? String).flatMap { a in kinds.first { $0.name == a } },
                            way: o["way"] as? String, battery: o["battery"] as? Int, charging: o["charging"] as? Bool,
                            paused: o["paused"] as? Bool ?? false, skiing: o["skiing"] as? Bool,
                            updatedAt: Date(timeIntervalSince1970: updated),
                            heading: (o["heading"] as? [String: Any]).flatMap { h in
                                (try? JSONSerialization.data(withJSONObject: h)).flatMap { HeadingTo.companion.decode(s: String(data: $0, encoding: .utf8)) }
                            },
                            stillSince: (o["stillSince"] as? Double).map { Date(timeIntervalSince1970: $0) },
                            isFriend: o["friend"] as? Bool ?? true)
        }
    }

    // MARK: Share a ride (server/rideshare.js)

    /// I'm navigating to [d] and share it with friends live at this ski area.
    func createShare(_ d: ShareDestination, area: String?) async throws -> RideShare {
        var dest: [String: Any] = ["lat": d.lat, "lon": d.lon, "name": d.name]
        if let k = d.kind { dest["kind"] = k }
        if let r = d.ref { dest["ref"] = r }
        var body: [String: Any] = ["destination": dest]
        if let area { body["area"] = area }
        return try PistioJson.shared.decodeRideShare(s: try await text("POST", "/api/shares", body))
    }

    /// Friends' shares I can follow, the one I follow, and my own with its followers.
    func shares() async throws -> RideSharesReply {
        try PistioJson.shared.decodeRideShares(s: try await text("GET", "/api/shares", nil))
    }

    func followShare(_ id: String) async throws -> RideShare {
        try PistioJson.shared.decodeRideShare(s: try await text("POST", "/api/shares/\(Self.escape(id))/follow", nil))
    }

    func unfollowShare(_ id: String) async throws { _ = try await call("DELETE", "/api/shares/\(Self.escape(id))/follow") }

    func endShare(_ id: String) async throws { _ = try await call("POST", "/api/shares/\(Self.escape(id))/end") }

    private func text(_ method: String, _ path: String, _ body: [String: Any]?) async throws -> String {
        let data = try await raw(method, path, body, auth: true)
        guard let s = String(data: data, encoding: .utf8) else { throw ServerError(status: 0, code: "bad_reply") }
        return s
    }

    // MARK: Photo

    /// A picture as the server gives it (an https URL, or a path to a photo someone uploaded) as a URL.
    static func pictureURL(_ picture: String?) -> URL? {
        guard let picture, !picture.isEmpty else { return nil }
        return URL(string: picture, relativeTo: base)?.absoluteURL
    }

    /// My picture as friends see it, and whether it's one I uploaded (rather than Google's).
    func me() async throws -> (picture: String?, custom: Bool) {
        let o = try await call("GET", "/api/me")
        return (o["picture"] as? String, o["customPhoto"] as? Bool ?? false)
    }

    /// Uploads my own photo (JPEG, ≤400 KB) instead of Google's; returns the new picture.
    func uploadPhoto(_ jpeg: Data) async throws -> String? {
        let data = try await raw("PUT", "/api/me/photo", ["image": jpeg.base64EncodedString()], auth: true, timeout: 40)
        return ((try? JSONSerialization.jsonObject(with: data)) as? [String: Any])?["picture"] as? String
    }

    /// Back to the Google photo; returns it (nil if there's none).
    func deletePhoto() async throws -> String? {
        try await call("DELETE", "/api/me/photo")["picture"] as? String
    }

    // MARK: Shake to add a friend

    struct ShakePerson: Identifiable, Hashable { let id: String; let name: String; var picture: String? = nil }

    /// I shook my phone: who else shook at the same moment nearby (any platform). Waits up to ~10 s.
    func shake(lat: Double?, lon: Double?, accuracy: Double?) async throws -> [ShakePerson] {
        var body: [String: Any] = [:]
        if let lat, let lon { body["lat"] = lat; body["lon"] = lon }
        if let accuracy { body["accuracy"] = accuracy }
        let data = try await raw("POST", "/api/shake", body, auth: true, timeout: 25)
        let people = ((try? JSONSerialization.jsonObject(with: data)) as? [String: Any])?["people"] as? [[String: Any]] ?? []
        return people.compactMap { p in (p["id"] as? String).map { ShakePerson(id: $0, name: p["name"] as? String ?? "", picture: p["picture"] as? String) } }
    }

    /// I confirmed them. Friends (the new graph) once they confirm me too within ~30 s, else nil.
    func pickShake(_ id: String) async throws -> SocialGraph? {
        let data = try await raw("POST", "/api/shake/pick", ["id": id], auth: true, timeout: 45)
        let matched = ((try? JSONSerialization.jsonObject(with: data)) as? [String: Any])?["matched"] as? Bool ?? false
        guard matched, let s = String(data: data, encoding: .utf8) else { return nil }
        return try PistioJson.shared.decodeServerSocial(s: s)
    }

    // MARK: Offline-tolerant sends (live channel, upload queue)

    /// A JSON body to [path]: the HTTP status, 0 when there was no answer (offline, timeout), 401 without a session.
    func post(path: String, body: String, method: String = "POST") async -> Int {
        guard let token else { return 401 }
        if Connectivity.forcedOffline { return 0 }
        var req = URLRequest(url: URL(string: path, relativeTo: Self.base)!)
        req.httpMethod = method
        req.timeoutInterval = 15
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.httpBody = body.data(using: .utf8)
        guard let (data, resp) = try? await URLSession.shared.data(for: req) else { return 0 }
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if status == 401 { sessionLost(token, data) }
        return status
    }

    // MARK: Backup of ski days (server/backup.js). Statuses: the server's, 0 when there was no answer, 401 without a session.

    func backupListing() async -> (status: Int, listing: BackupListing?) {
        let (s, data) = await bytes("GET", "/api/backup")
        guard let data, let text = String(data: data, encoding: .utf8) else { return (s, nil) }
        return (s, BackupMemory.companion.decodeListing(s: text))
    }

    func backupPut(_ id: String, _ rev: String, _ body: Data) async -> Int { await bytes("PUT", Self.backupPath(id, rev), body).status }

    func backupGet(_ id: String, _ rev: String) async -> (status: Int, data: Data?) { await bytes("GET", Self.backupPath(id, rev)) }

    func backupDelete(_ id: String, _ rev: String) async -> Int { await bytes("DELETE", Self.backupPath(id, rev)).status }

    private static func backupPath(_ id: String, _ rev: String) -> String { "/api/backup/days/\(escape(id))/\(escape(rev))" }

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
        if status == 401 { sessionLost(token, data) }
        return (status, (200..<300).contains(status) ? data : nil)
    }

    // MARK: Telemetry

    /// Diagnostic logs: with the session when there is one, without before sign-in. True once stored.
    func postLogs(_ body: String) async -> Bool { await rawString("POST", "/api/logs", body, bearer: token) != nil }

    /// Lift waits measured from my track. True once stored.
    func postQueues(_ body: String) async -> Bool {
        guard let token else { return false }
        return await rawString("POST", "/api/queues", body, bearer: token) != nil
    }

    /// My pace (`PaceSync.body`); the answer is the median skier. Nil when it didn't get through.
    func postPace(_ body: String) async -> String? {
        guard let token else { return nil }
        return await rawString("POST", "/api/pace", body, bearer: token)
    }

    /// Live waits at [area]: the HTTP status and the raw JSON (status 0 when there was no answer:
    /// offline, timeout). Nil without a session.
    func liveQueues(area: String) async -> (status: Int, body: String)? {
        guard let token else { return nil }
        if Connectivity.forcedOffline { return (0, "") }
        let q = area.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? area
        var req = URLRequest(url: URL(string: "/api/queues?area=\(q)", relativeTo: Self.base)!)
        req.timeoutInterval = 15
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        guard let (data, resp) = try? await URLSession.shared.data(for: req) else { return (0, "") }
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if status == 401 { sessionLost(token, data) }
        return (status, String(data: data, encoding: .utf8) ?? "")
    }

    private func rawString(_ method: String, _ path: String, _ body: String?, bearer: String?) async -> String? {
        if Connectivity.forcedOffline { return nil }
        var req = URLRequest(url: URL(string: path, relativeTo: Self.base)!)
        req.httpMethod = method
        req.timeoutInterval = 15
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        if let bearer { req.setValue("Bearer \(bearer)", forHTTPHeaderField: "Authorization") }
        if let body { req.setValue("application/json", forHTTPHeaderField: "Content-Type"); req.httpBody = body.data(using: .utf8) }
        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              let status = (resp as? HTTPURLResponse)?.statusCode, (200..<300).contains(status) else { return nil }
        return String(data: data, encoding: .utf8) ?? ""
    }

    // MARK: HTTP

    private func socialCall(_ method: String, _ path: String, _ body: [String: Any]? = nil) async throws -> SocialGraph {
        let data = try await raw(method, path, body, auth: true)
        guard let s = String(data: data, encoding: .utf8) else { throw ServerError(status: 0, code: "bad_reply") }
        return try PistioJson.shared.decodeServerSocial(s: s)
    }

    private func call(_ method: String, _ path: String, _ body: [String: Any]? = nil, auth: Bool = true) async throws -> [String: Any] {
        let data = try await raw(method, path, body, auth: auth)
        return (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
    }

    private func raw(_ method: String, _ path: String, _ body: [String: Any]?, auth: Bool, timeout: TimeInterval = 15) async throws -> Data {
        let token = auth ? self.token : nil
        if auth && token == nil { throw ServerError(status: 401, code: "no_session") }
        if Connectivity.forcedOffline { throw URLError(.notConnectedToInternet) }
        var req = URLRequest(url: URL(string: path, relativeTo: Self.base)!)
        req.httpMethod = method
        req.timeoutInterval = timeout
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        if let token { req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let body {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = try JSONSerialization.data(withJSONObject: body)
        }
        let (data, resp) = try await URLSession.shared.data(for: req)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if status == 401 && auth { sessionLost(token, data) }
        // Signed out while it was on its way: the answer is about an account that's no longer on this phone.
        if auth && status < 400 && self.token != token { throw ServerError(status: 401, code: SignOut.shared.SIGNED_OUT) }
        if status >= 400 {
            let code = ((try? JSONSerialization.jsonObject(with: data)) as? [String: Any])?["error"] as? String
            // Every failed call, by path shape (ids dropped) and code; not the logs upload itself.
            if !path.hasPrefix("/api/logs") {
                let shape = path.split(separator: "?").first.map(String.init)?.split(separator: "/").map { $0.count > 20 || $0.allSatisfy(\.isNumber) ? ":id" : String($0) }.joined(separator: "/") ?? ""
                Task { @MainActor in Diag.log("server", "call_failed", ["method": method, "path": shape, "status": status, "code": code ?? ""], level: status >= 500 ? "error" : "warn") }
            }
            throw ServerError(status: status, code: code ?? "http_\(status)")
        }
        return data
    }

    private static func escape(_ s: String) -> String {
        s.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed.subtracting(CharacterSet(charactersIn: "/"))) ?? s
    }
}
