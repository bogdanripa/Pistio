import CoreLocation
import SwiftUI
import Shared

/// "Add a restaurant or toilets here": a quiet link where they look for one, and what they just added, with Undo.
/// `kind`: what they were looking for.
struct AddPlaceRow: View {
    @Environment(AppModel.self) private var model
    let text: String
    var kind: PointOfInterest.Kind?
    @State private var adding = false
    @State private var added = 0

    var body: some View {
        let sp = model.speech
        VStack(alignment: .leading, spacing: 4) {
            ForEach(MapPlaces.shared.justAdded(all: model.contributions.all, resortId: model.map?.id, now: Date().epoch)) { c in
                if let m = MapPlaces.shared.place(c: c) {
                    UndoRow(sp: sp, undo: { model.undoFix(c) }) {
                        HStack(spacing: 8) {
                            Image(systemName: "checkmark.circle.fill").font(.system(size: 20)).foregroundStyle(Color.brandLink).accessibilityHidden(true)
                            Text(sp.texts.placeAdded(name: MapPlaces.shared.title(m: m, sp: sp))).font(.body(15, .bold)).fitLines(nil)
                        }
                        .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                        .accessibilityElement(children: .combine)
                        .accessibilityIdentifier("placeAdded")
                    }
                }
            }
            MissingLink(text: text) { Analytics.tap("place_missing"); adding = true }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .sensoryFeedback(.success, trigger: added)
        .sheet(isPresented: $adding) {
            PlaceSheet(first: kind) { m, at in model.addPlace(m, at: at); added += 1 }
        }
    }
}

/// "What's here?": a restaurant, bar or toilets, right where they stand. Only that is needed; the name and the toilets are extras.
private struct PlaceSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let send: (MissingPlace, Coordinate) -> Void
    @State private var kind: PointOfInterest.Kind?
    @State private var name = ""
    @State private var toilets: ToiletAnswer?
    @State private var opened = Date().epoch
    @State private var finder = SpotFinder()

    init(first: PointOfInterest.Kind?, send: @escaping (MissingPlace, Coordinate) -> Void) {
        self.send = send
        _kind = State(initialValue: first)
    }

    var body: some View { trackedBody.tracked("PlaceSheet") }

    private var trackedBody: some View {
        let sp = model.speech
        let spot = MapPlaces.shared.spot(map: model.map, fixes: [model.recorder.lastPoint, finder.fix].compactMap { $0 },
                                         opened: opened, now: Date().epoch, gaveUp: finder.gaveUp)
        let place = kind.map { MissingPlace(kind: $0, name: name, toilets: toilets) }
        let known = model.map.flatMap { map in place.flatMap { p in spot.at.flatMap { MapPlaces.shared.known(map: map, m: p, at: $0) } } }
        let retry = spot.state == .unsure
        return NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(sp.texts.somethingMissing.uppercased()).font(.body(12, .heavy)).tracking(1.5).foregroundStyle(Color.brandLink).fitLines(nil)
                        Text(sp.texts.whatsHere.uppercased()).font(.display(30)).foregroundStyle(Color.brandInk)
                            .fitLines(nil).accessibilityAddTraits(.isHeader)
                        Text(spot.text(sp: sp)).font(.body(15, .semibold)).foregroundStyle(.secondary).fitLines(nil).accessibilityIdentifier("placeSpot")
                    }
                    ChipFlow(spacing: 10) {
                        pick(.restaurant, sp.texts.placeRestaurant, "fork.knife")
                        pick(.toilets, sp.texts.toilets, "toilet.fill")
                        pick(.bar, sp.texts.barCaf, "cup.and.saucer.fill")
                    }
                    if let kind { extras(food: MapPlaces.shared.isFood(kind: kind), sp: sp) }
                    if let known, let map = model.map {
                        Text(MapPlaces.shared.knownText(p: known, map: map, sp: sp)).font(.body(15, .bold)).foregroundStyle(Color.brandInk).fitLines(nil)
                            .padding(14).frame(maxWidth: .infinity, alignment: .leading)
                            .background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16))
                            .accessibilityIdentifier("placeKnown")
                    } else {
                        FixHint(text: sp.texts.placeShared)
                    }
                    Button {
                        Analytics.tap("add_place", ["retry": retry])
                        if retry { finder.look() } else if let place, let at = spot.at { send(place, at); dismiss() }
                    } label: {
                        Text(retry ? sp.texts.tryAgain : sp.texts.addToMap).font(.body(17, .heavy)).frame(maxWidth: .infinity, minHeight: 44)
                    }
                    .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).tint(.brandBlue)
                    .disabled(!retry && (place == nil || spot.at == nil || known != nil))
                    .accessibilityIdentifier("placeSend")
                }
                .padding(.horizontal, 20).padding(.bottom, 24)
            }
            .scrollDismissesKeyboard(.interactively)
            .background(Color(uiColor: .systemGroupedBackground))
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(sp.texts.cancel) { Analytics.tap("add_place_cancel"); dismiss() } } }
            .navigationBarTitleDisplayMode(.inline)
        }
        .onAppear { finder.look() }
    }

    @ViewBuilder private func extras(food: Bool, sp: Speech) -> some View {
        if food { FixField(prompt: sp.texts.placeName, text: $name, limit: 60, lines: 1...3, name: true).accessibilityIdentifier("placeName") }
        VStack(alignment: .leading, spacing: 8) {
            Text(food ? sp.texts.placeToilets : sp.texts.placeStairs).font(.body(15, .bold)).foregroundStyle(Color.brandInk).fitLines(nil)
            ChipFlow(spacing: 10) {
                answer(.slopeLevel, food ? sp.texts.slopeLevel : sp.texts.placeNoStairs)
                answer(.stairs, sp.texts.toiletStairs)
                if food { answer(.noToilets, sp.texts.toiletNone) }
            }
        }
    }

    private func pick(_ k: PointOfInterest.Kind, _ text: String, _ symbol: String) -> some View {
        FixPick(control: "place_" + k.name, text: text, on: kind == k, color: .brandBlue, symbol: symbol, height: 64) {
            if kind != k, toilets == .noToilets { toilets = nil }
            kind = k
        }
        .accessibilityIdentifier("place.\(k.name)")
    }

    /// Not needed, so a second tap takes it back.
    private func answer(_ a: ToiletAnswer, _ text: String) -> some View {
        FixPick(control: "place_wc_" + a.name, text: text, on: toilets == a, color: .brandBlue) { toilets = toilets == a ? nil : a }
            .accessibilityIdentifier("placeToilets.\(a.name)")
    }
}

/// Where they are right now, as exact as the phone can say: one fix, with the app on screen. A paused day only has rough
/// ones. It isn't part of the recorded day.
@MainActor
@Observable
private final class SpotFinder: NSObject, CLLocationManagerDelegate {
    private(set) var fix: TrackPoint?
    /// The fix came, or didn't: there won't be a better one without asking again.
    private(set) var gaveUp = false
    @ObservationIgnored private let manager = CLLocationManager()

    func look() {
        gaveUp = false
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.requestLocation()
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let l = locations.last else { return }
        Task { @MainActor in
            if l.horizontalAccuracy >= 0 {
                self.fix = TrackPoint(time: l.timestamp.epoch, coordinate: Coordinate(latitude: l.coordinate.latitude, longitude: l.coordinate.longitude),
                                      altitude: nil, horizontalAccuracy: KotlinDouble(value: l.horizontalAccuracy),
                                      speed: l.speed >= 0 ? KotlinDouble(value: l.speed) : nil)
            }
            self.gaveUp = true
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        Task { @MainActor in
            Diag.log("map_fix", "place_no_fix", ["error": (error as NSError).code], level: "warn")
            self.gaveUp = true
        }
    }
}
