import Foundation
import Observation
import PistioCore

/// A resort the app knows how to download. Boxes are generous: the importer only keeps pistes/lifts.
struct ResortInfo: Codable, Identifiable, Hashable {
    var id: String
    var name: String
    var box: BoundingBox

    /// Pilot candidates. Verify each network against official resort maps before relying on it.
    static let presets: [ResortInfo] = [
        ResortInfo(id: "poiana-brasov", name: "Poiana Brașov",
                   box: BoundingBox(minLatitude: 45.565, minLongitude: 25.520, maxLatitude: 45.610, maxLongitude: 25.580)),
    ]
}

/// Downloads OpenStreetMap piste/lift data, caches it for offline use and builds the routing graph.
@MainActor
@Observable
final class ResortStore {
    private(set) var current: ResortMap?
    private(set) var currentInfo: ResortInfo?
    private(set) var downloaded: [ResortInfo] = []
    private(set) var isLoading = false
    private(set) var lastError: String?

    var onChange: (() -> Void)?

    /// Public Overpass instances, tried in order. Respect their usage policies; a production
    /// build should go through Pistio's own tile/data service instead.
    private let endpoints = [
        URL(string: "https://overpass-api.de/api/interpreter")!,
        URL(string: "https://overpass.kumi.systems/api/interpreter")!,
    ]

    private var dir: URL { FileStore.directory("resorts") }
    private var indexURL: URL { dir.appendingPathComponent("downloaded.json") }

    func loadLastResort() async {
        downloaded = FileStore.read(indexURL) ?? []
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
                    FileStore.write(downloaded, to: indexURL)
                }
            }
            let data = try Data(contentsOf: file)
            let map = try await Task.detached(priority: .userInitiated) {
                try OSMImporter.build(id: info.id, name: info.name, overpassJSON: data)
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
        let box = BoundingBox(minLatitude: c.latitude - 0.03, minLongitude: c.longitude - 0.045,
                              maxLatitude: c.latitude + 0.03, maxLongitude: c.longitude + 0.045)
        let id = String(format: "area-%.2f-%.2f", c.latitude, c.longitude)
        await select(ResortInfo(id: id, name: "Ski area near you", box: box))
    }

    private func download(_ box: BoundingBox) async throws -> Data {
        let query = OSMImporter.overpassQuery(for: box)
        var lastError: Error = URLError(.cannotConnectToHost)
        for endpoint in endpoints {
            var req = URLRequest(url: endpoint, timeoutInterval: 90)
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
