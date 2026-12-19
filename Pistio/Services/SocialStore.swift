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

    @ObservationIgnored let server: PistioServer
    /// Called with friends who appeared in a sync (someone opened my invite on their phone).
    @ObservationIgnored var onNewFriends: ([Shared.Friend]) -> Void = { _ in }
    /// Called after the friends or groups change (synced, added, removed).
    @ObservationIgnored var onChange: () -> Void = {}
    @ObservationIgnored private var synced = false
    @ObservationIgnored private let dir = FileStore.directory("social")

    init(server: PistioServer) { self.server = server }
    private var graphURL: URL { dir.appendingPathComponent("social.json") }
    private var aliasURL: URL { dir.appendingPathComponent("aliases.json") }

    func load() {
        if let g = FileStore.read(graphURL, { try PistioJson.shared.decodeSocial(s: $0) }) { graph = g }
        if let a = FileStore.read(aliasURL, { try PistioJson.shared.decodeAliases(s: $0) }) { aliases = a }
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
        for i in graph.sentInvites where i.expiresAt > now { try? await server.register(i) }
        if let st = try? await server.social() {
            let known = Set(graph.friends.map(\.id))
            save(graph.withServer(serverFriends: st.friends, serverGroups: st.groups))
            let fresh = st.friends.filter { !known.contains($0.id) }
            // The first sync after launch only catches up (no "new friend" for everyone already there).
            if synced, !fresh.isEmpty { onNewFriends(fresh) }
            synced = true
        }
    }

    /// Friends and groups straight from a server reply (e.g. after shaking phones together).
    func apply(server st: SocialGraph) {
        save(graph.withServer(serverFriends: st.friends, serverGroups: st.groups))
    }

    func newGroup(name: String, meId: String, endOfToday: Bool) {
        let midnight = Calendar.current.startOfDay(for: Date()).addingTimeInterval(86_400)
        save(graph.doNewGroup(name: name, meId: meId, now: Date().epoch,
                            expiresAt: endOfToday ? KotlinDouble(value: midnight.epoch) : nil))
    }

    /// A trip with these friends (the crew), for a week.
    func startTrip(name: String, meId: String, friendIds: [String]) {
        save(graph.startTrip(name: name, meId: meId, friendIds: friendIds, now: Date().epoch, days: 7))
    }

    func removeFriend(_ id: String) {
        save(graph.removeFriend(id: id))
        let server = self.server
        Task { try? await server.removeFriend(id) }
    }

    func leaveGroup(_ id: String) {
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
