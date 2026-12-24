import AVFoundation
import Shared

/// Spoken guidance. Ducks music/podcasts while talking (like a car satnav) and plays through
/// the headset when one is connected; the phone can stay in a pocket.
@MainActor
final class VoiceOutput: NSObject {
    private struct Sentence { let text: String; let languageTag: String; let then: (() -> Void)? }

    private let synthesizer = AVSpeechSynthesizer()
    private var waiting: [Sentence] = []
    /// The one being said (or made), and what is saying it.
    private var now: Sentence?
    private var utterance: AVSpeechUtterance?
    private var player: AVAudioPlayer?
    /// Goes up with every sentence and every stop, so a sound that arrives late isn't played.
    private var turn = 0
    /// "en", "ro"…: set by the navigator from the language setting.
    var languageTag: () -> String = { "en" }

    override init() {
        super.init()
        synthesizer.delegate = self
        // Starts watching for the moment its download may start.
        _ = OwnVoice.shared
    }

    func speak(_ text: String, then: (() -> Void)? = nil) {
        waiting.append(Sentence(text: text, languageTag: languageTag(), then: then))
        next()
    }

    func stop() {
        let dropped = (now.map { [$0] } ?? []) + waiting
        now = nil
        waiting = []
        turn += 1
        utterance = nil
        synthesizer.stopSpeaking(at: .immediate)
        player?.stop()
        player = nil
        guard !dropped.isEmpty else { return }
        giveMusicBack()
        dropped.forEach { $0.then?() }
    }

    private func next() {
        guard now == nil, !waiting.isEmpty else { return }
        let s = waiting.removeFirst()
        now = s
        turn += 1
        let mine = turn
        guard OwnVoice.shared.ready else { return sayWithPhone(s) }
        Task {
            let sound = await OwnVoice.shared.sound(s.text, languageTag: s.languageTag)
            guard mine == turn else { return }
            if let sound, play(sound) { return }
            sayWithPhone(s)
        }
    }

    private func takeOver() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .voicePrompt,
                                 options: [.duckOthers, .interruptSpokenAudioAndMixWithOthers])
        try? session.setActive(true)
    }

    private func giveMusicBack() {
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    private func play(_ sound: Data) -> Bool {
        guard let p = try? AVAudioPlayer(data: sound) else { return false }
        takeOver()
        p.delegate = self
        player = p
        guard p.play() else { player = nil; return false }
        return true
    }

    private func sayWithPhone(_ s: Sentence) {
        takeOver()
        let u = AVSpeechUtterance(string: s.text)
        u.voice = PhoneVoiceFinder.shared.voice(s.languageTag)
        u.rate = AVSpeechUtteranceDefaultSpeechRate * 1.02
        utterance = u
        synthesizer.speak(u)
    }

    private func finished() {
        guard let s = now else { return }
        now = nil
        utterance = nil
        player = nil
        if waiting.isEmpty, s.then == nil { giveMusicBack() }
        OwnVoice.shared.spoke()
        s.then?()
        next()
    }

    fileprivate func finished(utterance u: AVSpeechUtterance) { if u === utterance { finished() } }
    fileprivate func finished(player p: AVAudioPlayer) { if p === player { finished() } }
}

extension VoiceOutput: AVSpeechSynthesizerDelegate, AVAudioPlayerDelegate {
    nonisolated func speechSynthesizer(_ s: AVSpeechSynthesizer, didFinish u: AVSpeechUtterance) {
        Task { @MainActor in self.finished(utterance: u) }
    }

    nonisolated func speechSynthesizer(_ s: AVSpeechSynthesizer, didCancel u: AVSpeechUtterance) {
        Task { @MainActor in self.finished(utterance: u) }
    }

    nonisolated func audioPlayerDidFinishPlaying(_ p: AVAudioPlayer, successfully flag: Bool) {
        Task { @MainActor in self.finished(player: p) }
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
