import AVFoundation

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
        // Romanian phrases need a Romanian voice (iOS ships one); English prefers the British voice.
        u.voice = languageTag().hasPrefix("ro")
            ? AVSpeechSynthesisVoice(language: "ro-RO")
            : AVSpeechSynthesisVoice(language: "en-GB") ?? AVSpeechSynthesisVoice(language: "en-US")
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
