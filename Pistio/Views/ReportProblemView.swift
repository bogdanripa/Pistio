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

    var body: some View {
        let sp = model.speech
        NavigationStack {
            Form {
                if sent {
                    Section {
                        Text(sp.t(en: "Thanks! Reports like this keep Pistio right for everyone. We'll look at it.",
                                  ro: "Mulțumim! Rapoartele ca acesta țin Pistio corect pentru toți. Ne uităm."))
                            .font(.body(16, .bold))
                    }
                } else {
                    if let about = way.map({ sp.shortName(way: $0) }) ?? poi.map({ $0.name ?? $0.displayName }) {
                        Section { Text(sp.t(en: "About \(about)", ro: "Despre \(about)")).foregroundStyle(.secondary) }
                    }
                    Section {
                        ForEach(kinds, id: \.self) { k in
                            Button { kind = k } label: {
                                HStack(alignment: .top) {
                                    Image(systemName: kind == k ? "largecircle.fill.circle" : "circle").foregroundStyle(Color.brandBlue)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(k.label(sp: sp)).font(.body(16, .semibold)).foregroundStyle(Color.brandNavy)
                                        if kind == k, !k.hint(sp: sp).isEmpty {
                                            Text(k.hint(sp: sp)).font(.body(13)).foregroundStyle(k == .danger ? Color.brandSignal : .secondary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Section {
                        TextField(sp.t(en: "What's wrong? (optional)", ro: "Ce nu e în regulă? (opțional)"), text: $text, axis: .vertical)
                            .lineLimit(3...6)
                    } footer: {
                        Text(sp.t(en: "Reports stay on your phone until Pistio's servers are live, then they're sent.",
                                  ro: "Rapoartele rămân pe telefon până pornesc serverele Pistio, apoi se trimit."))
                    }
                }
            }
            .navigationTitle(sp.t(en: "Report a problem", ro: "Raportează o problemă"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(sent ? sp.t(en: "Done", ro: "Gata") : sp.t(en: "Cancel", ro: "Anulează")) { dismiss() }
                }
                if !sent {
                    ToolbarItem(placement: .confirmationAction) {
                        Button(sp.t(en: "Send", ro: "Trimite")) { send() }.disabled(kind == nil)
                    }
                }
            }
        }
        .onAppear { if contributionId != nil { kind = .badReport } }
    }

    private func send() {
        guard let kind else { return }
        let coord = model.recorder.lastPoint?.coordinate ?? poi?.coordinate ?? way?.geometry.first
        model.problems.submit(ProblemReport.companion.create(
            kind: kind, text: text, authorId: model.userId, now: Date().epoch, resortId: model.map?.id,
            wayId: way?.id, poiId: poi?.id, contributionId: contributionId, coordinate: coord, client: "ios 0.1.0"))
        // Something someone added is wrong or offensive: stop showing it to me right away.
        if let contributionId, kind == .offensive || kind == .badReport {
            model.contributions.dispute(contributionId, by: model.userId)
        }
        sent = true
    }
}
