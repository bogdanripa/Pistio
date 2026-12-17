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

/// Waze for the mountain: big tiles you can hit with gloves on, one tap sends. The report is pinned to the
/// lift or slope you're on (or just the spot) and expires by itself. Below: what others reported nearby, with
/// "still there" / "gone" so stale reports die quickly.
struct LiveReportSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @State private var sent: String?

    var body: some View {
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
                        .font(.body(15)).foregroundStyle(.secondary).lineLimit(1)
                }
                if let sent {
                    HStack(spacing: 14) {
                        Image(systemName: "checkmark.circle.fill").font(.system(size: 40)).foregroundStyle(Color.brandTeal)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(sp.t(en: "Sent", ro: "Trimis").uppercased()).font(.display(24)).foregroundStyle(.white)
                            Text(sent).font(.body(15)).foregroundStyle(.white.opacity(0.85))
                        }
                        Spacer(minLength: 0)
                    }
                    .padding(20)
                    .background(Brand.hero, in: RoundedRectangle(cornerRadius: 22))
                    .task {
                        try? await Task.sleep(for: .seconds(2.5))
                        dismiss()
                    }
                } else {
                    LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                        ForEach(PistioCore.shared.liveReportKinds, id: \.self) { k in
                            tile(k, sp: sp, enabled: here != nil && model.map != nil)
                        }
                    }
                    nearby(sp: sp, here: here)
                }
                Text(sp.t(en: "Reports are shared with skiers here and expire on their own. Wrong map data? Use Report a problem.",
                          ro: "Rapoartele se văd de schiorii din zonă și expiră singure. Date greșite pe hartă? Folosește Raportează o problemă."))
                    .font(.caption).foregroundStyle(.secondary)
            }
            .padding(20)
        }
    }

    private func tile(_ k: ContributionKind, sp: Speech, enabled: Bool) -> some View {
        Button {
            let r = model.report(k)
            guard r.sent else { return }
            let mins = Int(k.lifetime / 60)
            sent = LiveReportStyle.shared.title(kind: k, sp: sp) + (r.way.map { " · " + sp.shortName(way: $0) } ?? "")
                + sp.t(en: " · fades in \(mins) min unless others confirm", ro: " · dispare în \(mins) min dacă nu confirmă alții")
        } label: {
            VStack(alignment: .leading, spacing: 4) {
                Image(systemName: k.reportSymbol).font(.system(size: 28, weight: .bold))
                Spacer(minLength: 6)
                Text(LiveReportStyle.shared.title(kind: k, sp: sp).uppercased()).font(.body(19, .heavy)).lineLimit(1).minimumScaleFactor(0.7)
                Text(LiveReportStyle.shared.hint(kind: k, sp: sp)).font(.body(12, .bold)).opacity(0.9).lineLimit(1)
            }
            .foregroundStyle(k.onReportColor)
            .frame(maxWidth: .infinity, minHeight: 104, alignment: .leading)
            .padding(14)
            .background(k.reportColor.opacity(enabled ? 1 : 0.4), in: RoundedRectangle(cornerRadius: 22))
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .accessibilityLabel(LiveReportStyle.shared.title(kind: k, sp: sp))
    }

    @ViewBuilder private func nearby(sp: Speech, here: Coordinate?) -> some View {
        let now = Date().epoch
        let reports = Array(PistioCore.shared.liveReportsNearby(contributions: model.contributions.all, resortId: model.map?.id,
                                                                 at: here, now: now).prefix(6))
        if !reports.isEmpty {
            SectionLabel(text: sp.t(en: "Reported near you", ro: "Raportat lângă tine")).padding(.top, 6)
            ForEach(reports) { c in
                let way = c.wayId.flatMap { model.map?.ways[$0] }
                HStack(spacing: 12) {
                    Image(systemName: c.kind.reportSymbol).font(.system(size: 18, weight: .bold)).foregroundStyle(c.kind.onReportColor)
                        .frame(width: 40, height: 40).background(Circle().fill(c.kind.reportColor))
                    VStack(alignment: .leading, spacing: 1) {
                        Text(LiveReportStyle.shared.title(kind: c.kind, sp: sp)).font(.body(16, .bold))
                        Text([way.map { sp.shortName(way: $0) }, LiveReportStyle.shared.age(seconds: now - c.createdAt, sp: sp),
                              c.confirmations.count > 1 ? sp.t(en: "\(c.confirmations.count) skiers", ro: "\(c.confirmations.count) schiori") : nil]
                            .compactMap { $0 }.joined(separator: " · "))
                            .font(.caption).foregroundStyle(.secondary).lineLimit(1)
                    }
                    Spacer(minLength: 0)
                    if c.authorId != model.userId {
                        Button(sp.t(en: "Still there", ro: "Încă e")) { model.contributions.confirm(c.id, by: model.userId) }
                            .buttonStyle(.borderedProminent).controlSize(.large)
                    }
                    Button(sp.t(en: "Gone", ro: "Nu mai e")) { model.contributions.dispute(c.id, by: model.userId) }
                        .buttonStyle(.bordered).controlSize(.large)
                }
            }
        }
    }
}
