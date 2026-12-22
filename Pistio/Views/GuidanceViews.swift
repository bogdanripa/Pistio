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
                        Text(nav.title ?? tr("Route", "Traseu")).font(.title3.bold()).fitLines(2, scale: 0.85)
                        Text(nav.arrivalLine).font(.body(16, .heavy)).foregroundStyle(Color.brandBlue)
                        if let r = nav.route { Text(RouteAdvice.shared.detailLine(route: r, sp: model.speech)).font(.caption).foregroundStyle(.secondary) }
                    } else if let area = nav.previewArea {
                        Text(nav.title ?? tr("Route", "Traseu")).font(.title3.bold()).fitLines(2, scale: 0.85)
                        Text(tr("Directions start once you're at \(area).", "Indicațiile pornesc când ajungi la \(area).")).font(.caption)
                    } else if nav.state == .arrived {
                        Text(tr("You've arrived", "Ai ajuns")).font(.title3.bold())
                    } else if nav.rerouting {
                        Text(model.speech.t(en: "Rerouting…", ro: "Recalculez…")).font(.title3.bold()).foregroundStyle(Color.brandBlue)
                    } else if nav.state == .offRoute {
                        Text(tr("Off route", "Ai ieșit de pe traseu")).font(.title3.bold()).foregroundStyle(.orange)
                        Text(tr("No open way back from here. Head towards the route.", "De aici nu e nicio cale deschisă înapoi. Ia-o spre traseu.")).font(.caption)
                    } else {
                        if let d = nav.distanceToNext {
                            Text(d < 1000 ? "\(Int((d / 10).rounded() * 10)) m" : Format.distance(d)).font(.title2.bold().monospacedDigit())
                        }
                        Text(nav.next?.short_ ?? tr("Follow the route to", "Urmează traseul spre") + " " + (nav.title ?? tr("your destination", "destinație")))
                            .font(.subheadline.weight(.medium)).lineLimit(2)
                    }
                }
                Spacer(minLength: 0)
                VStack(spacing: 10) {
                    Button { model.navigator.stop() } label: { Image(systemName: "xmark.circle.fill").font(.title2) }
                        .accessibilityLabel(tr("End route", "Oprește traseul"))
                    Button { settings.voiceGuidance.toggle() } label: {
                        Image(systemName: settings.voiceGuidance ? "speaker.wave.2.fill" : "speaker.slash.fill")
                    }
                    .accessibilityLabel(settings.voiceGuidance ? tr("Mute guidance", "Oprește vocea") : tr("Unmute guidance", "Pornește vocea"))
                }
                .buttonStyle(.plain)
                .foregroundStyle(.secondary)
            }
            if nav.awaitingStart {
                HStack(spacing: 10) {
                    Button { model.navigator.start() } label: {
                        Label(tr("Go", "Pornim"), systemImage: "location.north.fill").font(.headline).frame(maxWidth: .infinity, minHeight: 34)
                    }
                    .buttonStyle(.borderedProminent)
                    Button { showSteps = true } label: { Text(tr("Steps", "Pași")).frame(minHeight: 34) }
                        .buttonStyle(.bordered)
                }
            } else {
            Button { showSteps = true } label: {
                HStack {
                    Text(nav.title ?? tr("Route", "Traseu")).font(.caption.bold())
                    // The clock keeps moving, so "arrive 14:32" slides later while you stand still or queue.
                    TimelineView(.periodic(from: .now, by: 30)) { _ in Text("· " + nav.arrivalLine).font(.caption) }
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
            RideShareRow()
        }
        .padding(12)
        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 16))
        .overlay(alignment: .bottom) {
            if let f = nav.faster {
                HStack(spacing: 10) {
                    Image(systemName: "bolt.fill").foregroundStyle(Color.brandTeal)
                    Text(f.line).font(.body(14, .bold)).foregroundStyle(.white).lineLimit(2)
                    Spacer(minLength: 0)
                    Button(model.speech.t(en: "Take it", ro: "Da")) { model.navigator.takeFaster() }
                        .font(.body(14, .heavy)).buttonStyle(.borderedProminent).tint(.brandTeal).foregroundStyle(Color.brandNavy)
                    Button { model.navigator.dismissFaster() } label: { Image(systemName: "xmark") }
                        .foregroundStyle(.white.opacity(0.7)).accessibilityLabel(model.speech.t(en: "No thanks", ro: "Nu, mersi"))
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
                    .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12))
                    .transition(.opacity)
                    .frame(maxWidth: 260, alignment: .trailing)
            }
            Button {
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
            .accessibilityLabel(input.listening ? tr("Stop listening", "Oprește ascultarea") : tr("Speak to Pistio", "Vorbește cu Pistio"))
            .disabled(model.map == nil)
        }
        .animation(.easeInOut, value: input.listening)
    }

    private var bubble: String {
        let input = model.navigator.voiceInput
        if denied { return tr("Allow microphone and speech recognition in Settings to talk to Pistio.", "Ca să vorbești cu Pistio, dă-i voie la microfon și la recunoaștere vocală din Setări.") }
        if input.listening { return input.heard.isEmpty ? tr("Listening… try “take me to slope 32”", "Te ascult… zi „du-mă la pârtia 32”") : input.heard }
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
                    .foregroundStyle(f.ended ? Color.secondary : Color.brandNavy)
                    .fitLines(2)
                Spacer(minLength: 0)
            }
        } else if let m = shares.mine {
            HStack(spacing: 8) {
                if m.followers.isEmpty {
                    Image(systemName: "person.2.fill").foregroundStyle(Color.brandBlue)
                } else {
                    HStack(spacing: -8) {
                        ForEach(m.followers.prefix(4), id: \.id) { p in Avatar(name: p.name, picture: p.picture, size: 24, ring: .white, ringWidth: 2) }
                    }
                }
                Text(RideShares.shared.followersLine(mine: m, sp: sp)).font(.caption.bold()).foregroundStyle(Color.brandNavy).fitLines(2)
                Spacer(minLength: 0)
                Button { shares.endMine() } label: { Image(systemName: "xmark") }
                    .buttonStyle(.plain).foregroundStyle(.secondary)
                    .accessibilityLabel(sp.t(en: "Stop sharing", ro: "Nu mai partaja"))
            }
        } else if shares.canShare, nav.previewArea == nil, nav.state != .arrived {
            Button { shares.share() } label: {
                Label(sp.t(en: "Share ride", ro: "Partajează drumul"), systemImage: "square.and.arrow.up").font(.caption.bold())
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
            Button(sp.t(en: "Follow", ro: "Urmează")) { model.rideShares.follow(share) }
                .font(.body(14, .heavy)).buttonStyle(.borderedProminent).tint(.white).foregroundStyle(Color.brandNavy)
            Button { model.rideShares.dismiss(share) } label: { Image(systemName: "xmark") }
                .foregroundStyle(.white.opacity(0.7)).accessibilityLabel(sp.t(en: "Not now", ro: "Nu acum"))
        }
        .padding(12)
        .background(Brand.hero, in: RoundedRectangle(cornerRadius: 16))
    }
}
