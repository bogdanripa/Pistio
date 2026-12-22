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

    /// Whole or not at all. False when it couldn't be written (disk full, phone not unlocked since it started).
    @discardableResult
    static func writeText(_ text: String, to url: URL) -> Bool {
        do {
            try Data(text.utf8).write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            return true
        } catch {
            Task { @MainActor in Diag.log("storage", "write_failed", ["folder": url.deletingLastPathComponent().lastPathComponent,
                "code": (error as NSError).code], level: "error") }
            return false
        }
    }

    /// Adds to the end of a file that is there. False when it couldn't, or not all of it.
    static func append(_ text: String, to url: URL) -> Bool {
        do {
            let file = try FileHandle(forWritingTo: url)
            defer { try? file.close() }
            try file.seekToEnd()
            try file.write(contentsOf: Data(text.utf8))
            try file.synchronize()
            return true
        } catch {
            Task { @MainActor in Diag.log("storage", "append_failed", ["folder": url.deletingLastPathComponent().lastPathComponent,
                "code": (error as NSError).code], level: "error") }
            return false
        }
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
