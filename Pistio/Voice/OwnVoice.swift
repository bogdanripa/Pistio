import AVFoundation
import CryptoKit
import OnnxRuntimeBindings
import Shared
import UIKit

/// Pistio's own voice (Supertonic 3, "Woman 4"): downloaded once (Shared `VoiceDownload` says when), then it speaks
/// without signal, all on the phone. Until it's here, or when a sentence takes too long, the phone's own voice speaks.
@MainActor @Observable
final class OwnVoice {
    static let shared = OwnVoice()

    private(set) var ready = false
    @ObservationIgnored private var downloading = false
    @ObservationIgnored private var lastTry = Date.distantPast
    @ObservationIgnored private var unload: Task<Void, Never>?
    @ObservationIgnored private let engine: VoiceEngine
    @ObservationIgnored private let folder: URL
    private var versionFile: URL { folder.appendingPathComponent("version") }

    private init() {
        var dir = FileStore.directory("voice")
        // It can be downloaded again: not in the phone's backup.
        var keepOut = URLResourceValues()
        keepOut.isExcludedFromBackup = true
        try? dir.setResourceValues(keepOut)
        folder = dir
        engine = VoiceEngine(folder: dir)
        ready = FileManager.default.fileExists(atPath: versionFile.path)
        UIDevice.current.isBatteryMonitoringEnabled = true
        Connectivity.shared.onBackOnline.append { [weak self] in self?.check() }
        for name in [UIDevice.batteryLevelDidChangeNotification, UIApplication.didBecomeActiveNotification] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { _ in
                Task { @MainActor in OwnVoice.shared.check() }
            }
        }
        NotificationCenter.default.addObserver(forName: UIApplication.didReceiveMemoryWarningNotification, object: nil, queue: .main) { _ in
            Task { @MainActor in await OwnVoice.shared.engine.unload() }
        }
    }

    /// Pistio has said something, in whatever voice.
    func spoke() {
        if !UserDefaults.standard.bool(forKey: "heardPistio") { UserDefaults.standard.set(true, forKey: "heardPistio") }
        check()
    }

    /// The sentence as a sound file; nil when the phone's own voice should say it.
    func sound(_ text: String, languageTag: String) async -> Data? {
        guard ready else { return nil }
        unload?.cancel()
        let started = Date()
        let lang = Lang.companion.fromTag(tag: languageTag)
        let prepared = VoiceText.shared.prepare(nfkd: text.decomposedStringWithCompatibilityMapping, lang: lang)
        let engine = engine
        // Whichever comes first: the sound, or the end of patience. A late sound is dropped.
        let made: Result<Data, Error>? = await withCheckedContinuation { done in
            let once = Once(done)
            Task.detached(priority: .userInitiated) {
                do { once.finish(.success(try await engine.speak(prepared))) } catch { once.finish(.failure(error)) }
            }
            Task.detached {
                try? await Task.sleep(for: .seconds(VoiceDownload.shared.PATIENCE))
                once.finish(nil)
            }
        }
        unload = Task {
            try? await Task.sleep(for: .seconds(VoiceDownload.shared.KEEP_LOADED))
            if !Task.isCancelled { await engine.unload() }
        }
        let ms = Int(Date().timeIntervalSince(started) * 1000)
        switch made {
        case .success(let sound):
            Diag.log("voice", "own", ["ms": ms, "sound_ms": (sound.count - 44) / 2 * 1000 / Int(VoiceShape.shared.SAMPLE_RATE), "memory_mb": Self.memoryMB()])
            return sound
        case .failure(let error):
            // A pack that can't be read is worth nothing: back to the phone's voice, and a fresh download later.
            Diag.log("voice", "own_failed", ["error": "\(error)"], level: "error")
            remove()
            return nil
        case nil:
            Diag.log("voice", "own_too_slow", ["ms": ms, "memory_mb": Self.memoryMB()])
            return nil
        }
    }

    // MARK: Download

    func check() {
        guard !downloading, Date().timeIntervalSince(lastTry) > VoiceDownload.shared.RETRY_AFTER else { return }
        let net = Connectivity.shared
        if ready {
            guard net.online else { return }
            lastTry = Date()
            Task { await dropIfSwitchedOff() }
            return
        }
        let level = UIDevice.current.batteryLevel
        let waits = VoiceDownload.shared.waitsFor(
            memory: Int64(ProcessInfo.processInfo.physicalMemory), heardPistio: UserDefaults.standard.bool(forKey: "heardPistio"),
            wifi: net.online && net.wifi, battery: level < 0 ? nil : KotlinInt(int: Int32((level * 100).rounded())))
        guard waits == nil else { return }
        downloading = true
        lastTry = Date()
        Task {
            await download()
            downloading = false
        }
    }

    private func dropIfSwitchedOff() async {
        let request = URLRequest(url: URL(string: VoiceDownload.shared.URL)!, cachePolicy: .reloadIgnoringLocalCacheData)
        guard let (body, answer) = try? await URLSession.shared.data(for: request), (answer as? HTTPURLResponse)?.statusCode == 200,
              VoiceDownload.shared.off(text: String(decoding: body, as: UTF8.self)) else { return }
        Diag.log("voice", "switched_off")
        remove()
    }

    private func download() async {
        let config = URLSessionConfiguration.default
        config.allowsCellularAccess = false
        config.allowsExpensiveNetworkAccess = false
        config.allowsConstrainedNetworkAccess = false
        let session = URLSession(configuration: config)
        defer { session.finishTasksAndInvalidate() }
        do {
            let (body, answer) = try await session.data(for: URLRequest(url: URL(string: VoiceDownload.shared.URL)!, cachePolicy: .reloadIgnoringLocalCacheData))
            guard (answer as? HTTPURLResponse)?.statusCode == 200,
                  let pack = VoiceDownload.shared.pack(text: String(decoding: body, as: UTF8.self), testBuild: AppUpdate.channel != "appstore") else { return }
            Diag.log("voice", "download", ["version": Int(pack.version), "bytes": Int(pack.bytes)])
            for file in pack.files {
                let place = folder.appendingPathComponent(file.name)
                // Already here from a download that was cut off.
                if await Self.matches(place, file.sha256) { continue }
                guard let from = URL(string: file.url) else { return }
                let (got, answer) = try await session.download(from: from)
                guard (answer as? HTTPURLResponse)?.statusCode == 200, await Self.matches(got, file.sha256) else {
                    Diag.log("voice", "download_bad", ["file": file.name], level: "error")
                    return
                }
                try? FileManager.default.removeItem(at: place)
                try FileManager.default.moveItem(at: got, to: place)
            }
            try "\(pack.version)".write(to: versionFile, atomically: true, encoding: .utf8)
            ready = true
            Diag.log("voice", "downloaded", ["version": Int(pack.version)])
        } catch {
            Diag.log("voice", "download_cut", ["error": "\((error as NSError).code)"])
        }
    }

    private func remove() {
        ready = false
        lastTry = Date()
        let engine = engine, folder = folder
        Task {
            await engine.unload()
            for f in (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] {
                try? FileManager.default.removeItem(at: f)
            }
        }
    }

    private nonisolated static func matches(_ file: URL, _ sha256: String) async -> Bool {
        guard let data = try? Data(contentsOf: file, options: .mappedIfSafe) else { return false }
        return SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined() == sha256
    }

    /// What the app takes of the phone's memory now, as iOS counts it.
    private static func memoryMB() -> Int {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<natural_t>.size)
        let ok = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) { task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count) }
        }
        return ok == KERN_SUCCESS ? Int(info.phys_footprint / 1_048_576) : -1
    }
}

/// Answers a continuation the first time only.
private final class Once: @unchecked Sendable {
    private let lock = NSLock()
    private var done: CheckedContinuation<Result<Data, Error>?, Never>?
    init(_ done: CheckedContinuation<Result<Data, Error>?, Never>) { self.done = done }
    func finish(_ r: Result<Data, Error>?) {
        lock.lock()
        let d = done
        done = nil
        lock.unlock()
        d?.resume(returning: r)
    }
}

/// The voice itself: four models that turn letters into sound. The steps are those of the `supertonic` Python package
/// (MIT, Supertone Inc.). One sentence at a time.
actor VoiceEngine {
    private struct Loaded {
        let env: ORTEnv
        let duration, text, vector, vocoder: ORTSession
        let style, rhythm: ORTValue
        let letters: KotlinIntArray
    }

    enum Problem: Error { case files, output }

    private let folder: URL
    private var loaded: Loaded?

    init(folder: URL) { self.folder = folder }

    func unload() { loaded = nil }

    /// A whole WAV file, 16 bits, one channel.
    func speak(_ prepared: String) throws -> Data {
        let v = try loaded ?? load()
        loaded = v
        let shape = VoiceShape.shared
        let ids = VoiceText.shared.ids(prepared: prepared, table: v.letters)
        let n = Int(ids.size)
        guard n > 0 else { throw Problem.output }
        let textIds = try Self.value((0..<n).map { ids.get(index: Int32($0)) }, .int64, [1, n])
        let textMask = try Self.floats([Float](repeating: 1, count: n), [1, 1, n])

        let seconds = try Self.read(try Self.run(v.duration, ["text_ids": textIds, "style_dp": v.rhythm, "text_mask": textMask])).first ?? 0
        let length = seconds / shape.SPEED
        guard length > 0, length < 60 else { throw Problem.output }
        let emb = try Self.run(v.text, ["text_ids": textIds, "style_ttl": v.style, "text_mask": textMask])

        let blocks = Int(shape.blocks(seconds: length)), channels = Int(shape.CHANNELS)
        let noise = shape.noise(n: Int32(channels * blocks))
        var latent = try Self.floats((0..<(channels * blocks)).map { noise.get(index: Int32($0)) }, [1, channels, blocks])
        let latentMask = try Self.floats([Float](repeating: 1, count: blocks), [1, 1, blocks])
        let steps = Int(shape.STEPS)
        let total = try Self.floats([Float(steps)], [1])
        for step in 0..<steps {
            latent = try Self.run(v.vector, [
                "noisy_latent": latent, "text_emb": emb, "style_ttl": v.style, "text_mask": textMask,
                "latent_mask": latentMask, "current_step": try Self.floats([Float(step)], [1]), "total_step": total,
            ])
        }
        let sound = try Self.read(try Self.run(v.vocoder, ["latent": latent]))
        let spoken = sound.prefix(Int(length * Float(shape.SAMPLE_RATE)))
        let piece = Int(shape.PIECE), pieces = (spoken.count + piece - 1) / piece
        let peaks = KotlinFloatArray(size: Int32(pieces))
        for i in 0..<pieces {
            let loudest = spoken[(i * piece)..<min((i + 1) * piece, spoken.count)].reduce(Float(0)) { max($0, abs($1)) }
            peaks.set(index: Int32(i), value: loudest)
        }
        guard let cut = shape.cut(peaks: peaks) else { throw Problem.output }
        let kept = spoken[(Int(cut.from) * piece)..<min(Int(cut.until) * piece, spoken.count)].map { $0 * cut.gain }
        return Self.wav(kept[...], rate: Int(shape.SAMPLE_RATE))
    }

    private func load() throws -> Loaded {
        let files = VoiceDownload.shared, shape = VoiceShape.shared
        let env = try ORTEnv(loggingLevel: .warning)
        let options = try ORTSessionOptions()
        try options.setIntraOpNumThreads(2)
        func session(_ name: String) throws -> ORTSession {
            try ORTSession(env: env, modelPath: folder.appendingPathComponent(name).path, sessionOptions: options)
        }
        let voice = try Data(contentsOf: folder.appendingPathComponent(files.VOICE))
        let table = try Data(contentsOf: folder.appendingPathComponent(files.LETTERS))
        let style = Int(shape.STYLE), rhythm = Int(shape.RHYTHM)
        guard voice.count == (style + rhythm) * 4, table.count % 2 == 0 else { throw Problem.files }
        let numbers = table.withUnsafeBytes { Array($0.bindMemory(to: Int16.self)) }
        let letters = KotlinIntArray(size: Int32(numbers.count))
        for (i, x) in numbers.enumerated() { letters.set(index: Int32(i), value: Int32(Int16(littleEndian: x))) }
        return Loaded(
            env: env,
            duration: try session(files.DURATION), text: try session(files.TEXT), vector: try session(files.VECTOR), vocoder: try session(files.VOCODER),
            style: try ORTValue(tensorData: NSMutableData(data: voice.prefix(style * 4)), elementType: .float, shape: [1, 50, 256]),
            rhythm: try ORTValue(tensorData: NSMutableData(data: voice.suffix(rhythm * 4)), elementType: .float, shape: [1, 8, 16]),
            letters: letters)
    }

    private static func value<T>(_ x: [T], _ type: ORTTensorElementDataType, _ shape: [Int]) throws -> ORTValue {
        let data = x.withUnsafeBytes { NSMutableData(bytes: $0.baseAddress!, length: $0.count) }
        return try ORTValue(tensorData: data, elementType: type, shape: shape.map { NSNumber(value: $0) })
    }

    private static func floats(_ x: [Float], _ shape: [Int]) throws -> ORTValue { try value(x, .float, shape) }

    /// Each of the models has one output.
    private static func run(_ s: ORTSession, _ inputs: [String: ORTValue]) throws -> ORTValue {
        let names = try s.outputNames()
        guard let name = names.first, let out = try s.run(withInputs: inputs, outputNames: [name], runOptions: nil)[name] else { throw Problem.output }
        return out
    }

    private static func read(_ v: ORTValue) throws -> [Float] {
        let data = try v.tensorData() as Data
        return data.withUnsafeBytes { Array($0.bindMemory(to: Float.self)) }
    }

    private static func wav(_ sound: ArraySlice<Float>, rate: Int) -> Data {
        var d = Data(capacity: 44 + sound.count * 2)
        func put<T: FixedWidthInteger>(_ x: T) { withUnsafeBytes(of: x.littleEndian) { d.append(contentsOf: $0) } }
        d.append(contentsOf: Array("RIFF".utf8)); put(UInt32(36 + sound.count * 2)); d.append(contentsOf: Array("WAVEfmt ".utf8))
        put(UInt32(16)); put(UInt16(1)); put(UInt16(1)); put(UInt32(rate)); put(UInt32(rate * 2)); put(UInt16(2)); put(UInt16(16))
        d.append(contentsOf: Array("data".utf8)); put(UInt32(sound.count * 2))
        for x in sound { put(Int16(max(-1, min(1, x)) * 32_767)) }
        return d
    }
}
