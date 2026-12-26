import AVFoundation
import Observation
import class Shared.Lang
import Speech

/// Listens for one request ("take me to slope 32"). Uses the headset microphone when a Bluetooth
/// headset is connected, recognises on-device when the language supports it (no signal on the
/// mountain) and stops by itself after a short silence.
@MainActor
@Observable
final class VoiceInput {
    private(set) var listening = false
    /// Live transcription, shown while listening.
    private(set) var heard = ""

    @ObservationIgnored private let engine = AVAudioEngine()
    @ObservationIgnored private var request: SFSpeechAudioBufferRecognitionRequest?
    @ObservationIgnored private var task: SFSpeechRecognitionTask?
    @ObservationIgnored private var silenceTimer: Timer?
    @ObservationIgnored private var onResult: ((String) -> Void)?
    @ObservationIgnored private var onError: ((String) -> Void)?

    /// Language setting ("en", "ro"); set by the navigator. Commands are understood in it.
    @ObservationIgnored var languageTag: () -> String = { phoneLanguageTag }

    /// Follows the language setting.
    private var recognizer: SFSpeechRecognizer? {
        SFSpeechRecognizer(locale: Locale(identifier: Lang.companion.fromTag(tag: languageTag()).locale))
            ?? SFSpeechRecognizer(locale: Locale(identifier: "en-US"))
    }

    static func requestPermission() async -> Bool {
        let speech = await withCheckedContinuation { c in
            SFSpeechRecognizer.requestAuthorization { c.resume(returning: $0 == .authorized) }
        }
        let mic = await AVAudioApplication.requestRecordPermission()
        Diag.log("permission", "voice_result", ["granted": speech && mic, "speech": speech, "microphone": mic])
        return speech && mic
    }

    func listen(onResult: @escaping (String) -> Void, onError: @escaping (String) -> Void) {
        cancel()
        self.onResult = onResult
        self.onError = onError
        guard let recognizer, recognizer.isAvailable else {
            onError(texts.speechRecognitionIsntAvailableRight); return
        }
        let session = AVAudioSession.sharedInstance()
        do {
            // After anything the spoken voice still has to do with the session (AudioTurn).
            try AudioTurn.queue.sync {
                try session.setCategory(.playAndRecord, mode: .measurement,
                                        options: [.allowBluetooth, .duckOthers, .defaultToSpeaker])
                try session.setActive(true)
            }
        } catch {
            onError(texts.theMicrophoneIsBusy); return
        }
        let request = SFSpeechAudioBufferRecognitionRequest()
        request.shouldReportPartialResults = true
        if recognizer.supportsOnDeviceRecognition { request.requiresOnDeviceRecognition = true }
        request.contextualStrings = ["slope", "lift", "chairlift", "gondola", "take me to", "pârtia", "telescaun"]
        self.request = request

        let input = engine.inputNode
        input.removeTap(onBus: 0)
        input.installTap(onBus: 0, bufferSize: 1024, format: input.outputFormat(forBus: 0)) { buffer, _ in
            request.append(buffer)
        }
        engine.prepare()
        do { try engine.start() } catch { onError(texts.theMicrophoneIsBusy); return }
        heard = ""
        listening = true
        armSilence(after: 6) // nothing said at all

        task = recognizer.recognitionTask(with: request) { [weak self] result, error in
            let text = result?.bestTranscription.formattedString
            let final = result?.isFinal ?? false
            Task { @MainActor in
                guard let self, self.listening else { return }
                if let text { self.heard = text; self.armSilence(after: 1.4) }
                if final { self.finish() } else if error != nil { self.finish() }
            }
        }
    }

    #if DEBUG
    /// Ad pictures (ReelScene): as if someone were saying it. The simulator has no voice to hear.
    func pretendHearing(_ text: String) { heard = text; listening = !text.isEmpty }
    #endif

    func cancel() {
        onResult = nil
        onError = nil
        stopAudio()
    }

    private func armSilence(after seconds: TimeInterval) {
        silenceTimer?.invalidate()
        silenceTimer = Timer.scheduledTimer(withTimeInterval: seconds, repeats: false) { [weak self] _ in
            Task { @MainActor in self?.finish() }
        }
    }

    private func finish() {
        guard listening else { return }
        let text = heard.trimmingCharacters(in: .whitespaces)
        let result = onResult, error = onError
        onResult = nil; onError = nil
        stopAudio()
        if text.isEmpty { error?(texts.iDidntCatchThat) } else { result?(text) }
    }

    private func stopAudio() {
        silenceTimer?.invalidate()
        silenceTimer = nil
        if engine.isRunning { engine.stop() }
        engine.inputNode.removeTap(onBus: 0)
        request?.endAudio()
        task?.cancel()
        request = nil
        task = nil
        listening = false
    }
}
