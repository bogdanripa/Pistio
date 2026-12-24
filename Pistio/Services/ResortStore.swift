import Foundation
import Observation
import UIKit
import Shared

/// The ski areas' maps: downloads OpenStreetMap's slopes and lifts, keeps them on the phone and builds the routing
/// graph. Which map is open, what loads and what is retried is the shared `AreaMaps` (identical to Android); this does
/// the files and the network.
@MainActor
@Observable
final class ResortStore {
    private(set) var current: ResortMap?
    private(set) var currentInfo: ResortInfo?
    private(set) var downloaded: [ResortInfo] = []
    /// What's opening, or didn't open, for the "Loading Passo del Tonale…" chip.
    private(set) var loading = AreaLoading(loading: nil, since: nil, failed: nil, keepsTrying: false)
    var isLoading: Bool { loading.isLoading }

    @ObservationIgnored var onChange: (() -> Void)?
    /// I'm at the open area or recording a day: its map isn't swapped under me.
    @ObservationIgnored var inUse: () -> Bool = { false }
    /// A picked area's map is on screen now (also after a quiet retry), or it didn't open.
    @ObservationIgnored var onOpened: ((ResortInfo) -> Void)?
    @ObservationIgnored var onNotOpened: (() -> Void)?
    @ObservationIgnored private let maps: AreaMaps
    private let dir: URL

    init() {
        let dir = FileStore.directory("resorts")
        self.dir = dir
        maps = AreaMaps(downloaded: FileStore.readText(dir.appendingPathComponent(AreaMaps.companion.DOWNLOADED)),
                        versions: FileStore.readText(dir.appendingPathComponent(AreaMaps.companion.VERSIONS))) { file, text in
            FileStore.writeText(text, to: dir.appendingPathComponent(file))
        }
        downloaded = maps.downloaded
    }

    /// The screens see what `maps` says now; call it after each change there.
    private func sync() {
        loading = maps.state
        if downloaded.count != maps.downloaded.count { downloaded = maps.downloaded }
        currentInfo = maps.openInfo
        if current !== maps.open {
            current = maps.open
            onChange?()
        }
    }

    private func fileOf(_ id: String) -> URL { dir.appendingPathComponent("\(id).json") }

    var presets: [ResortInfo] { ResortInfo.companion.presets }

    /// This area's slopes and lifts are on the phone: it opens, routes and guides with no signal.
    func isSaved(_ id: String) -> Bool { FileManager.default.fileExists(atPath: fileOf(id).path) }

    /// The area's map when it's already in memory (open now or opened lately); never loads one.
    func loadedMap(_ id: String) -> ResortMap? { maps.inMemory(id: id) }

    /// The area's map if it's in memory or saved on this phone; never downloads one. For the lift fences, set up from
    /// the background.
    func savedMap(_ info: ResortInfo) async -> ResortMap? {
        if let m = loadedMap(info.id) { return m }
        guard let text = FileStore.readText(fileOf(info.id)),
              let map = try? await Self.build(text, info), !map.ways.isEmpty else { return nil }
        return map
    }

    // MARK: Opening an area

    /// Opens [info]; [byItself]: the area I'm at, or a quiet retry, not my own pick.
    func select(_ info: ResortInfo, forceRefresh: Bool = false, byItself: Bool = false) async {
        if let ticket = begin(info, forceRefresh: forceRefresh, byItself: byItself) { await finish(ticket, forceRefresh: forceRefresh) }
    }

    /// The same without waiting for it: it's loading, or open from memory, when this returns.
    func open(_ info: ResortInfo, byItself: Bool) {
        if let ticket = begin(info, forceRefresh: false, byItself: byItself) { Task { await finish(ticket, forceRefresh: false) } }
    }

    /// Nil: its map was in memory and is open now.
    private func begin(_ info: ResortInfo, forceRefresh: Bool, byItself: Bool) -> AreaMaps.Ticket? {
        let ticket = maps.pick(info: info, now: Date().epoch, fresh: forceRefresh, byItself: byItself)
        sync()
        if ticket == nil {
            Diag.log("area", "load", ["id": info.id, "source": "memory", "ms": 0])
            onOpened?(info)
            refreshIfOld(info)
        }
        return ticket
    }

    private func finish(_ ticket: AreaMaps.Ticket, forceRefresh: Bool) async {
        let info = ticket.info
        let t0 = Date()
        do {
            #if DEBUG
            // UI tests: `-areaBusyTimes N`: the first N loads find the map servers busy.
            let busy = UserDefaults.standard.integer(forKey: "areaBusyTimes")
            if busy > Self.debugBusyCount { Self.debugBusyCount += 1; try await Task.sleep(for: .seconds(1)); throw NoMap(why: .busy) }
            #endif
            let got = try await load(info, fresh: forceRefresh)
            guard !got.map.ways.isEmpty else { throw NoMap(why: .empty) }
            Diag.log("area", "load", ["id": info.id, "name": info.name, "source": got.source, "downloadMs": got.downloadMs,
                                      "ms": Int(Date().timeIntervalSince(t0) * 1000), "ways": got.map.ways.count])
            let shown = maps.arrived(t: ticket, map: got.map)
            sync()
            guard shown else { Diag.log("area", "load_superseded", ["id": info.id]); return }
            onOpened?(info)
            refreshIfOld(info)
        } catch {
            let why = Self.problem(error)
            Diag.error("area", "load_failed", error, ["id": info.id, "name": info.name, "why": why.name.lowercased(),
                                                      "ms": Int(Date().timeIntervalSince(t0) * 1000)])
            let failure = maps.failed(t: ticket, problem: why, now: Date().epoch)
            sync()
            guard let failure else { return }
            if failure.gaveUp { Diag.log("area", "busy_gave_up", ["id": info.id], level: "warn") }
            if failure.tryNumber > 0 { retryLater(ticket, Int(failure.tryNumber)) }
            onNotOpened?()
        }
    }

    #if DEBUG
    private static var debugBusyCount = 0
    #endif
    /// Between quiet retries of an area whose map servers were busy (`-areaRetrySeconds` shortens it in tests).
    private static var busyRetryAfter: Double {
        #if DEBUG
        let t = UserDefaults.standard.double(forKey: "areaRetrySeconds"); if t > 0 { return t }
        #endif
        return AreaMaps.companion.RETRY_EVERY
    }

    private func retryLater(_ ticket: AreaMaps.Ticket, _ number: Int) {
        Diag.log("area", "busy_retry_scheduled", ["id": ticket.info.id, "try": number])
        Task { @MainActor in
            // On screen only: no polling in the background (it resumes when the app comes back).
            repeat { try? await Task.sleep(for: .seconds(Self.busyRetryAfter)) }
            while maps.stillWanted(t: ticket) && UIApplication.shared.applicationState != .active
            // Another area picked, or this one left, meanwhile: nothing to retry.
            guard maps.stillWanted(t: ticket) else { return }
            await select(ticket.info, byItself: true)
        }
    }

    /// "Try again" on a slow or failed area: starts over.
    func retry() {
        guard let info = maps.toRetry else { return }
        Diag.log("area", "retry", ["id": info.id, "name": info.name, "waited": loading.since.map { Int(Date().epoch - $0.doubleValue) }])
        Task { await select(info) }
    }

    /// The area I'm at didn't open a moment ago: not again for every fix.
    func justFailed(_ info: ResortInfo) -> Bool { maps.justFailed(id: info.id, now: Date().epoch) }

    /// Left the ski area: the map closes until the next one.
    func close() { maps.close(); sync() }

    /// Left the area: a map still loading is not shown when it arrives (it's kept for later).
    func cancelLoading() { maps.cancel(); sync() }

    // MARK: Maps for other uses

    /// The ski area a past day was skied in, for the Logbook: one in memory, on this phone, else downloaded once
    /// (≈ 7 × 7 km around the day's first fix). The open map stays as it is.
    func map(containing c: Coordinate) async -> ResortMap? {
        if let m = maps.inMemoryAt(c: c) { return m }
        let info = maps.areaAt(c: c)
        if let m = maps.inMemory(id: info.id) { return m }
        do {
            // An area known to have no slopes or lifts isn't downloaded again for every day skied there.
            let map = try await load(info, emptyIsFine: true).map
            guard !map.ways.isEmpty else { return nil }
            maps.remember(map: map)
            Diag.log("area", "load_for_day", ["id": info.id])
            return map
        } catch {
            Diag.error("area", "load_for_day_failed", error, ["id": info.id, "why": Self.problem(error).name.lowercased()])
            return nil
        }
    }

    /// An event I'm going to is here: its map comes down now, quietly, so it opens with no signal when I'm there.
    func keep(_ info: ResortInfo) async {
        guard maps.keep(info: info, hasSaved: isSaved(info.id), online: Connectivity.shared.online) else { return }
        defer { maps.kept(info: info) }
        do {
            let got = try await load(info)
            Diag.log("area", "kept", ["id": info.id, "source": got.source, "downloadMs": got.downloadMs])
        } catch { Diag.log("area", "keep_failed", ["id": info.id, "why": Self.problem(error).name.lowercased()], level: "warn") }
    }

    // MARK: Files and network

    /// The area's map from this phone, else downloaded and saved. Only a map that opens is ever saved, and a saved one
    /// that doesn't open any more is thrown away and downloaded again.
    private func load(_ info: ResortInfo, fresh: Bool = false, emptyIsFine: Bool = false) async throws -> (map: ResortMap, source: String, downloadMs: Int) {
        let file = fileOf(info.id)
        if isSaved(info.id), !fresh {
            do {
                let map = try await Self.build(String(contentsOf: file, encoding: .utf8), info)
                if emptyIsFine || !map.ways.isEmpty { return (map, "disk", 0) }
            } catch {
                Diag.error("area", "saved_map_unusable", error, ["id": info.id])
                try? FileManager.default.removeItem(at: file)
            }
        }
        let t = Date()
        let got = try await download(info)
        let downloadMs = Int(Date().timeIntervalSince(t) * 1000)
        let map = try await Self.build(got.text, info)
        if maps.replaces(map: map, hasSaved: isSaved(info.id)), Self.write(got.text, to: file) {
            maps.saved(info: info, etag: got.etag, now: Date().epoch)
            sync()
        }
        return (map, got.source, downloadMs)
    }

    private static func write(_ text: String, to file: URL) -> Bool {
        (try? Data(text.utf8).write(to: file, options: .atomic)) != nil
    }

    private static func build(_ text: String, _ info: ResortInfo, priority: TaskPriority = .userInitiated) async throws -> ResortMap {
        let (id, name) = (info.id, info.name)
        return try await Task.detached(priority: priority) {
            try Perf.time("area.parse") { try PistioCore.shared.buildMap(id: id, name: name, overpassJson: text, skiAreas: SkiAreas.catalog) }
        }.value
    }

    /// In `AreaRequests`' order: the ready-made file, Pistio's server, the public OpenStreetMap servers. Also says
    /// where it came from, and the file's version.
    private func download(_ info: ResortInfo) async throws -> (text: String, source: String, etag: String?) {
        if case .map(let text, let etag) = await fromFiles(info, etag: nil) { return (text, "file", etag) }
        if let text = await fromPistio(info) { return (text, "server", nil) }
        Diag.log("area", "server_miss", ["id": info.id], level: "warn")
        let ask = AreaRequests.shared
        return (try await overpass(ask.query(info: info), timeout: TimeInterval(ask.AREA_TIMEOUT_S)), "overpass", nil)
    }

    private enum FileAnswer { case map(String, etag: String?), unchanged, noFile, failed }

    /// The ready-made map (`MapFiles`), only if it isn't the version the phone has.
    private func fromFiles(_ info: ResortInfo, etag: String?) async -> FileAnswer {
        guard let url = MapFiles.shared.url(id: info.id).flatMap({ URL(string: $0) }) else { return .noFile }
        if Connectivity.forcedOffline { return .failed }
        var req = Self.request(url, timeout: TimeInterval(AreaRequests.shared.FILE_TIMEOUT_S))
        req.cachePolicy = .reloadIgnoringLocalCacheData
        if let etag { req.setValue(etag, forHTTPHeaderField: "If-None-Match") }
        guard let (data, response) = try? await URLSession.shared.data(for: req),
              let http = response as? HTTPURLResponse else { return .failed }
        switch http.statusCode {
        case 200: return Self.mapText(data).map { FileAnswer.map($0, etag: http.value(forHTTPHeaderField: "ETag")) } ?? .failed
        case 304: return .unchanged
        case 404: return .noFile
        default: return .failed
        }
    }

    private func fromPistio(_ info: ResortInfo) async -> String? {
        if Connectivity.forcedOffline { return nil }
        let call = AreaRequests.shared.server(info: info)
        guard let url = URL(string: call.path, relativeTo: PistioServer.base) else { return nil }
        let req = Self.post(Self.request(url, timeout: TimeInterval(call.timeoutS)), call.body ?? "", "application/json")
        guard let (data, response) = try? await URLSession.shared.data(for: req),
              (response as? HTTPURLResponse)?.statusCode == 200 else { return nil }
        return Self.mapText(data)
    }

    /// Asks the public servers in turn, twice, waiting a little when they're busy.
    func overpass(_ query: String, timeout: TimeInterval = TimeInterval(AreaRequests.shared.QUESTION_TIMEOUT_S)) async throws -> String {
        if Connectivity.forcedOffline { throw NoMap(why: .offline) }
        let ask = AreaRequests.shared
        let body = ask.publicBody(query: query)
        var last: Error = NoMap(why: .busy)
        for round in 0..<Int(ask.ROUNDS) {
            if round > 0 { try await Task.sleep(for: .seconds(Int(ask.PAUSE_S))) }
            for server in ask.publicServers.compactMap({ URL(string: $0) }) {
                var req = Self.post(Self.request(server, timeout: timeout), body, "application/x-www-form-urlencoded")
                req.setValue("application/json", forHTTPHeaderField: "Accept")
                do {
                    let (data, response) = try await URLSession.shared.data(for: req)
                    if (response as? HTTPURLResponse)?.statusCode == 200, let text = Self.mapText(data) { return text }
                    last = NoMap(why: .busy)
                } catch is CancellationError {
                    throw CancellationError()
                } catch {
                    last = error
                }
            }
        }
        throw last
    }

    private static func request(_ url: URL, timeout: TimeInterval) -> URLRequest {
        var req = URLRequest(url: url, timeoutInterval: timeout)
        req.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        return req
    }

    private static func post(_ request: URLRequest, _ body: String, _ type: String) -> URLRequest {
        var req = request
        req.httpMethod = "POST"
        req.setValue(type, forHTTPHeaderField: "Content-Type")
        req.httpBody = Data(body.utf8)
        return req
    }

    private static func mapText(_ data: Data) -> String? {
        guard let text = String(data: data, encoding: .utf8), AreaRequests.shared.isMap(text: text) else { return nil }
        return text
    }

    /// A saved map a week old, or from before the maps had what this version shows: looks for a newer one, quietly.
    /// Explored from afar it shows at once; at the ski area it shows the next time the area opens.
    private func refreshIfOld(_ info: ResortInfo) {
        let id = info.id
        let file = fileOf(id)
        let savedAt = (try? FileManager.default.attributesOfItem(atPath: file.path))?[.modificationDate] as? Date
        guard maps.refreshDue(id: id, savedAt: savedAt.map { KotlinDouble(double: $0.epoch) },
                              online: Connectivity.shared.online, now: Date().epoch) else { return }
        func log(_ result: String, _ level: String = "info") { Diag.log("area", "refresh", ["id": id, "result": result], level: level) }
        Task(priority: .utility) {
            var found: (text: String, etag: String?)?
            switch await fromFiles(info, etag: maps.etag(id: id)) {
            case .map(let text, let etag): found = (text, etag)
            case .unchanged:
                maps.unchanged(id: id, now: Date().epoch)
                log("same")
                return
            case .noFile: found = await fromPistio(info).map { ($0, nil) }
            case .failed: break
            }
            guard let found else { log("failed", "warn"); return }
            // Only a map that opens and has slopes or lifts replaces the saved one.
            guard let map = try? await Self.build(found.text, info, priority: .utility), !map.ways.isEmpty,
                  Self.write(found.text, to: file) else { log("unusable", "warn"); return }
            _ = maps.refreshed(info: info, map: map, etag: found.etag, inUse: inUse(), now: Date().epoch)
            sync()
            log("new")
        }
    }

    static let userAgent: String = {
        let v = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0"
        return "Pistio-iOS/\(v) (support@pistioapp.com)"
    }()

    /// No map, and `why`.
    private struct NoMap: Error { let why: LoadProblem }

    private static func problem(_ error: Error) -> LoadProblem {
        if let e = error as? NoMap { return e.why }
        guard let u = error as? URLError else { return .unreadable }
        switch u.code {
        case .timedOut: return .timedOut
        case .cannotConnectToHost: return .unreachable
        case .notConnectedToInternet, .networkConnectionLost, .dataNotAllowed: return .offline
        default: return .noAnswer
        }
    }
}
