import Foundation

/// The watch's texts, from the same files as the phone apps (`shared/strings/<language>.json`, copied into the watch
/// app). The watch doesn't link the shared code, so it reads them itself; WatchTextsTest checks that every key exists.
enum WatchTexts {
    private static let files: [String: [String: Any]] = Dictionary(uniqueKeysWithValues: ["en", "ro"].map { ($0, load($0)) })

    private static func load(_ language: String) -> [String: Any] {
        guard let url = Bundle.main.url(forResource: language, withExtension: "json"), let data = try? Data(contentsOf: url),
              let texts = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [:] }
        return texts
    }

    /// `count` picks the plural form and fills `{n}`; `args` fill the other `{names}`.
    static func text(_ key: String, language: String, count: Int?, args: [String: Any]) -> String {
        let entry = files[language]?[key]
        var text = entry as? String ?? ""
        if let forms = entry as? [String: String] {
            text = forms[count == 1 ? "one" : language == "ro" && isFew(count ?? 0) ? "few" : "other"] ?? forms["other"] ?? ""
        }
        if let count { text = text.replacingOccurrences(of: "{n}", with: "\(count)") }
        for (name, value) in args { text = text.replacingOccurrences(of: "{\(name)}", with: "\(value)") }
        return text
    }

    /// Romanian: "5 coborâri", but "20 de coborâri" (as Plural.kt).
    private static func isFew(_ n: Int) -> Bool { n == 0 || (1...19).contains(n % 100) }
}

/// The watch talks in the phone app's language; until the phone says which, in the watch's own.
extension WatchSnapshot {
    func text(_ key: String, count: Int? = nil, _ args: [String: Any] = [:]) -> String {
        let tag = lang ?? Bundle.main.preferredLocalizations.first ?? "en"
        return WatchTexts.text(key, language: tag.hasPrefix("ro") ? "ro" : "en", count: count, args: args)
    }
}
