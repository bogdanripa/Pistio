import Foundation

/// Tiny file helper under Application Support. Contents are JSON written by `Shared.PistioJson`,
/// the same format the Android app uses.
enum FileStore {
    static func directory(_ name: String) -> URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Pistio", isDirectory: true)
            .appendingPathComponent(name, isDirectory: true)
        try? FileManager.default.createDirectory(at: base, withIntermediateDirectories: true)
        return base
    }

    static func readText(_ url: URL) -> String? {
        try? String(contentsOf: url, encoding: .utf8)
    }

    static func writeText(_ text: String, to url: URL) {
        try? Data(text.utf8).write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    /// Reads and decodes; a missing or unreadable file gives nil.
    static func read<T>(_ url: URL, _ decode: (String) throws -> T) -> T? {
        guard let text = readText(url) else { return nil }
        return try? decode(text)
    }

    static func remove(_ url: URL) {
        try? FileManager.default.removeItem(at: url)
    }
}
