import SwiftUI
import Shared

/// "Report a problem": wrong map, danger, wrong hut info, a bad community report or name, offensive
/// content, or the app misbehaving. About a slope or lift, a hut, or in general.
struct ReportProblemSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    var way: MapWay? = nil
    var poi: PointOfInterest? = nil
    var contributionId: String? = nil
    @State private var kind: ProblemKind?
    @State private var text = ""
    @State private var sent = false

    private var kinds: [ProblemKind] {
        let c = ProblemReport.companion
        return way != nil ? c.forWay : poi != nil ? c.forPoi : c.general
    }

    var body: some View { trackedBody.tracked("ReportProblemSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                // Header like Contribute: kicker, title, what it's about, close.
                HStack(alignment: .top) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(sp.t(en: "REPORT A PROBLEM", ro: "RAPORTEAZĂ O PROBLEMĂ")).font(.body(12, .bold)).tracking(1.5).foregroundStyle(Color.brandLink)
                        Text(sp.t(en: "WHAT'S WRONG?", ro: "CE NU E BINE?")).font(.display(30)).foregroundStyle(Color.brandInk)
                        if let way {
                            HStack(spacing: 6) {
                                Text(sp.t(en: "About", ro: "Despre")).font(.body(15, .semibold)).foregroundStyle(.secondary)
                                WayBadge(way: way)
                            }
                        } else if let poi {
                            Text(sp.t(en: "About ", ro: "Despre ") + sp.poiName(poi: poi, map: model.map)).font(.body(15, .semibold)).foregroundStyle(.secondary)
                        }
                    }
                    Spacer()
                    Button { dismiss() } label: {
                        Image(systemName: "xmark").font(.system(size: 15, weight: .bold)).foregroundStyle(Color.brandInk)
                            .frame(width: 36, height: 36).background(Circle().fill(Color(.secondarySystemGroupedBackground)))
                    }
                    .accessibilityLabel(sp.t(en: "Close", ro: "Închide"))
                }

                if sent {
                    HStack(spacing: 14) {
                        Image(systemName: "checkmark.circle.fill").font(.system(size: 40)).foregroundStyle(Color.brandTeal)
                            .symbolEffect(.bounce, value: sent)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(sp.t(en: "THANKS", ro: "MULȚUMIM")).font(.display(24)).foregroundStyle(.white)
                            Text(sp.t(en: "Reports like this keep Pistio right for everyone. We read every one.",
                                      ro: "Rapoartele ca acesta țin Pistio corect pentru toți. Le citim pe toate."))
                                .font(.body(14)).foregroundStyle(.white.opacity(0.85))
                        }
                    }
                    .padding(20).frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: 22, style: .continuous).fill(Brand.hero))
                    .transition(.scale(scale: 0.9).combined(with: .opacity))
                    Button { dismiss() } label: {
                        Text(sp.t(en: "Done", ro: "Gata")).font(.body(17, .bold)).frame(maxWidth: .infinity).padding(.vertical, 6)
                    }
                    .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).tint(.brandBlue)
                } else {
                    ForEach(kinds, id: \.self) { k in ProblemChoice(kind: k, selected: kind == k, sp: sp) { kind = k } }
                    TextField(sp.t(en: "Tell us more (optional)", ro: "Spune-ne mai multe (opțional)"), text: $text, axis: .vertical)
                        .lineLimit(3...6).font(.body(16))
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Color(.secondarySystemGroupedBackground)))
                    Button { withAnimation(.spring(response: 0.4, dampingFraction: 0.7)) { send() } } label: {
                        Text(sp.t(en: "Send report", ro: "Trimite raportul")).font(.body(17, .bold)).frame(maxWidth: .infinity).padding(.vertical, 6)
                    }
                    .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).tint(.brandBlue)
                    .disabled(kind == nil)
                    .sensoryFeedback(.success, trigger: sent)
                    Text(sp.t(en: "Your location is attached so we can find the spot.", ro: "Locația ta e atașată ca să găsim locul."))
                        .font(.body(12)).foregroundStyle(.secondary)
                }
            }
            .padding(20)
        }
        .background(Color(.systemGroupedBackground))
        .onAppear { if contributionId != nil { kind = .badReport } }
    }

    private func send() {
        guard let kind else { return }
        let coord = model.recorder.lastPoint?.coordinate ?? poi?.coordinate ?? way?.geometry.first
        model.problems.submit(ProblemReport.companion.create(
            kind: kind, text: text, authorId: model.userId, now: Date().epoch, resortId: model.map?.id,
            wayId: way?.id, poiId: poi?.id, contributionId: contributionId, coordinate: coord, client: ProblemReport.client))
        // Something someone added is wrong or offensive: stop showing it to me right away.
        if let contributionId, kind == .offensive || kind == .badReport {
            model.contributions.dispute(contributionId, by: model.userId)
        }
        sent = true
    }
}

/// One kind of problem as a card: icon, label, and (when picked) what it covers.
private struct ProblemChoice: View {
    let kind: ProblemKind
    let selected: Bool
    let sp: Speech
    let pick: () -> Void

    private var symbol: String {
        switch kind {
        case .mapWrong: return "map"
        case .danger: return "exclamationmark.triangle.fill"
        case .hutInfo: return "house"
        case .badReport: return "flag"
        case .offensive: return "hand.raised"
        case .appBug: return "ladybug"
        default: return "ellipsis.bubble"
        }
    }

    var body: some View {
        Button(action: pick) {
            HStack(alignment: .top, spacing: 12) {
                Image(systemName: symbol).font(.system(size: 17, weight: .bold))
                    .foregroundStyle(selected ? .white : (kind == .danger ? Color.brandSignal : Color.brandBlue))
                    .frame(width: 38, height: 38)
                    .background(RoundedRectangle(cornerRadius: 11).fill(selected ? Color.brandBlue : Color.brandBlue.opacity(0.1)))
                VStack(alignment: .leading, spacing: 3) {
                    Text(kind.label(sp: sp)).font(.body(16, .bold)).foregroundStyle(Color.brandInk).multilineTextAlignment(.leading)
                    if selected, !kind.hint(sp: sp).isEmpty {
                        Text(kind.hint(sp: sp)).font(.body(13)).multilineTextAlignment(.leading)
                            .foregroundStyle(kind == .danger ? Color.brandSignal : .secondary)
                    }
                }
                Spacer(minLength: 0)
                Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(selected ? Color.brandBlue : Color.secondary.opacity(0.5)).font(.system(size: 20))
            }
            .padding(12)
            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Color(.secondarySystemGroupedBackground)))
            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(selected ? Color.brandBlue : .clear, lineWidth: 2))
        }
        .buttonStyle(.plain)
        .sensoryFeedback(.selection, trigger: selected)
    }
}

extension ProblemReport {
    /// "ios 1.0.7": which app a report came from.
    static var client: String { "ios " + (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "") }
}
