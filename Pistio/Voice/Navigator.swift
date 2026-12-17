import Foundation
import MediaPlayer
import Observation
import Shared

/// Follows the active route and talks, Waze-style: quiet until a junction or lift is close, then
/// "In 200 metres, take the Fortini chairlift, on your left." Also answers voice requests from the
/// phone, a headset button, Siri or the watch. Lives in AppModel so it works with the screen off.
@MainActor
@Observable
final class Navigator {
    private(set) var route: Route?
    private(set) var title: String?
    private(set) var state: RouteProgress.State = .onRoute
    private(set) var next: Maneuver?
    private(set) var distanceToNext: Double?
    private(set) var remainingSeconds: Double = 0
    /// Last thing said, numbered so the watch taps the wrist once per announcement.
    private(set) var lastSpoken: Announcement?
    private(set) var spokenId: Int64 = 0
    /// Reply to the last voice request, shown under the mic button.
    private(set) var lastReply: String?

    let voiceInput = VoiceInput()
    @ObservationIgnored private let speaker = VoiceOutput()
    @ObservationIgnored private var progress: RouteProgress?
    @ObservationIgnored private var guide: VoiceGuide?
    @ObservationIgnored private unowned let model: AppModel

    init(model: AppModel) {
        self.model = model
        setUpHeadsetButton()
    }

    var isNavigating: Bool { route != nil && state != .arrived }

    // MARK: Following a route

    /// Routes from the current position. Returns false when there's no fix or no way there.
    @discardableResult
    func navigate(to destination: Coordinate, name: String, announce: Bool = true) -> Bool {
        guard let map = model.map, let router = model.router,
              let me = model.recorder.lastPoint?.coordinate,
              let node = map.nearestNode(to: destination),
              let r = router.route(from: me, toNode: node.int32Value, profile: model.settings.profile,
                                   conditions: model.conditions) else { return false }
        follow(r, title: name, announce: announce)
        return true
    }

    /// A lift is joined at its bottom station, a slope at its start.
    @discardableResult
    func navigate(to way: MapWay) -> Bool {
        guard let start = way.geometry.first else { return false }
        return navigate(to: start, name: way.displayName)
    }

    func follow(_ r: Route?, title: String, announce: Bool = true) {
        guard let r else { stop(); return }
        route = r
        self.title = title
        state = .onRoute
        progress = RouteProgress(route: r)
        guide = model.map.map { PistioCore.shared.voiceGuide(route: r, map: $0, destinationName: title) }
        refresh()
        setNowPlaying(true)
        if announce, let a = guide?.start() { guidance(a) }
        model.watch?.push()
    }

    func stop() {
        route = nil; title = nil; progress = nil; guide = nil
        next = nil; distanceToNext = nil
        speaker.stop()
        setNowPlaying(false)
        model.watch?.push()
    }

    /// Called for every GPS fix.
    func update(_ point: TrackPoint) {
        guard let p = progress, let current = route else { return }
        if let a = guide?.update(position: point.coordinate, speed: point.speed) { guidance(a) }
        state = p.update(position: point.coordinate)
        switch state {
        case .arrived:
            progress = nil
            next = nil; distanceToNext = nil; remainingSeconds = 0
            setNowPlaying(false)
        case .offRoute:
            if let router = model.router,
               let r = router.route(from: point.coordinate, toNode: current.destinationNode,
                                    profile: model.settings.profile, conditions: model.conditions) {
                guidance(VoiceGuide.companion.reroute)
                follow(r, title: title ?? "", announce: false)
            }
        default:
            refresh()
        }
    }

    private func refresh() {
        next = guide?.next
        distanceToNext = guide?.distanceToNext?.doubleValue
        remainingSeconds = guide?.remainingSeconds ?? route?.duration ?? 0
    }

    // MARK: Speaking

    /// Guidance respects the mute setting; direct answers to the skier don't.
    private func guidance(_ a: Announcement) {
        publish(a)
        if model.settings.voiceGuidance { speaker.speak(a.text) }
    }

    /// Something worth saying that isn't turn guidance (group news). `important` speaks even when muted.
    func announce(_ text: String, important: Bool = false) {
        publish(Announcement(text: text, kind: .info, turn: nil, short: nil))
        if important || model.settings.voiceGuidance { speaker.speak(text) }
    }

    private func answer(_ text: String) {
        lastReply = text
        publish(Announcement(text: text, kind: .info, turn: nil, short: nil))
        speaker.speak(text)
    }

    private func publish(_ a: Announcement) {
        lastSpoken = a
        spokenId += 1
        model.watch?.push()
    }

    // MARK: Voice requests

    /// Says "Yes?" and listens (headset button).
    func promptAndListen() {
        guard !voiceInput.listening else { return }
        speaker.speak("Yes?") { [weak self] in self?.listen() }
    }

    func listen() {
        voiceInput.listen(onResult: { [weak self] in self?.handleVoice($0) },
                          onError: { [weak self] in self?.answer($0) })
    }

    /// Handles recognised text from the phone, Siri or the watch. Returns the reply, which is also
    /// spoken unless [speak] is false (Siri reads it out itself).
    @discardableResult
    func handleVoice(_ text: String, speak: Bool = true) -> String {
        let cmd = PistioCore.shared.parseVoice(text: text, map: model.map)
        recordUsage(cmd)
        let reply: String
        // Kotlin enums arrive as classes; the entry name is the stable thing to switch on.
        switch cmd.intent.name {
        case "NAVIGATE":
            if let dest = cmd.destination {
                if model.recorder.lastPoint == nil {
                    reply = "I don't know where you are yet. Wait for GPS."
                } else if navigate(to: dest, name: cmd.destinationName ?? "your destination", announce: false) {
                    reply = guide?.start().text ?? cmd.reply
                } else {
                    reply = "There's no open way to \(cmd.destinationName ?? "there") at your level right now."
                }
            } else {
                reply = cmd.reply
            }
        case "STOP_NAVIGATION":
            if route != nil { stop() }
            reply = cmd.reply
        case "START_RECORDING":
            if !model.recorder.isRecording { model.recorder.startRecording() }
            reply = cmd.reply
        case "STOP_RECORDING":
            if model.recorder.isRecording { model.recorder.stopRecording(); reply = cmd.reply } else { reply = "You're not recording." }
        case "REPEAT":
            reply = guide?.repeat().text ?? "You're not following a route."
        case "ETA":
            reply = guide?.eta().text ?? "You're not following a route."
        case "WHERE_AM_I":
            reply = whereAmI()
        case "GROUP_STATUS":
            reply = model.regroup.status()
        case "MUTE":
            model.settings.voiceGuidance = false
            reply = cmd.reply
        case "UNMUTE":
            model.settings.voiceGuidance = true
            reply = cmd.reply
        default:
            reply = cmd.reply
        }
        if speak { answer(reply) } else { lastReply = reply }
        return reply
    }

    /// Voice usage per month: handled on the phone vs. would need the (future, paid) cloud
    /// assistant. See docs/voice-costs.md.
    private func recordUsage(_ cmd: VoiceCommand) {
        let d = UserDefaults.standard
        let old = d.string(forKey: "assistantUsage").flatMap { try? PistioJson.shared.decodeUsage(s: $0) }
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM"
        f.locale = Locale(identifier: "en_US_POSIX")
        let new = PistioCore.shared.recordVoiceUsage(usage: old, command: cmd, month: f.string(from: Date()))
        d.set(PistioJson.shared.encodeUsage(usage: new), forKey: "assistantUsage")
    }

    private func whereAmI() -> String {
        guard let p = model.recorder.lastPoint else { return "I don't have a GPS position yet." }
        guard let map = model.map else { return "Choose a ski area first." }
        guard let way = map.nearestWay(to: p.coordinate, maxDistance: 60) else { return "You're not on a mapped slope or lift." }
        return "You're on \(way.displayName)."
    }

    // MARK: Headset button

    /// While guiding, the headset's play/pause button means "listen to me".
    /// iOS only sends it to the app that is the current "now playing" app, so we register as one.
    private func setUpHeadsetButton() {
        let center = MPRemoteCommandCenter.shared()
        for command in [center.togglePlayPauseCommand, center.playCommand, center.pauseCommand] {
            command.addTarget { [weak self] _ in
                guard let self, self.isNavigating else { return .noActionableNowPlayingItem }
                self.promptAndListen()
                return .success
            }
        }
    }

    private func setNowPlaying(_ on: Bool) {
        let center = MPRemoteCommandCenter.shared()
        center.togglePlayPauseCommand.isEnabled = on
        center.playCommand.isEnabled = on
        center.pauseCommand.isEnabled = on
        MPNowPlayingInfoCenter.default().nowPlayingInfo = on
            ? [MPMediaItemPropertyTitle: title ?? "Route", MPMediaItemPropertyArtist: "Pistio guidance"]
            : nil
    }
}
