import Foundation
import Shared

/// Every ski area in the world (the shared `SkiAreaList`): read once, on first use, and kept up to date from the server.
enum SkiAreas {
    /// Its catalog can be read from any thread; only `refresh`, one at a time, changes it.
    nonisolated(unsafe) private static let list: SkiAreaList = {
        let dir = FileStore.directory("catalog")
        let names = SkiAreaList.companion
        return SkiAreaList(bundled: {
            Bundle.main.url(forResource: "skiareas", withExtension: "tsv").flatMap { FileStore.readText($0) }
        }, saved: FileStore.readText(dir.appendingPathComponent(names.LIST)),
           version: FileStore.readText(dir.appendingPathComponent(names.VERSION))) { file, text in
            KotlinBoolean(bool: FileStore.writeText(text, to: dir.appendingPathComponent(file)))
        }
    }()

    static var catalog: SkiAreaCatalog { list.catalog }

    @MainActor private static var refreshing = false

    /// The app came to the front: gets the newest list if a day has passed, quietly.
    @MainActor static func refresh(online: Bool) async {
        guard !refreshing else { return }
        refreshing = true
        defer { refreshing = false }
        guard list.due(online: online, now: Date().epoch) else { return }
        let result = await ask()
        Diag.log("area", "list", ["result": result, "areas": catalog.areas.count], level: result == "new" || result == "same" ? "info" : "warn")
    }

    @MainActor private static func ask() async -> String {
        guard let url = URL(string: SkiAreaList.companion.ADDRESS) else { return "failed" }
        var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: TimeInterval(AreaRequests.shared.FILE_TIMEOUT_S))
        req.setValue(ResortStore.userAgent, forHTTPHeaderField: "User-Agent")
        if let etag = list.etag { req.setValue(etag, forHTTPHeaderField: "If-None-Match") }
        guard let (data, response) = try? await URLSession.shared.data(for: req),
              let http = response as? HTTPURLResponse else { return "failed" }
        switch http.statusCode {
        case 200:
            guard let text = String(data: data, encoding: .utf8) else { return "unusable" }
            let etag = http.value(forHTTPHeaderField: "ETag")
            // Reading 4,300 areas: not on the main thread.
            return await Task.detached(priority: .utility) {
                list.received(text: text, etag: etag, now: Date().epoch) ? "new" : "unusable"
            }.value
        case 304:
            list.unchanged(now: Date().epoch)
            return "same"
        default: return "failed"
        }
    }
}
