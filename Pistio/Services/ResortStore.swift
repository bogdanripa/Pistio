import Foundation
import Observation
import UIKit
import Shared

/// Downloads OpenStreetMap piste/lift data, caches it for offline use and builds the routing graph
/// with `Shared.OsmImporter` (identical to Android).
@MainActor
@Observable
final class ResortStore {
    private(set) var current: ResortMap?
    private(set) var currentInfo: ResortInfo?
    private(set) var downloaded: [ResortInfo] = []
    private(set) var isLoading = false
    /// The area being opened, for "Loading Passo del Tonale…".
    private(set) var loadingName: String?
    /// When that started: after ~20 s the chip says it's slow and offers to try again.
    private(set) var loadingSince: Date?
    /// The area that failed to open last, for "Try again".
    private(set) var failed: ResortInfo?
    /// Areas opened lately, ready to show again at once (panning back and forth).
    @ObservationIgnored private var recent: [String: ResortMap] = [:]
    @ObservationIgnored private var recentOrder: [String] = []
    private(set) var lastError: String?

    @ObservationIgnored var onChange: (() -> Void)?
    /// I'm at the open area or recording a day: its map isn't swapped under me.
    @ObservationIgnored var inUse: () -> Bool = { false }
    @ObservationIgnored private var loadToken: UUID?

    /// "Try again" on a slow or failed area: starts over (a stuck download is left to time out on its own).
    func retry() {
        guard let info = failed ?? (loadingName != nil ? pendingInfo : nil) else { return }
        Diag.log("area", "retry", ["id": info.id, "name": info.name, "waited": loadingSince.map { Int(Date().timeIntervalSince($0)) }])
        Task { await select(info) }
    }
    @ObservationIgnored private var pendingInfo: ResortInfo?

    /// Public Overpass instances, tried in order. Respect their usage policies; a production
    /// build should go through Pistio's own tile/data service instead.
    private let endpoints = [
        URL(string: "https://overpass-api.de/api/interpreter")!,
        URL(string: "https://maps.mail.ru/osm/tools/overpass/api/interpreter")!,
        URL(string: "https://overpass.kumi.systems/api/interpreter")!,
    ]

    private var dir: URL { FileStore.directory("resorts") }
    private var indexURL: URL { dir.appendingPathComponent("downloaded.json") }

    var presets: [ResortInfo] { ResortInfo.companion.presets }

    /// This area's slopes and lifts are on the phone: it opens, routes and guides with no signal.
    func isSaved(_ id: String) -> Bool { FileManager.default.fileExists(atPath: dir.appendingPathComponent("\(id).json").path) }

    /// The area's map when it's already in memory (open now or opened lately); never loads one.
    func loadedMap(_ id: String) -> ResortMap? { current?.id == id ? current : recent[id] }

    /// The area's map if it's in memory or saved on this phone; never downloads one. For the lift fences, set up from
    /// the background.
    func savedMap(_ info: ResortInfo) async -> ResortMap? {
        if let m = loadedMap(info.id) { return m }
        guard let data = try? Data(contentsOf: dir.appendingPathComponent("\(info.id).json")),
              let map = try? await Self.parse(data, info), !map.ways.isEmpty else { return nil }
        return map
    }

    /// Only the list of areas on this phone: which one opens depends on where you are (AutoResort).
    func loadLastResort() async {
        downloaded = FileStore.read(indexURL) { try PistioJson.shared.decodeResorts(s: $0) } ?? []
    }

    /// Left the ski area: the map closes until the next one.
    func close() {
        // A map still loading (an explored area) mustn't open after this.
        if isLoading { loadToken = UUID(); isLoading = false; loadingName = nil; loadingSince = nil; pendingInfo = nil }
        guard current != nil else { return }
        current = nil
        currentInfo = nil
        onChange?()
    }

    /// Opens a resort from the offline cache, downloading it first if needed.
    func select(_ info: ResortInfo, forceRefresh: Bool = false) async {
        if !forceRefresh, let map = recent[info.id] {
            loadToken = UUID() // anything still loading is older than this pick
            isLoading = false; loadingName = nil; loadingSince = nil
            Diag.log("area", "load", ["id": info.id, "source": "memory", "ms": 0])
            show(map, info)
            refreshIfOld(info)
            return
        }
        let t0 = Date()
        var source = "disk", downloadMs = 0
        isLoading = true
        loadingName = info.name
        loadingSince = Date()
        pendingInfo = info
        lastError = nil
        failed = nil
        let token = UUID()
        loadToken = token
        defer { if loadToken == token { isLoading = false; loadingName = nil; loadingSince = nil } }
        do {
            #if DEBUG
            // UI tests: `-areaBusyTimes N`: the first N loads find the map servers busy.
            let busy = UserDefaults.standard.integer(forKey: "areaBusyTimes")
            if busy > Self.debugBusyCount { Self.debugBusyCount += 1; try await Task.sleep(for: .seconds(1)); throw OverpassError.busy }
            #endif
            let loaded = try await load(info, fresh: forceRefresh)
            let map = loaded.map
            source = loaded.source
            downloadMs = loaded.downloadMs
            guard !map.ways.isEmpty else { throw URLError(.zeroByteResource) }
            recent[info.id] = map
            recentOrder.removeAll { $0 == info.id }
            recentOrder.append(info.id)
            if recentOrder.count > 4 { recent[recentOrder.removeFirst()] = nil }
            Diag.log("area", "load", ["id": info.id, "name": info.name, "source": source, "downloadMs": downloadMs,
                                      "ms": Int(Date().timeIntervalSince(t0) * 1000), "ways": map.ways.count])
            // A newer pick came while this one loaded (Explore tapped while the area I'm in was still opening): that
            // one wins, this map stays cached only.
            guard loadToken == token else { Diag.log("area", "load_superseded", ["id": info.id]); return }
            show(map, info)
            refreshIfOld(info)
        } catch {
            Diag.error("area", "load_failed", error, ["id": info.id, "name": info.name, "source": source, "ms": Int(Date().timeIntervalSince(t0) * 1000)])
            failed = info
            if Self.isBusy(error) {
                // The map servers are full: a calm word, and quiet retries while this area is still the one picked and
                // the app is on screen (no background polling), ten at most.
                lastError = Self.describe(OverpassError.busy)
                busyRetry(info)
            } else {
                lastError = texts.couldntLoad + " \(info.name). \(Self.describe(error))"
            }
        }
    }

    #if DEBUG
    private static var debugBusyCount = 0
    #endif
    /// Quiet retries per area after "busy", and the wait between them (`-areaRetrySeconds` shortens it in tests).
    @ObservationIgnored private var busyTries: [String: Int] = [:]
    private static var busyRetryAfter: Double {
        #if DEBUG
        let t = UserDefaults.standard.double(forKey: "areaRetrySeconds"); if t > 0 { return t }
        #endif
        return 60
    }

    static func isBusy(_ error: Error) -> Bool {
        if error is OverpassError { return true }
        if let u = error as? URLError, u.code == .timedOut || u.code == .cannotConnectToHost { return true }
        return false
    }

    private func busyRetry(_ info: ResortInfo) {
        let n = (busyTries[info.id] ?? 0) + 1
        busyTries[info.id] = n
        guard n <= 10 else { Diag.log("area", "busy_gave_up", ["id": info.id]); return }
        Diag.log("area", "busy_retry_scheduled", ["id": info.id, "try": n])
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(Self.busyRetryAfter))
            guard self.failed?.id == info.id, !self.isLoading, UIApplication.shared.applicationState == .active else { return }
            await self.select(info)
            if self.currentInfo?.id == info.id { self.busyTries[info.id] = nil }
        }
    }

    private func show(_ map: ResortMap, _ info: ResortInfo) {
        current = map
        failed = nil
        currentInfo = info
        UserDefaults.standard.set(info.id, forKey: "lastResort")
        onChange?()
    }

    /// The ski area a past day was skied in, for the Logbook: the open one if the day is in it, else one already
    /// in memory or on this phone, else downloaded once (≈ 7 × 7 km around the day's first fix). The open map stays as it is.
    func map(containing c: Coordinate) async -> ResortMap? {
        let near = { (m: ResortMap) in m.boundingBox?.expanded(metres: 2000).contains(c: c) == true }
        if let m = current, near(m) { return m }
        if let m = recent.values.first(where: near) { return m }
        let info = (downloaded + presets).first { $0.box.contains(c: c) } ?? ResortInfo.companion.around(c: c)
        if let m = recent[info.id] { return m }
        do {
            // An area known to have no slopes or lifts isn't downloaded again for every day skied there.
            let map = try await load(info, emptyIsFine: true).map
            guard !map.ways.isEmpty else { return nil }
            recent[info.id] = map
            recentOrder.removeAll { $0 == info.id }
            recentOrder.append(info.id)
            if recentOrder.count > 4 { recent[recentOrder.removeFirst()] = nil }
            Diag.log("area", "load_for_day", ["id": info.id])
            return map
        } catch {
            Diag.error("area", "load_for_day_failed", error, ["id": info.id])
            return nil
        }
    }

    @ObservationIgnored private var keeping: Set<String> = []

    /// An event I'm going to is here: its map comes down now, quietly, so it opens with no signal when I'm there.
    func keep(_ info: ResortInfo) async {
        guard !isSaved(info.id), Connectivity.shared.online, keeping.insert(info.id).inserted else { return }
        defer { keeping.remove(info.id) }
        do {
            let got = try await load(info)
            Diag.log("area", "kept", ["id": info.id, "source": got.source, "downloadMs": got.downloadMs])
        } catch { Diag.log("area", "keep_failed", ["id": info.id, "why": Self.describe(error)], level: "warn") }
    }

    /// The area's map from this phone, else downloaded and saved. Only a map that opens is ever saved, and a saved one
    /// that doesn't open any more is thrown away and downloaded again.
    private func load(_ info: ResortInfo, fresh: Bool = false, emptyIsFine: Bool = false) async throws -> (map: ResortMap, source: String, downloadMs: Int) {
        let file = dir.appendingPathComponent("\(info.id).json")
        let saved = FileManager.default.fileExists(atPath: file.path)
        if saved, !fresh {
            let data = try Data(contentsOf: file)
            do {
                let map = try await Self.parse(data, info)
                if emptyIsFine || !map.ways.isEmpty { return (map, "disk", 0) }
            } catch {
                Diag.error("area", "saved_map_unusable", error, ["id": info.id, "bytes": data.count])
                try? FileManager.default.removeItem(at: file)
            }
        }
        let t = Date()
        let (data, source, etag) = try await download(info)
        let downloadMs = Int(Date().timeIntervalSince(t) * 1000)
        let map = try await Self.parse(data, info)
        // An answer with nothing in it never replaces a map I have.
        let replaces = !map.ways.isEmpty || !FileManager.default.fileExists(atPath: file.path)
        if replaces, (try? data.write(to: file, options: .atomic)) != nil {
            checked(info.id, etag: etag)
            if !downloaded.contains(info) {
                downloaded.append(info)
                FileStore.writeText(PistioJson.shared.encodeResorts(list: downloaded), to: indexURL)
            }
        }
        return (map, source, downloadMs)
    }

    private static func parse(_ data: Data, _ info: ResortInfo) async throws -> ResortMap {
        let (id, name) = (info.id, info.name)
        return try await Task.detached(priority: .userInitiated) {
            guard let text = String(data: data, encoding: .utf8) else { throw URLError(.cannotDecodeContentData) }
            return try Perf.time("area.parse") { try PistioCore.shared.buildMap(id: id, name: name, overpassJson: text, skiAreas: SkiAreas.catalog) }
        }.value
    }

    /// The area's ready-made file first, then Pistio's server; the public OpenStreetMap servers are the last resort.
    /// Also says where it came from, and the file's version.
    private func download(_ info: ResortInfo) async throws -> (Data, String, String?) {
        if case .map(let data, let etag) = await fromFiles(info, etag: nil) { return (data, "file", etag) }
        let query = OsmImporter.shared.overpassQuery(box: info.box)
        if let data = await fromPistio(info, query: query) { return (data, "server", nil) }
        Diag.log("area", "server_miss", ["id": info.id], level: "warn")
        return (try await overpass(query, timeout: 180), "overpass", nil)
    }

    private enum FileAnswer { case map(Data, etag: String?), unchanged, noFile, failed }

    /// The ready-made map (`MapFiles`), only if it isn't the version the phone has.
    private func fromFiles(_ info: ResortInfo, etag: String?) async -> FileAnswer {
        guard let url = MapFiles.shared.url(id: info.id).flatMap({ URL(string: $0) }) else { return .noFile }
        if Connectivity.forcedOffline { return .failed }
        var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 15)
        req.setValue(Self.userAgent, forHTTPHeaderField: "User-Agent")
        if let etag { req.setValue(etag, forHTTPHeaderField: "If-None-Match") }
        guard let (data, response) = try? await URLSession.shared.data(for: req),
              let http = response as? HTTPURLResponse else { return .failed }
        switch http.statusCode {
        case 200 where data.first == UInt8(ascii: "{"): return .map(data, etag: http.value(forHTTPHeaderField: "ETag"))
        case 304: return .unchanged
        case 404: return .noFile
        default: return .failed
        }
    }

    private var versionsURL: URL { dir.appendingPathComponent("versions.json") }
    @ObservationIgnored private lazy var versions = MapFiles.shared.decode(s: FileStore.readText(versionsURL))

    private func checked(_ id: String, etag: String?) {
        versions = versions.checked(id: id, etag: etag, now: Date().epoch)
        FileStore.writeText(MapFiles.shared.encode(v: versions), to: versionsURL)
    }

    /// When a newer map was last looked for without an answer.
    @ObservationIgnored private var lookedAt: [String: Date] = [:]

    /// A saved map a week old, or from before the maps had what this version shows: looks for a newer one, quietly.
    /// Explored from afar it shows at once; at the ski area the map stays as it is (a route may be running on it) and
    /// the new one shows the next time the area opens.
    private func refreshIfOld(_ info: ResortInfo) {
        let id = info.id
        let file = dir.appendingPathComponent("\(id).json")
        guard Connectivity.shared.online,
              let saved = (try? FileManager.default.attributesOfItem(atPath: file.path))?[.modificationDate] as? Date,
              versions.due(id: id, savedAt: saved.epoch, now: Date().epoch),
              Date().timeIntervalSince(lookedAt[id] ?? .distantPast) > MapFiles.shared.RETRY_AFTER else { return }
        lookedAt[id] = Date()
        Task(priority: .utility) {
            var found: (Data, String?)?
            switch await fromFiles(info, etag: versions.etag(id: id)) {
            case .map(let data, let etag): found = (data, etag)
            case .unchanged:
                checked(id, etag: versions.etag(id: id))
                Diag.log("area", "refresh", ["id": id, "result": "same"])
                return
            case .noFile: found = await fromPistio(info, query: OsmImporter.shared.overpassQuery(box: info.box)).map { ($0, nil) }
            case .failed: break
            }
            guard let (data, etag) = found, let text = String(data: data, encoding: .utf8) else {
                Diag.log("area", "refresh", ["id": id, "result": "failed"], level: "warn")
                return
            }
            let name = info.name
            // Only a map that opens and has slopes or lifts replaces the saved one.
            let map = await Task.detached(priority: .utility) {
                try? PistioCore.shared.buildMap(id: id, name: name, overpassJson: text, skiAreas: SkiAreas.catalog)
            }.value
            guard let map, !map.ways.isEmpty, (try? data.write(to: file, options: .atomic)) != nil else {
                Diag.log("area", "refresh", ["id": id, "result": "unusable"], level: "warn")
                return
            }
            checked(id, etag: etag)
            if recent[id] != nil { recent[id] = map }
            if currentInfo?.id == id, !isLoading, !inUse() { show(map, info) }
            Diag.log("area", "refresh", ["id": id, "result": "new", "ways": map.ways.count])
        }
    }

    private func fromPistio(_ info: ResortInfo, query: String) async -> Data? {
        if Connectivity.forcedOffline { return nil }
        let b = info.box
        let body: [String: Any] = ["id": info.id, "name": info.name,
                                   "bbox": [b.minLatitude, b.minLongitude, b.maxLatitude, b.maxLongitude], "query": query]
        // The server is the main path: when the public map servers are full it keeps trying them for a while.
        var req = URLRequest(url: PistioServer.base.appendingPathComponent("api/area"), timeoutInterval: 60)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue(Self.userAgent, forHTTPHeaderField: "User-Agent")
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        guard let (data, response) = try? await URLSession.shared.data(for: req),
              (response as? HTTPURLResponse)?.statusCode == 200, data.first == UInt8(ascii: "{") else { return nil }
        return data
    }

    /// Runs an Overpass query against the public endpoints in turn, twice, backing off when a server
    /// is busy (429/504 or an HTML error page instead of JSON).
    func overpass(_ query: String, timeout: TimeInterval = 30) async throws -> Data {
        if Connectivity.forcedOffline { throw URLError(.notConnectedToInternet) }
        var lastError: Error = URLError(.cannotConnectToHost)
        var allowed = CharacterSet.urlQueryAllowed
        allowed.remove(charactersIn: "&+=;")
        let body = "data=\(query.addingPercentEncoding(withAllowedCharacters: allowed) ?? "")".data(using: .utf8)
        for attempt in 0..<2 {
            if attempt > 0 { try await Task.sleep(for: .seconds(4)) }
            for endpoint in endpoints {
                var req = URLRequest(url: endpoint, timeoutInterval: timeout)
                req.httpMethod = "POST"
                req.setValue(Self.userAgent, forHTTPHeaderField: "User-Agent")
                req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
                req.setValue("application/json", forHTTPHeaderField: "Accept")
                req.httpBody = body
                do {
                    let (data, response) = try await URLSession.shared.data(for: req)
                    let status = (response as? HTTPURLResponse)?.statusCode ?? 0
                    if status == 200, data.first == UInt8(ascii: "{") { return data }
                    lastError = OverpassError.busy
                } catch is CancellationError {
                    throw CancellationError()
                } catch {
                    lastError = error
                }
            }
        }
        throw lastError
    }

    static let userAgent: String = {
        let v = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0"
        return "Pistio-iOS/\(v) (support@pistioapp.com)"
    }()

    /// Words for people, not NSError codes.
    static func describe(_ error: Error) -> String {
        if error is OverpassError { return texts.mapServersAreBusyWellKeep }
        if let u = error as? URLError {
            switch u.code {
            case .notConnectedToInternet, .networkConnectionLost, .dataNotAllowed:
                return texts.youreOfflineConnectToThe
            case .timedOut: return texts.theMapServerTookToo
            case .zeroByteResource: return texts.noSlopesOrLiftsWere
            default: return texts.theMapServerDidntAnswer
            }
        }
        return texts.somethingWentWrongReadingThe
    }
}

enum OverpassError: Error { case busy }
