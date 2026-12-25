import Foundation
import Observation
import Shared

/// The Events tab's data (shared EventBook, kept in one file): the list is the same for everyone and this phone picks
/// what fits me, so where I am never leaves it. Asked when the app opens, at most every half hour; never polled.
@MainActor
@Observable
final class EventsStore {
    private(set) var book: EventBook
    private(set) var loading = false
    /// The last try to get the list didn't work.
    private(set) var failed = false
    /// An event to open: a link, a notification or a chat message. Its page takes it.
    var toOpen: String?
    /// Where I may be, from the last fix the app had. Only on this phone.
    private(set) var who: Whereabouts

    @ObservationIgnored private let server: PistioServer
    @ObservationIgnored private let keepMap: (ResortInfo) async -> Void
    @ObservationIgnored private var fix: (at: Coordinate, accuracy: Double?, time: Double)?
    @ObservationIgnored private var outlines: Countries?
    @ObservationIgnored private var placedAt = Date.distantPast
    @ObservationIgnored private var syncing = false
    @ObservationIgnored private var syncedAt = Date.distantPast
    private static var file: URL { FileStore.directory("Events").appendingPathComponent("events.json") }

    init(server: PistioServer, keepMap: @escaping (ResortInfo) async -> Void) {
        self.server = server
        self.keepMap = keepMap
        let saved = EventBook.companion.parse(s: FileStore.readText(Self.file))
        book = saved
        who = Whereabouts(home: saved.home, countries: [], at: nil, accuracyM: 0)
        #if DEBUG
        if let scene = demo { book = DemoEvents.shared.book(scene: scene, now: Date().epoch); failed = scene == "failed"; loading = scene == "loading"; relocate() }
        #endif
    }

    #if DEBUG
    /// `-demoEvents list|none|loading|failed`: made-up events for screenshots; nothing is asked or sent.
    private var demo: String? { UserDefaults.standard.string(forKey: "demoEvents") }
    #else
    private var demo: String? { nil }
    #endif

    // MARK: What to show

    func words(_ sp: Speech) -> EventWords {
        let locale = Format.locale
        return EventWords(lang: sp.lang, now: Date().epoch, zoneId: TimeZone.current.identifier) { Self.name($0, locale) }
    }
    func page(_ sp: Speech) -> EventsPage {
        book.page(who: who, words: words(sp), now: Date().epoch, loading: loading, failed: failed)
    }
    /// How many I haven't seen yet (a tab bar on iPhone has numbers, not dots).
    var newOnes: Int { Int(book.unseen(mine: book.forMe(who: who, now: Date().epoch))) }

    func countryName(_ code: String) -> String { Self.name(code, Format.locale) }
    nonisolated private static func name(_ code: String, _ locale: Locale) -> String { locale.localizedString(forRegionCode: code) ?? code }

    // MARK: Getting it

    func load(force: Bool = false) async {
        guard demo == nil, !loading, force || !book.isFresh(now: Date().epoch) else { return }
        loading = true
        defer { loading = false }
        let start = Date()
        do {
            guard let next = book.withFeed(body: try await server.events(), now: Date().epoch) else { throw PistioServer.ServerError(status: 0, code: "bad_reply") }
            failed = false
            keep(next)
            relocate()
            Diag.log("events", "loaded", ["listed": next.events.count, "mine": next.forMe(who: who, now: Date().epoch).count, "ms": Int(Date().timeIntervalSince(start) * 1000)])
        } catch {
            if Task.isCancelled { return }
            failed = true
            Diag.log("events", "load_failed", ["status": PistioServer.status(of: error), "cached": book.fetchedAt > 0], level: "warn")
        }
        await syncAccount(force: force)
        await keepMaps()
    }

    /// The map of every resort I'm going to an event at, on this phone. One that didn't come (no signal) is tried again with
    /// the next list.
    private func keepMaps() async {
        guard demo == nil else { return }
        for e in book.saved where e.phase(now: Date().epoch) != .ended {
            if let resort = SkiAreas.catalog.of(e: e) { await keepMap(resort) }
        }
    }

    /// One event by its address: what's on the phone, else asked. Nil with `gone`: it isn't listed any more.
    func event(_ slug: String) async -> (event: SkiEvent?, gone: Bool) {
        if demo != nil { return (book.find(slug: slug), true) }
        do {
            let found = EventBook.companion.one(body: try await server.event(slug))
            // What the organizer wrote comes with where I'm going, not with the public page.
            if let found, book.isSaved(id: found.id) { Task { await syncAccount(force: true) } }
            return (found, false)
        }
        catch {
            let status = PistioServer.status(of: error)
            Diag.log("events", "open_failed", ["status": status], level: "warn")
            return (nil, status == 404)
        }
    }

    /// What this phone has to tell the server goes first; then what I saved and where I live come from my account.
    func syncAccount(force: Bool = false) async {
        guard demo == nil, server.hasSession, !syncing else { return }
        guard force || !book.unsent.isEmpty || book.homeUnsent || Date().timeIntervalSince(syncedAt) > 30 * 60 else { return }
        syncing = true
        defer { syncing = false }
        do {
            for (id, on) in book.unsent {
                do { try await server.saveEvent(id, on.boolValue, friends: book.isGoing(id: id)) }
                catch where PistioServer.status(of: error) == 404 { Diag.log("events", "save_gone") } // taken down meanwhile
                keep(book.sent(id: id, value: on.boolValue))
            }
            if book.homeUnsent {
                let home = book.home
                try await server.setHomeCountry(home)
                keep(book.homeSent(country: home))
            }
            if let next = book.withSaved(body: try await server.savedEvents()) { keep(next) }
            keep(book.withHome(country: try await server.homeCountry()))
            syncedAt = Date()
            relocate()
        } catch { Diag.log("events", "sync_failed", ["status": PistioServer.status(of: error)], level: "warn") }
    }

    // MARK: What I do

    func toggle(_ e: SkiEvent) {
        keep(book.toggled(e: e))
        Diag.log("events", "save", ["on": book.isGoing(id: e.id)])
        Task { await syncAccount(); await keepMaps() }
    }

    /// "Report" on a message from an organizer: staff look at it. False: it didn't get there.
    func report(message id: String) async -> Bool {
        if demo != nil { return true }
        do { try await server.reportEventMessage(id); return true }
        catch { Diag.log("events", "report_failed", ["status": PistioServer.status(of: error)], level: "warn"); return false }
    }

    /// The list is on screen: no dot for these, and no notice about them any more.
    func saw(_ mine: [SkiEvent]) {
        let new = mine.map(\.id).filter { !book.seen.contains($0) }
        guard !new.isEmpty else { return }
        keep(book.seeing(mine: mine))
        guard demo == nil, server.hasSession else { return }
        Task { try? await server.sawEvents(new) }
    }

    /// I live in [country] (nil: I'd rather not say, or not now).
    func live(in country: String?, from: String) {
        keep(book.livingIn(country: country))
        relocate()
        Diag.log("events", "home_country", ["set": country != nil, "from": from])
        Task { await syncAccount() }
    }

    /// What to fill in under "Where do you live?".
    func likelyHome() async -> String? {
        let phone = Locale.preferredLanguages.first ?? phoneLanguageTag
        // What the phone itself knows is enough most of the time.
        if let known = EventBookKt.likelyHome(phoneLanguage: phone, countries: who.countries, connection: nil) { return known }
        guard demo == nil, server.hasSession else { return nil }
        return EventBookKt.likelyHome(phoneLanguage: phone, countries: who.countries, connection: await server.connectionCountry())
    }

    // MARK: Where I am

    var placeIsOld: Bool { Date().timeIntervalSince(placedAt) > 5 * 60 }

    func place(_ c: Coordinate, accuracy: Double?, at time: Double) {
        fix = (c, accuracy, time)
        placedAt = Date()
        relocate()
    }

    private func relocate() {
        // The outlines are read once, off the main thread, and only when some event asks for a country.
        if book.needsCountry, outlines == nil, fix != nil {
            Task.detached(priority: .sharedCode) {
                guard let url = Bundle.main.url(forResource: "countries", withExtension: "tsv"), let tsv = try? String(contentsOf: url, encoding: .utf8) else { return }
                let map = Countries.companion.parse(tsv: tsv)
                await MainActor.run { if self.outlines == nil { self.outlines = map; self.relocate() } }
            }
        }
        let next = Whereabouts.companion.of(home: book.home, at: fix?.at, accuracyM: fix?.accuracy.map { KotlinDouble(value: $0) }, fixTime: fix?.time ?? 0,
                                            now: Date().epoch, map: book.needsCountry ? outlines : nil)
        if next != who { who = next }
    }

    /// Signed out: what I saved and where I live belong to the account.
    func clear() {
        guard demo == nil else { return }
        toOpen = nil
        syncedAt = .distantPast
        keep(EventBook.companion.parse(s: nil))
        relocate()
    }

    private func keep(_ b: EventBook) {
        guard b != book else { return }
        book = b
        if demo == nil { FileStore.writeText(b.toJson(), to: Self.file) }
    }
}
