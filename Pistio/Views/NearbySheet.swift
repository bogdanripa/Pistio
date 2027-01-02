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
                Text("\(number)").font(.system(size: 17, weight: .heavy)).foregroundStyle(.white) // sized by its circle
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
    @Environment(\.dynamicTypeSize) private var typeSize
    let panel: Navigator.NearbyPanel

    var body: some View { trackedBody.tracked("NearbySheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: typeSize.isAccessibilitySize ? .top : .center) {
                // Largest text: the icon goes, so the words stay whole ("apropiere" broke on an iPhone SE).
                Group {
                    if typeSize.isAccessibilitySize { Text(title) }
                    else { Label(title, systemImage: panel.need == .toilets ? "toilet" : "fork.knife") }
                }
                    .font(.title3.weight(.bold))
                    .foregroundStyle(Color.brandInk)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer()
                Button { Analytics.tap("nearby_close"); model.navigator.nearbyPanel = nil } label: {
                    Image(systemName: "xmark.circle.fill").font(.title2).foregroundStyle(Color(uiColor: .secondaryLabel))
                }
                .accessibilityLabel(texts.close)
            }
            if panel.away {
                Text(sp.texts.youreNotInYetSo(area: panel.area))
                    .font(.footnote)
                    .foregroundStyle(Color(uiColor: .secondaryLabel))
            }
            if panel.options.isEmpty {
                Text(panel.summary).font(.body).foregroundStyle(Color.brandInk)
                add
                Spacer(minLength: 0)
            } else {
                ScrollView {
                    VStack(spacing: 10) {
                        ForEach(Array(panel.options.enumerated()), id: \.offset) { i, o in row(i + 1, o) }
                        add
                    }
                }
            }
        }
        .padding(20)
        .background(Color.brandPaper)
    }

    /// Standing at one that isn't in the list.
    @ViewBuilder private var add: some View {
        if !panel.away {
            AddPlaceRow(text: panel.need == .toilets ? model.speech.texts.addToiletsHere : model.speech.texts.addRestaurantHere,
                        kind: panel.need == .toilets ? .toilets : .restaurant)
        }
    }

    private var title: String {
        let sp = model.speech
        return panel.need == .toilets ? sp.texts.nearestToilets
            : sp.texts.nearestPlacesToEat
    }

    private func row(_ n: Int, _ o: NearbyOption) -> some View {
        let sp = model.speech
        // Largest text: number, words and button one under the other, each with the row's whole width.
        let large = typeSize.isAccessibilitySize
        let layout = large ? AnyLayout(VStackLayout(alignment: .leading, spacing: 10)) : AnyLayout(HStackLayout(spacing: 12))
        return layout {
            Text("\(n)")
                .font(.system(size: 17, weight: .heavy)).foregroundStyle(.white) // sized by its circle
                .frame(width: 30, height: 30)
                .background(Color.brandBlue, in: Circle())
            VStack(alignment: .leading, spacing: 2) {
                Text(Nearby.shared.title(option: o, s: sp))
                    .font(.body.weight(.semibold)).foregroundStyle(Color.brandInk).fitName()
                Text(Nearby.shared.detail(option: o, need: panel.need, s: sp, away: panel.away))
                    .font(.subheadline).foregroundStyle(Color(uiColor: .secondaryLabel))
            }
            if !large { Spacer(minLength: 8) }
            do {
                // Away it shows the way from the middle of the area; guidance starts on arrival.
                Button((panel.away ? sp.texts.showTheWay : sp.texts.takeMeThere).replacingOccurrences(of: "-", with: "\u{2011}")) { // never "Emmène-/moi"
                    Analytics.tap("nearby_take_me", ["away": panel.away]); model.navigator.go(to: o)
                }
                    .buttonStyle(.borderedProminent)
                    .tint(Color.brandBlue)
                    .font(.subheadline.weight(.semibold))
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.brandTile, in: RoundedRectangle(cornerRadius: 14))
    }
}
