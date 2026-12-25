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
            Text(model.speech.shortName(way: way)).font(.body(13, .bold)).foregroundStyle(Color.brandNavy).fitName()
                .fixedSize(horizontal: false, vertical: true) // all its lines: without it a long name got two and "…"
        }
        .padding(.leading, 4).padding(.trailing, 10).padding(.vertical, 4)
        .background(RoundedRectangle(cornerRadius: 14).fill(Color.brandPowder))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(Color.brandNavy.opacity(0.08)))
        .dynamicTypeSize(...DynamicTypeSize.accessibility3) // bigger, "Gspielkopfabfahrt" is wider than a small phone and breaks
    }
}

/// The one-tap grid about `way` (nil: the spot): eight big colour tiles, 2 per row, usable with gloves. A tap sends and
/// buzzes; the tile stays ticked, and the line above the grid says where the report is now.
struct ReportTiles: View {
    @Environment(AppModel.self) private var model
    let way: MapWay?
    /// Why a tap sent nothing (no position yet, already reported): shown, never silent.
    @State private var notice: String?
    @State private var taps = 0

    var body: some View {
        let sp = model.speech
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
            SentReport(way: way)
            let kinds = LiveReports.shared.order(way: way)
            EvenPairs(count: kinds.count) { tile(kinds[$0], sp: sp) }
        }
        .sensoryFeedback(.success, trigger: taps)
        .sensoryFeedback(.warning, trigger: notice) { _, new in new != nil }
    }

    private func tile(_ k: ContributionKind, sp: Speech) -> some View {
        let on = LiveReports.shared.mine(contributions: model.contributions.all, user: model.userId, resortId: model.map?.id,
                                         wayId: way?.id, kind: k, now: Date().epoch) != nil
        return Button {
            Analytics.tap("live_report", ["kind": k.name, "way": way?.id])
            var problem: String?
            withAnimation(.spring(response: 0.35, dampingFraction: 0.75)) {
                let r = model.report(k, way: way)
                problem = r.sent ? nil : r.problem
                if r.sent { taps += 1 }
                notice = problem
            }
        } label: {
            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Image(systemName: k.reportSymbol).font(.system(size: 28, weight: .bold))
                    Spacer(minLength: 0)
                    if on { Image(systemName: "checkmark.circle.fill").font(.system(size: 26, weight: .bold)) }
                }
                Spacer(minLength: 6)
                Text(LiveReportStyle.shared.title(kind: k, sp: sp).uppercased()).font(.body(19, .heavy)).fitLines(2, scale: 0.6)
                Text(LiveReportStyle.shared.hint(kind: k, sp: sp)).font(.body(12, .bold)).opacity(0.9).fitLines(2, scale: 0.8)
            }
            .foregroundStyle(k.onReportColor)
            .frame(maxWidth: .infinity, minHeight: 104, maxHeight: .infinity, alignment: .leading)
            .padding(14)
            .background(k.reportColor, in: RoundedRectangle(cornerRadius: 22))
            .overlay(RoundedRectangle(cornerRadius: 22).strokeBorder(Color.brandTeal, lineWidth: on ? 4 : 0))
        }
        .buttonStyle(TilePress())
        .accessibilityLabel(LiveReportStyle.shared.title(kind: k, sp: sp))
        .accessibilityValue(on ? sp.texts.sent : "")
        .accessibilityIdentifier("report.\(k.name)")
    }
}

/// My newest report about `way` (nil: the spot): where it is now (with the others, or still on this phone) and Undo.
/// It comes from the saved report, so it's still there when the sheet opens again, and it changes once it's sent.
struct SentReport: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize
    let way: MapWay?

    var body: some View {
        let sp = model.speech
        if let c = LiveReports.shared.latestMine(contributions: model.contributions.all, user: model.userId, resortId: model.map?.id,
                                                 wayId: way?.id, now: Date().epoch) {
            // Largest text: Undo under the words ("Anulează" broke in two beside them on an iPhone SE).
            let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 12))
            layout {
                Image(systemName: "checkmark.circle.fill").font(.system(size: 24)).foregroundStyle(Color.brandTeal).accessibilityHidden(true)
                Text(SlopeCard.shared.sentLine(c: c, way: way, online: Connectivity.shared.online, sp: sp))
                    .font(.body(14, .semibold)).foregroundStyle(.white).fitLines(nil).padding(.vertical, 8)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityIdentifier("reportThanks")
                Button {
                    Analytics.tap("report_undo")
                    Diag.log("report", "undo", ["kind": c.kind.name, "way": c.wayId])
                    withAnimation(.snappy) { model.contributions.dispute(c.id, by: model.userId) }
                } label: {
                    Text(SlopeCard.shared.undo(sp: sp)).font(.body(14, .heavy)).foregroundStyle(Color.brandTeal)
                        .padding(.horizontal, typeSize.isAccessibilitySize ? 0 : 10).frame(minWidth: 48, minHeight: 48).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("reportUndo")
            }
            .padding(.leading, 16).padding(.trailing, 6).padding(.vertical, typeSize.isAccessibilitySize ? 12 : 6)
            .background(Color.brandNavy, in: RoundedRectangle(cornerRadius: 16))
            .transition(.scale(scale: 0.95).combined(with: .opacity))
            .accessibilityElement(children: .contain)
        }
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
    @Environment(\.dynamicTypeSize) private var typeSize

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
                SectionLabel(text: title ?? sp.texts.reportedNearYou)
                ForEach(reports) { c in card(c, sp: sp, now: now, canVote: canVote) }
            }
        }
    }

    private func card(_ c: Contribution, sp: Speech, now: Double, canVote: Bool) -> some View {
        let way = c.wayId.flatMap { model.map?.ways[$0] }
        let mine = c.authorId == model.userId
        // Largest text: one thing under the other ("Șterge" broke in two beside "Ce ai anunțat" on an iPhone SE).
        let large = typeSize.isAccessibilitySize
        let head = large ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 12))
        let ask = large ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
        return VStack(alignment: .leading, spacing: 12) {
            head {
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
                if !large { Spacer(minLength: 0) }
                if let evidence = c.evidence, c.queuedVote == nil {
                    Label("\(evidence.confirmations)", systemImage: "person.2.fill").font(.body(12, .bold)).foregroundStyle(.secondary)
                }
            }
            if mine || canVote { ask {
                Text(mine ? sp.texts.yourReport : sp.texts.stillTrue)
                    .font(.body(13, .bold)).foregroundStyle(.secondary)
                if !large { Spacer(minLength: 0) }
                if !mine {
                    Button { Analytics.tap("report_still_true", ["kind": c.kind.name]); model.contributions.confirm(c.id, by: model.userId) } label: {
                        Label(sp.texts.yesLabel, systemImage: "hand.thumbsup.fill").font(.body(14, .bold))
                            .padding(.horizontal, 14).frame(minHeight: 48)
                            .background(Capsule().fill(Color.brandBlue)).foregroundStyle(.white)
                    }
                    .buttonStyle(.plain)
                    .disabled(c.confirmations.contains(model.userId))
                }
                Button { Analytics.tap("report_gone", ["kind": c.kind.name, "mine": mine]); model.contributions.dispute(c.id, by: model.userId) } label: {
                    Label(mine ? sp.texts.remove : sp.texts.gone, systemImage: "xmark")
                        .font(.body(14, .bold)).padding(.horizontal, 14).frame(minHeight: 48)
                        .background(Capsule().stroke(Color.brandNavy.opacity(0.25), lineWidth: 1.5)).foregroundStyle(Color.brandNavy)
                }
                .buttonStyle(.plain)
            } }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 20).fill(.white))
        .overlay(alignment: .leading) {
            UnevenRoundedRectangle(topLeadingRadius: 20, bottomLeadingRadius: 20).fill(c.kind.reportColor).frame(width: 6)
        }
        .compositingGroup() // the shadow of the shape only, not of the words on it
        .shadow(color: Color.brandNavy.opacity(0.08), radius: 8, y: 3)
        .sensoryFeedback(.impact(weight: .light), trigger: c.confirmations.count + c.disputes.count)
    }
}

/// Waze for the mountain: big tiles you can hit with gloves on, one tap sends. The title is what the report is about:
/// the lift or slope you're on (or just the spot), with what else is close by when GPS picked the wrong one. The tapped
/// tile stays ticked with where the report is now and an Undo. Below: what others reported nearby, with "still there" /
/// "gone" so stale reports die quickly.
struct LiveReportSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.colorScheme) private var scheme
    /// Picked instead of what GPS says: kept until the sheet closes.
    @State private var picked: MapWay?

    var body: some View { trackedBody.tracked("LiveReportSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let here = model.recorder.lastPoint?.coordinate
        let way = picked ?? model.map.flatMap { m in here.flatMap { PistioCore.shared.liveReportPin(map: m, at: $0) } }
        let others = model.map.flatMap { m in here.map { PistioCore.shared.liveReportOthers(map: m, at: $0, chosen: way) } } ?? []
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(SlopeCard.shared.reportAt(sp: sp))
                        .font(.body(13, .bold)).tracking(1.5)
                        .foregroundStyle(scheme == .dark ? Color.brandTeal : Color.brandBlue)
                    Text((here == nil ? sp.texts.waitingForGps
                          : way.map { sp.shortName(way: $0) } ?? SlopeCard.shared.yourSpot(sp: sp)).uppercased())
                        .font(.display(30)).fitLines(nil)
                        .accessibilityAddTraits(.isHeader).accessibilityIdentifier("reportDestination")
                }
                if !others.isEmpty {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(SlopeCard.shared.notThere(sp: sp)).font(.body(13, .bold)).foregroundStyle(.secondary)
                        ChipFlow(spacing: 8) {
                            ForEach(others, id: \.id) { w in
                                Button {
                                    Analytics.tap("report_destination", ["way": w.id])
                                    withAnimation(.snappy) { picked = w }
                                } label: { WayBadge(way: w).frame(minHeight: 48).contentShape(Rectangle()) }
                                .buttonStyle(.plain)
                                .accessibilityIdentifier("reportOther")
                            }
                        }
                    }
                }
                ReportTiles(way: way)
                NearbyReports()
                AddPlaceRow(text: sp.texts.addPlaceHere)
                Text(sp.texts.sharedWithSkiersAtThis)
                    .font(.caption).foregroundStyle(.secondary)
            }
            .padding(20)
        }
    }
}
