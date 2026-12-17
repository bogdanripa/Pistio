import Foundation
import Observation
import Shared

/// What to tell someone who just opened an invite link.
struct InviteWelcome: Identifiable {
    let id = UUID()
    let invite: Invite
    let result: AcceptResult
    let text: String
    var joined: Bool { result.outcome == .joined || result.outcome == .alreadyFriends }
}

/// Friends, groups, sent invites and lift/slope nicknames, stored on the phone in the same JSON
/// format as Android. A backend will deliver the inviter's side ("Bogdan joined") and share group
/// nicknames between phones.
@MainActor
@Observable
final class SocialStore {
    private(set) var graph = SocialGraph(friends: [], groups: [], sentInvites: [])
    private(set) var aliases: [Alias] = []
    /// Shown once after opening an invite.
    var welcome: InviteWelcome?

    @ObservationIgnored private let dir = FileStore.directory("social")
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
        return r
    }

    /// Handles an opened link. Returns false if it isn't an invite.
    @discardableResult
    func open(_ link: String, meId: String, lang: Lang) -> Bool {
        guard let invite = Invites.shared.parse(text: link) else { return false }
        let result = graph.accept(invite: invite, meId: meId, now: Date().epoch)
        save(result.graph)
        welcome = InviteWelcome(invite: invite, result: result,
                                text: Invites.shared.welcome(result: result, invite: invite, lang: lang))
        return true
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

    func removeFriend(_ id: String) { save(graph.removeFriend(id: id)) }
    func leaveGroup(_ id: String) { save(graph.leaveGroup(id: id)) }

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
        graph = g
        FileStore.writeText(PistioJson.shared.encodeSocial(graph: g), to: graphURL)
    }
}
