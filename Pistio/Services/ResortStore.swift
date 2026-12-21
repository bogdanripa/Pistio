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
        let file = dir.appendingPathComponent("\(info.id).json")
        do {
            #if DEBUG
            // UI tests: `-areaBusyTimes N`: the first N loads find the map servers busy.
            let busy = UserDefaults.standard.integer(forKey: "areaBusyTimes")
            if busy > Self.debugBusyCount { Self.debugBusyCount += 1; try await Task.sleep(for: .seconds(1)); throw OverpassError.busy }
            #endif
            if forceRefresh || !FileManager.default.fileExists(atPath: file.path) {
                let t1 = Date()
                let (data, from) = try await download(info)
                source = from
                downloadMs = Int(Date().timeIntervalSince(t1) * 1000)
                try data.write(to: file, options: .atomic)
                if !downloaded.contains(info) {
                    downloaded.append(info)
                    FileStore.writeText(PistioJson.shared.encodeResorts(list: downloaded), to: indexURL)
                }
            }
            let text = try String(contentsOf: file, encoding: .utf8)
            let (id, name) = (info.id, info.name)
            let map = try await Task.detached(priority: .userInitiated) {
                try Perf.time("area.parse") { try PistioCore.shared.buildMap(id: id, name: name, overpassJson: text) }
            }.value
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
        } catch {
            Diag.error("area", "load_failed", error, ["id": info.id, "name": info.name, "source": source, "ms": Int(Date().timeIntervalSince(t0) * 1000)])
            failed = info
            if Self.isBusy(error) {
                // The map servers are full: a calm word, and quiet retries while this area is still the one picked and
                // the app is on screen (no background polling), ten at most.
                lastError = Self.describe(OverpassError.busy)
                busyRetry(info)
            } else {
                lastError = "Couldn't load \(info.name). \(Self.describe(error))"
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
        let file = dir.appendingPathComponent("\(info.id).json")
        do {
            if !FileManager.default.fileExists(atPath: file.path) {
                let (data, _) = try await download(info)
                try data.write(to: file, options: .atomic)
                if !downloaded.contains(info) {
                    downloaded.append(info)
                    FileStore.writeText(PistioJson.shared.encodeResorts(list: downloaded), to: indexURL)
                }
            }
            let text = try String(contentsOf: file, encoding: .utf8)
            let (id, name) = (info.id, info.name)
            let map = try await Task.detached(priority: .userInitiated) {
                try PistioCore.shared.buildMap(id: id, name: name, overpassJson: text)
            }.value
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

    /// Downloads whatever ski area surrounds a position (≈ 7 × 7 km).
    func loadArea(around c: Coordinate) async {
        await select(ResortInfo.companion.around(c: c))
    }

    /// Pistio's server keeps a copy of each ski area's map; the public OpenStreetMap servers are the fallback.
    private func download(_ info: ResortInfo) async throws -> (Data, String) {
        let query = OsmImporter.shared.overpassQuery(box: info.box)
        if let data = await fromPistio(info, query: query) { return (data, "server") }
        Diag.log("area", "server_miss", ["id": info.id], level: "warn")
        return (try await overpass(query, timeout: 180), "overpass")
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
        return "Pistio-iOS/\(v) (pistio@bogdanripa.com)"
    }()

    /// Words for people, not NSError codes.
    static func describe(_ error: Error) -> String {
        if error is OverpassError { return "Map servers are busy. We'll keep trying." }
        if let u = error as? URLError {
            switch u.code {
            case .notConnectedToInternet, .networkConnectionLost, .dataNotAllowed:
                return "You're offline. Connect to the internet to download this ski area."
            case .timedOut: return "The map server took too long. Try again in a minute."
            case .zeroByteResource: return "No slopes or lifts were found here."
            default: return "The map server didn't answer. Try again in a minute."
            }
        }
        return "Something went wrong reading the map data. Try again."
    }
}

enum OverpassError: Error { case busy }
