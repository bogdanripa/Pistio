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
    /// Every report or correction made on this phone.
    @ObservationIgnored var onSubmit: ((Contribution) -> Void)?

    private var url: URL { FileStore.directory("community").appendingPathComponent("contributions.json") }

    func load() {
        // Screenshots: launch with -demoNothingSaid YES to start with nothing reported or corrected.
        let saved = UserDefaults.standard.bool(forKey: "demoNothingSaid") ? [] : FileStore.read(url) { try PistioJson.shared.decodeContributions(s: $0) } ?? []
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

    func submit(_ c: Contribution) { book.submit(c: c, now: Date().epoch); changed(); onSubmit?(c) }
    func confirm(_ id: String, by user: String) { book.confirm(id: id, user: user, now: Date().epoch); changed() }
    func dispute(_ id: String, by user: String) { book.dispute(id: id, user: user, now: Date().epoch); changed() }

    /// Takes back a "not here" or a slope I added: as if it was never said.
    func remove(_ c: Contribution) { book.remove(id: c.id); changed() }

    /// The slopes and lifts I added that `track` has now been down or up: on my map from here on.
    func drawAdded(_ track: [TrackPoint], on map: ResortMap) async {
        let mine = items(for: map.id)
        guard !MapFixes.shared.waiting(all: mine, resortId: map.id).isEmpty else { return }
        let drawn = await Task.detached(priority: .sharedCode) { MapFixes.shared.drawn(all: mine, track: track, map: map) }.value
        for c in drawn where all.contains(where: { $0.id == c.id }) { // not taken back meanwhile
            book.replace(c: c, now: Date().epoch)
            changed()
            let m = MapFixes.shared.missing(c: c)
            Diag.log("map_fix", "drawn", ["lift": m?.lift, "points": m?.line.count, "length": m.map { Int(Geo.shared.pathLength(coords: $0.line)) }])
            onSubmit?(c)
        }
    }

    /// What `user` says about a slope or lift that may be closed for good.
    func closedForGood(_ way: MapWay, _ answer: ClosedAnswer, on map: ResortMap, by user: String) {
        ClosedForGood.shared.say(answer: answer, way: way, map: map, book: book, user: user, now: Date().epoch)
        changed()
    }

    @ObservationIgnored private let pacer = ReportPacer()
    @ObservationIgnored private var syncing = false

    /// Runs right after each friends poll (see ReportPacer): waiting votes go at once, the resort's reports come
    /// down at most once a minute and only while the app is on screen.
    func syncReports(map: ResortMap, currentUser: () -> String, server: PistioServer, foreground: Bool) async {
        guard !syncing else { return }
        syncing = true
        defer { syncing = false }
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
        // Said from home about a ski area that isn't open any more: the answer isn't about this map.
        for vote in book.nextVotesElsewhere(area: map.id, user: user, now: Date().epoch) {
            guard currentUser() == user else { return }
            do {
                _ = try await server.wayReports(area: vote.area, vote: vote)
                book.delivered(vote: vote, now: Date().epoch)
                changed()
            } catch {
                book.retryLater(vote: vote, status: Int32(PistioServer.status(of: error)), now: Date().epoch)
            }
        }
        // A vote's answer is the whole list, so it counts as a fetch.
        if received { pacer.asked(area: map.id, now: Date().epoch); return }
        guard currentUser() == user, pacer.fetchDue(area: map.id, foreground: foreground, now: Date().epoch) else { return }
        pacer.asked(area: map.id, now: Date().epoch)
        _ = await exchange(map, user, server, nil)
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
