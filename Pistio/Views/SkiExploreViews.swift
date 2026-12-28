import SwiftUI
import MapKit
import Shared

struct ResortPickerPrompt: View {
    @Environment(AppModel.self) private var model
    var onClose: (() -> Void)? = nil

    var body: some View {
        // At the largest text sizes the card is taller than the room it gets: it scrolls instead of cutting lines.
        ViewThatFits(in: .vertical) {
            card
            ScrollView { card }.scrollBounceBehavior(.basedOnSize)
        }
        .frame(maxWidth: .infinity)
        .background(Color.brandPaper, in: RoundedRectangle(cornerRadius: 20))
        .overlay(alignment: .topTrailing) {
            // Look around the map anyway: zoom into any ski area to see its slopes.
            if let onClose {
                Button(action: { Analytics.tap("exploring_close"); onClose() }) {
                    Image(systemName: "xmark.circle.fill").font(.title2).symbolRenderingMode(.hierarchical).foregroundStyle(.secondary)
                }
                .padding(10)
                .accessibilityLabel(model.speech.texts.close)
                .accessibilityIdentifier("awayClose")
            }
        }
        .accessibilityElement(children: .contain).accessibilityIdentifier("awayCard")
    }

    private var card: some View {
        VStack(spacing: 12) {
            if model.resorts.isLoading || model.resorts.loading.failed != nil {
                AreaLoadingChip()
            } else {
                Image("Logo").resizable().scaledToFit().frame(height: 44).accessibilityLabel("Pistio")
                // Not allowed to look yet: ask here, with the reason, instead of claiming where I am or waiting for a fix.
                let allowed = model.recorder.allowed
                let blocked = !allowed && model.recorder.authorization != .notDetermined
                Text(allowed ? model.speech.texts.youreNotAtASki : LocationWords.shared.title(sp: model.speech, blocked: blocked))
                    .font(.body(17, .bold)).foregroundStyle(Color.brandInk).multilineTextAlignment(.center)
                Text(allowed ? model.speech.texts.pistioWakesUpWhenYou
                     : LocationWords.shared.why(sp: model.speech))
                    .font(.body(14)).foregroundStyle(Color(uiColor: .secondaryLabel)).multilineTextAlignment(.center)
                if let n = model.autoResort.nearest {
                    Label(n.label(s: model.speech), systemImage: "mountain.2")
                        .font(.body(14, .semibold)).foregroundStyle(Color.brandInk).multilineTextAlignment(.center)
                }
                // A new button once refused: changed in place, it kept the height of its old, shorter words and cut the new ones.
                if !allowed { turnOnLocation(blocked: blocked).id(blocked) }
                explore(big: allowed)
                if let snow = FreshSnow.latest { FreshSnowRow(snow: snow) }
                if allowed, model.recorder.lastPoint == nil {
                    Text(model.speech.texts.waitingForYourLocation)
                        .font(.caption).foregroundStyle(Color(uiColor: .secondaryLabel))
                }
            }
        }
        .padding(24)
        .frame(maxWidth: .infinity)
    }

    /// The card's one big button while location is off: without it there's no START.
    private func turnOnLocation(blocked: Bool) -> some View {
        Button {
            Analytics.tap("find_me", ["blocked": blocked])
            model.locateMe()
        } label: {
            VStack(spacing: 2) {
                Label(LocationWords.shared.turnOn(sp: model.speech), systemImage: "location.fill")
                    .font(.display(20)).tracking(1).multilineTextAlignment(.center)
                    .fitLines(nil).fixedSize(horizontal: false, vertical: true)
                Text(LocationWords.shared.toStart(sp: model.speech, blocked: blocked))
                    .font(.body(14, .semibold)).multilineTextAlignment(.center)
                    .fitLines(nil).fixedSize(horizontal: false, vertical: true)
            }
            .foregroundStyle(.white).padding(.vertical, 12).padding(.horizontal, 16)
            .frame(maxWidth: .infinity, minHeight: 64)
            .background(Color.brandBlue, in: RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(TilePress())
        .accessibilityIdentifier("findMe")
    }

    /// Any ski area in the world: weather, slopes, lifts and webcams (a read-only visit). An outline under
    /// "Turn on location" while that is what's needed.
    private func explore(big: Bool) -> some View {
        Button { Analytics.tap("explore_open"); model.showExplore = true } label: {
            if big {
                VStack(spacing: 2) {
                    Text(model.speech.texts.exploreResortsCaps).font(.display(20)).tracking(1)
                    Text(model.speech.texts.weatherSlopesLiftsAndWebcams)
                        .font(.body(12)).opacity(0.85).multilineTextAlignment(.center).fitLines(nil).fixedSize(horizontal: false, vertical: true)
                }
                .foregroundStyle(.white).frame(maxWidth: .infinity).padding(.vertical, 12).padding(.horizontal, 16)
                .background(Brand.glow, in: RoundedRectangle(cornerRadius: 16))
            } else {
                Text(model.speech.texts.exploreResorts)
                    .font(.body(16, .heavy)).foregroundStyle(Color.brandLink)
                    .multilineTextAlignment(.center).fitLines(nil).fixedSize(horizontal: false, vertical: true)
                    .padding(.vertical, 8).padding(.horizontal, 16)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(Color.brandLink, lineWidth: 2))
                    .contentShape(Rectangle())
            }
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("exploreResorts")
    }
}

/// Exploring another ski area (a read-only visit): its name and the way back. No START.
struct ExploringBar: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let sp = model.speech
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(sp.texts.exploringCaps).font(.body(12, .bold)).tracking(1.5).foregroundStyle(Color.brandTeal)
                Text((model.map?.name ?? "").uppercased()).font(.display(24)).foregroundStyle(.white).fitLines(3, scale: 0.5)
                    .fixedSize(horizontal: false, vertical: true)
                if let km = model.kmFromShownArea, km >= 1 {
                    Text(sp.texts.youreKmAway(n: km)).font(.body(13, .semibold)).foregroundStyle(.white.opacity(0.8))
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
            // The card itself: back to the area I'm exploring (after panning away or showing me). Only the arrow shows me.
            .onTapGesture {
                Analytics.tap("explore_card", ["area": model.resorts.currentInfo?.id ?? ""])
                model.fitMeAndArea = nil
                if let box = model.resorts.currentInfo?.box { model.frameArea = box }
            }
            .accessibilityAddTraits(.isButton).accessibilityIdentifier("exploreCard")
            // The card's two round buttons: the slopes (the camera back on the area I'm exploring; "home" is the map's
            // own location button), and the area's page (conditions, webcams).
            HStack(spacing: 10) {
                Button {
                    Analytics.tap("explore_slopes", ["area": model.resorts.currentInfo?.id ?? ""])
                    model.fitMeAndArea = nil
                    if let box = model.resorts.currentInfo?.box { model.frameArea = box }
                } label: {
                    Image(systemName: "mountain.2.fill").font(.title3).frame(width: 48, height: 48)
                        .background(Color.white.opacity(0.15), in: Circle())
                }
                .foregroundStyle(.white).accessibilityLabel(sp.texts.showTheSlopes)
                .accessibilityIdentifier("exploreSlopes")
                Button {
                    Analytics.tap("explore_info", ["area": model.resorts.currentInfo?.id ?? ""])
                    if let info = model.resorts.currentInfo { model.resortPage = info }
                } label: {
                    Image(systemName: "info").font(.title3.weight(.bold)).frame(width: 48, height: 48)
                        .background(Color.white.opacity(0.15), in: Circle())
                }
                .foregroundStyle(.white).accessibilityLabel(sp.texts.conditions)
                .accessibilityIdentifier("exploreInfo")
            }
        }
        .padding(.horizontal, 20).padding(.vertical, 16)
        .background(Brand.hero, in: RoundedRectangle(cornerRadius: 24))
        .padding(.horizontal).padding(.bottom, 8)
        .accessibilityElement(children: .contain).accessibilityIdentifier("exploringBar")
    }
}

/// A ski area's name on the zoomed-out map.
struct AreaName: View {
    let name: String
    var body: some View {
        Label(name, systemImage: "mountain.2.fill")
            .font(.body(12, .bold)).foregroundStyle(.white).multilineTextAlignment(.center).fitLines(3, scale: 0.8)
            // As tall as its lines: the map offers one line's height, and "Madonna di Campiglio" lost its end.
            .fixedSize(horizontal: false, vertical: true)
            // Bigger, it covers too much of the map; Explore has the same names at every size.
            .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
            .frame(maxWidth: 150)
            .padding(.horizontal, 8).padding(.vertical, 5)
            .background(Capsule().fill(Color.brandNavy))
            .overlay(Capsule().stroke(.white, lineWidth: 1.5))
            .shadow(color: .black.opacity(0.25), radius: 3, y: 1)
    }
}

/// "Loading Sinaia…" right away; after 20 s "Still loading…" with Try again; on failure, why and Try again.
struct AreaLoadingChip: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let sp = model.speech, state = model.resorts.loading
        // Side by side, or stacked at the accessibility text sizes (side by side broke words: "Load / ing / Mayr / hofe…").
        let stack = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 10))
        TimelineView(.periodic(from: .now, by: 1)) { ctx in
            let slow = state.isSlow(now: ctx.date.epoch)
            stack {
                if let name = state.loading?.name {
                    ProgressView().controlSize(.small)
                    Text(slow ? sp.texts.stillLoadingFirstTimeCan(n: name)
                              : sp.texts.loadingWithN(n: name))
                        .font(.subheadline.weight(.semibold)).foregroundStyle(Color.brandInk)
                } else if let f = state.failed, state.keepsTrying {
                    // Busy map servers: calm, and it keeps trying by itself.
                    Image(systemName: "hourglass").foregroundStyle(Color.brandInk)
                    Text(sp.texts.mapServersAreBusyWell(name: f.name))
                        .font(.subheadline.weight(.semibold)).foregroundStyle(Color.brandInk)
                        .accessibilityIdentifier("areaBusy")
                } else if let f = state.failed {
                    Image(systemName: "wifi.exclamationmark").foregroundStyle(.orange)
                    Text(sp.texts.couldntLoadWithName(name: f.name))
                        .font(.subheadline.weight(.semibold)).foregroundStyle(Color.brandInk)
                }
                if slow || state.failed != nil {
                    Button(sp.texts.tryAgain) { Analytics.tap("area_try_again"); model.resorts.retry() }
                        .font(.subheadline.weight(.bold)).buttonStyle(.borderedProminent).tint(.brandBlue).controlSize(.small)
                }
            }
            .padding(.horizontal, 12).padding(.vertical, 7)
            .overMap(in: RoundedRectangle(cornerRadius: typeSize.isAccessibilitySize ? 18 : 100))
        }
    }
}

/// Explore's hooks on the Ski map: GPS follows exploring or not, START shown/hidden is logged, and the location
/// button's fix frames me and the area together.
struct ExploreHooks: ViewModifier {
    @Environment(AppModel.self) private var model
    @Binding var camera: MapCameraPosition
    let here: Bool

    func body(content: Content) -> some View {
        content
        // Exploring or not decides whether the map gets GPS (no GPS for an area I'm only looking at).
                .onChange(of: model.autoResort.browsing) { _, b in
            model.recorder.placeChanged()
            Diag.log("ui", b ? "explore_enter" : "explore_exit", ["area": model.resorts.currentInfo?.id ?? ""])
        }
            .onChange(of: here) { _, h in Diag.log("ui", h ? "start_shown" : "start_hidden", ["area": model.resorts.currentInfo?.id ?? "", "reason": h ? "in_area" : (model.autoResort.browsing ? "exploring" : "not_in_area")]) }
        // The location buttons: once my fix is in, show me (and, exploring, the area) in view. A recent fix
        // frames right away; a fresh one frames again when it comes.
            .onChange(of: model.recorder.lastPoint?.time) { _, _ in
                guard let asked = model.fitMeAndArea, Date().timeIntervalSince(asked) < 60 else { return }
                model.fitMeAndArea = nil
                fit()
            }
            .onChange(of: model.fitMeAndArea) { _, asked in
                guard asked != nil, let p = model.recorder.lastPoint, Date().epoch - p.time < 10 * 60 else { return }
                // Framed now: a later fix must not pull the camera back to me (it did, after a tap on the card).
                model.fitMeAndArea = nil
                fit()
            }
    }

    private func fit() {
        // A fix still on its way mustn't pull the map from under a preview's pin.
        guard model.previews.state == nil, let me = model.recorder.lastPoint?.coordinate else { return }
        // Exploring an area near me (≤ 25 km): both in view. Farther (Madonna from Bucharest): just me, at a local
        // zoom; the whole way there would be a map of Europe. Explore stays open either way.
        if model.autoResort.browsing, let box = model.resorts.currentInfo?.box, box.expanded(metres: 25_000).contains(c: me) {
            let pts = [me, Coordinate(latitude: box.minLatitude, longitude: box.minLongitude), Coordinate(latitude: box.maxLatitude, longitude: box.maxLongitude)]
            if let all = BoundingBox.companion.enclosing(coords: pts) {
                var r = all.region
                r.span.latitudeDelta *= 1.4; r.span.longitudeDelta *= 1.4
                withAnimation { camera = .region(r) }
            }
        } else {
            // Away: the whole town around me (~16 km across). At a resort: the slopes around me.
            withAnimation { camera = .region(BoundingBox.companion.around(c: me, metres: model.autoResort.away ? 8_000 : 1_500).region) }
        }
    }
}
