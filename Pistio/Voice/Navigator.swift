import Foundation
import MediaPlayer
import Observation
import Shared

/// Being guided somewhere, and voice requests from the phone, a headset button, Siri or the watch: the shared
/// `Navigation` decides (identical to Android); this gives it the position, the voice, the microphone and the settings,
/// and the screens its answers. Lives in AppModel so it works with the screen off.
@MainActor
@Observable
final class Navigator {
    private(set) var route: Route?
    private(set) var title: String?
    private(set) var state: RouteProgress.State = .onRoute
    private(set) var next: Maneuver?
    private(set) var distanceToNext: Double?
    private(set) var remainingSeconds: Double = 0
    /// While guiding: the way from where the skier is (passed steps dropped, the line starting here).
    private(set) var remaining: Route?
    /// Just replanned after a wrong turn: "Rerouting…" shows for a few seconds.
    private(set) var rerouting = false
    /// Away from the ski area: the way from its middle; directions start in this area.
    private(set) var previewArea: String?
    /// A route picked on screen is shown first (steps, time, distance) and starts on "Go", like Waze.
    private(set) var awaitingStart = false
    /// A clearly faster way than the one being followed: offered, never switched to by itself.
    private(set) var faster: (route: Route, line: String)?
    /// The itinerary line tapped in the list: highlighted on the map, the rest dimmed.
    var focusedLeg: Int?
    /// Last thing said, numbered so the watch taps the wrist once per announcement.
    private(set) var lastSpoken: Announcement?
    private(set) var spokenId: Int64 = 0
    /// Reply to the last voice request or tap, shown next to the mic button.
    private(set) var lastReply: String?
    #if DEBUG
    /// Ad pictures (ReelScene): the answer's bubble off the map from now on.
    var hushed = false { didSet { if hushed { lastReply = nil } } }
    #endif

    /// "There's no route there that avoids green slopes. Go there anyway?", waiting for a yes or no on screen or by voice.
    struct Anyway: Identifiable {
        let id = UUID()
        let question: String
        fileprivate let of: GoAnyway
    }
    private(set) var anyway: Anyway?

    /// The Toilets / Food list on the map: nearest matches, highlighted, each with "Take me there".
    struct NearbyPanel: Identifiable {
        let id = UUID()
        fileprivate let list: NearbyList
        var need: Need { list.need }
        var options: [NearbyOption] { list.options }
        /// Measured from the middle of the ski area: the skier isn't there.
        var away: Bool { list.away }
        var area: String { list.area }
        var summary: String { list.summary }
    }
    private var panel: NearbyPanel?
    var nearbyPanel: NearbyPanel? {
        get { panel }
        set { if newValue == nil { shared.closeNearby() } }
    }

    let voiceInput = VoiceInput()
    @ObservationIgnored fileprivate let speaker = VoiceOutput()
    @ObservationIgnored fileprivate unowned let model: AppModel
    @ObservationIgnored private let shared: Navigation
    /// The step being skied, to notice the next one.
    @ObservationIgnored private var onStep: Int32 = -1

    init(model: AppModel) {
        self.model = model
        let phone = NavigatorPhone()
        shared = Navigation(phone: phone, avoidedToday: UserDefaults.standard.string(forKey: "avoidedToday"))
        phone.navigator = self
        speaker.languageTag = { [unowned model] in model.settings.languageTag }
        voiceInput.languageTag = { [unowned model] in model.settings.languageTag }
        setUpHeadsetButton()
    }

    /// Hands the screens what changed, and nothing else: they redraw only for what they show.
    fileprivate func publish() {
        let a = shared.active
        let newRoute = a?.route != route
        let arrived = a?.state == .arrived && state != .arrived
        var forWatch = newRoute || arrived
        if newRoute || (a?.onStep ?? -1) != onStep { if focusedLeg != nil { focusedLeg = nil } }
        onStep = a?.onStep ?? -1
        if newRoute { route = a?.route }
        if title != a?.title { title = a?.title; forWatch = true }
        if state != (a?.state ?? .onRoute) { state = a?.state ?? .onRoute; forWatch = true }
        if next != a?.next { next = a?.next }
        let distance = a?.distanceToNext?.doubleValue
        if distanceToNext != distance { distanceToNext = distance }
        let seconds = a?.remainingSeconds ?? 0
        if remainingSeconds != seconds { remainingSeconds = seconds }
        if remaining !== a?.remaining { remaining = a?.remaining }
        if rerouting != (a?.rerouting ?? false) { rerouting = a?.rerouting ?? false; forWatch = true }
        if previewArea != a?.previewArea { previewArea = a?.previewArea; forWatch = true }
        if awaitingStart != (a?.awaitingStart ?? false) { awaitingStart = a?.awaitingStart ?? false; forWatch = true }
        if faster?.route !== a?.faster { faster = a.flatMap { a in a.faster.map { ($0, a.fasterLine ?? "") } } }
        if let s = shared.spoken, s.spokenNumber != spokenId {
            lastSpoken = s.announcement
            spokenId = s.spokenNumber
            forWatch = true
        }
        #if DEBUG
        let said = hushed ? nil : shared.lastReply
        #else
        let said = shared.lastReply
        #endif
        if lastReply != said { lastReply = said }
        if anyway?.of !== shared.anyway { anyway = shared.anyway.map { Anyway(question: $0.question, of: $0) } }
        if panel?.list !== shared.nearbyList { panel = shared.nearbyList.map { NearbyPanel(list: $0) } }
        if forWatch { model.watchIfReady?.push() }
        if newRoute || arrived { model.rideSharesIfReady?.routeChanged() }
    }

    var isNavigating: Bool { route != nil && state != .arrived }

    /// What to draw and list: what's left of the way while guiding, else all of it.
    var shownRoute: Route? { remaining ?? route }

    /// What's left of the itinerary, current line first, for the watch: passed lines are gone.
    var upcoming: [String] { shared.upcoming(limit: 4) }

    /// "Arrive 14:32": now + what's left, so standing still pushes it back by itself.
    var arrivalLine: String {
        RouteAdvice.shared.etaLine(seconds: remainingSeconds, clock: Format.time(Date().addingTimeInterval(remainingSeconds)), sp: model.speech)
    }

    // MARK: Going somewhere

    /// Always answers on screen: a route, or why there isn't one. False while "Go there anyway?" waits (`then` follows a yes).
    @discardableResult
    func navigate(to destination: Coordinate, name: String, announce: Bool = true, overview: Bool = false, then: @escaping () -> Void = {}) -> Bool {
        shared.navigateTo(destination: destination, name: name, announce: announce, overview: overview, allowed: false, then: then)
    }

    /// To the `end` the skier picked: a slope's top or bottom, a lift's bottom station or (riding it) its top.
    @discardableResult
    func navigate(to way: MapWay, end: WayEnd, overview: Bool = true) -> Bool {
        shared.navigateToEnd(way: way, end: end, overview: overview)
    }

    /// Top and bottom with their times from here, for the "Top or bottom?" buttons. Two routes over the whole map:
    /// worked out off the main thread, so the card opens at once and says "…" until they're there.
    func endOptions(_ way: MapWay) async -> [EndOption] {
        guard let map = model.map else { return [] }
        let me = model.recorder.lastPoint?.coordinate.inside(map)
        let router = model.router, profile = shared.profile(), conditions = shared.conditions(), sp = model.speech
        return await Task.detached(priority: .userInitiated) {
            WayEnds.shared.options(way: way, map: map, router: router, from: me, profile: profile, conditions: conditions, sp: sp)
        }.value
    }

    func answerAnyway(_ yes: Bool) { shared.answerAnyway(yes: yes, announce: true) }
    /// "Go" on the itinerary.
    func start() { shared.begin() }
    func follow(_ r: Route?, title: String) { shared.follow(route: r, title: title, announce: true) }
    func stop() { shared.stop() }
    /// Something I took off the map is about to come back: the way there is planned again once it has.
    func replanOnNextMap() { shared.replanOnNextMap() }
    func mapChanged() { shared.mapChanged() }
    /// Called for every GPS fix.
    func update(_ point: TrackPoint) { shared.onFix(point: point) }
    /// "Take it" on the faster-route banner.
    func takeFaster() { shared.takeFaster() }
    func dismissFaster() { shared.dismissFaster() }
    func ridingLift(at c: Coordinate?) -> MapWay? { shared.ridingLift(at: c) }

    /// "Where are the toilets?" from a chip: opens the list. Returns what to say.
    func findNearby(_ need: Need) -> String { shared.findNearby(need: need, stepFree: false, list: true) }
    /// "Take me there" from the list.
    func go(to option: NearbyOption) { shared.goToNearby(option: option) }

    // MARK: Speaking and listening

    /// Settings: what the guidance sounds like, also when it's muted.
    func playVoiceSample() {
        speaker.speak(SettingsWords.shared.voiceSample(sp: model.speech))
    }

    /// Something worth saying that isn't turn guidance (group news). `important` speaks even when muted.
    func announce(_ text: String, important: Bool = false) { shared.announce(text: text, important: important) }
    /// Answer to a tap (Toilets, Food, Wait for group): spoken and shown in the bubble for a few seconds.
    func reply(_ text: String) { shared.reply(text: text) }

    /// Says "Yes?" and listens (headset button).
    func promptAndListen() {
        guard !voiceInput.listening else { return }
        speaker.speak(model.speech.texts.yesLabelQuestion) { [weak self] in self?.listen() }
    }

    func listen() {
        voiceInput.listen(onResult: { [weak self] in self?.handleVoice($0) },
                          onError: { [weak self] in self?.shared.answer(text: $0) })
    }

    /// Handles recognised text from the phone, Siri or the watch. Returns the reply, which is also
    /// spoken unless `speak` is false (Siri reads it out itself).
    @discardableResult
    func handleVoice(_ text: String, speak: Bool = true) -> String { shared.handleVoice(text: text, aloud: speak) }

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

    fileprivate func setNowPlaying(_ on: Bool) {
        let center = MPRemoteCommandCenter.shared()
        center.togglePlayPauseCommand.isEnabled = on
        center.playCommand.isEnabled = on
        center.pauseCommand.isEnabled = on
        MPNowPlayingInfoCenter.default().nowPlayingInfo = on
            ? [MPMediaItemPropertyTitle: shared.active?.title ?? texts.route, MPMediaItemPropertyArtist: texts.pistioGuidance]
            : nil
    }
}

private extension Coordinate {
    func inside(_ map: ResortMap) -> Coordinate? { map.boundingBox?.contains(c: self) == true ? self : nil }
}

/// What the shared `Navigation` asks of the phone. It's only ever used on the main thread.
private final class NavigatorPhone: NSObject, NavigationPhone {
    weak var navigator: Navigator?

    @discardableResult
    private func main<T>(_ use: @MainActor (Navigator?) -> T) -> T { MainActor.assumeIsolated { use(navigator) } }
    private func model<T>(_ use: @MainActor (AppModel) -> T) -> T { MainActor.assumeIsolated { use(navigator?.model ?? AppModel.shared) } }

    var now: Double { Date().epoch }
    var openRouter: Router? { model { $0.router } }
    var openAreaName: String? { model { $0.resorts.currentInfo?.name } }
    var lastPosition: Coordinate? { model { $0.recorder.lastPoint?.coordinate } }
    var doing: ActivityKind { model { $0.recorder.currentActivity } }
    var sayingIn: Speech { model { $0.speech } }
    var skier: SkierProfile { model { $0.routingProfile } }
    var skierLevel: String { model { $0.settings.ability.rawValue } }
    var routingNow: RoutingConditions { model { $0.conditions } }
    var recordingDay: Bool { model { $0.recorder.isRecording } }
    var friendFixes: [FriendFix] {
        model {
            $0.friends.friends.map {
                FriendFix(id: $0.id, name: $0.name, position: $0.position, profile: $0.ability.profile, updatedAt: $0.updatedAt.epoch,
                          battery: $0.battery.map { KotlinInt(value: Int32($0)) }, sharingPaused: $0.sharingPaused)
            }
        }
    }

    func guidanceOn() -> Bool { model { $0.settings.voiceGuidance } }
    func setGuidance(on: Bool) { model { $0.settings.voiceGuidance = on } }
    func setColours(changes: [String: SlopeChoice]) { model { $0.settings.routePrefs = $0.settings.routePrefs.with(changes: changes) } }
    func setRecording(on: Bool) { model { if on { $0.recorder.startRecording() } else { $0.recorder.stopRecording() } } }
    func groupStatus() -> String { model { $0.regroup.status() } }

    func teach(command: VoiceCommand) -> String {
        model { m in
            // A group nickname goes to the group I'm skiing with (the most recent active one).
            let group = m.social.skiGroup ?? m.social.activeGroups.max { $0.createdAt < $1.createdAt }
            let scope: AliasScope = (command.aliasScope == .group && group != nil) ? .group : .personal
            return m.teach(phrase: command.aliasPhrase ?? "", way: command.way, scope: scope, groupId: group?.id)
        }
    }

    func keepAvoided(text: String) { UserDefaults.standard.set(text, forKey: "avoidedToday") }

    func say(text: String, then: (() -> Void)?) { main { $0?.speaker.speak(text, then: then) } }
    func hush() { main { $0?.speaker.stop() } }
    func listenNow() { main { $0?.listen() } }
    func guiding(on: Bool) { main { $0?.setNowPlaying(on) } }

    func later(seconds: Double, action: @escaping () -> Void) {
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(seconds))
            action()
        }
    }

    func log(category: String, event: String, data: [String: Any], level: String) {
        Diag.log(category, event, data.mapValues { $0 is NSNull ? nil : $0 }, level: level)
    }

    func changed() { main { $0?.publish() } }
}
