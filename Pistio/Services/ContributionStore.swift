import Foundation
import Observation
import Shared

/// Community edits and reports, stored locally for now (the sync API is the next backend step,
/// see README). Moderation rules live in the shared `ContributionBook` so Android, iOS and the
/// future server apply exactly the same ones.
@MainActor
@Observable
final class ContributionStore {
    /// Snapshot of the book, refreshed after every change so SwiftUI notices.
    private(set) var all: [Contribution] = []
    @ObservationIgnored private var book = PistioCore.shared.contributionBook(initial: [])
    @ObservationIgnored var onChange: (() -> Void)?

    private var url: URL { FileStore.directory("community").appendingPathComponent("contributions.json") }

    func load() {
        let saved = FileStore.read(url) { try PistioJson.shared.decodeContributions(s: $0) } ?? []
        book = PistioCore.shared.contributionBook(initial: saved)
        changed()
    }

    func items(for resortID: String?) -> [Contribution] {
        guard let resortID else { return [] }
        return all.filter { $0.resortId == resortID }
    }

    func pending(for resortID: String?) -> [Contribution] {
        _ = all // observe
        return book.pending(resortId: resortID)
    }

    func activeReports(for resortID: String?) -> [Contribution] {
        _ = all
        return book.activeReports(resortId: resortID)
    }

    func submit(_ c: Contribution) { book.submit(c: c, now: Date().epoch); changed() }
    func confirm(_ id: String, by user: String) { book.confirm(id: id, user: user, now: Date().epoch); changed() }
    func dispute(_ id: String, by user: String) { book.dispute(id: id, user: user, now: Date().epoch); changed() }
    func moderate(_ id: String, approve: Bool) { book.moderate(id: id, approve: approve, now: Date().epoch); changed() }

    private func changed() {
        book.refresh(now: Date().epoch)
        all = book.all
        FileStore.writeText(PistioJson.shared.encodeContributions(list: all), to: url)
        onChange?()
    }
}
