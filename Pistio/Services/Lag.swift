import UIKit
import UIKit.UIGestureRecognizerSubclass
import Shared

/// How fast the app answers (Shared `LagMeter`; `Lag.kt` on Android). The main thread only takes the time: when the finger
/// goes up, when the control acts, at the few frames after it, and between the steps of its own loop. The rest is done on the log thread.
@MainActor
final class Lag: NSObject {
    static let shared = Lag()

    private let finger = FingerWatch(target: nil, action: nil)
    private var link: CADisplayLink?
    private var answer: LagMeter.Answer?
    private var control = "", at: CFTimeInterval = 0
    /// The last control used, for a freeze that follows it.
    private var last: (control: String, at: CFTimeInterval)?

    /// The app is on screen: its window's touches and the main loop are watched from here on.
    func watch() {
        busySince = 0
        if let window = UIApplication.shared.connectedScenes.compactMap({ ($0 as? UIWindowScene)?.keyWindow }).first, finger.view !== window {
            window.addGestureRecognizer(finger)
        }
        watchLoop()
    }

    /// The app left the screen: what was being timed isn't about the app any more.
    func left() {
        link?.invalidate(); link = nil
        finger.up = nil
        last = nil
    }

    // MARK: Taps

    /// [name] acts now: the frames of the next tenth of a second say when its result is on screen.
    func tapped(_ name: String) {
        let now = CACurrentMediaTime()
        last = (name, now)
        guard link == nil, UIApplication.shared.applicationState == .active else { return }
        control = name; at = now; answer = LagMeter.Answer(at: now * 1000)
        let l = CADisplayLink(target: self, selector: #selector(frame(_:)))
        l.add(to: .main, forMode: .common)
        link = l
    }

    @objc private func frame(_ l: CADisplayLink) {
        guard let answer, answer.frame(now: CACurrentMediaTime() * 1000) else { return }
        l.invalidate(); link = nil
        // A system question or another app came up: not our answer.
        guard UIApplication.shared.applicationState == .active else { return }
        let shown = answer.shown / 1000
        // Asked only now: iOS may tell us of the finger just after it told the button. Something that acts long after the
        // finger, or without one, isn't its doing; each finger counts once.
        var touch: CFTimeInterval?
        if let up = finger.up, up.at <= at, at - up.heard < 1 { touch = up.at }
        finger.up = nil
        Analytics.answered(control, ms: Int((shown - (touch ?? at)) * 1000), waited: touch.map { Int((at - $0) * 1000) })
    }

    // MARK: Freezes

    private var observer: CFRunLoopObserver?
    /// Since when the main thread has been at the same piece of work, 0 while it waits for something to do.
    private var busySince: CFTimeInterval = 0

    /// iOS tells before and after each step of the main loop. Only two times are compared, nothing runs in between or while the app rests.
    private func watchLoop() {
        guard observer == nil else { return }
        // Last in line, so that drawing (done just before the loop rests) counts too.
        let o = CFRunLoopObserverCreateWithHandler(nil, CFRunLoopActivity.allActivities.rawValue, true, CFIndex.max) { [weak self] _, step in
            MainActor.assumeIsolated { self?.stepped(resting: step == .beforeWaiting || step == .exit) }
        }
        CFRunLoopAddObserver(CFRunLoopGetMain(), o, .commonModes)
        observer = o
    }

    private func stepped(resting: Bool) {
        let now = CACurrentMediaTime(), since = busySince
        busySince = resting ? 0 : now
        guard since > 0, now - since > Double(LagMeter.companion.FREEZE) / 1000,
              UIApplication.shared.applicationState == .active else { return }
        Analytics.froze(ms: Int((now - since) * 1000), after: last?.control, sinceTap: last.map { max(0, Int((since - $0.at) * 1000)) })
    }
}

/// Sees when a finger leaves the window, and never takes part: every other gesture goes on as if it weren't there.
private final class FingerWatch: UIGestureRecognizer, UIGestureRecognizerDelegate {
    /// When the last finger went up, and when we heard of it: later, if the app was busy.
    var up: (at: CFTimeInterval, heard: CFTimeInterval)?

    override init(target: Any?, action: Selector?) {
        super.init(target: target, action: action)
        cancelsTouchesInView = false
        delaysTouchesBegan = false
        delaysTouchesEnded = false
        delegate = self
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent) {
        up = (touches.map(\.timestamp).max() ?? event.timestamp, CACurrentMediaTime())
        state = .failed
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent) { state = .failed }

    override func canPrevent(_ other: UIGestureRecognizer) -> Bool { false }
    override func canBePrevented(by other: UIGestureRecognizer) -> Bool { false }
    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }
}
