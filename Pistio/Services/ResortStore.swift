import Foundation
import Observation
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
    private(set) var lastError: String?

    @ObservationIgnored var onChange: (() -> Void)?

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

    func loadLastResort() async {
        downloaded = FileStore.read(indexURL) { try PistioJson.shared.decodeResorts(s: $0) } ?? []
        if let id = UserDefaults.standard.string(forKey: "lastResort"),
           let info = downloaded.first(where: { $0.id == id }) {
            await select(info)
        }
    }

    /// Opens a resort from the offline cache, downloading it first if needed.
    func select(_ info: ResortInfo, forceRefresh: Bool = false) async {
        isLoading = true
        lastError = nil
        defer { isLoading = false }
        let file = dir.appendingPathComponent("\(info.id).json")
        do {
            if forceRefresh || !FileManager.default.fileExists(atPath: file.path) {
                let data = try await download(info.box)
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
            guard !map.ways.isEmpty else { throw URLError(.zeroByteResource) }
            current = map
            currentInfo = info
            UserDefaults.standard.set(info.id, forKey: "lastResort")
            onChange?()
        } catch {
            lastError = "Couldn't load \(info.name): \(error.localizedDescription)"
        }
    }

    /// Downloads whatever ski area surrounds a position (≈ 7 × 7 km).
    func loadArea(around c: Coordinate) async {
        await select(ResortInfo.companion.around(c: c))
    }

    private func download(_ box: BoundingBox) async throws -> Data {
        try await overpass(OsmImporter.shared.overpassQuery(box: box), timeout: 180)
    }

    /// Runs an Overpass query against the public endpoints in turn.
    func overpass(_ query: String, timeout: TimeInterval = 30) async throws -> Data {
        var lastError: Error = URLError(.cannotConnectToHost)
        for endpoint in endpoints {
            var req = URLRequest(url: endpoint, timeoutInterval: timeout)
            req.httpMethod = "POST"
            req.setValue("Pistio-iOS/0.1", forHTTPHeaderField: "User-Agent")
            req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
            var allowed = CharacterSet.urlQueryAllowed
            allowed.remove(charactersIn: "&+=;")
            req.httpBody = "data=\(query.addingPercentEncoding(withAllowedCharacters: allowed) ?? "")".data(using: .utf8)
            do {
                let (data, response) = try await URLSession.shared.data(for: req)
                if let http = response as? HTTPURLResponse, http.statusCode == 200, data.first == UInt8(ascii: "{") {
                    return data
                }
                lastError = URLError(.badServerResponse)
            } catch {
                lastError = error
            }
        }
        throw lastError
    }
}
