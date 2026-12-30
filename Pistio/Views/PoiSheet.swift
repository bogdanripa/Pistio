import SwiftUI
import Shared

/// A hut, bar, WC or ski rental: what it is, whether the toilets need stairs, and a one-tap report to fix that.
struct PoiSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let poi: PointOfInterest
    @State private var problem = false


    private var kind: String {
        switch poi.kind {
        case .restaurant: return texts.mountainRestaurant
        case .bar: return texts.barCaf
        case .toilets: return texts.toilets
        case .rental: return sentence(texts.poiRental)
        default: return sentence(model.speech.poiName(poi: poi, map: model.map))
        }
    }

    private var toiletLine: (String, Color) {
        let green = CardColor.pair(0x13915F, 0x4FD69C)
        if poi.toilets?.boolValue == false { return (texts.noToilets, .secondary) }
        if !poi.hasToilets { return (texts.toiletsNobodyHasSaidYet, .secondary) }
        if poi.toiletLevel == .slopeLevel {
            return poi.toiletSource == .inferred
                ? (texts.wcProbablyAtSlopeLevel, green)
                : (texts.wcAtSlopeLevelNo, green)
        }
        if poi.toiletLevel == .stairs { return (texts.wcUpOrDownStairs, .primary) }
        return (texts.wcStairsOrNotNobody, .secondary)
    }

    var body: some View { trackedBody.tracked("PoiSheet") }

    @ViewBuilder private var trackedBody: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(sentence(model.speech.poiName(poi: poi, map: model.map))).font(.title2.bold())
            Text(kind).foregroundStyle(.secondary)
            // Nobody goes to a ski rental for its toilets.
            if poi.kind != .rental { Text(toiletLine.0).font(.headline).foregroundStyle(toiletLine.1) }
            // From afar this previews the way, from a start picked on the map.
            Button {
                Analytics.tap("poi_take_me")
                model.takeMe(to: poi)
                dismiss()
            } label: {
                Text(texts.takeMeThere).font(.headline).frame(maxWidth: .infinity, minHeight: 38) // 52 with the button's own edges: gloves
            }
            .buttonStyle(.borderedProminent).tint(.brandBlue)
            .accessibilityIdentifier("takeMeThere")
            if let mine = MapPlaces.shared.added(poi: poi, all: model.contributions.all) {
                // Only on my map so far: there's nobody to correct, but I can take it back.
                UndoRow(sp: model.speech, undo: { dismiss(); model.undoFix(mine) }) {
                    FixHint(text: texts.placeByYou).frame(maxWidth: .infinity, alignment: .leading)
                }
            } else {
                if poi.kind != .rental {
                    Text(texts.beenToTheToiletsHere).font(.subheadline.weight(.semibold))
                    HStack {
                        Button(texts.slopeLevel) { Analytics.tap("toilets_slope_level"); model.reportToilets(at: poi, level: .slopeLevel) }
                        Button(texts.toiletStairs) { Analytics.tap("toilets_stairs"); model.reportToilets(at: poi, level: .stairs) }
                        Button(texts.toiletNone) { Analytics.tap("toilets_none"); model.reportToilets(at: poi, level: nil) }
                    }
                    .buttonStyle(.bordered)
                }
                Button { Analytics.tap("report_problem"); problem = true } label: { Label(texts.reportAProblem, systemImage: "flag") }
            }
            Spacer()
        }
        .padding()
        .sheet(isPresented: $problem) { ReportProblemSheet(poi: poi) }
    }
}
