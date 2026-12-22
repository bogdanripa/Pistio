import Foundation
import Observation
import Shared

/// Persists local edits, queued votes and the last community snapshot together.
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

    func syncReports(map: ResortMap, currentUser: () -> String, server: PistioServer) async {
        let user = currentUser()
        book.refresh(now: Date().epoch)
        if book.all != all { changed() }
        guard server.hasSession else { return }
        let votes = book.nextVotes(area: map.id, user: user, now: Date().epoch)
        var received = false
        for vote in votes {
            guard currentUser() == user else { return }
            if await exchange(map, user, server, vote) { received = true }
        }
        if !received && currentUser() == user { _ = await exchange(map, user, server, nil) }
    }

    private func exchange(_ map: ResortMap, _ user: String, _ server: PistioServer, _ vote: WayVote?) async -> Bool {
        let start = Date()
        defer { logEvents() }
        do {
            let body = try await server.wayReports(area: map.id, vote: vote)
            if book.mergeReports(body: body, map: map, user: user, sent: vote, now: Date().epoch,
                                 elapsedMs: Int32(Date().timeIntervalSince(start) * 1000)) { changed() }
            return true
        } catch {
            let status = Int32(PistioServer.status(of: error))
            if let vote { book.retryLater(vote: vote, status: status, now: Date().epoch) }
            book.diagnostics.failed(vote: vote, status: status,
                                    reason: (error as? PistioServer.ServerError)?.code ?? "transport",
                                    elapsedMs: Int32(Date().timeIntervalSince(start) * 1000))
            return false
        }
    }

    private func logEvents() {
        for event in book.diagnostics.drain() {
            Diag.log("community", event.event, event.data, level: event.level)
        }
    }

    private func changed() {
        book.refresh(now: Date().epoch)
        let previous = all
        all = book.all
        book.diagnostics.transitions(before: previous, after: all)
        logEvents()
        FileStore.writeText(PistioJson.shared.encodeContributions(list: all), to: url)
        if previous.filter({ !$0.kind.isTemporary }) != all.filter({ !$0.kind.isTemporary }) { onChange?() }
    }
}
