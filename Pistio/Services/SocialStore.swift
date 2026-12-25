import Foundation
import Observation
import Shared

/// What to tell someone who just opened an invite link.
struct InviteWelcome: Identifiable {
    let id = UUID()
    let invite: Invite
    let result: AcceptResult
    let text: String
    /// False when the server couldn't connect us (old link, expired, offline): nothing changed.
    var connected = true
    var joined: Bool { connected && (result.outcome == .joined || result.outcome == .alreadyFriends) }
}

/// Friends, groups, sent invites and lift/slope nicknames, stored on the phone in the same JSON
/// format as Android, and synced with the friends server: invites I send are registered there,
/// opening one makes us friends on both phones, and the server's friend list wins on every sync.
/// What changes and when is decided in the shared SocialBook; here are the files, the calls and what the views watch.
@MainActor
@Observable
final class SocialStore {
    private(set) var graph = SocialGraph(friends: [], groups: [], sentInvites: [])
    private(set) var aliases: [Alias] = []
    /// Shown once after opening an invite.
    var welcome: InviteWelcome?
    /// Friend requests waiting for an answer: ones I got (Accept / Decline) and ones I sent ("Waiting for Sergiu").
    private(set) var requests = FriendRequests(incoming: [], outgoing: [], accepted: [], skiing: [])
    /// "Filip started skiing" notes already shown in the app (kept on this phone; no call to the server).
    private(set) var seenFriendDays: Set<String> = Set(UserDefaults.standard.stringArray(forKey: "seenFriendDays") ?? [])
    /// Requests the skier answered "Later" to since the app last came to the front.
    var putOff: Set<String> = []
    /// A line to show after sending or answering a request ("Request sent…", "You and Bogdan are now friends.").
    var requestNote: String?

    /// People I blocked, as the server last said (the Friends tab lists them, to unblock).
    private(set) var blocked: [RequestPerson] = []

    @ObservationIgnored let server: PistioServer
    /// Called with friends who appeared in a sync (someone opened my invite on their phone).
    @ObservationIgnored var onNewFriends: ([Shared.Friend]) -> Void = { _ in }
    /// Called after the friends or groups change (synced, added, removed).
    @ObservationIgnored var onChange: () -> Void = {}
    /// Called with every GET /api/social reply (quick messages ride along with it).
    @ObservationIgnored var onSocialReply: (String) -> Void = { _ in }
    @ObservationIgnored private let dir = FileStore.directory("social")

    init(server: PistioServer) { self.server = server }

    @ObservationIgnored private lazy var book: SocialBook = {
        let d = UserDefaults.standard
        return SocialBook(graph: FileStore.readText(graphURL), requests: FileStore.readText(requestsURL), seenDays: Set(d.stringArray(forKey: "seenFriendDays") ?? []),
                          mode: Self.loadMode(), madeUp: madeUp) { [weak self] part in
            self?.changed(part)
        }
    }()
    private var now: Double { Date().epoch }

    /// Saved and shown.
    private func changed(_ part: SocialBook.Part) {
        let d = UserDefaults.standard
        switch part {
        case .graph:
            let count = graph.friends.count
            graph = book.graph
            write(book.graphJson, to: graphURL)
            if graph.friends.count != count { onChange() }
        case .requests:
            requests = book.requests
            write(book.requestsJson, to: requestsURL)
        case .seenDays:
            seenFriendDays = book.seenDays
            if !fake { d.set(Array(seenFriendDays), forKey: "seenFriendDays") }
        case .mode:
            let other = mode.groupId != book.mode.groupId
            mode = book.mode
            d.set(mode.groupId, forKey: "skiModeGroup")
            d.set(mode.lastActiveAt, forKey: "skiModeAt")
            if other { onModeChange() }
        case .blocked:
            blocked = book.blocked
        default: break
        }
    }

    private func write(_ text: String?, to url: URL) {
        if let text { FileStore.writeText(text, to: url) } else { FileStore.remove(url) }
    }

    private var graphURL: URL { dir.appendingPathComponent("social.json") }
    private var aliasURL: URL { dir.appendingPathComponent("aliases.json") }
    private var requestsURL: URL { dir.appendingPathComponent("requests.json") }

    func load() {
        if let a = FileStore.read(aliasURL, { try PistioJson.shared.decodeAliases(s: $0) }) { aliases = a }
        graph = book.graph
        requests = book.requests
        seenFriendDays = book.seenDays
        #if DEBUG
        // The request answered "Later": the Friends tab with the accepted banner.
        if fake, UserDefaults.standard.string(forKey: "fakeFriendScene") == "friends" { putOff = ["fake-in"] }
        #endif
    }

    /// Simulator screenshots (launch with -fakeFriendRequests YES): one request in, one out. Never in App Store builds.
    private var madeUp: FriendRequests? {
        #if DEBUG
        guard fake else { return nil }
        let day = UserDefaults.standard.string(forKey: "fakeFriendScene") == "day"
        if ReelScene.on {
            return FriendRequests(incoming: [], outgoing: [], accepted: [],
                                  skiing: [FriendSkiing(id: "reel-day1", friendId: "demo-emma", name: "Emma", areaName: ReelScene.town, at: now - 120),
                                           FriendSkiing(id: "reel-day2", friendId: "demo-jack", name: "Jack", areaName: ReelScene.town, at: now - 60)])
        }
        return FriendRequests(
            incoming: day ? [] : [FriendRequest(id: "fake-in", from: RequestPerson(id: "fake:bogdan", name: "Bogdan", picture: nil), to: nil, createdAt: now - 600)],
            outgoing: [FriendRequest(id: "fake-out", from: nil, to: RequestPerson(id: "fake:sergiu", name: "Sergiu", picture: nil), createdAt: now - 300)],
            accepted: day ? [] : [FriendRequest(id: "fake-ok", from: nil, to: RequestPerson(id: "fake:ana", name: "Ana", picture: nil), createdAt: now - 60)],
            skiing: [FriendSkiing(id: "fake-day1", friendId: "fake:filip", name: "Filip", areaName: "Madonna di Campiglio", at: now - 120),
                     FriendSkiing(id: "fake-day2", friendId: "fake:daniel", name: "Daniel", areaName: "Madonna di Campiglio", at: now - 60)])
        #else
        return nil
        #endif
    }

    private var fake: Bool {
        #if DEBUG
        return UserDefaults.standard.bool(forKey: "fakeFriendRequests")
        #else
        return false
        #endif
    }

    // MARK: Friend requests

    /// "Bogdan wants to be your friend" → Accept / Decline.
    func answer(_ r: FriendRequest, accept: Bool, lang: Lang) {
        let name = r.from?.name ?? ""
        book.answered(r: r)
        Diag.log("friends", accept ? "request_accepted" : "request_declined")
        guard !fake else {
            if accept { requestNote = FriendRequestPrompt.shared.accepted(name: name, lang: lang) }
            return
        }
        let server = self.server, account = book.account
        Task {
            do {
                book.reply(raw: try await server.answerFriendRequest(r.id, accept: accept), account: account)
                if accept, account == book.account { requestNote = FriendRequestPrompt.shared.accepted(name: name, lang: lang) }
            } catch {
                Diag.log("friends", "request_answer_failed", ["status": PistioServer.status(of: error)], level: "warn")
                await sync(meName: nil)
            }
        }
    }

    /// "Filip started skiing" was shown.
    func friendDaysSeen(_ list: [FriendSkiing]) {
        book.daysSeen(list: list)
        Diag.log("friends", "friend_day_seen", ["count": list.count])
    }

    /// "Sergiu accepted your friend request" was shown: not again, on any of my phones.
    func acceptedSeen(_ r: FriendRequest) {
        book.acceptedSeen(r: r)
        Diag.log("friends", "accepted_seen")
        guard !fake else { return }
        let server = self.server
        Task { _ = try? await server.seenAcceptedRequest(r.id) }
    }

    /// The sender takes back a request ("Waiting for Sergiu" → Cancel).
    func cancel(_ r: FriendRequest) {
        book.cancelled(r: r)
        Diag.log("friends", "request_cancelled")
        guard !fake else { return }
        let server = self.server, account = book.account
        Task { if let s = try? await server.cancelFriendRequest(r.id) { book.reply(raw: s, account: account) } }
    }

    /// Sends a request to someone from "people you skied near" or by exact email; returns what to tell the sender.
    func sendRequest(toId: String?, email: String?, typed: String, lang: Lang) async -> (ok: Bool, text: String) {
        let account = book.account
        do {
            let (reply, raw) = try await server.sendFriendRequest(toId: toId, email: email)
            Diag.log("friends", "request_sent", ["via": email != nil ? "email" : "nearby", "status": reply.status])
            book.sent(reply: reply, raw: raw, account: account)
            return (reply.status != "no_match", FriendRequestPrompt.shared.sendResult(reply: reply, typed: typed, lang: lang))
        } catch {
            let status = PistioServer.status(of: error)
            Diag.log("friends", "request_send_failed", ["status": status], level: "warn")
            let busy = status == 429
            return (false, busy ? (lang.texts.tooManyRequestsTryAgain)
                               : (lang.texts.couldntReachPistioTryAgain))
        }
    }

    var activeGroups: [SkiGroup] { graph.activeGroups(now: now) }

    func createInvite(meId: String, meName: String, group: SkiGroup?, resortId: String?) -> InviteResult {
        let r = book.invite(meId: meId, meName: meName, group: group, resortId: resortId, now: now)
        // Registered before the friend can open it (they need a moment to tap the link).
        let server = self.server, invite = r.invite
        Task { try? await server.register(invite) }
        return r
    }

    /// Handles an opened link. Returns false if it isn't an invite.
    @discardableResult
    func open(_ link: String, meId: String, lang: Lang) -> Bool {
        guard let invite = Invites.shared.parse(text: link) else { return false }
        let result = graph.accept(invite: invite, meId: meId, now: now)
        let localOnly = result.outcome == .ownInvite || result.outcome == .expired
        if localOnly || !server.hasSession {
            // Nothing to ask the server (or no session yet, e.g. a guest): keep it on this phone.
            if !localOnly { book.acceptedHere(result: result) }
            welcome = InviteWelcome(invite: invite, result: result,
                                    text: Invites.shared.welcome(result: result, invite: invite, lang: lang))
            return true
        }
        let account = book.account
        Task {
            do {
                let st = try await server.accept(inviteId: invite.id)
                guard account == book.account else { return }
                book.server(friends: st.friends, groups: st.groups, account: account)
                welcome = InviteWelcome(invite: invite, result: result,
                                        text: Invites.shared.welcome(result: result, invite: invite, lang: lang))
            } catch {
                guard account == book.account else { return }
                let code = (error as? PistioServer.ServerError)?.code ?? "offline"
                welcome = InviteWelcome(invite: invite, result: result,
                                        text: Invites.shared.notConnected(invite: invite, error: code, lang: lang),
                                        connected: false)
            }
        }
        return true
    }

    /// Pulls friends and groups from the server and re-registers my open invites (in case one was
    /// made offline). Called at launch and when the app comes back to the foreground.
    func sync(meName: String?) async {
        guard server.hasSession else { return }
        if let meName { try? await server.setName(meName) }
        for i in book.openInvites(now: now) where graph.sentInvites.contains(where: { $0.id == i.id }) { try? await server.register(i) }
        for g in book.pendingGroups { await pushGroup(g.id) }
        let account = book.account
        guard let raw = try? await server.socialSync(), let got = book.sync(raw: raw, account: account) else { return }
        if got.newRequests > 0 { Diag.log("friends", "request_received", ["count": Int(got.newRequests)]) }
        if !got.newFriends.isEmpty { onNewFriends(got.newFriends) }
        onSocialReply(raw)
    }

    /// Signed out: friends, groups, invites and requests go from this phone (the server has them for the next sign-in).
    /// Lift and slope nicknames stay: only this phone has them, and they work only for the account that made them.
    func clear() {
        book.clear()
        putOff = []
        welcome = nil
        requestNote = nil
        groupNote = nil
    }

    /// Friends and groups straight from a server reply (e.g. after shaking phones together).
    func apply(server st: SocialGraph) {
        book.server(friends: st.friends, groups: st.groups, account: book.account)
    }

    // MARK: Groups

    /// Friends mode or one group (see SkiMode), kept on this phone across days.
    private(set) var mode: SkiModeState = SocialStore.loadMode()
    /// Called when the mode changes (the map re-filters who it shows).
    @ObservationIgnored var onModeChange: () -> Void = {}
    /// What a group action last said ("Couldn't reach Pistio…").
    var groupNote: String?

    /// The group I'm skiing with (group mode), or nil for friends mode.
    var skiGroup: SkiGroup? { SkiMode.shared.group(graph: graph, state: mode, now: now) }

    private static func loadMode() -> SkiModeState {
        let d = UserDefaults.standard
        return SkiModeState(groupId: d.string(forKey: "skiModeGroup"), lastActiveAt: d.double(forKey: "skiModeAt"))
    }

    /// "Friends nearby" (nil) or a group.
    func choose(groupId: String?) {
        Diag.log("friends", "mode", ["group": groupId != nil])
        book.choose(groupId: groupId, now: now)
    }

    /// Recording: group mode stays on (three days without skiing turn it off).
    func skied() { book.skied(now: now) }

    /// A friend or someone in one of my groups, with their name and photo.
    func person(_ id: String) -> GroupMember? { book.person(id: id) }

    /// Everyone I can message: friends, and people in a group with me.
    var linkedIds: Set<String> { book.linkedIds(now: now) }

    /// A lasting group with some of my friends. Made on the phone first, so it works offline.
    @discardableResult
    func createGroup(name: String, friendIds: [String], meId: String, meName: String, activate: Bool = false) -> String {
        let id = UUID().uuidString.lowercased()
        book.createGroup(id: id, name: name, meId: meId, meName: meName, friendIds: friendIds, now: now)
        if activate { choose(groupId: id) }
        Diag.log("friends", "group_created", ["members": friendIds.count])
        Task { await pushGroup(id) }
        return id
    }

    private func pushGroup(_ id: String) async {
        guard server.hasSession, let g = book.pendingGroup(id: id) else { return }
        let account = book.account
        if let st = try? await server.createGroup(id: g.id, name: g.name, memberIds: g.memberIds) {
            book.server(friends: st.friends, groups: st.groups, account: account)
        }
    }

    private func groupCall(_ lang: Lang, _ call: @escaping () async throws -> SocialGraph) {
        let account = book.account
        Task {
            do {
                let st = try await call()
                book.server(friends: st.friends, groups: st.groups, account: account)
            } catch { if account == book.account { groupNote = Self.offline(lang) } }
        }
    }

    func addMembers(_ group: SkiGroup, friendIds: [String], lang: Lang) {
        guard !friendIds.isEmpty else { return }
        groupCall(lang) { [server] in try await server.addGroupMembers(group.id, memberIds: friendIds) }
    }

    func removeMember(_ group: SkiGroup, userId: String, lang: Lang) {
        groupCall(lang) { [server] in try await server.removeGroupMember(group.id, userId: userId) }
    }

    func rename(_ group: SkiGroup, to name: String, lang: Lang) {
        groupCall(lang) { [server] in try await server.renameGroup(group.id, name: name) }
    }

    /// The text to share (a WhatsApp group, say): the group's link with a line about it. Nil offline.
    func groupLinkMessage(_ group: SkiGroup, reset: Bool = false, lang: Lang) async -> String? {
        if group.pending { await pushGroup(group.id) }
        do {
            let inv = try await server.groupLink(group.id, reset: reset)
            Diag.log("friends", reset ? "group_link_reset" : "group_link_shared")
            return Invites.shared.message(invite: inv, link: Invites.shared.link(invite: inv), lang: lang)
        } catch {
            groupNote = Self.offline(lang)
            return nil
        }
    }

    func turnOffLink(_ group: SkiGroup, lang: Lang) {
        Task {
            do { try await server.turnOffGroupLink(group.id); groupNote = lang.texts.theGroupLinkIsOff }
            catch { groupNote = Self.offline(lang) }
        }
    }

    #if DEBUG || PISTIO_REPLAY
    /// Screenshots only (`-demoGroup YES`): never in App Store builds, never sent anywhere.
    func debugGroup(meId: String, meName: String) {
        let t = Date().epoch
        #if DEBUG
        if ReelScene.on {
            let all = ReelScene.people
            let who = [GroupMember(id: meId, name: meName, picture: nil)] + all.map { GroupMember(id: $0.id, name: $0.name, picture: nil) }
            let crew = SkiGroup(id: "demo-group", name: ReelScene.crew, ownerId: meId, memberIds: who.map(\.id), createdAt: t - 86_400 * 3,
                                expiresAt: nil, members: who, hasLink: true, pending: false)
            book.demo(graph: SocialGraph(friends: all.map { Shared.Friend(id: $0.id, name: $0.name, since: t - 86_400 * 300, viaInvite: nil, picture: nil) },
                                         groups: [crew], sentInvites: []), mode: SkiModeState(groupId: crew.id, lastActiveAt: t), blocked: [])
            graph = book.graph
            mode = book.mode
            blocked = book.blocked
            return
        }
        #endif
        // `-longNames YES` (LongNamesUITests): the longest names people really have, to catch cut-off text.
        let long = UserDefaults.standard.bool(forKey: "longNames")
        let ana = long ? "Alexandru-Constantin Popescu-Ionescu" : "Ana", mihai = long ? "Maria-Magdalena Constantinescu-Dumitrescu" : "Mihai"
        let george = long ? "Hans-Christoph Oberhollenzer-Kirchmair" : "George"
        let friends = [Shared.Friend(id: "demo-ana", name: ana, since: t - 86_400 * 40, viaInvite: nil, picture: nil),
                       Shared.Friend(id: "demo-mihai", name: mihai, since: t - 86_400 * 300, viaInvite: nil, picture: nil)]
        let members = [GroupMember(id: meId, name: meName, picture: nil), GroupMember(id: "demo-ana", name: ana, picture: nil),
                       GroupMember(id: "demo-mihai", name: mihai, picture: nil), GroupMember(id: "demo-george", name: george, picture: nil)]
        let g = SkiGroup(id: "demo-group", name: long ? "Mayrhofen Hippach Freeride Crew 2026" : "Madonna crew", ownerId: meId, memberIds: members.map(\.id), createdAt: t - 86_400 * 3,
                         expiresAt: nil, members: members, hasLink: true, pending: false)
        book.demo(graph: SocialGraph(friends: friends, groups: [g], sentInvites: []), mode: SkiModeState(groupId: g.id, lastActiveAt: t),
                  blocked: [RequestPerson(id: "demo-blocked", name: "Vlad", picture: nil)])
        graph = book.graph
        mode = book.mode
        blocked = book.blocked
    }
    #endif

    private static func offline(_ lang: Lang) -> String {
        lang.texts.couldntReachPistioTryAgain
    }

    func removeFriend(_ id: String) {
        book.removeFriend(id: id)
        let server = self.server
        Task { try? await server.removeFriend(id) }
    }

    /// Block [person] on the server, then here. False when the server couldn't be reached (nothing changes then).
    func block(_ person: RequestPerson) async -> Bool {
        // Demo friends live on this phone only.
        if book.isDemo(id: person.id) { book.blockDemo(person: person, block: true); return true }
        let account = book.account
        do {
            book.blockedReply(raw: try await server.block(person.id), account: account)
            book.removeFriend(id: person.id)
            Diag.log("friends", "blocked")
            return true
        } catch {
            Diag.log("friends", "block_failed", ["status": PistioServer.status(of: error)], level: "warn")
            return false
        }
    }

    /// Takes the block back. It doesn't make us friends again.
    func unblock(_ person: RequestPerson) async -> Bool {
        if book.isDemo(id: person.id) { book.blockDemo(person: person, block: false); return true }
        let account = book.account
        do {
            book.blockedReply(raw: try await server.unblock(person.id), account: account)
            Diag.log("friends", "unblocked")
            return true
        } catch {
            Diag.log("friends", "unblock_failed", ["status": PistioServer.status(of: error)], level: "warn")
            return false
        }
    }

    /// Report what [userId] typed to me. False when the server couldn't be reached.
    func reportMessages(_ userId: String) async -> Bool {
        if book.isDemo(id: userId) { return true }
        do {
            try await server.reportMessages(id: QuickMessages.shared.doNewId(), userId: userId)
            Diag.log("messages", "reported")
            return true
        } catch {
            Diag.log("messages", "report_failed", ["status": PistioServer.status(of: error)], level: "warn")
            return false
        }
    }

    func leaveGroup(_ id: String) {
        book.leaveGroup(id: id, now: now)
        let server = self.server
        Task { try? await server.leaveGroup(id) }
    }

    @discardableResult
    func addAlias(resortId: String, wayId: String, phrase: String, scope: AliasScope, groupId: String?,
                  meId: String, meName: String) -> Alias {
        let a = PistioCore.shared.alias(resortId: resortId, wayId: wayId, phrase: phrase, scope: scope,
                                        groupId: groupId, ownerId: meId, ownerName: meName, now: Date().epoch)
        aliases = PistioCore.shared.addAlias(list: aliases, alias: a)
        FileStore.writeText(PistioJson.shared.encodeAliases(list: aliases), to: aliasURL)
        return a
    }

    func removeAlias(_ id: String) {
        aliases.removeAll { $0.id == id }
        FileStore.writeText(PistioJson.shared.encodeAliases(list: aliases), to: aliasURL)
    }
}
