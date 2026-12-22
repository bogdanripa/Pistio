import SwiftUI
import Shared

/// Numbered pin for a Toilets / Food result, matching its row in the list.
struct NearbyPin: View {
    let number: Int
    let need: Need

    var body: some View {
        VStack(spacing: 0) {
            ZStack {
                Circle().fill(Color.brandBlue)
                Circle().stroke(.white, lineWidth: 3)
                Text("\(number)").font(.headline.weight(.heavy)).foregroundStyle(.white)
            }
            .frame(width: 34, height: 34)
            Triangle().fill(.white).frame(width: 12, height: 8)
        }
        .shadow(color: .black.opacity(0.3), radius: 3, y: 2)
    }
}

private struct Triangle: Shape {
    func path(in r: CGRect) -> Path {
        Path { p in
            p.move(to: CGPoint(x: r.minX, y: r.minY)); p.addLine(to: CGPoint(x: r.maxX, y: r.minY))
            p.addLine(to: CGPoint(x: r.midX, y: r.maxY)); p.closeSubpath()
        }
    }
}

/// Nearest toilets / food: a short list the skier can read with gloves on, each row with "Take me there".
struct NearbySheet: View {
    @Environment(AppModel.self) private var model
    let panel: Navigator.NearbyPanel

    var body: some View { trackedBody.tracked("NearbySheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Label(title, systemImage: panel.need == .toilets ? "toilet" : "fork.knife")
                    .font(.title3.weight(.bold))
                    .foregroundStyle(Color.brandInk)
                Spacer()
                Button { model.navigator.nearbyPanel = nil } label: {
                    Image(systemName: "xmark.circle.fill").font(.title2).foregroundStyle(.secondary)
                }
                .accessibilityLabel(tr("Close", "Închide"))
            }
            if panel.away {
                Text(sp.t(en: "You're not in \(panel.area) yet, so times are from the middle of the area.",
                          ro: "Încă nu ești în \(panel.area), așa că timpii sunt din mijlocul domeniului."))
                    .font(.footnote)
                    .foregroundStyle(Color(uiColor: .secondaryLabel))
            }
            if panel.options.isEmpty {
                Text(panel.summary).font(.body).foregroundStyle(Color.brandInk)
                Spacer(minLength: 0)
            } else {
                ScrollView {
                    VStack(spacing: 10) {
                        ForEach(Array(panel.options.enumerated()), id: \.offset) { i, o in row(i + 1, o) }
                    }
                }
            }
        }
        .padding(20)
        .background(Color(uiColor: .systemBackground))
    }

    private var title: String {
        let sp = model.speech
        return panel.need == .toilets ? sp.t(en: "Nearest toilets", ro: "Cele mai apropiate toalete")
            : sp.t(en: "Nearest places to eat", ro: "Cele mai apropiate locuri de mâncat")
    }

    private func row(_ n: Int, _ o: NearbyOption) -> some View {
        let sp = model.speech
        return HStack(spacing: 12) {
            Text("\(n)")
                .font(.headline.weight(.heavy)).foregroundStyle(.white)
                .frame(width: 30, height: 30)
                .background(Color.brandBlue, in: Circle())
            VStack(alignment: .leading, spacing: 2) {
                Text(Nearby.shared.title(option: o, s: sp))
                    .font(.body.weight(.semibold)).foregroundStyle(Color.brandInk).lineLimit(2)
                Text(Nearby.shared.detail(option: o, need: panel.need, s: sp, away: panel.away))
                    .font(.subheadline).foregroundStyle(Color(uiColor: .secondaryLabel))
            }
            Spacer(minLength: 8)
            do {
                // Away it shows the way from the middle of the area; guidance starts on arrival.
                Button(panel.away ? sp.t(en: "Show the way", ro: "Arată drumul") : sp.t(en: "Take me there", ro: "Du-mă acolo")) { model.navigator.go(to: o) }
                    .buttonStyle(.borderedProminent)
                    .tint(Color.brandBlue)
                    .font(.subheadline.weight(.semibold))
            }
        }
        .padding(12)
        .background(Color(uiColor: .secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14))
    }
}
