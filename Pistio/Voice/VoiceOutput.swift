import AVFoundation
import Shared

/// The phone's one audio session. Changing it can take a tenth of a second or more, so talking does that here, off the
/// main thread. Everything goes through this queue: giving the music back late must not switch off a mic opened since.
enum AudioTurn {
    static let queue = DispatchQueue(label: "app.pistio.audio", qos: .userInitiated)
}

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
        player?.stop()
        player = nil
        // Only when it's in use: its first stop starts iOS's speech engine, a tenth of a second or more.
        if utterance != nil { utterance = nil; synthesizer.stopSpeaking(at: .immediate) }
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
        Task {
            if OwnVoice.shared.ready {
                let sound = await OwnVoice.shared.sound(s.text, languageTag: s.languageTag)
                guard mine == turn else { return }
                if let sound, let p = try? AVAudioPlayer(data: sound) {
                    await takeOver()
                    guard mine == turn else { return }
                    if play(p) { return }
                }
            }
            let voice = await PhoneVoiceFinder.shared.voice(s.languageTag)
            // Stopped meanwhile: the music is already back, don't take it again.
            guard mine == turn else { return }
            await takeOver()
            guard mine == turn else { return }
            sayWithPhone(s, voice)
        }
    }

    private func takeOver() async {
        await withCheckedContinuation { done in
            AudioTurn.queue.async {
                let session = AVAudioSession.sharedInstance()
                try? session.setCategory(.playback, mode: .voicePrompt,
                                         options: [.duckOthers, .interruptSpokenAudioAndMixWithOthers])
                try? session.setActive(true)
                done.resume()
            }
        }
    }

    private func giveMusicBack() {
        AudioTurn.queue.async {
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }

    private func play(_ p: AVAudioPlayer) -> Bool {
        p.delegate = self
        player = p
        guard p.play() else { player = nil; return false }
        return true
    }

    private func sayWithPhone(_ s: Sentence, _ voice: AVSpeechSynthesisVoice?) {
        let u = AVSpeechUtterance(string: s.text)
        u.voice = voice
        u.rate = AVSpeechUtteranceDefaultSpeechRate * 1.02
        utterance = u
        synthesizer.speak(u)
    }

    /// iOS misses a stop that comes between handing it a sentence and its first sound, and says the sentence anyway.
    fileprivate func started(utterance u: AVSpeechUtterance) {
        guard u !== utterance else { return }
        synthesizer.stopSpeaking(at: .immediate)
        // That also drops the sentence asked for since, which was waiting behind it.
        if let s = now, let dropped = utterance { sayWithPhone(s, dropped.voice) }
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
    nonisolated func speechSynthesizer(_ s: AVSpeechSynthesizer, didStart u: AVSpeechUtterance) {
        Task { @MainActor in self.started(utterance: u) }
    }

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
/// voice even when the skier has downloaded a better one. An actor: the first look takes over a tenth of a second.
actor PhoneVoiceFinder {
    static let shared = PhoneVoiceFinder()
    /// Per language; empty again when a voice is downloaded or removed.
    private var found: [String: AVSpeechSynthesisVoice] = [:]

    private init() {
        NotificationCenter.default.addObserver(forName: AVSpeechSynthesizer.availableVoicesDidChangeNotification,
                                               object: nil, queue: .main) { _ in
            Task { await PhoneVoiceFinder.shared.forget() }
        }
    }

    fileprivate func forget() { found = [:] }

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
