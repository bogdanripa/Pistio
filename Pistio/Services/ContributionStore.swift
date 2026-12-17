import Foundation
import Observation
import PistioCore

/// Community edits and reports. Stored locally for now; the sync API is the next backend step
/// (see README). The moderation rules themselves live in `PistioCore.ModerationPolicy` so the
/// server can enforce exactly the same ones.
@MainActor
@Observable
final class ContributionStore {
    private(set) var all: [Contribution] = []
    let policy = ModerationPolicy()
    var onChange: (() -> Void)?

    private var url: URL { FileStore.directory("community").appendingPathComponent("contributions.json") }

    func load() {
        all = FileStore.read(url) ?? []
        refreshStatuses()
    }

    func items(for resortID: String?) -> [Contribution] {
        guard let resortID else { return [] }
        return all.filter { $0.resortID == resortID }
    }

    func pending(for resortID: String?) -> [Contribution] {
        items(for: resortID).filter { $0.status == .pending }.sorted { $0.createdAt > $1.createdAt }
    }

    func activeReports(for resortID: String?) -> [Contribution] {
        items(for: resortID).filter { $0.kind.isTemporary && $0.status == .verified }
    }

    func submit(_ c: Contribution) {
        all.append(c)
        refreshStatuses()
    }

    func confirm(_ id: UUID, by user: String) { mutate(id) { $0.confirmations.insert(user); $0.disputes.remove(user) } }
    func dispute(_ id: UUID, by user: String) { mutate(id) { $0.disputes.insert(user); $0.confirmations.remove(user) } }
    func moderate(_ id: UUID, approve: Bool) { mutate(id) { $0.status = approve ? .verified : .rejected } }

    private func mutate(_ id: UUID, _ change: (inout Contribution) -> Void) {
        guard let i = all.firstIndex(where: { $0.id == id }) else { return }
        change(&all[i])
        refreshStatuses()
    }

    private func refreshStatuses() {
        let now = Date()
        for i in all.indices { all[i].status = policy.evaluate(all[i], now: now) }
        FileStore.write(all, to: url)
        onChange?()
    }
}
