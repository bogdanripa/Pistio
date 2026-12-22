import SwiftUI
import Shared

extension ContributionKind {
    /// SF Symbol for a live report tile.
    var reportSymbol: String {
        switch self {
        case .crowding: return "person.3.fill"
        case .longQueue: return "hourglass.bottomhalf.filled"
        case .accident: return "cross.case.fill"
        case .icy: return "snowflake"
        case .closure: return "nosign"
        case .fog: return "cloud.fog.fill"
        case .greatSnow: return "sparkles"
        case .queueTime: return "timer"
        default: return "exclamationmark.triangle.fill"
        }
    }
    var reportColor: Color { Color(argb: LiveReportStyle.shared.color(kind: self)) }
    var onReportColor: Color { Color(argb: LiveReportStyle.shared.onColor(kind: self)) }
}

extension LiftQueue {
    var color: Color { Color(argb: LiveReportStyle.shared.queueColor(level: level)) }
}

/// A lift or slope as the itinerary shows it: lift tile or slope-coloured disc, then its short name.
struct WayBadge: View {
    let way: MapWay
    @Environment(AppModel.self) private var model
    var body: some View {
        HStack(spacing: 6) {
            if way.isLift {
                LiftTile(kind: .of(way.liftType), size: 20)
            } else {
                Circle().fill(Color(argb: PisteMapStyle.shared.pisteColor(d: way.difficulty))).frame(width: 14, height: 14)
                    .overlay(Circle().stroke(.white, lineWidth: 1.5)).frame(width: 20, height: 20)
            }
            Text(model.speech.shortName(way: way)).font(.body(13, .bold)).foregroundStyle(Color.brandNavy).fitLines(2)
        }
        .padding(.leading, 4).padding(.trailing, 10).padding(.vertical, 4)
        .background(Capsule().fill(Color.brandPowder))
        .overlay(Capsule().stroke(Color.brandNavy.opacity(0.08)))
    }
}

/// The one-tap grid: eight big colour tiles, 2 per row, usable with gloves. A tap sends, buzzes and turns
/// the grid into a "Sent" card for a moment.
struct ReportTiles: View {
    @Environment(AppModel.self) private var model
    /// Called after the "Sent" card has shown for a moment (the live sheet closes itself).
    var onSent: (() -> Void)? = nil
    @State private var sent: String?
    /// Why a tap sent nothing (no position yet, already reported): shown, never silent.
    @State private var notice: String?
    @State private var pressed: ContributionKind?

    var body: some View {
        let sp = model.speech
        // Always tappable: a tap that can't send says why instead of doing nothing.
        let enabled = true
        ZStack {
            if let sent {
                HStack(spacing: 14) {
                    Image(systemName: "checkmark.circle.fill").font(.system(size: 44)).foregroundStyle(Color.brandTeal)
                        .symbolEffect(.bounce, value: sent)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(sp.t(en: "Saved", ro: "Salvat").uppercased()).font(.display(26)).foregroundStyle(.white)
                        Text(sent).font(.body(15)).foregroundStyle(.white.opacity(0.85))
                    }
                    Spacer(minLength: 0)
                }
                .padding(20)
                .frame(maxWidth: .infinity, minHeight: 160)
                .background(Brand.hero, in: RoundedRectangle(cornerRadius: 22))
                .transition(.scale(scale: 0.9).combined(with: .opacity))
                .task(id: sent) {
                    try? await Task.sleep(for: .seconds(2.5))
                    if let onSent { onSent() } else { withAnimation(.spring) { self.sent = nil } }
                }
            } else {
                VStack(spacing: 10) {
                    if let notice {
                        Label(notice, systemImage: "info.circle.fill")
                            .font(.body(14, .bold)).foregroundStyle(.white)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(12)
                            .background(Color.brandBlue, in: RoundedRectangle(cornerRadius: 14))
                            .transition(.move(edge: .top).combined(with: .opacity))
                            .task(id: notice) {
                                try? await Task.sleep(for: .seconds(3))
                                withAnimation(.spring) { self.notice = nil }
                            }
                    }
                    LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                        ForEach(PistioCore.shared.liveReportKinds, id: \.self) { k in tile(k, sp: sp, enabled: enabled) }
                    }
                }
                .transition(.opacity)
            }
        }
        .sensoryFeedback(.success, trigger: sent) { _, new in new != nil }
        .sensoryFeedback(.warning, trigger: notice) { _, new in new != nil }
    }

    private func tile(_ k: ContributionKind, sp: Speech, enabled: Bool) -> some View {
        Button {
            let r = model.report(k)
            guard r.sent else {
                withAnimation(.spring) { notice = r.problem }
                return
            }
            let mins = Int(k.lifetime / 60)
            withAnimation(.spring(response: 0.35, dampingFraction: 0.75)) {
                sent = LiveReportStyle.shared.title(kind: k, sp: sp) + (r.way.map { " · " + sp.shortName(way: $0) } ?? "")
                    + sp.t(en: " · fades in \(mins) min unless others confirm", ro: " · dispare în \(mins) min dacă nu confirmă alții")
            }
        } label: {
            VStack(alignment: .leading, spacing: 4) {
                Image(systemName: k.reportSymbol).font(.system(size: 28, weight: .bold))
                Spacer(minLength: 6)
                Text(LiveReportStyle.shared.title(kind: k, sp: sp).uppercased()).font(.body(19, .heavy)).fitLines(2, scale: 0.6)
                Text(LiveReportStyle.shared.hint(kind: k, sp: sp)).font(.body(12, .bold)).opacity(0.9).fitLines(2, scale: 0.8)
            }
            .foregroundStyle(k.onReportColor)
            .frame(maxWidth: .infinity, minHeight: 104, alignment: .leading)
            .padding(14)
            .background(k.reportColor.opacity(enabled ? 1 : 0.4), in: RoundedRectangle(cornerRadius: 22))
        }
        .buttonStyle(TilePress())
        .disabled(!enabled)
        .accessibilityLabel(LiveReportStyle.shared.title(kind: k, sp: sp))
    }
}

/// Tiles sink a little under the finger.
struct TilePress: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.scaleEffect(configuration.isPressed ? 0.95 : 1)
            .animation(.spring(response: 0.25, dampingFraction: 0.6), value: configuration.isPressed)
    }
}

/// Live reports near you as cards: the condition's colour and icon, where, how old, and "still true?".
struct NearbyReports: View {
    @Environment(AppModel.self) private var model
    var wayID: String? = nil
    var limit = 6
    var title: String? = nil

    var body: some View {
        let sp = model.speech
        let now = Date().epoch
        let here = model.recorder.lastPoint?.coordinate
        let reports = Array(PistioCore.shared.liveReportsNearby(contributions: model.contributions.all, resortId: model.map?.id,
                                                                 at: wayID == nil ? here : nil, now: now)
            .filter { wayID == nil || $0.wayId == wayID }.prefix(limit))
        if !reports.isEmpty {
            let canVote = model.canReport
            VStack(alignment: .leading, spacing: 10) {
                SectionLabel(text: title ?? sp.t(en: "Reported near you", ro: "Raportat lângă tine"))
                ForEach(reports) { c in card(c, sp: sp, now: now, canVote: canVote) }
            }
        }
    }

    private func card(_ c: Contribution, sp: Speech, now: Double, canVote: Bool) -> some View {
        let way = c.wayId.flatMap { model.map?.ways[$0] }
        let mine = c.authorId == model.userId
        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 12) {
                Image(systemName: c.kind.reportSymbol).font(.system(size: 18, weight: .bold)).foregroundStyle(c.kind.onReportColor)
                    .frame(width: 44, height: 44).background(RoundedRectangle(cornerRadius: 12).fill(c.kind.reportColor))
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Text(LiveReportStyle.shared.reportLabel(c: c, now: now, sp: sp)).font(.body(16, .heavy)).foregroundStyle(Color.brandNavy)
                    }
                    Text(LiveReportStyle.shared.confidence(c: c, now: now, sp: sp))
                        .font(.body(12, .bold)).foregroundStyle(Color.brandNavy.opacity(0.8))
                    if wayID == nil, let way { WayBadge(way: way) }
                }
                Spacer(minLength: 0)
                if let evidence = c.evidence, c.queuedVote == nil {
                    Label("\(evidence.confirmations)", systemImage: "person.2.fill").font(.body(12, .bold)).foregroundStyle(.secondary)
                }
            }
            if mine || canVote { HStack(spacing: 8) {
                Text(mine ? sp.t(en: "Your report", ro: "Raportul tău") : sp.t(en: "Still true?", ro: "Încă e așa?"))
                    .font(.body(13, .bold)).foregroundStyle(.secondary)
                Spacer(minLength: 0)
                if !mine {
                    Button { model.contributions.confirm(c.id, by: model.userId) } label: {
                        Label(sp.t(en: "Yes", ro: "Da"), systemImage: "hand.thumbsup.fill").font(.body(14, .bold))
                            .padding(.horizontal, 14).padding(.vertical, 9)
                            .background(Capsule().fill(Color.brandBlue)).foregroundStyle(.white)
                    }
                    .buttonStyle(.plain)
                    .disabled(c.confirmations.contains(model.userId))
                }
                Button { model.contributions.dispute(c.id, by: model.userId) } label: {
                    Label(mine ? sp.t(en: "Remove", ro: "Șterge") : sp.t(en: "Gone", ro: "Nu mai e"), systemImage: "xmark")
                        .font(.body(14, .bold)).padding(.horizontal, 14).padding(.vertical, 9)
                        .background(Capsule().stroke(Color.brandNavy.opacity(0.25), lineWidth: 1.5)).foregroundStyle(Color.brandNavy)
                }
                .buttonStyle(.plain)
            } }
        }
        .padding(14)
        .background(RoundedRectangle(cornerRadius: 20).fill(.white))
        .overlay(alignment: .leading) {
            UnevenRoundedRectangle(topLeadingRadius: 20, bottomLeadingRadius: 20).fill(c.kind.reportColor).frame(width: 6)
        }
        .shadow(color: Color.brandNavy.opacity(0.08), radius: 8, y: 3)
        .sensoryFeedback(.impact(weight: .light), trigger: c.confirmations.count + c.disputes.count)
    }
}

/// Waze for the mountain: big tiles you can hit with gloves on, one tap sends. The report is pinned to the
/// lift or slope you're on (or just the spot) and expires by itself. Below: what others reported nearby, with
/// "still there" / "gone" so stale reports die quickly.
struct LiveReportSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme

    var body: some View { trackedBody.tracked("LiveReportSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let here = model.recorder.lastPoint?.coordinate
        let pinned = model.map.flatMap { m in here.flatMap { PistioCore.shared.liveReportPin(map: m, at: $0) } }
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(sp.t(en: "Live report · one tap", ro: "Raport live · o atingere").uppercased())
                        .font(.body(13, .bold)).tracking(1.5)
                        .foregroundStyle(scheme == .dark ? Color.brandTeal : Color.brandBlue)
                    Text(sp.t(en: "What's happening?", ro: "Ce se întâmplă?").uppercased()).font(.display(30))
                    Label(here == nil ? sp.t(en: "Waiting for GPS…", ro: "Se caută GPS…")
                          : pinned.map { sp.t(en: "On ", ro: "Pe ") + sp.shortName(way: $0) } ?? sp.t(en: "At your spot", ro: "Unde ești acum"),
                          systemImage: "mappin.and.ellipse")
                        .font(.body(15)).foregroundStyle(.secondary).fitLines(2)
                }
                ReportTiles(onSent: { dismiss() })
                NearbyReports()
                Text(sp.t(en: "Shared with skiers at this resort, without your name or position. No signal? It's sent later.",
                          ro: "Se văd de schiorii din stațiune, fără numele sau poziția ta. Fără semnal? Se trimite mai târziu."))
                    .font(.caption).foregroundStyle(.secondary)
            }
            .padding(20)
        }
    }
}
