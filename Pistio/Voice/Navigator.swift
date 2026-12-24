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
    /// While guiding: the way from where the skier is (passed steps dropped, the line starting here).
    private(set) var remaining: Route?
    /// Just replanned after a wrong turn: "Rerouting…" shows for a few seconds.
    private(set) var rerouting = false
    @ObservationIgnored private var lastShownAlong = -1.0
    @ObservationIgnored private var lastShownStep: Int32 = -1
    @ObservationIgnored private var lastReroute = Date.distantPast
    /// Holds back replans that give the same way, and "New route" said twice (shared with Android).
    @ObservationIgnored private let rerouteGate = RerouteGate()
    /// A clearly faster way than the one being followed (a lift got busy, you took another turn): offered, never switched to by itself.
    private(set) var faster: (route: Route, line: String)?
    @ObservationIgnored private let offers = RouteOffers()
    /// Last thing said, numbered so the watch taps the wrist once per announcement.
    private(set) var lastSpoken: Announcement?
    private(set) var spokenId: Int64 = 0
    /// Reply to the last voice request, shown under the mic button.
    private(set) var lastReply: String?

    let voiceInput = VoiceInput()
    @ObservationIgnored private let speaker = VoiceOutput()
    @ObservationIgnored private var progress: RouteTracker?
    @ObservationIgnored private var guide: VoiceGuide?
    @ObservationIgnored private unowned let model: AppModel

    /// "Avoid the Fortini chair", "the easiest way down": what was asked by voice, on top of the settings.
    @ObservationIgnored private let wishes = VoiceWishes(saved: UserDefaults.standard.string(forKey: "avoidedToday")) {
        UserDefaults.standard.set($0, forKey: "avoidedToday")
    }
    private var profile: SkierProfile { wishes.profile(p: model.routingProfile) }
    private var conditions: RoutingConditions { wishes.conditions(c: model.conditions) }

    init(model: AppModel) {
        self.model = model
        speaker.languageTag = { [unowned model] in model.settings.languageTag }
        voiceInput.languageTag = { [unowned model] in model.settings.languageTag }
        setUpHeadsetButton()
    }

    var isNavigating: Bool { route != nil && state != .arrived }

    /// What to draw and list: what's left of the way while guiding, else all of it.
    var shownRoute: Route? { awaitingStart || previewArea != nil ? route : (remaining ?? route) }

    /// What's left of the itinerary, current line first, for the watch: passed lines are gone.
    var upcoming: [String] {
        guard isNavigating, !awaitingStart, let r = shownRoute, let ways = model.map?.ways else { return [] }
        return Itinerary.shared.legs(route: r, ways: ways, sp: model.speech).prefix(4).map(\.title)
    }

    /// The lift being ridden, when the live state says LIFT and the position is on a lift's line: routes start at its top.
    func ridingLift(at c: Coordinate?) -> MapWay? {
        guard let c, let router = model.router else { return nil }
        return router.liftBeingRidden(at: c, activity: model.recorder.currentActivity)
    }

    // MARK: Following a route

    /// Away from the ski area, "Take me there" shows the way from the middle of the area; guidance starts on arrival.
    private var pending: (destination: Coordinate, name: String)?
    /// Set while showing such a preview: the ski area the directions will start in.
    private(set) var previewArea: String?
    /// A route picked on screen is shown first (steps, time, distance) and starts on "Start", like Waze.
    /// Voice requests start straight away: the skier's hands are busy.
    private(set) var awaitingStart = false

    private func inArea(_ c: Coordinate?) -> Bool {
        guard let c else { return false }
        return model.map?.boundingBox?.contains(c: c) ?? false
    }

    /// "Samnaun" is any of its parts: the one that's the fastest to get to from here, with its name ("Samnaun Laret").
    private func nearestPart(of village: Village) -> (at: Coordinate, name: String)? {
        guard let router = model.router, let me = model.recorder.lastPoint?.coordinate, inArea(me) else { return nil }
        let part = router.nearestPart(from: me, riding: ridingLift(at: me), village: village, profile: profile, conditions: conditions)
        return (part.at, village.nameOf(part: part))
    }

    /// "There's no route there that avoids green slopes. Go there anyway?", waiting for a yes or no on screen or by voice.
    struct Anyway: Identifiable {
        let id = UUID()
        let question: String
        fileprivate let go: (_ announce: Bool) -> Void
    }
    private(set) var anyway: Anyway?
    /// The skier said yes to the colours on the way to `pending`: not asked again on arrival.
    private var pendingAnyway = false

    func answerAnyway(_ yes: Bool, announce: Bool = true) {
        guard let asked = anyway else { return }
        anyway = nil
        Diag.log("routing", "anyway", ["yes": yes])
        if yes { asked.go(announce) }
        // Asked on arrival: the preview isn't going to start.
        else if previewArea != nil { stop() }
    }

    private func ask(_ question: String, go: @escaping (Bool) -> Void) {
        pending = nil
        anyway = Anyway(question: question, go: go)
    }

    /// Routes from the current position, or previews from the middle of the area when the skier isn't there yet.
    /// Always answers on screen: a route, or why there isn't one. A way over colours the skier said no to is asked about
    /// first (`allowed` then says yes, and `then` follows): false until then.
    @discardableResult
    func navigate(to destination: Coordinate, name: String, announce: Bool = true, overview: Bool = false, allowed: Bool = false, then: @escaping () -> Void = {}) -> Bool {
        anyway = nil
        wishes.limit = nil
        let sp = model.speech
        func askFirst(_ r: Route) -> Bool {
            guard !allowed, let question = RouteAdvice.shared.askAnyway(route: r, sp: sp) else { return false }
            ask(question) { [weak self] aloud in
                if self?.navigate(to: destination, name: name, announce: aloud, overview: overview, allowed: true) == true { then() }
            }
            return true
        }
        guard let map = model.map, let router = model.router, let node = map.nearestNode(to: destination) else {
            reply(sp.texts.thatWorksOnceYoureAt); return false
        }
        let here = model.recorder.lastPoint?.coordinate
        if inArea(here), let me = here {
            let t0 = Date()
            let riding = ridingLift(at: me)
            guard let r = router.directions(from: me, riding: riding, toNode: node.int32Value, profile: profile, conditions: conditions) else {
                Diag.log("routing", "no_route", ["to": name, "toNode": node.intValue, "from": me, "profile": profileTag], level: "warn")
                reply(sp.texts.iCantFindAWay(name: name)); return false
            }
            Diag.log("routing", "route", ["to": name, "toNode": node.intValue, "from": me, "eta": r.duration, "distance": r.distance,
                "steps": r.steps.map(\.wayId).joined(separator: ","),
                "waits": r.steps.filter { $0.wait > 0 }.map { "\($0.wayId):\(Int($0.wait))\($0.liveWait ? "L" : "")" }.joined(separator: ","),
                "liftsClosed": r.liftsClosed, "liftsOpenAt": r.liftsOpenAt, "liftsClosedAssumed": r.liftsClosedAssumed, "riding": riding?.id, "avoided": r.avoidedSlopes.joined(separator: ","), "profile": profileTag,
                "ms": Int(Date().timeIntervalSince(t0) * 1000)])
            if askFirst(r) { return false }
            pending = nil; previewArea = nil
            rerouteGate.reset()
            if overview { showOverview(r, title: name) } else { follow(r, title: name, announce: announce && !r.liftsClosed) }
            if let closed = RouteAdvice.shared.closedReply(route: r, name: name, sp: sp) {
                reply(closed)
            } else if let avoided = RouteAdvice.shared.avoidedLine(route: r, sp: sp) {
                reply(avoided) }
            return true
        }
        let area = model.resorts.currentInfo?.name ?? map.name
        guard let r = router.routeFromBase(toNode: node.int32Value, profile: profile, conditions: conditions) else {
            reply(sp.texts.iCantFindAWayTo(name: name)); return false
        }
        if askFirst(r) { return false }
        stop()
        route = r; title = name; state = .onRoute
        pending = (destination, name); previewArea = area; pendingAnyway = allowed
        model.watchIfReady?.push()
        reply(sp.texts.directionsToStartOnceYoure(name: name, name2: area))
        return true
    }

    /// "Where are the toilets?": the nearest by skiing time (stairs count against), and guide there.
    /// The Toilets / Food list on the map: nearest matches, highlighted, each with "Take me there".
    struct NearbyPanel: Identifiable {
        let id = UUID()
        let need: Need
        let options: [NearbyOption]
        /// Measured from the middle of the ski area: the skier isn't there.
        let away: Bool
        let area: String
        let summary: String
    }
    var nearbyPanel: NearbyPanel?

    /// "Where are the toilets?" By voice it starts guiding to the best; from a chip ([list]) it opens the list instead.
    func findNearby(_ need: Need, stepFree: Bool = false, list: Bool = false) -> String {
        let sp = model.speech
        guard let router = model.router else { return sp.texts.thatWorksOnceYoureAt }
        // Away from the ski area (or no GPS yet): answer from the middle of the area, without guiding.
        let here = model.recorder.lastPoint?.coordinate
        let inside = here.map { model.map?.boundingBox?.contains(c: $0) ?? false } ?? false
        guard let me = inside ? here : model.map?.boundingBox?.center else {
            return sp.texts.iDontKnowWhereYou
        }
        let result = Nearby.shared.find(router: router, from: me, need: need, profile: profile,
                                        conditions: conditions, speech: sp, stepFreeOnly: stepFree, limit: list ? 5 : 3)
        let area = model.resorts.currentInfo?.name ?? model.map?.name ?? sp.texts.theSkiArea
        var spoken = result.spoken
        if !inside {
            spoken = result.best == nil
                ? sp.texts.nothingLikeThatIsMapped(area: area)
                : sp.texts.youreNotInYetFrom(area: area) + result.spoken
        }
        if list {
            nearbyPanel = NearbyPanel(need: need, options: result.options, away: !inside, area: area, summary: spoken)
        } else if inside, let best = result.best,
           let r = router.route(from: me, riding: ridingLift(at: me), toNode: best.poi.nodeId, profile: profile, conditions: conditions) {
            let name = sp.poiName(poi: best.poi, map: model.map)
            if let question = RouteAdvice.shared.askAnyway(route: r, sp: sp) {
                ask(question) { [weak self] aloud in _ = self?.navigate(to: best.poi.coordinate, name: name, announce: aloud, allowed: true) }
                return question
            }
            wishes.limit = nil
            follow(r, title: name, announce: false)
        }
        return spoken
    }

    /// "Take me there" from the list.
    func go(to option: NearbyOption) {
        nearbyPanel = nil
        _ = navigate(to: option.poi.coordinate, name: Nearby.shared.title(option: option, s: model.speech), overview: true)
    }

    /// What the router assumed about this skier, for the logs.
    var profileTag: String {
        let p = profile
        return "\(model.settings.ability.rawValue.capitalized) cruise=\(String(format: "%.2f", p.cruisingSpeed)) pace=\(p.pace.map { "\($0.key):\(String(format: "%.2f", $0.value.doubleValue))" }.joined(separator: ",")) walk=\(String(format: "%.2f", p.walkPace)) lifts=\(p.liftDeadTime.map { "\($0.key):\(Int($0.value.doubleValue))" }.joined(separator: ","))"
    }

    /// When guidance started and what it promised, to log the real arrival against it.
    private var guidedSince: (at: Date, eta: Double)?

    /// A slope or lift named by voice without its end: the next answer ("top", "jos") picks it.
    private var askedEnd: MapWay?

    /// To the [end] the skier picked: a slope's top or bottom, a lift's bottom station or (riding it) its top.
    @discardableResult
    func navigate(to way: MapWay, end: WayEnd, overview: Bool = true) -> Bool {
        Diag.log("routing", "way_end_chosen", ["way": way.id, "end": end.name])
        let sp = model.speech
        return navigate(to: WayEnds.shared.coordinate(way: way, end: end), name: WayEnds.shared.name(way: way, end: end, sp: sp), overview: overview)
    }

    /// Top and bottom with their times from here, for the "Top or bottom?" buttons. Two routes over the whole map:
    /// worked out off the main thread, so the card opens at once and says "…" until they're there.
    func endOptions(_ way: MapWay) async -> [EndOption] {
        guard let map = model.map else { return [] }
        let here = model.recorder.lastPoint?.coordinate
        let me = inArea(here) ? here : nil
        let router = model.router, profile = self.profile, conditions = self.conditions, sp = model.speech
        return await Task.detached(priority: .userInitiated) {
            WayEnds.shared.options(way: way, map: map, router: router, from: me, profile: profile, conditions: conditions, sp: sp)
        }.value
    }

    /// A lift is joined at its bottom station, a slope at its start.
    @discardableResult
    func navigate(to way: MapWay, overview: Bool = true) -> Bool {
        guard let start = way.geometry.first else { return false }
        let sp = model.speech
        return navigate(to: start, name: sp.nickname(way: way) ?? sp.shortName(way: way), overview: overview)
    }

    /// The itinerary, not yet followed: no progress, no voice until [start].
    /// The itinerary line tapped in the list: highlighted on the map, the rest dimmed.
    var focusedLeg: Int?

    private func showOverview(_ r: Route, title: String) {
        stop()
        route = r; self.title = title; state = .onRoute
        next = nil
        distanceToNext = nil; remainingSeconds = r.duration
        awaitingStart = true
    }

    /// "Start" on the itinerary.
    func start() {
        guard awaitingStart, let r = route, let t = title else { return }
        follow(r, title: t, announce: !r.liftsClosed)
    }

    @ObservationIgnored private var replanNext = false

    /// Something I took off the map is about to come back: the way there is planned again once it has.
    func replanOnNextMap() { replanNext = isNavigating }

    /// The map changed under the route ("not here", off my map): if the way goes over what's gone, plan another.
    func mapChanged() {
        guard isNavigating, let current = route, let map = model.map, let router = model.router else { return }
        let again = replanNext
        replanNext = false
        if let f = faster, MapFixes.shared.breaks(route: f.route, map: map) { faster = nil }
        guard again || MapFixes.shared.breaks(route: shownRoute ?? current, map: map),
              let node = current.geometry.last.flatMap({ map.nearestNode(to: $0) }) else { return }
        let name = title ?? ""
        let here = model.recorder.lastPoint?.coordinate
        let r: Route?
        if previewArea == nil, let me = here, inArea(me) {
            r = router.directions(from: me, riding: ridingLift(at: me), toNode: node.int32Value, profile: model.routingProfile, conditions: model.conditions)
        } else {
            r = router.routeFromBase(toNode: node.int32Value, profile: model.routingProfile, conditions: model.conditions)
        }
        Diag.log("routing", "map_changed", ["rerouted": r != nil, "undo": again, "eta": r?.duration])
        guard let r else {
            stop()
            reply(model.speech.texts.iCantFindAWay(name: name))
            return
        }
        if previewArea != nil {
            route = r; focusedLeg = nil
            model.watchIfReady?.push()
        } else if awaitingStart {
            showOverview(r, title: name)
        } else {
            rerouteGate.reset()
            follow(r, title: name, announce: false)
        }
    }

    func follow(_ r: Route?, title: String, announce: Bool = true) {
        guard let r else { stop(); return }
        if guidedSince == nil { guidedSince = (Date(), r.duration) }
        Diag.log("guidance", "follow", ["to": title, "eta": r.duration, "steps": r.steps.count])
        if r != route { focusedLeg = nil }
        faster = nil
        awaitingStart = false
        route = r
        self.title = title
        state = .onRoute
        progress = RouteTracker.companion.create(route: r, map: model.map)
        remaining = r
        lastShownAlong = -1; lastShownStep = -1
        let sp = model.speech
        guide = model.map.map { PistioCore.shared.voiceGuide(route: r, map: $0, destinationName: title, speech: sp) }
        refresh()
        setNowPlaying(true)
        if announce, let a = guide?.start() { guidance(a) }
        model.watchIfReady?.push()
        model.rideSharesIfReady?.routeChanged()
    }

    func stop() {
        if route != nil, progress != nil {
            Diag.log("guidance", "stopped", ["to": title, "remaining": remainingSeconds, "elapsed": guidedSince.map { Date().timeIntervalSince($0.at) }])
        }
        guidedSince = nil
        wishes.limit = nil
        rerouteGate.reset()
        route = nil; title = nil; progress = nil; guide = nil; focusedLeg = nil; remaining = nil; rerouting = false
        pending = nil; previewArea = nil; awaitingStart = false
        next = nil; distanceToNext = nil
        speaker.stop()
        setNowPlaying(false)
        model.watchIfReady?.push()
        model.rideSharesIfReady?.routeChanged()
    }

    /// Called for every GPS fix.
    func update(_ point: TrackPoint) {
        if let p = pending, progress == nil, inArea(point.coordinate) {
            navigate(to: p.destination, name: p.name, allowed: pendingAnyway)
            return
        }
        guard let p = progress, route != nil else { return }
        if let a = guide?.update(position: point.coordinate, speed: point.speed) { guidance(a) }
        let riding = ridingLift(at: point.coordinate)
        let t = p.update(fix: point, riding: riding?.id)
        if t.state == .arrived {
            state = .arrived
            // The number that tunes the ETAs: what we promised vs how long it really took.
            if let g = guidedSince {
                let actual = point.time - g.at.timeIntervalSince1970
                Diag.log("guidance", "arrived", ["to": title, "eta": g.eta, "actual": actual, "ratio": g.eta > 0 ? actual / g.eta : nil, "profile": profileTag])
            }
            guidedSince = nil
            progress = nil
            next = nil; distanceToNext = nil; remainingSeconds = 0
            remaining = t.remaining; rerouting = false
            setNowPlaying(false)
            model.rideSharesIfReady?.routeChanged()
        } else if t.needsReroute, reroute(from: point, track: t) {
            // Replanned (or no way from here): handled.
        } else {
            state = .onRoute
            // The line and the list follow the skier, redrawn every few metres rather than every fix.
            if t.along - lastShownAlong >= 15 || t.stepIndex != lastShownStep {
                if t.stepIndex != lastShownStep { focusedLeg = nil }
                lastShownAlong = t.along; lastShownStep = t.stepIndex
                remaining = t.remaining
            }
            if rerouting, Date().timeIntervalSince(lastReroute) >= Self.reroutingShown { rerouting = false }
            refresh()
            remainingSeconds = t.remainingSeconds
            checkForFasterRoute(from: point.coordinate)
        }
    }

    /// How long "Rerouting…" stays up (s).
    private static let reroutingShown: TimeInterval = 4

    /// Off the route for long enough, or boarding a lift that isn't on it: plan again from here (from that lift's top
    /// when boarding one). "Rerouting…" shows briefly; "New route." is said once per route and at most once a minute
    /// ([RerouteGate]). A replan that gives the same way back changes nothing and holds further replans for 2 min.
    /// Returns false when nothing changed (held back, or the same way): carry on as on the route.
    private func reroute(from point: TrackPoint, track t: RouteTrack) -> Bool {
        guard let current = route, let router = model.router else { return false }
        let now = Date().timeIntervalSince1970
        guard rerouteGate.mayRequest(now: now, at: point.coordinate, boarding: t.liftId != nil) else { return false }
        let boarding = t.liftId.flatMap { model.map?.ways[$0] }
        guard let r = router.route(from: point.coordinate, riding: boarding, toNode: current.destinationNode,
                                   profile: profile, conditions: conditions) else {
            Diag.log("routing", "off_route", ["at": point.coordinate, "reason": t.reason, "off": t.offBy, "rerouted": false])
            state = .offRoute
            return true
        }
        guard rerouteGate.accept(now: now, at: point.coordinate, current: t.remaining, fresh: r) else {
            Diag.log("routing", "off_route", ["at": point.coordinate, "reason": t.reason, "off": t.offBy, "rerouted": false, "same": true])
            progress?.resetOffRoute()
            return false
        }
        Diag.log("routing", "off_route", ["at": point.coordinate, "reason": t.reason, "lift": t.liftId, "off": t.offBy, "rerouted": true, "eta": r.duration])
        lastReroute = Date()
        if rerouteGate.shouldSpeak(now: now, route: r) {
            guidance(VoiceGuide.companion.rerouteIn(speech: model.speech))
        }
        follow(r, title: title ?? "", announce: false)
        rerouting = true
        Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(Self.reroutingShown))
            guard let self, Date().timeIntervalSince(self.lastReroute) >= Self.reroutingShown - 0.5 else { return }
            self.rerouting = false
            self.model.watchIfReady?.push()
        }
        return true
    }

    /// "Arrive 14:32": now + what's left, so standing still pushes it back by itself.
    var arrivalLine: String {
        RouteAdvice.shared.etaLine(seconds: remainingSeconds, clock: Format.time(Date().addingTimeInterval(remainingSeconds)), sp: model.speech)
    }

    /// Once a minute while guiding: is another way now clearly faster, or needed because a slope ahead was closed?
    private func checkForFasterRoute(from here: Coordinate) {
        let now = Date().epoch
        guard let current = route, let router = model.router, offers.due(now: now) else { return }
        let conditions = self.conditions
        let closed = conditions.closedForNow
        guard offers.wanted(now: now, current: current, remaining: remaining, offered: faster?.route, closed: closed) else { return }
        // Same profile and conditions, but on the current route the live queues count too.
        guard let alt = router.route(from: here, riding: ridingLift(at: here), toNode: current.destinationNode, profile: profile, conditions: conditions),
              let offer = offers.offer(now: now, remainingSeconds: remainingSeconds, current: current, remaining: remaining,
                                       alternative: alt, closed: closed, sp: model.speech) else { return }
        faster = (alt, offer.line)
        Diag.log("routing", "faster_offered", ["reason": offer.reason, "saved": offer.saved, "remaining": remainingSeconds, "alt": alt.duration])
    }

    /// "Take it" on the faster-route banner.
    func takeFaster() {
        guard let f = faster else { return }
        Diag.log("routing", "faster_taken", ["saved": remainingSeconds - f.route.duration])
        faster = nil
        follow(f.route, title: title ?? "", announce: false)
    }

    func dismissFaster() { Diag.log("routing", "faster_dismissed"); faster = nil; offers.dismissed(now: Date().epoch) }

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

    /// Settings: what the guidance sounds like, also when it's muted.
    func playVoiceSample() {
        speaker.speak(SettingsWords.shared.voiceSample(sp: model.speech))
    }

    /// Something worth saying that isn't turn guidance (group news). `important` speaks even when muted.
    func announce(_ text: String, important: Bool = false) {
        publish(Announcement(text: text, kind: .info, turn: nil, short: nil))
        if important || model.settings.voiceGuidance { speaker.speak(text) }
    }

    /// Answer to a tap (Toilets, Food, Wait for group): spoken and shown in the bubble for a few seconds.
    func reply(_ text: String) {
        answer(text)
        let shown = text
        Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(10))
            if self?.lastReply == shown { self?.lastReply = nil }
        }
    }

    private func answer(_ text: String) {
        lastReply = text
        publish(Announcement(text: text, kind: .info, turn: nil, short: nil))
        speaker.speak(text)
    }

    private func publish(_ a: Announcement) {
        lastSpoken = a
        spokenId += 1
        model.watchIfReady?.push()
    }

    // MARK: Voice requests

    /// Says "Yes?" and listens (headset button).
    func promptAndListen() {
        guard !voiceInput.listening else { return }
        speaker.speak(model.speech.texts.yesLabelQuestion) { [weak self] in self?.listen() }
    }

    func listen() {
        voiceInput.listen(onResult: { [weak self] in self?.handleVoice($0) },
                          onError: { [weak self] in self?.answer($0) })
    }

    /// Handles recognised text from the phone, Siri or the watch. Returns the reply, which is also
    /// spoken unless [speak] is false (Siri reads it out itself).
    @discardableResult
    func handleVoice(_ text: String, speak: Bool = true) -> String {
        let sp = model.speech
        // The answer to "Go there anyway?"
        if anyway != nil, let yes = VoiceCommands.shared.answerYesNo(text: text)?.boolValue {
            answerAnyway(yes, announce: false)
            let said = yes ? guide?.start().text ?? lastReply ?? "OK." : "OK."
            if speak { answer(said) } else { lastReply = said }
            return said
        }
        // The answer to "Top or bottom?"
        let asked = askedEnd
        askedEnd = nil
        let cmd = asked.flatMap { VoiceCommands.shared.answerEnd(text: text, way: $0, s: sp) }
            ?? PistioCore.shared.parseVoice(text: text, map: model.map, speech: sp, friends: friendFixes.map(\.name))
        Diag.log("voice", "command", ["text": text, "intent": cmd.intent.name, "way": cmd.way?.id, "askEnd": cmd.askEnd, "dest": cmd.destinationName])
        let notFollowing = sp.texts.youreNotFollowingARoute
        // "Lunch, but no blacks": the colours count from this very route on.
        let colours = cmd.intent.name == "SET_ROUTE_PREFS" ? "" : VoiceCommands.shared.coloursReply(cmd: cmd, s: sp)
        if !colours.isEmpty { model.settings.routePrefs = model.settings.routePrefs.with(changes: cmd.slopeChoices) }
        var reply: String
        // Kotlin enums arrive as classes; the entry name is the stable thing to switch on.
        switch cmd.intent.name {
        case "NAVIGATE":
            let part = cmd.village.flatMap { nearestPart(of: $0) }
            if let dest = part?.at ?? cmd.destination {
                let destName = part?.name ?? cmd.destinationName
                if model.recorder.lastPoint == nil {
                    reply = sp.texts.iDontKnowWhereYou
                } else if navigate(to: dest, name: destName ?? sp.texts.yourDestination, announce: false) {
                    reply = guide?.start().text ?? cmd.reply
                } else if let anyway {
                    reply = anyway.question
                } else {
                    reply = sp.texts.theresNoOpenWayTo(destinationName: destName ?? sp.texts.there)
                }
            } else {
                if cmd.askEnd, let w = cmd.way { askedEnd = w }
                reply = cmd.reply
            }
        case "STOP_NAVIGATION":
            if route != nil { stop() }
            reply = cmd.reply
        case "START_RECORDING":
            if !model.recorder.isRecording { model.recorder.startRecording() }
            reply = cmd.reply
        case "STOP_RECORDING":
            if model.recorder.isRecording { model.recorder.stopRecording(); reply = cmd.reply } else { reply = sp.texts.youreNotRecording }
        case "REPEAT":
            reply = guide?.repeat().text ?? notFollowing
        case "ETA":
            reply = guide?.eta().text ?? notFollowing
        case "WHERE_AM_I":
            reply = whereAmI(sp)
        case "TEACH_ALIAS":
            // A group nickname goes to the group I'm skiing with (the most recent active one).
            let group = model.social.skiGroup ?? model.social.activeGroups.max { $0.createdAt < $1.createdAt }
            let scope: AliasScope = (cmd.aliasScope == .group && group != nil) ? .group : .personal
            reply = model.teach(phrase: cmd.aliasPhrase ?? "", way: cmd.way, scope: scope, groupId: group?.id)
        case "GROUP_STATUS":
            reply = model.regroup.status()
        case "FIND_TOILETS", "FIND_FOOD", "FIND_DRINK":
            reply = cmd.need.map { findNearby($0, stepFree: cmd.stepFree) } ?? cmd.reply
        case "SET_ROUTE_PREFS":
            model.settings.routePrefs = model.settings.routePrefs.with(changes: cmd.slopeChoices)
            // Already on the way somewhere: plan it again with the new colours.
            if progress != nil, let r = route, let name = title, let map = model.map, Int(r.destinationNode) < map.nodes.count {
                navigate(to: map.nodes[Int(r.destinationNode)], name: name, announce: false, allowed: true)
                reply = cmd.reply + " " + model.speech.texts.routeUpdated
            } else {
                reply = cmd.reply
            }
        case "MUTE":
            model.settings.voiceGuidance = false
            reply = cmd.reply
        case "UNMUTE":
            model.settings.voiceGuidance = true
            reply = cmd.reply
        case "SHORTEST_QUEUE":
            reply = shortestQueue(sp)
        case "LIFT_QUEUE":
            if let lift = cmd.way ?? currentWay.flatMap({ $0.isLift ? $0 : nil }) {
                reply = VoiceAnswers.shared.liftQueue(lift: lift, profile: profile, conditions: conditions, s: sp)
            } else { reply = shortestQueue(sp) }
        case "IS_OPEN":
            if model.map == nil { reply = sp.texts.thatWorksOnceYoureAt }
            else if let way = cmd.way { reply = VoiceAnswers.shared.isOpen(way: way, conditions: conditions, s: sp) }
            else { reply = VoiceAnswers.shared.liftHours(conditions: conditions, s: sp) }
        case "EASY_WAY_DOWN":
            reply = atResort(sp) { easiestWayDown($0, from: $1, sp) }
        case "FIND_FRIEND":
            reply = atResort(sp) {
                VoiceAnswers.shared.friend(name: cmd.person ?? "", friends: friendFixes, router: $0, me: $1, now: Date().epoch, conditions: conditions, s: sp)
            }
        case "AVOID_WAY", "USE_WAY":
            reply = goRound(cmd, sp)
        default:
            reply = cmd.reply
        }
        if anyway?.question != reply { reply = colours + reply }
        if speak {
            // "Top or bottom?" and "Go there anyway?" wait for the answer right away.
            if askedEnd != nil || anyway?.question == reply {
                lastReply = reply
                publish(Announcement(text: reply, kind: .info, turn: nil, short: nil))
                speaker.speak(reply) { [weak self] in self?.listen() }
            } else { answer(reply) }
        } else { lastReply = reply }
        return reply
    }

    /// Answers that need to know where the skier is on this map.
    private func atResort(_ sp: Speech, _ answer: (Router, Coordinate) -> String) -> String {
        guard let router = model.router else { return sp.texts.thatWorksOnceYoureAt }
        guard let me = model.recorder.lastPoint?.coordinate else { return sp.texts.iDontKnowWhereYou }
        return inArea(me) ? answer(router, me) : sp.texts.thatWorksOnceYoureAt
    }

    private func shortestQueue(_ sp: Speech) -> String {
        atResort(sp) { VoiceAnswers.shared.shortestQueue(router: $0, me: $1, profile: profile, conditions: conditions, s: sp) }
    }

    /// Friends whose position this phone has, for "where's Ana?".
    private var friendFixes: [FriendFix] {
        model.friends.friends.map {
            FriendFix(id: $0.id, name: $0.name, position: $0.position, profile: $0.ability.profile, updatedAt: $0.updatedAt.epoch,
                      battery: $0.battery.map { KotlinInt(value: Int32($0)) }, sharingPaused: $0.sharingPaused)
        }
    }

    /// The lift or slope I'm on: what "this lift" means.
    private var currentWay: MapWay? {
        guard let map = model.map, let me = model.recorder.lastPoint?.coordinate else { return nil }
        return map.nearestWay(to: me, maxDistance: 40)
    }

    /// "The easiest way down": followed at once, and new routes on the way there stay as easy.
    private func easiestWayDown(_ router: Router, from me: Coordinate, _ sp: Speech) -> String {
        let down = VoiceAnswers.shared.easiestWayDown(router: router, me: me, riding: ridingLift(at: me), profile: profile, conditions: conditions, s: sp)
        guard let r = down.route else { return down.reply }
        stop()
        wishes.limit = down.limit
        follow(r, title: down.name, announce: false)
        return down.reply
    }

    /// "Avoid the Fortini chair" / "stop avoiding it", for today. On the way somewhere, the route is planned again.
    private func goRound(_ cmd: VoiceCommand, _ sp: Speech) -> String {
        guard let map = model.map, let way = cmd.way ?? currentWay else { return sp.texts.whichSlopeOrLift }
        let now = Date().epoch
        let avoid = cmd.intent.name == "AVOID_WAY"
        if avoid { wishes.avoid(way: way, map: map, now: now) } else { wishes.use(way: way, map: map, now: now) }
        let name = sp.name(way: way)
        let said = avoid ? sp.texts.voiceAvoiding(name: name) : sp.texts.voiceNotAvoiding(name: name)
        guard progress != nil, previewArea == nil, let current = route, let t = title, let router = model.router,
              let me = model.recorder.lastPoint?.coordinate,
              let r = router.route(from: me, riding: ridingLift(at: me), toNode: current.destinationNode, profile: profile, conditions: conditions)
        else { return said }
        follow(r, title: t, announce: false)
        return said + " " + sp.texts.routeUpdated + VoiceAnswers.shared.stillUses(route: r, avoided: wishes.avoided(now: now), map: map, s: sp)
    }

    private func whereAmI(_ sp: Speech) -> String {
        guard let p = model.recorder.lastPoint else { return sp.texts.iDontHaveAGps }
        guard let map = model.map else { return sp.texts.thatWorksOnceYoureAt }
        guard let way = map.nearestWay(to: p.coordinate, maxDistance: 60) else {
            return sp.texts.youreNotOnAMapped
        }
        let name = sp.name(way: way)
        return sp.texts.youreOn(name: name)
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
            ? [MPMediaItemPropertyTitle: title ?? texts.route, MPMediaItemPropertyArtist: texts.pistioGuidance]
            : nil
    }
}
