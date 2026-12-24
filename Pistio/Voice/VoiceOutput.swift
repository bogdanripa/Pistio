import AVFoundation
import Shared

/// Spoken guidance. Ducks music/podcasts while talking (like a car satnav) and plays through
/// the headset when one is connected; the phone can stay in a pocket.
@MainActor
final class VoiceOutput: NSObject {
    private let synthesizer = AVSpeechSynthesizer()
    private var completions: [ObjectIdentifier: () -> Void] = [:]
    private var speaking = 0
    /// "en", "ro"…: set by the navigator from the language setting.
    var languageTag: () -> String = { "en" }

    override init() {
        super.init()
        synthesizer.delegate = self
    }

    func speak(_ text: String, then: (() -> Void)? = nil) {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .voicePrompt,
                                 options: [.duckOthers, .interruptSpokenAudioAndMixWithOthers])
        try? session.setActive(true)
        let u = AVSpeechUtterance(string: text)
        u.voice = PhoneVoiceFinder.shared.voice(languageTag())
        u.rate = AVSpeechUtteranceDefaultSpeechRate * 1.02
        if let then { completions[ObjectIdentifier(u)] = then }
        speaking += 1
        synthesizer.speak(u)
    }

    func stop() {
        synthesizer.stopSpeaking(at: .immediate)
    }

    fileprivate func finished(_ u: AVSpeechUtterance) {
        speaking = max(0, speaking - 1)
        let then = completions.removeValue(forKey: ObjectIdentifier(u))
        if speaking == 0, then == nil {
            // Give the music back.
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
        then?()
    }
}

extension VoiceOutput: AVSpeechSynthesizerDelegate {
    nonisolated func speechSynthesizer(_ s: AVSpeechSynthesizer, didFinish u: AVSpeechUtterance) {
        Task { @MainActor in self.finished(u) }
    }

    nonisolated func speechSynthesizer(_ s: AVSpeechSynthesizer, didCancel u: AVSpeechUtterance) {
        Task { @MainActor in self.finished(u) }
    }
}

/// The best voice on this phone for a language. Asked for a language only, iOS answers with its smallest, most robotic
/// voice even when the skier has downloaded a better one.
@MainActor
final class PhoneVoiceFinder {
    static let shared = PhoneVoiceFinder()
    /// Per language; empty again when a voice is downloaded or removed.
    private var found: [String: AVSpeechSynthesisVoice] = [:]

    private init() {
        NotificationCenter.default.addObserver(forName: AVSpeechSynthesizer.availableVoicesDidChangeNotification,
                                               object: nil, queue: .main) { _ in
            Task { @MainActor in PhoneVoiceFinder.shared.found = [:] }
        }
    }

    func voice(_ languageTag: String) -> AVSpeechSynthesisVoice? {
        let lang = Lang.companion.fromTag(tag: languageTag)
        if let known = found[lang.tag] { return known }
        let region = Locale.current.region?.identifier
        // The accent of an English phone, else American.
        let english = Locale.preferredLanguages.first { $0.hasPrefix("en-") }
        let usual = lang == .ro ? AVSpeechSynthesisVoice(language: "ro-RO")
            : english.flatMap { AVSpeechSynthesisVoice(language: $0) } ?? AVSpeechSynthesisVoice(language: "en-US")
        let all = AVSpeechSynthesisVoice.speechVoices().filter(Self.speaksWell)
        let best = PhoneVoices.shared.best(
            voices: all.map {
                PhoneVoice(id: $0.identifier, locale: $0.language, level: Self.level($0), offline: true,
                           suggested: $0.identifier == usual?.identifier)
            },
            lang: lang, region: region)
        let voice = best.flatMap { b in all.first { $0.identifier == b.id } } ?? usual
        found[lang.tag] = voice
        return voice
    }

    /// Apple's quality, with its tiniest voices ("super-compact") under the other basic ones.
    private static func level(_ v: AVSpeechSynthesisVoice) -> Int32 {
        Int32(v.quality.rawValue * 2 - (v.identifier.contains("super-compact") ? 1 : 0))
    }

    /// Not the joke voices, the old synthetic ones, or Siri's: apps that ask for Siri's silently get another.
    private static func speaksWell(_ v: AVSpeechSynthesisVoice) -> Bool {
        !v.voiceTraits.contains(.isNoveltyVoice) && !v.voiceTraits.contains(.isPersonalVoice)
            && !["com.apple.eloquence", "com.apple.speech.synthesis", "com.apple.siri"].contains { v.identifier.hasPrefix($0) }
    }
}
