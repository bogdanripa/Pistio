import SwiftUI
import Shared

/// A hut, bar or WC: what it is, whether the toilets need stairs, and a one-tap report to fix that.
struct PoiSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let poi: PointOfInterest
    @State private var problem = false

    private func t(_ en: String, _ ro: String) -> String { model.speech.t(en: en, ro: ro) }

    private var kind: String {
        switch poi.kind {
        case .restaurant: return t("Mountain restaurant", "Restaurant pe munte")
        case .bar: return t("Bar / café", "Bar / cafenea")
        case .toilets: return t("Toilets", "Toalete")
        default: return sentence(model.speech.poiName(poi: poi, map: model.map))
        }
    }

    private var toiletLine: (String, Color) {
        let green = Color(argb: PisteMapStyle.shared.WC_SLOPE_LEVEL)
        if poi.toilets?.boolValue == false { return (t("No toilets", "Fără toalete"), .secondary) }
        if !poi.hasToilets { return (t("Toilets: nobody has said yet", "Toalete: încă nu știm"), .secondary) }
        if poi.toiletLevel == .slopeLevel {
            return poi.toiletSource == .inferred
                ? (t("WC probably at slope level (step-free)", "WC probabil la nivelul pârtiei (fără trepte)"), green)
                : (t("WC at slope level: no stairs", "WC la nivelul pârtiei: fără scări"), green)
        }
        if poi.toiletLevel == .stairs { return (t("WC up or down stairs", "WC pe scări"), .primary) }
        return (t("WC: stairs or not? Nobody has said yet", "WC: cu scări sau nu? Încă nu știm"), .secondary)
    }

    var body: some View { trackedBody.tracked("PoiSheet") }

    @ViewBuilder private var trackedBody: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(sentence(model.speech.poiName(poi: poi, map: model.map))).font(.title2.bold())
            Text(kind).foregroundStyle(.secondary)
            Text(toiletLine.0).font(.headline).foregroundStyle(toiletLine.1)
            // Directions only when I'm there (not exploring from afar).
            if model.onLocation {
                Button {
                    model.navigator.navigate(to: poi.coordinate, name: model.speech.poiName(poi: poi, map: model.map), overview: true)
                    dismiss()
                } label: {
                    Text(t("Take me there", "Du-mă acolo")).frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .accessibilityIdentifier("takeMeThere")
            }
            Text(t("Been to the toilets here?", "Ai fost la toaleta de aici?")).font(.subheadline.weight(.semibold))
            HStack {
                Button(t("Slope level", "La nivel")) { model.reportToilets(at: poi, level: .slopeLevel) }
                Button(t("Stairs", "Scări")) { model.reportToilets(at: poi, level: .stairs) }
                Button(t("None", "Nu are")) { model.reportToilets(at: poi, level: nil) }
            }
            .buttonStyle(.bordered)
            Button { problem = true } label: { Label(t("Report a problem", "Raportează o problemă"), systemImage: "flag") }
            Spacer()
        }
        .padding()
        .sheet(isPresented: $problem) { ReportProblemSheet(poi: poi) }
    }
}
