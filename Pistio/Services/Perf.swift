import Foundation
import QuartzCore
import os

/// Map performance instrumentation: os_signpost intervals (Instruments, "Points of Interest" and the
/// `app.pistio.perf` subsystem) plus cheap counters. With the `-perf 1` launch argument it also watches
/// the frame rate (hitches: frames late by more than half a frame) and logs a summary every 5 seconds:
///
///     xcrun simctl spawn booted log stream --predicate 'subsystem == "app.pistio.perf"'
enum Perf {
    static let log = Logger(subsystem: "app.pistio.perf", category: "map")
    static let signposter = OSSignposter(subsystem: "app.pistio.perf", category: .pointsOfInterest)
    static let enabled = UserDefaults.standard.bool(forKey: "perf")

    private static let lock = NSLock()
    nonisolated(unsafe) private static var counters: [String: Int] = [:]
    nonisolated(unsafe) private static var timings: [String: (count: Int, total: Double, max: Double)] = [:]

    /// Times `body` as a signpost interval; with `-perf 1` also logs it and adds it to the summary.
    @discardableResult
    static func time<T>(_ name: StaticString, _ body: () throws -> T) rethrows -> T {
        let state = signposter.beginInterval(name)
        let t0 = CACurrentMediaTime()
        defer {
            signposter.endInterval(name, state)
            if enabled {
                let ms = (CACurrentMediaTime() - t0) * 1000
                record("\(name)", ms)
                if ms > 4 { log.info("\(name, privacy: .public) \(ms, format: .fixed(precision: 1), privacy: .public) ms\(Thread.isMainThread ? " (main)" : "", privacy: .public)") }
            }
        }
        return try body()
    }

    static func record(_ name: String, _ ms: Double) {
        lock.lock(); defer { lock.unlock() }
        var t = timings[name] ?? (0, 0, 0)
        t.count += 1; t.total += ms; t.max = max(t.max, ms)
        timings[name] = t
    }

    /// Counts an event (a body evaluation, a rebuild) for the summary.
    static func count(_ name: StaticString) {
        signposter.emitEvent(name)
        guard enabled else { return }
        lock.lock(); counters["\(name)", default: 0] += 1; lock.unlock()
    }

    nonisolated(unsafe) private static var marked: Set<String> = []

    /// Logs [name] the first time only (e.g. the first time the slopes are on the map), with the time since launch.
    static func once(_ name: StaticString) {
        guard enabled else { return }
        lock.lock(); let first = marked.insert("\(name)").inserted; lock.unlock()
        guard first else { return }
        let sinceLaunch = Date().timeIntervalSince(launch) * 1000
        log.info("mark \(name, privacy: .public) at \(sinceLaunch, format: .fixed(precision: 0), privacy: .public) ms after launch")
    }

    /// When the process started.
    static let launch: Date = {
        var info = kinfo_proc(), size = MemoryLayout<kinfo_proc>.size
        var mib: [Int32] = [CTL_KERN, KERN_PROC, KERN_PROC_PID, getpid()]
        sysctl(&mib, 4, &info, &size, nil, 0)
        let t = info.kp_proc.p_starttime
        return Date(timeIntervalSince1970: Double(t.tv_sec) + Double(t.tv_usec) / 1e6)
    }()

    // MARK: Frame watch

    @MainActor private static var link: CADisplayLink?
    @MainActor private static var frames = FrameStats()

    struct FrameStats {
        var last: CFTimeInterval = 0
        var frames = 0
        var hitches = 0
        var hitchMs = 0.0
        var worstMs = 0.0
        var windowStart = CACurrentMediaTime()
    }

    @MainActor static func startFrameWatch() {
        guard enabled, link == nil else { return }
        let l = CADisplayLink(target: FrameTarget.shared, selector: #selector(FrameTarget.tick(_:)))
        l.add(to: .main, forMode: .common)
        link = l
        log.info("perf: frame watch on")
    }

    @MainActor fileprivate static func frame(_ l: CADisplayLink) {
        let now = l.timestamp
        let expected = max(l.targetTimestamp - l.timestamp, 1.0 / 120)
        if frames.last > 0 {
            let dt = now - frames.last
            frames.frames += 1
            if dt > expected * 1.5 {
                frames.hitches += 1
                frames.hitchMs += (dt - expected) * 1000
            }
            frames.worstMs = max(frames.worstMs, dt * 1000)
        }
        frames.last = now
        let window = now - frames.windowStart
        if window >= 5 { summary(window: window) }
    }

    @MainActor private static func summary(window: Double) {
        lock.lock()
        let c = counters, t = timings
        counters = [:]; timings = [:]
        lock.unlock()
        let f = frames
        frames = FrameStats(last: f.last)
        let counts = c.sorted { $0.key < $1.key }.map { "\($0.key)=\($0.value)" }.joined(separator: " ")
        let times = t.sorted { $0.key < $1.key }.map { String(format: "%@ n=%d avg=%.1f max=%.1f", $0.key, $0.value.count, $0.value.total / Double($0.value.count), $0.value.max) }.joined(separator: " | ")
        log.info("""
            perf summary \(window, format: .fixed(precision: 1), privacy: .public)s: fps=\(Double(f.frames) / window, format: .fixed(precision: 1), privacy: .public) \
            hitches=\(f.hitches, privacy: .public) hitchMsPerS=\(f.hitchMs / window, format: .fixed(precision: 1), privacy: .public) \
            worstFrameMs=\(f.worstMs, format: .fixed(precision: 0), privacy: .public) | \(counts, privacy: .public) | \(times, privacy: .public)
            """)
    }
}

private final class FrameTarget: NSObject {
    static let shared = FrameTarget()
    @MainActor @objc func tick(_ l: CADisplayLink) { Perf.frame(l) }
}

/// How smoothly the map moves on real phones: while it's being panned or zoomed (and a second after, when it redraws
/// for the new zoom), counts late frames; a jerky move is logged, at most one a minute. Nothing runs while the map is still.
@MainActor
final class MapMotion: NSObject {
    static let shared = MapMotion()
    var zoom = 0.0
    var lines = 0

    private var link: CADisplayLink?
    private var lastMove: CFTimeInterval = 0
    private var start: CFTimeInterval = 0
    private var last: CFTimeInterval = 0
    private var frames = 0
    private var hitchMs = 0.0
    private var worstMs = 0.0
    private var lastLog = -CFTimeInterval.infinity

    /// The camera moved.
    func moved() {
        lastMove = CACurrentMediaTime()
        guard link == nil else { return }
        start = lastMove; last = 0; frames = 0; hitchMs = 0; worstMs = 0
        let l = CADisplayLink(target: self, selector: #selector(tick(_:)))
        l.add(to: .main, forMode: .common)
        link = l
    }

    @objc private func tick(_ l: CADisplayLink) {
        if last > 0 {
            let dt = l.timestamp - last, expected = max(l.duration, 1.0 / 120)
            frames += 1
            if dt > expected * 1.5 { hitchMs += (dt - expected) * 1000 }
            worstMs = max(worstMs, dt * 1000)
        }
        last = l.timestamp
        if l.timestamp - lastMove > 1 { finish(at: l.timestamp) }
    }

    private func finish(at now: CFTimeInterval) {
        link?.invalidate(); link = nil
        let seconds = now - start
        guard worstMs > 250 || hitchMs / seconds > 100, now - lastLog > 60 else { return }
        lastLog = now
        Diag.log("perf", "map_jerky", ["seconds": Int(seconds.rounded()), "fps": Int((Double(frames) / seconds).rounded()),
                                       "hitch_ms_per_s": Int(hitchMs / seconds), "worst_frame_ms": Int(worstMs),
                                       "zoom": (zoom * 4).rounded() / 4, "lines": lines])
    }
}
