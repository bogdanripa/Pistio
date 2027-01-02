import MapKit
import SwiftUI
import Shared

/// Next instruction, Waze-style: turn arrow, distance, what to do, time left.
struct GuidanceBanner: View {
    @Environment(AppModel.self) private var model
    @Binding var showSteps: Bool

    var body: some View {
        let nav = model.navigator
        @Bindable var settings = model.settings
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 12) {
                Group {
                    // Boarding a lift: that lift's icon (gondola, chair, cable car, drag) instead of an arrow.
                    if let k = liftKind {
                        LiftIcon(kind: k, size: 36)
                    } else {
                        Image(systemName: symbol).font(.system(size: 30, weight: .semibold))
                    }
                }
                    .foregroundStyle(.white)
                    .frame(width: 52, height: 52)
                    .background(Color.brandBlue, in: RoundedRectangle(cornerRadius: 12))
                VStack(alignment: .leading, spacing: 2) {
                    if nav.awaitingStart {
                        Text(sentence(nav.title ?? texts.route)).font(.title3.bold()).fitLines(3, scale: 0.85)
                        Text(nav.arrivalLine).font(.body(16, .heavy)).foregroundStyle(Color.brandLink)
                        if let r = nav.route { Text(RouteAdvice.shared.detailLine(route: r, sp: model.speech)).font(.caption).foregroundStyle(.secondary) }
                    } else if let area = nav.previewArea {
                        Text(sentence(nav.title ?? texts.route)).font(.title3.bold()).fitLines(3, scale: 0.85)
                        Text(texts.directionsStartOnceYoureAt(previewArea: area)).font(.caption)
                    } else if nav.state == .arrived {
                        Text(texts.youveArrived).font(.title3.bold())
                    } else if nav.rerouting {
                        Text(model.speech.texts.rerouting).font(.title3.bold()).foregroundStyle(Color.brandLink)
                    } else if nav.state == .offRoute {
                        Text(texts.offRoute).font(.title3.bold()).foregroundStyle(.orange)
                        Text(texts.noOpenWayBackFrom).font(.caption)
                    } else {
                        if let d = nav.distanceToNext {
                            Text(d < 1000 ? "\(Int((d / 10).rounded() * 10)) m" : Format.distance(d)).font(.title2.bold().monospacedDigit())
                        }
                        Text(nav.next?.short_ ?? texts.followTheRouteTo + " " + (nav.title ?? texts.yourDestination))
                            .font(.subheadline.weight(.medium)).fitLines(3, scale: 0.85)
                            .fixedSize(horizontal: false, vertical: true) // whole on a short screen too, instead of "Penken Gsc…"
                    }
                }
                Spacer(minLength: 0)
                VStack(spacing: 10) {
                    Button { Analytics.tap("route_end"); model.navigator.stop() } label: { Image(systemName: "xmark.circle.fill").font(.title2) }
                        .accessibilityLabel(texts.endRoute)
                    Button { Analytics.tap("route_mute", ["on": !settings.voiceGuidance]); settings.voiceGuidance.toggle() } label: {
                        Image(systemName: settings.voiceGuidance ? "speaker.wave.2.fill" : "speaker.slash.fill")
                    }
                    .accessibilityLabel(settings.voiceGuidance ? texts.muteGuidance : texts.unmuteGuidance)
                }
                .buttonStyle(.plain)
                .foregroundStyle(.secondary)
            }
            if nav.awaitingStart {
                HStack(spacing: 10) {
                    Button { Analytics.tap("route_go"); model.navigator.start() } label: {
                        Label(texts.go, systemImage: "location.north.fill").font(.headline).frame(maxWidth: .infinity, minHeight: 34)
                    }
                    .buttonStyle(.borderedProminent).tint(.brandBlue)
                    Button { Analytics.tap("route_steps"); showSteps = true } label: { Text(texts.steps).frame(minHeight: 34) }
                        .buttonStyle(.bordered)
                }
            } else {
            Button { Analytics.tap("route_steps"); showSteps = true } label: {
                HStack {
                    // The clock keeps moving, so "arrive 14:32" slides later while you stand still or queue.
                    // One text: a long name wraps over the whole width, not in a column beside the time.
                    TimelineView(.periodic(from: .now, by: 30)) { _ in
                        Text("\(Text(sentence(nav.title ?? texts.route)).fontWeight(.bold)) · \(nav.arrivalLine)").font(.caption).multilineTextAlignment(.leading)
                    }
                    Spacer()
                    Image(systemName: "list.bullet").font(.caption)
                }
                .foregroundStyle(.secondary)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            }
            if let route = nav.remaining ?? nav.route,
               let warning = LiveReportStyle.shared.routeWarning(route: route, reports: model.contributions.all,
                   area: model.map?.id, now: Date().epoch, sp: model.speech) {
                Label(warning, systemImage: "exclamationmark.triangle.fill")
                    .font(.subheadline.bold()).fixedSize(horizontal: false, vertical: true)
            }
            // Going to a meet-up: who's coming. It takes the place of "Share ride", which would say the same thing twice.
            let meeting = model.meetUps.view.active
            let there = meeting.map { model.meetUps.place($0) == nav.title } ?? false
            if let meeting, there || !meeting.ended { MeetUpRow(goingThere: there) } else { RideShareRow() }
        }
        .padding(12)
        .overMap(.thinMaterial, in: RoundedRectangle(cornerRadius: 16))
        .overlay(alignment: .bottom) {
            if let f = nav.faster {
                HStack(spacing: 10) {
                    Image(systemName: "bolt.fill").foregroundStyle(Color.brandTeal)
                    Text(f.line).font(.body(14, .bold)).foregroundStyle(.white).lineLimit(2)
                    Spacer(minLength: 0)
                    Button(model.speech.texts.takeIt) { Analytics.tap("faster_take"); model.navigator.takeFaster() }
                        .font(.body(14, .heavy)).buttonStyle(.borderedProminent).tint(.brandTeal).foregroundStyle(Color.brandNavy)
                    Button { Analytics.tap("faster_no_thanks"); model.navigator.dismissFaster() } label: { Image(systemName: "xmark") }
                        .foregroundStyle(.white.opacity(0.7)).accessibilityLabel(model.speech.texts.noThanks)
                }
                .padding(12)
                .background(Brand.hero, in: RoundedRectangle(cornerRadius: 14))
                .offset(y: 64)
                .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
    }

    private var liftKind: LiftKind? {
        let nav = model.navigator
        if nav.awaitingStart || nav.state == .arrived || nav.state == .offRoute { return nil }
        return nav.next?.liftKind
    }

    private var symbol: String {
        let nav = model.navigator
        if nav.awaitingStart { return "map" }
        if nav.state == .arrived { return "flag.checkered" }
        if nav.state == .offRoute { return "arrow.uturn.backward" }
        guard let m = nav.next else { return "arrow.up" }
        if m.isLift { return "cablecar" }
        switch m.turn.name {
        case "LEFT": return "arrow.turn.up.left"
        case "RIGHT": return "arrow.turn.up.right"
        case "KEEP_LEFT": return "arrow.up.left"
        case "KEEP_RIGHT": return "arrow.up.right"
        default: return "arrow.up"
        }
    }
}

/// "Take me to slope 32": tap, speak, Pistio answers out loud.
struct VoiceButton: View {
    @Environment(AppModel.self) private var model
    @State private var denied = false

    var body: some View {
        let nav = model.navigator
        let input = nav.voiceInput
        HStack(alignment: .bottom, spacing: 8) {
            if input.listening || (nav.lastReply != nil && nav.nearbyPanel == nil) || denied {
                Text(bubble)
                    .font(.callout)
                    .padding(10)
                    .overMap(in: RoundedRectangle(cornerRadius: 12))
                    .transition(.opacity)
                    .frame(maxWidth: 260, alignment: .trailing)
            }
            Button {
                Analytics.tap("microphone", ["listening": input.listening])
                if input.listening { input.cancel(); return }
                Task {
                    if await VoiceInput.requestPermission() { denied = false; nav.listen() } else { denied = true }
                }
            } label: {
                Image(systemName: input.listening ? "waveform" : "mic.fill")
                    .font(.title2)
                    .symbolEffect(.variableColor.iterative, isActive: input.listening)
                    .foregroundStyle(.white)
                    .frame(width: 56, height: 56)
                    .background(input.listening ? Color.brandTeal : Color.brandBlue, in: Circle())
                    .shadow(radius: 3)
            }
            .accessibilityLabel(input.listening ? texts.stopListening : texts.speakToPistio)
            .accessibilityIdentifier("voiceButton")
            .disabled(model.map == nil)
        }
        .animation(.easeInOut, value: input.listening)
    }

    private var bubble: String {
        let input = model.navigator.voiceInput
        if denied { return texts.allowMicrophoneAndSpeechRecognition }
        if input.listening { return input.heard.isEmpty ? texts.listeningTryTakeMeTo : input.heard }
        return model.navigator.lastReply ?? ""
    }
}

/// Under the nav card: "Share ride" while I'm guided somewhere; once shared, who follows (small avatars)
/// and Stop. Following a friend's ride instead: "Following Bogdan → Rifugio Graffer", or a quiet "ended".
struct RideShareRow: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let shares = model.rideShares
        let sp = model.speech
        let nav = model.navigator
        if let f = shares.following {
            HStack(spacing: 8) {
                Avatar(name: f.owner.name, picture: f.owner.picture, size: 24, ring: f.ended ? nil : .brandTeal, ringWidth: 2)
                Text(f.ended ? RideShares.shared.endedLine(s: f, sp: sp) : RideShares.shared.followingLine(s: f, sp: sp))
                    .font(.caption.weight(f.ended ? .regular : .bold))
                    .foregroundStyle(f.ended ? Color.secondary : Color.brandInk)
                    .fitLines(2)
                Spacer(minLength: 0)
            }
        } else if let m = shares.mine {
            HStack(spacing: 8) {
                if m.followers.isEmpty {
                    Image(systemName: "person.2.fill").foregroundStyle(Color.brandLink)
                } else {
                    HStack(spacing: -8) {
                        ForEach(m.followers.prefix(4), id: \.id) { p in Avatar(name: p.name, picture: p.picture, size: 24, ring: .white, ringWidth: 2) }
                    }
                }
                Text(RideShares.shared.followersLine(mine: m, sp: sp)).font(.caption.bold()).foregroundStyle(Color.brandInk).fitLines(2)
                Spacer(minLength: 0)
                Button { Analytics.tap("share_ride_stop"); shares.endMine() } label: { Image(systemName: "xmark") }
                    .buttonStyle(.plain).foregroundStyle(.secondary)
                    .accessibilityLabel(sp.texts.stopSharing)
            }
        } else if shares.canShare, nav.previewArea == nil, nav.state != .arrived {
            Button { Analytics.tap("share_ride"); shares.share() } label: {
                Label(sp.texts.shareRide, systemImage: "square.and.arrow.up").font(.caption.bold())
            }
            .buttonStyle(.bordered)
        }
    }
}

/// A friend's ride: "Bogdan is heading to Rifugio Graffer · Follow?" One tap to follow, one to put away.
struct RideShareOfferCard: View {
    @Environment(AppModel.self) private var model
    let share: RideShare

    var body: some View {
        let sp = model.speech
        HStack(spacing: 10) {
            Avatar(name: share.owner.name, picture: share.owner.picture, size: 40, ring: .brandTeal, ringWidth: 2)
            VStack(alignment: .leading, spacing: 1) {
                Text(RideShares.shared.offerLine(s: share, sp: sp)).font(.body(15, .bold)).foregroundStyle(.white).lineLimit(2)
                Text(RideShares.shared.followQuestion(sp: sp)).font(.caption).foregroundStyle(Color.brandTeal)
            }
            Spacer(minLength: 0)
            Button(sp.texts.followTitle) { Analytics.tap("share_ride_follow"); model.rideShares.follow(share) }
                .font(.body(14, .heavy)).buttonStyle(.borderedProminent).tint(.white).foregroundStyle(Color.brandNavy)
            Button { Analytics.tap("share_ride_not_now"); model.rideShares.dismiss(share) } label: { Image(systemName: "xmark") }
                .foregroundStyle(.white.opacity(0.7)).accessibilityLabel(sp.texts.notNow)
        }
        .padding(12)
        .background(Brand.hero, in: RoundedRectangle(cornerRadius: 16))
    }
}

/// Guided, the map keeps me in what's left of it above the cards: on a short phone its middle is under them, and neither
/// my dot nor the way could be seen. Only while nobody moves the map, and only when I'm about to leave that part, so it
/// costs next to nothing. The location button, the next route or closing the list of steps brings it back.
struct KeepMeInView: ViewModifier {
    @Environment(AppModel.self) private var model
    @Binding var camera: MapCameraPosition
    /// The map's frame on the screen, what the search bar covers of it, and where the cards begin.
    let map: CGRect
    let top: CGFloat
    let cardsTop: CGFloat
    let stepsOpen: Bool
    @State private var mine: MapCameraPosition?

    private static let metresPerPoint = 7.0

    private var guiding: Bool {
        let nav = model.navigator
        return nav.route != nil && !nav.awaitingStart && nav.previewArea == nil && !model.autoResort.browsing && !model.previews.active
    }

    private var covered: CGFloat { guiding && cardsTop < map.maxY ? min(map.maxY - cardsTop, max(0, map.height - top - 90)) : 0 }

    func body(content: Content) -> some View {
        content
            .safeAreaPadding(.bottom, covered)
            .onChange(of: guiding, initial: true) { _, on in
                mine = nil
                // Once the cards have taken their place.
                if on { Task { try? await Task.sleep(for: .milliseconds(400)); if guiding { show() } } }
            }
            .onChange(of: stepsOpen) { _, open in if !open, guiding { show() } }
            .onChange(of: covered) { _, _ in if guiding, mine != nil, camera == mine { show() } }
            .onChange(of: model.recorder.lastPoint?.time) { _, _ in
                guard guiding, let mine, camera == mine, let c = mine.camera?.centerCoordinate, let me = model.recorder.lastPoint?.coordinate else { return }
                let away = MKMapPoint(c), here = MKMapPoint(me.cl), points = MKMapPointsPerMeterAtLatitude(c.latitude) * Self.metresPerPoint
                if abs(here.x - away.x) > room.width * 0.35 * points || abs(here.y - away.y) > room.height * 0.35 * points { show() }
            }
    }

    private var room: CGSize { CGSize(width: map.width, height: max(90, map.height - top - covered)) }

    private func show() {
        guard let me = model.recorder.lastPoint?.coordinate, model.map?.boundingBox?.contains(c: me) == true else { return }
        // A distance, not a region: a region is fitted into what's free at that instant, so cards still growing made the map zoom out.
        // The camera sees 30 degrees from the top of the map to its bottom.
        let r = MapCameraPosition.camera(MapCamera(centerCoordinate: me.cl, distance: map.height * Self.metresPerPoint / (2 * tan(.pi / 12))))
        mine = r
        withAnimation { camera = r }
    }
}
