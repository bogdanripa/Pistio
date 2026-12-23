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
    @ObservationIgnored private var synced = false
    @ObservationIgnored private let dir = FileStore.directory("social")

    init(server: PistioServer) { self.server = server }
    private var graphURL: URL { dir.appendingPathComponent("social.json") }
    private var aliasURL: URL { dir.appendingPathComponent("aliases.json") }
    private var requestsURL: URL { dir.appendingPathComponent("requests.json") }

    func load() {
        if let g = FileStore.read(graphURL, { try PistioJson.shared.decodeSocial(s: $0) }) { graph = g }
        if let a = FileStore.read(aliasURL, { try PistioJson.shared.decodeAliases(s: $0) }) { aliases = a }
        if let r = FileStore.read(requestsURL, { PistioJson.shared.decodeFriendRequests(s: $0) }) { requests = r }
        #if DEBUG
        // Simulator screenshots (launch with -fakeFriendRequests YES): one request in, one out. Never in App Store builds.
        if UserDefaults.standard.bool(forKey: "fakeFriendRequests") {
            requests = FriendRequests(
                incoming: [FriendRequest(id: "fake-in", from: RequestPerson(id: "fake:bogdan", name: "Bogdan", picture: nil), to: nil, createdAt: Date().epoch - 600)],
                outgoing: [FriendRequest(id: "fake-out", from: nil, to: RequestPerson(id: "fake:sergiu", name: "Sergiu", picture: nil), createdAt: Date().epoch - 300)],
                accepted: [FriendRequest(id: "fake-ok", from: nil, to: RequestPerson(id: "fake:ana", name: "Ana", picture: nil), createdAt: Date().epoch - 60)],
                skiing: [FriendSkiing(id: "fake-day1", friendId: "fake:filip", name: "Filip", areaName: "Madonna di Campiglio", at: Date().epoch - 120),
                         FriendSkiing(id: "fake-day2", friendId: "fake:daniel", name: "Daniel", areaName: "Madonna di Campiglio", at: Date().epoch - 60)])
            seenFriendDays = []
            switch UserDefaults.standard.string(forKey: "fakeFriendScene") {
            case "friends": putOff = ["fake-in"]  // the request answered "Later": the Friends tab with the accepted banner
            case "day": requests = FriendRequests(incoming: [], outgoing: requests.outgoing, accepted: [], skiing: requests.skiing)
            default: break
            }
        }
        #endif
    }

    private var fake: Bool {
        #if DEBUG
        return UserDefaults.standard.bool(forKey: "fakeFriendRequests")
        #else
        return false
        #endif
    }

    private func saveRequests(_ r: FriendRequests) {
        requests = r
        FileStore.writeText(PistioJson.shared.encodeFriendRequests(r: r), to: requestsURL)
    }

    /// Friends, groups and requests from a server reply that carries them all (accept / decline / cancel).
    private func applyReply(_ s: String) {
        if let g = try? PistioJson.shared.decodeServerSocial(s: s), s.contains("\"friends\"") {
            save(graph.withServer(serverFriends: g.friends, serverGroups: g.groups))
        }
        saveRequests(PistioJson.shared.decodeFriendRequests(s: s))
    }

    // MARK: Friend requests

    /// "Bogdan wants to be your friend" → Accept / Decline.
    func answer(_ r: FriendRequest, accept: Bool, lang: Lang) {
        let name = r.from?.name ?? ""
        saveRequests(requests.withoutIncoming(id: r.id))
        Diag.log("friends", accept ? "request_accepted" : "request_declined")
        guard !fake else {
            if accept { requestNote = FriendRequestPrompt.shared.accepted(name: name, lang: lang) }
            return
        }
        let server = self.server
        Task {
            do {
                applyReply(try await server.answerFriendRequest(r.id, accept: accept))
                if accept { requestNote = FriendRequestPrompt.shared.accepted(name: name, lang: lang) }
            } catch {
                Diag.log("friends", "request_answer_failed", ["status": PistioServer.status(of: error)], level: "warn")
                await sync(meName: nil)
            }
        }
    }

    /// "Sergiu accepted your friend request" was shown: not again, on any of my phones.
    func friendDaysSeen(_ list: [FriendSkiing]) {
        seenFriendDays.formUnion(list.map(\.id))
        // Only recent ones matter (the server keeps them 12 hours); don't let the list grow forever.
        let live = Set(requests.skiing.map(\.id))
        if seenFriendDays.count > 50 { seenFriendDays = seenFriendDays.intersection(live) }
        if !fake { UserDefaults.standard.set(Array(seenFriendDays), forKey: "seenFriendDays") }
        Diag.log("friends", "friend_day_seen", ["count": list.count])
    }

    func acceptedSeen(_ r: FriendRequest) {
        saveRequests(requests.withoutAccepted(id: r.id))
        Diag.log("friends", "accepted_seen")
        guard !fake else { return }
        let server = self.server
        Task { _ = try? await server.seenAcceptedRequest(r.id) }
    }

    /// The sender takes back a request ("Waiting for Sergiu" → Cancel).
    func cancel(_ r: FriendRequest) {
        saveRequests(requests.withoutOutgoing(id: r.id))
        Diag.log("friends", "request_cancelled")
        guard !fake else { return }
        let server = self.server
        Task { if let s = try? await server.cancelFriendRequest(r.id) { applyReply(s) } }
    }

    /// Sends a request to someone from "people you skied near" or by exact email; returns what to tell the sender.
    func sendRequest(toId: String?, email: String?, typed: String, lang: Lang) async -> (ok: Bool, text: String) {
        do {
            let (reply, raw) = try await server.sendFriendRequest(toId: toId, email: email)
            Diag.log("friends", "request_sent", ["via": email != nil ? "email" : "nearby", "status": reply.status])
            if let r = reply.request, reply.status == "sent" { saveRequests(requests.withOutgoing(r: r)) }
            if reply.status == "accepted" { applyReply(raw) }
            return (reply.status != "no_match", FriendRequestPrompt.shared.sendResult(reply: reply, typed: typed, lang: lang))
        } catch {
            let status = PistioServer.status(of: error)
            Diag.log("friends", "request_send_failed", ["status": status], level: "warn")
            let busy = status == 429
            return (false, busy ? (lang.texts.tooManyRequestsTryAgain)
                               : (lang.texts.couldntReachPistioTryAgain))
        }
    }

    var activeGroups: [SkiGroup] { graph.activeGroups(now: Date().epoch) }

    func createInvite(meId: String, meName: String, group: SkiGroup?, resortId: String?) -> InviteResult {
        let r = graph.invite(meId: meId, meName: meName, group: group, resortId: resortId, now: Date().epoch)
        save(r.graph)
        // Registered before the friend can open it (they need a moment to tap the link).
        let server = self.server, invite = r.invite
        Task { try? await server.register(invite) }
        return r
    }

    /// Handles an opened link. Returns false if it isn't an invite.
    @discardableResult
    func open(_ link: String, meId: String, lang: Lang) -> Bool {
        guard let invite = Invites.shared.parse(text: link) else { return false }
        let result = graph.accept(invite: invite, meId: meId, now: Date().epoch)
        let localOnly = result.outcome == .ownInvite || result.outcome == .expired
        if localOnly || !server.hasSession {
            // Nothing to ask the server (or no session yet, e.g. a guest): keep it on this phone.
            if !localOnly { save(result.graph) }
            welcome = InviteWelcome(invite: invite, result: result,
                                    text: Invites.shared.welcome(result: result, invite: invite, lang: lang))
            return true
        }
        Task {
            do {
                let st = try await server.accept(inviteId: invite.id)
                save(graph.withServer(serverFriends: st.friends, serverGroups: st.groups))
                welcome = InviteWelcome(invite: invite, result: result,
                                        text: Invites.shared.welcome(result: result, invite: invite, lang: lang))
            } catch {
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
        let now = Date().epoch
        for i in graph.sentInvites where i.expiresAt > now && graph.sentInvites.contains(where: { $0.id == i.id }) { try? await server.register(i) }
        for g in graph.groups where g.pending { await pushGroup(g.id) }
        if let reply = try? await server.socialAndRequests() {
            let st = reply.graph, reqs = reply.requests
            let known = Set(graph.friends.map(\.id))
            save(graph.withServer(serverFriends: st.friends, serverGroups: st.groups))
            if !fake {
                let newIn = reqs.incoming.filter { r in !requests.incoming.contains { $0.id == r.id } }
                if synced, !newIn.isEmpty { Diag.log("friends", "request_received", ["count": newIn.count]) }
                saveRequests(reqs)
            }
            // Friends from an accepted request get "Sergiu accepted your friend request" in the app instead.
            let fresh = st.friends.filter { !known.contains($0.id) && $0.viaInvite != "request" }
            // The first sync after launch only catches up (no "new friend" for everyone already there).
            if synced, !fresh.isEmpty { onNewFriends(fresh) }
            synced = true
            if let list = PistioJson.shared.decodeBlocked(s: reply.raw) { blocked = list }
            onSocialReply(reply.raw)
        }
    }

    /// Signed out: friends, groups, invites and requests go from this phone (the server has them for the next sign-in).
    /// Lift and slope nicknames stay: only this phone has them, and they work only for the account that made them.
    func clear() {
        if !fake { requests = FriendRequests(incoming: [], outgoing: [], accepted: [], skiing: []) }
        blocked = []
        seenFriendDays = []
        putOff = []
        welcome = nil
        requestNote = nil
        groupNote = nil
        synced = false
        UserDefaults.standard.removeObject(forKey: "seenFriendDays")
        saveMode(SkiModeState(groupId: nil, lastActiveAt: 0))
        save(SocialGraph(friends: [], groups: [], sentInvites: []))
        for url in [graphURL, requestsURL] { try? FileManager.default.removeItem(at: url) }
    }

    /// Friends and groups straight from a server reply (e.g. after shaking phones together).
    func apply(server st: SocialGraph) {
        save(graph.withServer(serverFriends: st.friends, serverGroups: st.groups))
    }

    // MARK: Groups

    /// Friends mode or one group (see SkiMode), kept on this phone across days.
    private(set) var mode: SkiModeState = SocialStore.loadMode()
    /// Called when the mode changes (the map re-filters who it shows).
    @ObservationIgnored var onModeChange: () -> Void = {}
    /// What a group action last said ("Couldn't reach Pistio…").
    var groupNote: String?

    /// The group I'm skiing with (group mode), or nil for friends mode.
    var skiGroup: SkiGroup? { SkiMode.shared.group(graph: graph, state: mode, now: Date().epoch) }

    private static func loadMode() -> SkiModeState {
        let d = UserDefaults.standard
        return SkiModeState(groupId: d.string(forKey: "skiModeGroup"), lastActiveAt: d.double(forKey: "skiModeAt"))
    }
    private func saveMode(_ m: SkiModeState) {
        let changed = m.groupId != mode.groupId
        mode = m
        UserDefaults.standard.set(m.groupId, forKey: "skiModeGroup")
        UserDefaults.standard.set(m.lastActiveAt, forKey: "skiModeAt")
        if changed { onModeChange() }
    }

    /// "Friends nearby" (nil) or a group.
    func choose(groupId: String?) {
        Diag.log("friends", "mode", ["group": groupId != nil])
        saveMode(SkiMode.shared.choose(groupId: groupId, now: Date().epoch))
    }

    /// Recording: group mode stays on (three days without skiing turn it off).
    func skied() {
        let now = Date().epoch
        let current = SkiMode.shared.current(graph: graph, state: mode, now: now)
        guard current.groupId == nil || now - current.lastActiveAt > 600 else { return }
        saveMode(SkiMode.shared.skied(state: current, now: now))
    }

    /// A friend or someone in one of my groups, with their name and photo.
    func person(_ id: String) -> GroupMember? {
        if let f = graph.friends.first(where: { $0.id == id }) { return GroupMember(id: f.id, name: f.name, picture: f.picture) }
        for g in graph.groups { if let m = g.members.first(where: { $0.id == id }) { return m } }
        return nil
    }

    /// Everyone I can message: friends, and people in a group with me.
    var linkedIds: Set<String> {
        Set(graph.friends.map(\.id)).union(activeGroups.flatMap { $0.memberIds })
    }

    /// A lasting group with some of my friends. Made on the phone first, so it works offline.
    @discardableResult
    func createGroup(name: String, friendIds: [String], meId: String, meName: String, activate: Bool = false) -> String {
        let id = UUID().uuidString.lowercased()
        save(graph.createGroup(id: id, name: name, meId: meId, meName: meName, friendIds: friendIds, now: Date().epoch))
        if activate { choose(groupId: id) }
        Diag.log("friends", "group_created", ["members": friendIds.count])
        Task { await pushGroup(id) }
        return id
    }

    private func pushGroup(_ id: String) async {
        guard server.hasSession, let g = graph.groups.first(where: { $0.id == id }), g.pending else { return }
        if let st = try? await server.createGroup(id: g.id, name: g.name, memberIds: g.memberIds) {
            save(graph.withServer(serverFriends: st.friends, serverGroups: st.groups))
        }
    }

    func addMembers(_ group: SkiGroup, friendIds: [String], lang: Lang) {
        guard !friendIds.isEmpty else { return }
        Task {
            do {
                let st = try await server.addGroupMembers(group.id, memberIds: friendIds)
                save(graph.withServer(serverFriends: st.friends, serverGroups: st.groups))
            } catch { groupNote = Self.offline(lang) }
        }
    }

    func removeMember(_ group: SkiGroup, userId: String, lang: Lang) {
        Task {
            do {
                let st = try await server.removeGroupMember(group.id, userId: userId)
                save(graph.withServer(serverFriends: st.friends, serverGroups: st.groups))
            } catch { groupNote = Self.offline(lang) }
        }
    }

    func rename(_ group: SkiGroup, to name: String, lang: Lang) {
        Task {
            do {
                let st = try await server.renameGroup(group.id, name: name)
                save(graph.withServer(serverFriends: st.friends, serverGroups: st.groups))
            } catch { groupNote = Self.offline(lang) }
        }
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
        graph = SocialGraph(friends: friends, groups: [g], sentInvites: [])
        mode = SkiModeState(groupId: g.id, lastActiveAt: t)
        blocked = [RequestPerson(id: "demo-blocked", name: "Vlad", picture: nil)]
    }
    #endif

    private static func offline(_ lang: Lang) -> String {
        lang.texts.couldntReachPistioTryAgain
    }

    func removeFriend(_ id: String) {
        save(graph.removeFriend(id: id))
        let server = self.server
        Task { try? await server.removeFriend(id) }
    }

    /// Block [person] on the server, then here. False when the server couldn't be reached (nothing changes then).
    func block(_ person: RequestPerson) async -> Bool {
        // Demo friends live on this phone only.
        if person.id.hasPrefix("demo-") { blocked = blocked.filter { $0.id != person.id } + [person]; return true }
        do {
            if let list = PistioJson.shared.decodeBlocked(s: try await server.block(person.id)) { blocked = list }
            save(graph.removeFriend(id: person.id))
            Diag.log("friends", "blocked")
            return true
        } catch {
            Diag.log("friends", "block_failed", ["status": PistioServer.status(of: error)], level: "warn")
            return false
        }
    }

    /// Takes the block back. It doesn't make us friends again.
    func unblock(_ person: RequestPerson) async -> Bool {
        if person.id.hasPrefix("demo-") { blocked.removeAll { $0.id == person.id }; return true }
        do {
            if let list = PistioJson.shared.decodeBlocked(s: try await server.unblock(person.id)) { blocked = list }
            Diag.log("friends", "unblocked")
            return true
        } catch {
            Diag.log("friends", "unblock_failed", ["status": PistioServer.status(of: error)], level: "warn")
            return false
        }
    }

    /// Report what [userId] typed to me. False when the server couldn't be reached.
    func reportMessages(_ userId: String) async -> Bool {
        if userId.hasPrefix("demo-") { return true }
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
        if mode.groupId == id { choose(groupId: nil) }
        save(graph.leaveGroup(id: id))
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

    private func save(_ g: SocialGraph) {
        let changed = g.friends.count != graph.friends.count
        graph = g
        FileStore.writeText(PistioJson.shared.encodeSocial(graph: g), to: graphURL)
        if changed { onChange() }
    }
}
