import SwiftUI
import MapKit
import Shared

/// What comes up when somewhere is picked on screen: the itinerary, or first "Go there anyway?".
/// Its own modifier: SkiView's chain is as long as the compiler can take.
private struct RoutePicked: ViewModifier {
    @Environment(AppModel.self) private var model
    @Binding var showSearch: Bool
    @Binding var showRoute: Bool
    @State private var askAnyway = false
    /// Kept while the alert fades, when the navigator has let go of it.
    @State private var question = ""

    func body(content: Content) -> some View {
        content
            // No way there without a colour I said no to: my call. After the sheet it was picked in has gone.
            .onChange(of: model.navigator.anyway?.id) { _, asked in
                guard asked != nil else { askAnyway = false; return }
                question = model.navigator.anyway?.question ?? ""
                showSearch = false
                Task {
                    try? await Task.sleep(for: .milliseconds(100))
                    model.selectedWay = nil // the search opens the slope's card behind the question
                    try? await Task.sleep(for: .milliseconds(650))
                    askAnyway = model.navigator.anyway != nil
                }
            }
            .alert(question, isPresented: $askAnyway) {
                Button(model.speech.texts.goThereAnyway) { model.navigator.answerAnyway(true) }
                    .keyboardShortcut(.defaultAction) // the filled one
                Button(model.speech.texts.dontGoThere, role: .cancel) { model.navigator.answerAnyway(false) }
            }
            // A route picked on screen opens as an itinerary first (steps, time, distance, Start).
            .onChange(of: model.navigator.awaitingStart) { _, waiting in
                // After the slope/place sheet has gone.
                if waiting { Task { try? await Task.sleep(for: .milliseconds(650)); if model.navigator.awaitingStart { showRoute = true } } }
            }
    }
}

/// Home: the piste map edge to edge, a search bar on top and one big Start button at the bottom.
/// While recording, the Start button becomes the day's live stats. Tap any slope, lift or hut for details.
struct SkiView: View {
    @Environment(AppModel.self) private var model
    // Not .userLocation: following the user makes MapKit run GPS, also far from any ski area.
    @State private var camera: MapCameraPosition = .automatic
    @State private var centredOnMe = false
    @State private var showSearch = false
    @State private var showRoute = false
    @State private var zoom: Double = 14
    @State private var stretch = LineNet.stretch(zoom: 14)
    @State private var metresPerPoint: Double = 10
    /// UI tests: east–west kilometres the map shows (DEBUG only).
    @State private var spanKm = 0
    /// UI tests: the last background location state (DEBUG only), read each time the app comes back.
    @State private var bgStateProbe = ""
    /// Where the map rests (is it still over the area being explored?).
    @State private var viewRegion: MKCoordinateRegion?
    /// UI tests: kilometres from the map's centre to my last fix (DEBUG only).
    @State private var meKm = -1
    @State private var selectedPoi: PointOfInterest?
    @State private var reporting = false
    @State private var shaking = false
    @State private var friendSheet: FriendID?
    @State private var settle: Task<Void, Never>?
    @State private var awayDismissed = false
    /// Around the visible map: labels outside it aren't drawn.
    @State private var viewBox: ViewBox?
    @State private var track = LiveTrackLayer()
    /// The live drawer's height; pulled all the way up it covers the search bar and the cards.
    @State private var drawer: RecordingPanel.Stop = .half
    @MainActor private static var openedFriend = false
    /// "Show on map": the friend framed on the map, their pin highlighted for a moment and their heading route drawn.
    @State private var shownFriend: String?
    @State private var spotlight: String?
    @State private var showConditions = false
    /// The step of a previewed route that's shown on its own.
    @State private var previewStep: Int?

    @Environment(\.dynamicTypeSize) private var typeSize
    private var largeText: Bool { typeSize.isAccessibilitySize }
    /// A short phone (the iPhone SE's 667 pt; a 13 mini is 812): the friends nudge and the Start card together don't
    /// fit, and the search bar at the largest text sizes pushed itself under the status bar (build 41). The screen's
    /// height, not a measured frame: frames settle in steps, and the map's was under 680 pt even on an 18 Pro.
    private var compactHeight: Bool {
        ((UIApplication.shared.connectedScenes.first as? UIWindowScene)?.screen.bounds.height ?? 1_000) < 700
    }

    private var besideMic: Bool { largeText || compactHeight }
    /// Where a new day's drawer opens: half way, or as a peek where half the numbers would cover the map's buttons.
    private var firstStop: RecordingPanel.Stop { compactHeight ? .peek : .half }

    var body: some View { trackedBody.tracked("SkiView") }

    @ViewBuilder private var trackedBody: some View {
        @Bindable var model = model
        let _ = Perf.count("skiView.body")
        let drawerFull = model.recorder.isRecording && drawer == .full
        // Previewing a route has the map to itself.
        let previewing = model.previews.active
        let skiing = model.friendsSkiing
        // START only when I'm really in the open area (a fresh fix inside it), however it was opened.
        let here = model.atShownArea
        let awayPrompt = (model.map == nil || model.autoResort.away) && !awayDismissed && !model.autoResort.browsing && !here
        ZStack(alignment: .bottom) {
            map.ignoresSafeArea(edges: .top)
            if !previewing { VStack(spacing: 8) {
                // At the largest text sizes the search bar and the cards leave no room for two buttons one above the
                // other: "my location" sits beside the microphone instead of under it.
                // On a short phone too; with the drawer half way up there it has no room for either: they wait for the peek.
                if !drawerFull, !(compactHeight && model.recorder.isRecording && drawer == .half), model.map != nil || besideMic {
                    HStack(spacing: 4) {
                        Spacer()
                        if besideMic { locationButton }
                        if model.map != nil { VoiceButton() }
                    }
                    .padding(.horizontal)
                }
                if !drawerFull { VStack(spacing: 8) {
                    if let offer = model.rideShares.offer { RideShareOfferCard(share: offer) }
                    if model.navigator.route != nil { GuidanceBanner(showSteps: $showRoute) }
                    if let g = model.regroup.summary { GroupCard(summary: g) }
                    if awayPrompt {
                        ResortPickerPrompt { withAnimation { awayDismissed = true } }
                    }
                    // "Skiing is better with friends": only when nothing else is on the map, and never while recording.
                    // Friends already skiing (on the Start card) say it better: then no nudge.
                    // A short screen with the Start card leaves no room for it: it waits for another open.
                    if !awayPrompt, !model.recorder.isRecording, model.rideShares.offer == nil, model.navigator.route == nil,
                       model.regroup.summary == nil, skiing.isEmpty, !(compactHeight && here), model.friendNudge.shows(.home) {
                        FriendNudgeCard(shaking: $shaking).transition(.move(edge: .bottom).combined(with: .opacity))
                    }
                }
                .padding(.horizontal) }
                // Away from a resort or only looking at one: no START (the away card, or the Exploring bar with
                // "Back to where I am"). START needs me in the area.
                if model.recorder.isRecording {
                    // Looking at another area while the day records: which one, and the way back (the location button).
                    if model.map != nil, model.autoResort.browsing { ExploringBar() }
                    RecordingPanel(stop: $drawer)
                }
                else if here { StartPanel(skiing: skiing, onSkiingTap: showSkiing) }
                else if model.map != nil, model.autoResort.browsing || model.autoResort.away || model.hasFreshFix, !awayPrompt {
                    ExploringBar()
                }
            }
            // The cards on the map stop growing at Accessibility Medium: bigger, they would cover the whole map and
            // still cut names. Sheets, lists and settings follow every size.
            .dynamicTypeSize(...DynamicTypeSize.accessibility1) }
        }
        // Pinned to the bottom: cards that are too tall for a small screen grow under the search bar, never push it
        // (and the whole screen) up under the status bar. minHeight 0 makes the frame take the space it's offered
        // even when the cards want more (without it, a flexible frame grows to its content).
        .frame(minWidth: 0, maxWidth: .infinity, minHeight: 0, maxHeight: .infinity, alignment: .bottom)
        .overlay(alignment: .topTrailing) { if !drawerFull, !besideMic, !previewing { locationButton } }
        #if DEBUG
        .overlay(alignment: .bottomLeading) {
            Text("\(spanKm)").font(.system(size: 1)).opacity(0.02).frame(width: 2, height: 2)
                .accessibilityIdentifier("mapSpanKm").accessibilityLabel("\(spanKm) \(meKm)")
        }
        // The location state the last time the app went to the background (UI tests).
        .overlay(alignment: .bottomTrailing) {
            Text("bg").font(.system(size: 1)).opacity(0.02).frame(width: 2, height: 2)
                .accessibilityIdentifier("bgState")
                .accessibilityLabel(bgStateProbe)
                .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in
                    bgStateProbe = UserDefaults.standard.string(forKey: "lastBgState") ?? ""
                }
        }
        #endif
        .safeAreaInset(edge: .top) {
            if !drawerFull, !previewing { topBar.dynamicTypeSize(...(compactHeight ? DynamicTypeSize.xLarge : .accessibility1)).transition(.move(edge: .top).combined(with: .opacity)) }
        }
        .sheet(isPresented: $showSearch) {
            SlopeSearchView { way in
                showSearch = false
                if model.previews.state == nil { model.selectedWay = way }
            }
        }
        .sheet(isPresented: $showRoute) { routeSheet }
        .shakeScreen($shaking)
        .modifier(RoutePicked(showSearch: $showSearch, showRoute: $showRoute))
        .modifier(PreviewLayer(camera: $camera, poi: $selectedPoi, focus: $previewStep))
        // A tapped itinerary line: show that part above the sheet; tapped again, the whole way.
        .onChange(of: model.navigator.focusedLeg) { _, leg in
            guard let route = model.navigator.shownRoute else { return }
            var points = route.geometry
            if let leg, let map = model.map {
                let legs = Itinerary.shared.legs(route: route, ways: map.ways, sp: model.speech)
                if leg < legs.count {
                    let l = legs[leg]
                    points = Array(route.geometry[Int(l.startIndex)...min(Int(l.endIndex), route.geometry.count - 1)])
                }
            }
            guard let box = BoundingBox.companion.enclosing(coords: points) else { return }
            var r = box.region
            // The sheet covers the lower half: keep the leg in the upper half.
            r.span.latitudeDelta = max(r.span.latitudeDelta * 2.2, 0.004)
            r.span.longitudeDelta = max(r.span.longitudeDelta * 1.2, 0.004)
            r.center.latitude -= r.span.latitudeDelta * 0.25
            withAnimation { camera = .region(r) }
        }
        // A friend heading somewhere: frame them and their destination above the sheet.
        .onChange(of: friendSheet?.id) { _, id in
            guard let id, let f = model.friends.friends.first(where: { $0.id == id }), let h = f.heading,
                  let box = BoundingBox.companion.enclosing(coords: [f.position, h.coordinate]) else { return }
            var r = box.region
            r.span.latitudeDelta = max(r.span.latitudeDelta * 2.6, 0.006)
            r.span.longitudeDelta = max(r.span.longitudeDelta * 1.4, 0.006)
            r.center.latitude -= r.span.latitudeDelta * 0.25
            withAnimation { camera = .region(r) }
        }
        // "Show on map" from a friend's sheet: about 1.3 km around them, or both of us when I'm within 2 km.
        .onChange(of: model.showFriendOnMap, initial: true) { _, id in
            guard let id else { return }
            model.showFriendOnMap = nil
            guard let f = model.friends.friends.first(where: { $0.id == id }), !f.sharingPaused else { return }
            var pts = [f.position]
            if let me = model.recorder.lastPoint?.coordinate,
               CLLocation(latitude: me.latitude, longitude: me.longitude)
                .distance(from: CLLocation(latitude: f.position.latitude, longitude: f.position.longitude)) < 2_000 { pts.append(me) }
            if let h = f.heading { pts.append(h.coordinate) }
            var r = BoundingBox.companion.around(c: f.position, metres: 650).region
            if pts.count > 1, let box = BoundingBox.companion.enclosing(coords: pts) {
                let b = box.region
                r.center = b.center
                r.span.latitudeDelta = max(b.span.latitudeDelta * 1.5, r.span.latitudeDelta)
                r.span.longitudeDelta = max(b.span.longitudeDelta * 1.5, r.span.longitudeDelta)
            }
            withAnimation(.easeInOut(duration: 0.8)) { camera = .region(r) }
            shownFriend = id
            spotlight = id
            Task {
                try? await Task.sleep(for: .seconds(3)); if spotlight == id { spotlight = nil }
                try? await Task.sleep(for: .seconds(57)); if shownFriend == id { shownFriend = nil }
            }
        }
        // A tapped message notification: that friend's sheet, with the conversation.
        .onChange(of: model.openFriendSheet, initial: true) { _, id in
            guard let id else { return }
            model.openFriendSheet = nil
            friendSheet = FriendID(id: id)
        }
        // Developer screenshots (launch with -openFriend demo-0): that friend's sheet opens once they're on the map.
        .onChange(of: model.friends.friends.map(\.id), initial: true) { _, ids in
            if let id = UserDefaults.standard.string(forKey: "openFriend"), !SkiView.openedFriend, ids.contains(id) {
                SkiView.openedFriend = true
                friendSheet = FriendID(id: id)
            }
        }
        .sheet(item: $friendSheet) { f in
            FriendSheet(friendId: f.id)
        }
        .sheet(isPresented: $showConditions) {
            if let info = model.resorts.currentInfo { ConditionsPanel(info: info).presentationDetents([.medium, .large]).presentationBackground(Color(uiColor: .systemGroupedBackground)) }
        }
        // Explore's "Open slope map": the whole area in view once.
        .onChange(of: model.frameArea) { _, box in
            guard let box else { return }
            model.frameArea = nil
            withAnimation { camera = .region(box.region) }
        }
        .sheet(isPresented: $reporting) { LiveReportSheet().presentationDetents([.large]).presentationBackground(Color(uiColor: .systemBackground)) }
        .sheet(item: Binding(get: { model.navigator.nearbyPanel }, set: { model.navigator.nearbyPanel = $0 })) { panel in
            NearbySheet(panel: panel).presentationDetents(typeSize.isAccessibilitySize ? [.large] : [.fraction(0.42), .large])
                .presentationBackground(Color(uiColor: .systemBackground))
        }
        .onChange(of: model.navigator.nearbyPanel?.id) { _, _ in
            // Frame the matches above the sheet.
            guard let p = model.navigator.nearbyPanel, !p.options.isEmpty else { return }
            var pts = p.options.map { $0.poi.coordinate }
            if !p.away, let me = model.recorder.lastPoint?.coordinate { pts.append(me) }
            if let box = BoundingBox.companion.enclosing(coords: pts) {
                let r = box.region
                // Leave room for the sheet: centre a little lower and widen the span.
                var region = r
                region.span.latitudeDelta = max(r.span.latitudeDelta * 2.6, 0.01)
                region.span.longitudeDelta = max(r.span.longitudeDelta * 1.4, 0.01)
                region.center.latitude -= region.span.latitudeDelta * 0.22
                withAnimation { camera = .region(region) }
            }
        }
        .sheet(item: $model.selectedWay) { way in
            if let map = model.map {
                WaySheet(way: way, map: map) { poi in
                    model.selectedWay = nil
                    selectedPoi = poi
                }
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
                .presentationBackground(Color(uiColor: .systemGroupedBackground))
            }
        }
        .onChange(of: model.selectedWay?.id) { _, _ in
            if model.previews.holdCamera { model.previews.holdCamera = false; return }
            if let way = model.selectedWay, let box = BoundingBox.companion.enclosing(coords: way.geometry) {
                withAnimation { camera = .region(box.region) }
            }
        }
        // Your track: rebuilt from new fixes at most every couple of seconds (see LiveTrackLayer).
        // The live state too: on a lift, the newest stretch is drawn as the lift, not as a run (see LiveTrack).
        .onChange(of: model.recorder.points.count, initial: true) { _, _ in
            track.update(points: model.recorder.points, segments: model.recorder.liveSegments, state: model.recorder.liveState)
        }
        .onChange(of: model.recorder.liveState) { _, _ in
            track.update(points: model.recorder.points, segments: model.recorder.liveSegments, state: model.recorder.liveState)
        }
        #if DEBUG
        // UI tests: `-zoomTo "lat,lon,metres" -zoomAfter 10`: the user zooming in somewhere, once, that many seconds in.
        .task {
            guard let v = UserDefaults.standard.string(forKey: "zoomTo") else { return }
            let n = v.split(separator: ",").compactMap { Double($0.trimmingCharacters(in: .whitespaces)) }
            guard n.count == 3 else { return }
            try? await Task.sleep(for: .seconds(max(1, UserDefaults.standard.double(forKey: "zoomAfter"))))
            camera = .region(MKCoordinateRegion(center: CLLocationCoordinate2D(latitude: n[0], longitude: n[1]),
                                                latitudinalMeters: n[2], longitudinalMeters: n[2]))
        }
        // Replay reviews (tools/replay, -replayCamera <metres>): keep the skier framed, a little above the drawer.
        .onChange(of: model.recorder.points.count, initial: true) { _, _ in
            // -pinCamera "lat,lon,metres": the same view every time (before/after screenshots), whatever the skier does.
            if let pin = Self.pinnedCamera { camera = .region(pin); return }
            let metres = UserDefaults.standard.double(forKey: "replayCamera")
            guard metres > 0, let me = model.recorder.points.last?.coordinate else { return }
            var r = BoundingBox.companion.around(c: me, metres: metres).region
            r.center.latitude -= r.span.latitudeDelta * 0.22
            camera = .region(r)
        }
        #endif
        .onChange(of: model.autoResort.away) { _, away in if away, !model.autoResort.browsing { awayDismissed = false } }
        // Home from exploring: the away card may show again (it was dismissed to go exploring).
        .onChange(of: model.autoResort.browsing) { _, b in if !b { awayDismissed = false } }
        .modifier(ExploreHooks(camera: $camera, here: here))
        // No area open yet: once, the map shows where I am (from whatever fix the app has, GPS or not).
        .onChange(of: model.recorder.lastPoint?.time, initial: true) { _, _ in
            guard !centredOnMe, model.map == nil, let me = model.recorder.lastPoint?.coordinate else { return }
            centredOnMe = true
            camera = .region(BoundingBox.companion.around(c: me, metres: 3_000).region)
        }
        // A new day opens the drawer where it starts again.
        .onChange(of: model.recorder.isRecording) { _, _ in drawer = firstStop }
        .onChange(of: model.map?.id) { _, _ in
            // An area you zoomed into, or your own again after moving the map away: the camera stays where you put it.
            guard model.map != nil, model.previews.state == nil else { return }
            if model.autoResort.takeHoldCamera() || model.autoResort.browsing { return }
            #if DEBUG
            if let pin = Self.pinnedCamera { camera = .region(pin); return }
            #endif
            // Open on where I am if I'm in this ski area, otherwise the whole area.
            if let me = model.recorder.lastPoint?.coordinate, model.map?.boundingBox?.contains(c: me) == true {
                camera = .region(BoundingBox.companion.around(c: me, metres: 1500).region)
            } else if let box = model.map?.boundingBox { camera = .region(box.region) }
        }
    }

    #if DEBUG
    /// `-pinCamera "lat,lon,metres"` (debug builds): the map stays on that spot, that many metres across.
    private static let pinnedCamera: MKCoordinateRegion? = {
        guard let v = UserDefaults.standard.string(forKey: "pinCamera") else { return nil }
        let n = v.split(separator: ",").compactMap { Double($0.trimmingCharacters(in: .whitespaces)) }
        guard n.count == 3 else { return nil }
        return MKCoordinateRegion(center: CLLocationCoordinate2D(latitude: n[0], longitude: n[1]),
                                  latitudinalMeters: n[2], longitudinalMeters: n[2])
    }()
    #endif

    private var topBar: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Image(systemName: "magnifyingglass").foregroundStyle(Color.brandInk)
                VStack(alignment: .leading, spacing: 0) {
                    Text(model.map?.name ?? model.speech.texts.searchSkiAreas)
                        .font(.body(17, model.map == nil ? .regular : .bold))
                        .foregroundStyle(model.map == nil ? Color.secondary : Color.brandInk).fitLines(2, scale: 0.85)
                    if let m = model.map {
                        // Counts and the offline badge on one line when they fit: a taller search bar pushed itself
                        // under the status bar on the iPhone SE (build 41).
                        let counts = Text(AreaCounts.companion.of(map: m, board: model.boards.of(m.id), now: Date().epoch).label(s: model.speech)).font(.caption).foregroundStyle(.secondary)
                        ViewThatFits(in: .horizontal) {
                            HStack(spacing: 8) { counts.lineLimit(1).fixedSize(); OfflineBadge().lineLimit(1).fixedSize() }
                            VStack(alignment: .leading, spacing: 0) { counts; OfflineBadge() }
                        }
                    }
                }
                Spacer()
            }
            .padding(.horizontal, 16).padding(.vertical, 10)
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 28))
            .contentShape(RoundedRectangle(cornerRadius: 28))
            .onTapGesture {
                // An area open: its slopes and lifts. None (away): Explore, typing straight away.
                if model.map != nil { showSearch = true }
                else { Analytics.tap("topbar_search_areas"); model.exploreSearch = true; model.showExplore = true }
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isButton)
            .accessibilityIdentifier("topSearch")
            // "−6°C at 2,000 m · 12 cm new · 4 cams ›": at a ski area, or exploring one.
            if model.map != nil, !model.autoResort.away || model.autoResort.browsing, let info = model.resorts.currentInfo {
                ConditionsLine(info: info) { showConditions = true }
            }
            // On a short phone the route's card with Go reaches up over them: they wait until the route starts or closes.
            if model.map != nil, !(compactHeight && model.navigator.route != nil && model.navigator.awaitingStart) {
                ScrollView(.horizontal, showsIndicators: false) {
                HStack {
                    SkiModeChip()
                    // Only on location: reporting, nearby places and the group need me there (exploring hides them).
                    if model.onLocation {
                    // Waze-style live report: warm and loud against the cold map, easy to hit with gloves on.
                    Button { reporting = true } label: {
                        Label(model.speech.texts.report, systemImage: "megaphone.fill").fontWeight(.heavy)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(Color(argb: LiveReportStyle.shared.color(kind: .crowding)))
                    Button { model.navigator.reply(model.navigator.findNearby(.toilets)) } label: {
                        Label(model.speech.texts.toilets, systemImage: "toilet")
                    }
                    Button { model.navigator.reply(model.navigator.findNearby(.food)) } label: {
                        Label(model.speech.texts.food, systemImage: "fork.knife")
                    }
                    if model.regroup.summary == nil, model.navigator.route == nil, !model.friends.friends.isEmpty, model.recorder.lastPoint != nil {
                        Button { model.navigator.reply(model.regroup.start()) } label: {
                            Label(model.speech.texts.waitForGroup, systemImage: "person.3")
                        }
                    }
                    }
                }
                .font(.subheadline)
                .lineLimit(1)
                .fixedSize()
                .buttonStyle(.bordered)
                .padding(4)
                .background(.regularMaterial, in: Capsule())
                }
                .scrollClipDisabled()
            }
            if model.resorts.isLoading || model.resorts.loading.failed != nil, model.map != nil || model.autoResort.browsing {
                AreaLoadingChip()
            }
            NearbyBanner()
        }
        .padding(.horizontal)
    }

    /// Leave Explore for where I am: the away card again (it may have been closed), the camera on me.
    private func backToMe() {
        if model.autoResort.browsing { model.autoResort.endExplore() }
        awayDismissed = false
        model.locateMe()
    }

    /// "Where am I?", always on the map while the app is open (GPS on screen is fine). At my ski area or during
    /// a day: follow me. Away or exploring: back to where I am — out of Explore, one fix, me at street zoom, and the
    /// away card again (or my resort and START).
    private var locationButton: some View {
        Button {
            let live = model.recorder.isRecording || (model.resorts.currentInfo != nil && !model.autoResort.away && !model.autoResort.browsing)
            Diag.log("ui", "tap", ["control": "map_locate", "mode": live ? "follow" : (model.autoResort.browsing ? "explore" : "away")])
            if live, model.recorder.allowed { withAnimation { camera = .userLocation(followsHeading: false, fallback: camera) } }
            else { backToMe() }
        } label: {
            Image(systemName: "location.fill").font(.system(size: 17, weight: .semibold)).foregroundStyle(Color.brandBlue)
                .frame(width: 48, height: 48).background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12))
        }
        .accessibilityLabel(model.speech.texts.myLocation)
        .accessibilityIdentifier("mapLocate")
        .padding(.trailing, 10).padding(.top, 6)
    }

    private var map: some View {
        GeometryReader { geo in
          MapReader { proxy in
            Map(position: $camera) {
                let _ = Perf.count("map.content")
                // The live blue dot asks for GPS: only at a ski area (or during a day). Away or exploring, where I last was.
                if model.recorder.isRecording || (model.resorts.currentInfo != nil && !model.autoResort.away && !model.autoResort.browsing) {
                    UserAnnotation()
                } else if let p = model.recorder.lastPoint {
                    Annotation("", coordinate: p.coordinate.cl, anchor: .center) {
                        Circle().fill(Color.brandBlue.opacity(0.85)).frame(width: 14, height: 14)
                            .overlay(Circle().stroke(.white, lineWidth: 3))
                    }
                }
                if let way = model.selectedWay {
                    // The tapped slope or lift glows so it's obvious which one the sheet is about.
                    MapPolyline(coordinates: way.geometry.map(\.cl))
                        .stroke(Color.brandTeal.opacity(0.6), style: StrokeStyle(lineWidth: 14, lineCap: .round, lineJoin: .round))
                }
                let tracking = model.recorder.isRecording && model.recorder.liveSegments.contains { $0.kind != .stopped }
                if let resort = model.map, let layers = MapLayerCache.shared.layers(for: resort) {
                    ResortOverlay(layers: layers, zoom: zoom, faded: tracking, stretch: stretch, view: viewBox)
                    PisteLabels(labels: layers.labels(zoom: zoom, view: viewBox, areas: otherAreas)) { id in
                        if model.previews.state == nil { selectedPoi = resort.pointsOfInterest.first { $0.id == id } }
                    } onWay: { id in
                        if model.previews.state == nil { model.selectedWay = resort.ways[id] }
                    }
                }
                if tracking {
                    TrackOverlay(lines: track.lines)
                }
                if let p = model.previews.drawn { PreviewOverlay(p: p, ways: model.map?.ways ?? [:], focus: previewStep) } else { mapExtras }
            }
            .onMapCameraChange(frequency: .continuous) { ctx in
                MapMotion.shared.moved()
                model.previews.mapMoves(proxy, ctx.camera)
            }
            .onMapCameraChange(frequency: .onEnd) { ctx in
                Perf.count("camera.end")
                if let more = model.previews.mapRests(proxy, ctx.camera, byUser: camera.positionedByUser) { camera = more }
                MapMotion.shared.zoom = MapZoom.of(ctx.region, width: geo.size.width)
                MapMotion.shared.lines = model.map.flatMap { MapLayerCache.shared.layers(for: $0)?.lineCount } ?? 0
                // In quarter steps: a pan (same zoom, give or take rounding) then changes nothing on the map.
                let z = (MapZoom.of(ctx.region, width: geo.size.width) * 4).rounded() / 4
                if z != zoom { zoom = z }
                let s = LineNet.stretch(zoom: MapZoom.of(ctx.region, width: geo.size.width))
                if s != stretch { stretch = s }
                // Labels within half a screen of the view either way: panning that far needs no redraw.
                let box = ViewBox(ctx.region, grow: 0.5)
                if !(viewBox?.covers(ctx.region) ?? false) { viewBox = box }
                #if DEBUG
                spanKm = Int((ctx.region.span.longitudeDelta * 111.32 * cos(ctx.region.center.latitude * .pi / 180)).rounded())
                meKm = model.recorder.lastPoint.map { p in Int((CLLocation(latitude: p.coordinate.latitude, longitude: p.coordinate.longitude)
                    .distance(from: CLLocation(latitude: ctx.region.center.latitude, longitude: ctx.region.center.longitude)) / 1000).rounded()) } ?? -1
                #endif
                metresPerPoint = ctx.region.span.longitudeDelta * 111_320 * cos(ctx.region.center.latitude * .pi / 180) / max(geo.size.width, 1)
                // Once the map has been still for a second: name the ski areas in sight, or open the one zoomed into.
                let r = ctx.region
                viewRegion = r
                let view = BoundingBox(minLatitude: r.center.latitude - r.span.latitudeDelta / 2, minLongitude: r.center.longitude - r.span.longitudeDelta / 2,
                                       maxLatitude: r.center.latitude + r.span.latitudeDelta / 2, maxLongitude: r.center.longitude + r.span.longitudeDelta / 2)
                settle?.cancel()
                settle = Task {
                    try? await Task.sleep(for: .seconds(1))
                    if !Task.isCancelled, model.previews.state == nil { model.autoResort.cameraSettled(view) }
                }
            }
            // Tap a slope or lift (within ~22 points of the line) for its details.
            .onTapGesture { point in
                guard model.previews.state == nil, let map = model.map, let c = proxy.convert(point, from: .local) else { return }
                // A finger is ~22 points wide: measure that on the map as it is now (the stored scale can lag).
                let here = Coordinate(latitude: c.latitude, longitude: c.longitude)
                let reach = proxy.convert(CGPoint(x: point.x + 22, y: point.y), from: .local)
                    .map { here.distanceTo(other: Coordinate(latitude: $0.latitude, longitude: $0.longitude)) } ?? 22 * metresPerPoint
                let way = map.nearestWay(to: here, maxDistance: max(reach, 15))
                if let way { model.selectedWay = way }
            }
            // Muted base with real relief: tilt the map for a panorama like the printed one.
            .mapStyle(.standard(elevation: .realistic, emphasis: .muted, pointsOfInterest: .excludingAll))
            // The map runs under the status bar and the search bar; keep its controls (and its
            // centre) below them instead of under the clock.
            // A finger in that strip doesn't move the map: a preview has no search bar there, and wants all of it.
            .safeAreaPadding(.top, model.previews.active ? 0 : 170)
            .mapControls {
                if !model.previews.active {
                    MapCompass()
                    MapPitchToggle()
                    MapScaleView()
                }
            }
            .perfScript(camera: $camera)
            .onAppear { Perf.startFrameWatch() }
            .sheet(item: $selectedPoi) { poi in
                PoiSheet(poi: model.map?.pointsOfInterest.first { $0.id == poi.id } ?? poi)
                    .presentationDetents([.medium])
                    .presentationBackground(Color(uiColor: .systemBackground))
            }
            #if DEBUG
            .onReceive(NotificationCenter.default.publisher(for: TourSwitches.ownPlace)) { _ in
                selectedPoi = model.map?.pointsOfInterest.first { MapPlaces.shared.added(poi: $0, all: model.contributions.all) != nil }
            }
            #endif
          }
        }
    }

    /// "Already skiing" tapped: the map shows them; one friend, their sheet too.
    private func showSkiing(_ list: [Friend]) {
        Diag.log("friends_skiing", "tap", ["n": list.count])
        guard let box = BoundingBox.companion.enclosing(coords: list.map(\.position)) else { return }
        let frame = list.count == 1 ? BoundingBox.companion.around(c: box.center, metres: 1_200) : box.expanded(metres: 600)
        withAnimation { camera = .region(frame.region) }
        if list.count == 1, let f = list.first, model.friends.friends.contains(where: { $0.id == f.id }) { friendSheet = FriendID(id: f.id) }
    }

    private func picture(_ id: String) -> String? { model.social.person(id)?.picture }

    /// The other ski areas named on the map.
    private var otherAreas: [ResortInfo] { model.autoResort.names.filter { $0.id != model.map?.id } }

    @MapContentBuilder private var mapExtras: some MapContent {
            // Zoomed out: the ski areas around, by name. Tap one to fly there; its slopes load as you arrive.
            ForEach(otherAreas, id: \.id) { a in
                Annotation("", coordinate: a.box.center.cl, anchor: .center) {
                    AreaName(name: a.name).onTapGesture {
                        let c = a.box.center
                        withAnimation { camera = .region(BoundingBox.companion.around(c: c, metres: 3_500).region) }
                    }
                }
            }
            // The friend whose sheet is open: their way to where they're heading.
            if let id = friendSheet?.id ?? shownFriend, let f = model.friends.friends.first(where: { $0.id == id }), let h = f.heading {
                FriendHeadingOverlay(route: model.headingRoute(for: f)?.geometry ?? [f.position, h.coordinate], destination: h.coordinate)
            }
            if let route = model.navigator.shownRoute {
                RouteOverlay(route: route, ways: model.map?.ways ?? [:], focus: model.navigator.focusedLeg)
            }
            if let g = model.regroup.summary {
                ForEach(g.members.filter { $0.status != .paused }, id: \.id) { m in
                    if let r = m.route {
                        MapPolyline(coordinates: r.geometry.map(\.cl)).stroke(Color.brandNavy.opacity(0.35), lineWidth: 4)
                    }
                    Annotation("", coordinate: m.position.cl, anchor: .bottom) {
                        FriendBubble(name: m.name, picture: picture(m.id), concern: m.concern)
                            .onTapGesture { friendSheet = FriendID(id: m.id) }
                    }
                }
            } else {
                // Group mode or friends nearby: the service already shows only who the mode says. Whoever turned sharing
                // off has no place on the map (the friends list says "Location paused").
                ForEach(model.friends.friends.filter { !$0.sharingPaused }) { f in
                    Annotation("", coordinate: f.position.cl, anchor: .bottom) {
                        FriendBubble(name: f.name, picture: picture(f.id), status: f.activity.color, statusSymbol: f.activity.symbol,
                                     liftKind: LiveStatus.shared.friendLiftKind(activity: f.activity, map: model.map, at: f.position),
                                     updatedAt: f.updatedAt, stale: f.isStale(), highlight: f.id == model.rideShares.leaderId || f.id == spotlight)
                            .scaleEffect(f.id == spotlight ? 1.25 : 1, anchor: .bottom)
                            .animation(.spring(response: 0.35, dampingFraction: 0.5), value: spotlight)
                            .onTapGesture { friendSheet = FriendID(id: f.id) }
                    }
                }
            }
            if let p = model.navigator.nearbyPanel {
                ForEach(Array(p.options.enumerated()), id: \.offset) { i, o in
                    Annotation("", coordinate: o.poi.coordinate.cl, anchor: .bottom) {
                        NearbyPin(number: i + 1, need: p.need)
                    }
                }
            }
            ForEach(model.contributions.activeReports(for: model.map?.id)) { r in
                let label = LiveReportStyle.shared.reportLabel(c: r, now: Date().epoch, sp: model.speech)
                let caption = r.kind.isLiveReport ? label + " · " + LiveReportStyle.shared.confidence(c: r, now: Date().epoch, sp: model.speech) : label
                Marker(caption, systemImage: "exclamationmark.triangle", coordinate: r.coordinate.cl)
                    .tint(.yellow)
            }
    }

    private var routeSheet: some View {
        NavigationStack {
            List {
                if let route = model.navigator.route {
                    Section {
                        // The itinerary at a glance: how long, how far, and what it respects.
                        VStack(alignment: .leading, spacing: 2) {
                            // Where to, whole: as the bar's title a long slope name was cut off.
                            Text(sentence(model.navigator.title ?? model.speech.texts.route)).font(.body(20, .bold)).foregroundStyle(Color.brandInk)
                                .fixedSize(horizontal: false, vertical: true)
                            Text(model.navigator.arrivalLine).font(.display(28)).foregroundStyle(Color.brandInk)
                            Text(RouteAdvice.shared.detailLine(route: route, sp: model.speech)).font(.body(15, .bold)).foregroundStyle(.secondary)
                        }
                        let prefs = model.settings.routePrefs.summary(s: model.speech)
                        // With a warning about them, the choices needn't be read out too.
                        if !prefs.isEmpty, route.avoidedSlopes.isEmpty {
                            Label(prefs, systemImage: "slider.horizontal.3").font(.subheadline)
                        }
                        if let avoided = RouteAdvice.shared.avoidedLine(route: route, sp: model.speech) {
                            Label(avoided, systemImage: "exclamationmark.triangle.fill")
                                .font(.subheadline).foregroundStyle(.orange)
                        }
                        if let closed = RouteAdvice.shared.closedLine(route: route, sp: model.speech) {
                            Label(closed, systemImage: "moon.zzz")
                                .font(.subheadline).foregroundStyle(.orange)
                        }
                        if let area = model.navigator.previewArea {
                            Label(model.speech.texts.directionsStartOnceYoureAt(previewArea: area), systemImage: "location").font(.subheadline)
                        }
                    }
                    let shown = model.navigator.shownRoute ?? route
                    Section {
                        @Bindable var nav = model.navigator
                        RouteStepsView(route: shown, focus: $nav.focusedLeg) { model.notHere($0, on: shown) }
                        // The line said "not here" is gone with the new way: Undo stays a while.
                        ForEach(MapFixes.shared.justSaid(all: model.contributions.all, resortId: model.map?.id, now: Date().epoch)) { c in
                            UndoRow(sp: model.speech, undo: { model.undoFix(c, replan: true) }) {
                                FixHint(text: model.speech.texts.isntHere(name: c.wayId.flatMap { model.map?.ways[$0] }.map { model.speech.shortName(way: $0) } ?? ""))
                                    .frame(maxWidth: .infinity, alignment: .leading)
                            }
                        }
                    } header: {
                        Text(model.speech.texts.steps)
                    } footer: {
                        Text(model.speech.texts.notHereHint)
                    }
                }
            }
            // Always in reach: in the list, a warning and a long name pushed it off a small phone's half sheet.
            .safeAreaInset(edge: .bottom) {
                if model.navigator.route != nil, model.navigator.awaitingStart {
                    Button { model.navigator.start(); showRoute = false } label: {
                        Label(model.speech.texts.go, systemImage: "location.north.fill").font(.headline).frame(maxWidth: .infinity, minHeight: 50)
                    }
                    .buttonStyle(.borderedProminent)
                    .accessibilityIdentifier("routeGo")
                    .padding(.horizontal, 16).padding(.vertical, 8)
                    .background(Color(uiColor: .systemGroupedBackground))
                }
            }
            .navigationBarTitleDisplayMode(.inline)
            .contentMargins(.top, 0, for: .scrollContent)
            .toolbar { Button(model.speech.texts.done) { showRoute = false } }
        }
        // Before the start: tall enough for where to, how long and a warning, whole above Go, also on the smallest phone.
        .presentationDetents(!model.navigator.awaitingStart ? [.medium, .large] : typeSize.isAccessibilitySize ? [.large] : [.height(520), .large])
                .presentationBackground(Color(uiColor: .systemBackground))
    }
}

/// The one big button, on a night-sky card. Arriving at a ski area it greets you by name
/// ("Welcome to Madonna di Campiglio"). Asks for location the first time.
struct StartPanel: View {
    @Environment(AppModel.self) private var model
    /// Friends already skiing here today: they take the tagline's place.
    var skiing: [Friend] = []
    var onSkiingTap: ([Friend]) -> Void = { _ in }
    @State private var loggedSkiing = 0
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let sp = model.speech
        let exploring = model.autoResort.browsing
        let welcome = exploring ? nil : model.autoResort.welcome
        let name = welcome ?? model.map?.name
        // Large text: START goes under the words (beside them it left "MAYRHOFEN HIPPA…" a third of the width).
        let stacked = typeSize >= .xxxLarge
        let layout = stacked ? AnyLayout(VStackLayout(alignment: .leading, spacing: 12)) : AnyLayout(HStackLayout(spacing: 14))
        layout {
            VStack(alignment: .leading, spacing: 3) {
                Text((exploring ? sp.texts.exploring : welcome != nil ? sp.texts.welcomeToTitle : name != nil ? sp.texts.todayAt
                      : sp.texts.readyToRide).uppercased())
                    .font(.body(13, .bold)).tracking(1.5).foregroundStyle(Color.brandTeal)
                Text((name ?? sp.texts.letsGo).uppercased())
                    .font(.display(32)).foregroundStyle(.white).fitLines(2, scale: 0.6)
                    .fixedSize(horizontal: false, vertical: true)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility1) // bigger, a long name leaves no map on a small phone
                if skiing.isEmpty {
                    Text(sp.texts.runsLiftsSpeedAndWhere)
                        .font(.body(15)).foregroundStyle(.white.opacity(0.72))
                        .fixedSize(horizontal: false, vertical: true) // wraps, never "…" (iPhone SE, build 41)
                } else {
                    FriendsSkiingRow(skiing: skiing, onTap: onSkiingTap).padding(.vertical, 2)
                }
                // Only what will really happen: both need location "Always".
                if model.presence.monitoring {
                    Label(model.settings.autoStartDay ? sp.texts.startsByItselfOnYour
                            : sp.texts.wellRemindYouIfYou, systemImage: "bell.fill")
                        .font(.body(13, .bold)).foregroundStyle(Color.brandTeal)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if model.recorder.authorization == .denied {
                    Text(sp.texts.locationIsOffAllowItIn)
                        .font(.body(12)).foregroundStyle(Color.brandSignal)
                }
            }
            if !stacked { Spacer(minLength: 0) }
            // A glowing ring around a gradient disc: the one thing to press.
            Button {
                model.autoResort.dismissWelcome()
                model.recorder.startRecording()
                // Developer demo (launch with -demoDay YES): a made-up morning on the open map; adding
                // -demoMidLift YES stops it 45 s into a lift ride (the live track on a lift), -demoKeep YES makes
                // it a day like any other, saved in the Logbook.
                let midLift = UserDefaults.standard.bool(forKey: "demoMidLift")
                if UserDefaults.standard.bool(forKey: "demoDay") || midLift, let resort = model.map,
                   let here = model.recorder.lastPoint?.coordinate {
                    let demo = DemoDay.shared.track(map: resort, from: here, end: Date().epoch)
                    model.recorder.loadDemo(midLift
                                            ? DemoDay.shared.midLift(track: demo, end: Date().epoch, into: 45) : demo,
                                            demo: !UserDefaults.standard.bool(forKey: "demoKeep"))
                }
            } label: {
                Text("START").font(.display(26)).tracking(1.5).foregroundStyle(.white)
                    .frame(width: 96, height: 96)
                    .background(Circle().fill(Brand.glow))
                    .padding(8)
                    .background(Circle().fill(Color.brandTeal.opacity(0.16)))
            }
            .buttonStyle(.plain)
            .accessibilityLabel(sp.texts.startRecording)
            .accessibilityIdentifier("startButton")
            .frame(maxWidth: stacked ? .infinity : nil)
        }
        .nightPanel()
        // Seen: logged once per change in how many (no names).
        .onChange(of: skiing.count, initial: true) { _, n in
            if n > 0, n != loggedSkiing { Diag.log("friends_skiing", "impression", ["n": n]) }
            loggedSkiing = n
        }
    }
}

extension View {
    /// Night-sky bottom panel shared by Start and the live day.
    func nightPanel() -> some View {
        padding(.horizontal, 22).padding(.vertical, 18)
            .background(Brand.hero, in: UnevenRoundedRectangle(topLeadingRadius: 30, topTrailingRadius: 30))
            .shadow(color: .black.opacity(0.25), radius: 12, y: -2)
    }
}

/// Live day, as a drawer: peek (what I'm doing, the clock, three numbers), half (all the numbers, Finish),
/// full (today's runs). Drag it up or down, or tap the handle.
/// A live number with its unit smaller beside it, in three equal columns that shrink to fit.
struct LiveStat: View {
    var value: String
    var unit: String
    var label: String
    var color: Color = .white
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .firstTextBaseline, spacing: 3) {
                Text(value).font(.display(30)).foregroundStyle(color)
                if !unit.isEmpty { Text(unit).font(.body(13, .bold)).foregroundStyle(color.opacity(0.75)) }
            }
            .lineLimit(1).minimumScaleFactor(0.6)
            Text(label.uppercased()).font(.body(11, .bold)).tracking(0.8).foregroundStyle(.white.opacity(0.6)).lineLimit(1).minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Recording: a red dot that breathes.
struct PulsingDot: View {
    @State private var on = false
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        Circle().fill(Color.brandSignal).frame(width: 10, height: 10)
            .background(Circle().fill(Color.brandSignal.opacity(0.4)).scaleEffect(on ? 2.2 : 1).opacity(on ? 0 : 1))
            .onAppear { if !still { withAnimation(.easeOut(duration: 1.4).repeatForever(autoreverses: false)) { on = true } } }
            .accessibilityHidden(true)
    }
}

struct RecordingPanel: View {
    enum Stop: Int { case peek, half, full }
    @Environment(AppModel.self) private var model
    @State private var confirm = false
    /// The day started by itself a little while ago: Undo, asking first once there's a real track.
    @State private var undo = AutoStart.Undo.hidden
    @State private var confirmUndo = false
    /// Peek, half, or full: all the way up, under the status bar (the search bar and cards step aside).
    @Binding var stop: Stop
    @State private var drag: CGFloat = 0

    var body: some View {
        let recorder = model.recorder
        let sp = model.speech
        let stats = recorder.liveStats
        let label = Color.white.opacity(0.6)
        VStack(alignment: .leading, spacing: 12) {
            Capsule().fill(.white.opacity(0.4)).frame(width: 44, height: 5)
                .frame(maxWidth: .infinity).padding(.top, -8).padding(.bottom, -2)
                .contentShape(Rectangle().inset(by: -14))
                .onTapGesture { withAnimation(.snappy) { stop = stop == .peek ? .half : stop == .half ? .full : .peek } }
                .accessibilityLabel(sp.texts.showMoreOrLess)
                .accessibilityIdentifier("drawerHandle").accessibilityAddTraits(.isButton)
            // One status line: pulsing dot, "Recording · Skiing" / "· On Chairlift 56" / "· Paused"; altitude on the right.
            HStack(spacing: 8) {
                if recorder.isPaused {
                    Circle().fill(.white.opacity(0.5)).frame(width: 10, height: 10).accessibilityHidden(true)
                } else {
                    PulsingDot()
                }
                // On a lift: its icon ahead of "On Chairlift 56", white on the night panel.
                if let k = LiveStatus.shared.liftKind(activity: recorder.liveState, pause: recorder.pauseReason, map: model.map,
                                                      at: recorder.lastPoint?.coordinate) {
                    LiftIcon(kind: k, size: 20).foregroundStyle(.white)
                }
                Text(LiveStatus.shared.line(activity: recorder.liveState, pause: recorder.pauseReason, map: model.map,
                                            at: recorder.lastPoint?.coordinate, sp: sp))
                    .font(.body(15, .bold)).foregroundStyle(.white).fitLines(2, scale: 0.8)
                Spacer(minLength: 6)
                if let alt = LiveStatus.shared.altitude(metres: recorder.altitude.map { KotlinDouble(value: $0) } ?? recorder.lastPoint?.altitude) {
                    Text(alt).font(.body(15, .heavy)).foregroundStyle(Color.brandTeal).monospacedDigit()
                }
            }
            if let start = recorder.points.first?.time {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Text(Date(timeIntervalSince1970: start), style: .timer).font(.display(stop == .half ? 52 : 40).monospacedDigit()).foregroundStyle(.white)
                    Text(sp.texts.since + Format.time(start)).font(.body(11, .bold)).tracking(0.8).foregroundStyle(label)
                    Spacer(minLength: 0)
                }
            }
            // Undo stands in for the hint, the last run and the queue: the closed drawer has no room for one line more.
            if undo != .hidden, stats.runs == 0 {
                undoLine
            } else if stats.runs == 0 {
                HStack(spacing: 10) {
                    Image(systemName: "figure.skiing.downhill").font(.system(size: 20, weight: .bold)).foregroundStyle(Color.brandTeal)
                    Text(sp.texts.yourStatsShowUpAfter)
                        .font(.body(15, .bold)).foregroundStyle(.white.opacity(0.85))
                }
                .padding(.vertical, 6)
            } else {
                HStack(alignment: .top, spacing: 8) {
                    LiveStat(value: "\(stats.runs)", unit: "", label: sp.texts.runs)
                    LiveStat(value: Format.speedNumber(stats.topSpeed), unit: "km/h", label: sp.texts.topSpeed, color: .brandTeal)
                    LiveStat(value: Format.distanceNumber(stats.downhillDistance), unit: Format.distanceUnit(stats.downhillDistance), label: sp.texts.skiedTitle)
                }
            }
            // The run just finished, readable at a glance on the lift, whatever the drawer's height.
            if undo != .hidden {
                if stats.runs > 0 { undoLine }
            } else if stop != .full, let last = DayTimeline.shared.lastRun(runs: recorder.liveRuns, skiing: recorder.liveState == .skiing, sp: sp) {
                Text(last).font(.body(14, .bold)).foregroundStyle(.white.opacity(0.85)).accessibilityIdentifier("lastRun")
            }
            if stop != .peek {
                if stats.runs > 0 {
                    HStack(alignment: .top, spacing: 8) {
                        LiveStat(value: Format.speedNumber(stats.averageSpeed), unit: "km/h", label: sp.texts.typicalSpeed)
                        LiveStat(value: Format.distanceNumber(stats.verticalDescent), unit: Format.distanceUnit(stats.verticalDescent), label: sp.texts.vertical)
                        LiveStat(value: "\(stats.liftRides)", unit: "", label: sp.texts.lifts)
                    }
                }
                if undo == .hidden, let q = model.lastQueue {
                    // Past tense, and gone 10 min after that ride: not "you're queueing" while you sit in a hut.
                    TimelineView(.periodic(from: .now, by: 30)) { tl in
                        if let line = q.drawerLine(now: tl.date.timeIntervalSince1970, sp: sp, lift: model.map?.ways[q.liftId]) {
                            HStack(spacing: 8) {
                                Circle().fill(q.color).frame(width: 9, height: 9)
                                Text(line).font(.body(14, .heavy)).foregroundStyle(.white).fitLines(2, scale: 0.85)
                                Spacer(minLength: 0)
                                Text(sp.texts.shared).font(.body(11, .bold)).tracking(0.8).foregroundStyle(Color.brandTeal)
                            }
                        }
                    }
                }
            }
            if stop == .full {
                // Runs and lift rides as they happened, newest on top; the list fills the screen and scrolls.
                Text(sp.texts.todayCaps).font(.body(12, .bold)).tracking(1.2).foregroundStyle(Color.brandTeal)
                if recorder.liveTimeline.isEmpty {
                    Text(sp.texts.yourRunsAndLiftsShow)
                        .font(.body(15)).foregroundStyle(.white.opacity(0.75))
                    Spacer(minLength: 0)
                } else {
                    ScrollView {
                        LazyVStack(spacing: 0) {
                            ForEach(recorder.liveTimeline.reversed(), id: \.id) { item in
                                if let run = item.run { LiveRunRow(run: run) }
                                else if let lift = item.lift { LiveLiftRow(ride: lift) }
                                Divider().overlay(.white.opacity(0.15))
                            }
                        }
                    }
                    .frame(maxHeight: .infinity)
                }
            }
            if stop != .peek {
                HStack(spacing: 10) {
                    // Pause saves battery (low-power location, nothing recorded); an automatic pause resumes on its own.
                    if !recorder.isDemo {
                        Button { recorder.isPaused ? recorder.resumeRecording() : recorder.pause() } label: {
                            Label(recorder.isPaused ? sp.texts.resume : sp.texts.pause,
                                  systemImage: recorder.isPaused ? "play.fill" : "pause.fill")
                                .font(.body(16, .bold)).padding(.vertical, 12).frame(maxWidth: .infinity, minHeight: 48, maxHeight: .infinity)
                                .overlay(Capsule().stroke(Color.brandTeal, lineWidth: 1))
                                .foregroundStyle(Color.brandTeal)
                        }
                        .buttonStyle(.plain)
                    }
                    Button { confirm = true } label: {
                        // Once a day, and never by accident: plain words beside Pause, not a second loud button.
                        Text(sp.texts.finishSkiDay).font(.body(16, .bold)).multilineTextAlignment(.center)
                            .frame(maxWidth: .infinity, minHeight: 48, maxHeight: .infinity).contentShape(Rectangle())
                            .foregroundStyle(.white.opacity(0.85))
                    }
                    .buttonStyle(.plain)
                }
                .fixedSize(horizontal: false, vertical: true) // both as tall as the taller one, at the largest text too
            }
        }
        .frame(maxHeight: stop == .full ? .infinity : nil, alignment: .top)
        .nightPanel()
        .offset(y: max(drag, -24))
        .gesture(DragGesture(minimumDistance: 8)
            .onChanged { drag = $0.translation.height }
            .onEnded { v in
                let h = v.predictedEndTranslation.height
                withAnimation(.snappy) {
                    if h < -60 { stop = Stop(rawValue: min(stop.rawValue + (h < -320 ? 2 : 1), 2)) ?? .full }
                    else if h > 60 { stop = Stop(rawValue: max(stop.rawValue - (h > 320 ? 2 : 1), 0)) ?? .peek }
                    drag = 0
                }
            })
        .confirmationDialog(sp.texts.finishYourSkiDay, isPresented: $confirm, titleVisibility: .visible) {
            Button(sp.texts.finishAndSave) { model.finishByHand() }
            Button(sp.texts.keepRecording, role: .cancel) {}
        }
        // An alert, not a bubble on the drawer: both answers are always there to read.
        .alert(sp.texts.dropThisRecording, isPresented: $confirmUndo) {
            Button(sp.texts.dropIt, role: .destructive) { model.presence.undoAutoStart(from: "app") }
            Button(sp.texts.keepRecording, role: .cancel) {}
        } message: { Text(sp.texts.whatsRecordedSoFarIsnt) }
        .task {
            while !Task.isCancelled {
                undo = model.presence.undo
                try? await Task.sleep(for: .seconds(10))
            }
        }
    }

    /// "Started by itself   Undo": on one line, or Undo underneath when the text is too large for that.
    private var undoLine: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 12) {
                undoText.lineLimit(1).fixedSize()
                Spacer(minLength: 0)
                undoButton
            }
            VStack(alignment: .leading, spacing: 0) {
                undoText.fixedSize(horizontal: false, vertical: true)
                undoButton
            }
        }
        // The button's 48 pt reach into the drawer's own spacing.
        .padding(.vertical, -10)
    }

    private var undoText: some View {
        Text(model.speech.texts.startedByItself).font(.body(14, .bold)).foregroundStyle(.white.opacity(0.85))
            .accessibilityIdentifier("startedByItself")
    }

    private var undoButton: some View {
        Button {
            undo = model.presence.undo // five minutes may have passed since the last look
            switch undo {
            case .atOnce: model.presence.undoAutoStart(from: "app")
            case .ask: confirmUndo = true
            default: break
            }
        } label: {
            Text(model.speech.texts.undo).font(.body(14, .heavy)).foregroundStyle(Color.brandTeal).fixedSize()
                .frame(minWidth: 48, minHeight: 48).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("undoAutoStart")
    }
}

/// "3  1.2 km · 340 m down · 4 min   62 km/h"
struct LiveRunRow: View {
    let run: RunSummary
    var body: some View {
        HStack(spacing: 12) {
            Text("\(run.number)").font(.display(22)).foregroundStyle(Color.track)
                .frame(width: 36, height: 36).background(Circle().fill(.white))
            VStack(alignment: .leading, spacing: 1) {
                Text("\(Format.distance(run.distance)) · \(Format.distance(run.vertical)) ↓").font(.body(16, .bold)).foregroundStyle(.white)
                Text("\(Format.time(run.start)) · \(Format.duration(run.duration))").font(.body(13)).foregroundStyle(.white.opacity(0.65))
            }
            Spacer()
            Text(Format.speed(run.topSpeed)).font(.display(22)).foregroundStyle(Color.brandTeal)
        }
        .padding(.vertical, 8)
    }
}

/// A lift ride in the "Today" list, quieter than a run: its icon in a thin ring, muted text, the climb on the right.
/// "Gondola 37 Spinale  10:42 · 6 min · queue 3 min   ↑ 600 m"
struct LiveLiftRow: View {
    @Environment(AppModel.self) private var model
    let ride: LiftRide
    var body: some View {
        let sp = model.speech
        let details = [Format.time(ride.start), Format.duration(ride.duration), DayTimeline.shared.waitLabel(ride: ride, sp: sp)]
            .compactMap { $0 }.joined(separator: " · ")
        HStack(spacing: 12) {
            LiftIcon(kind: ride.kind, size: 20).foregroundStyle(.white.opacity(0.85))
                .frame(width: 36, height: 36)
                .background(Circle().fill(.white.opacity(0.08)))
                .overlay(Circle().strokeBorder(.white.opacity(0.45), lineWidth: 1.5))
            VStack(alignment: .leading, spacing: 1) {
                Text(DayTimeline.shared.title(ride: ride, sp: sp)).font(.body(15, .bold)).foregroundStyle(.white.opacity(0.8)).fitName()
                Text(details).font(.body(13)).foregroundStyle(.white.opacity(0.55)).fitLines(2)
            }
            Spacer()
            Text("↑ \(Format.distance(ride.vertical))").font(.body(15, .heavy)).foregroundStyle(.white.opacity(0.6)).monospacedDigit()
        }
        .padding(.vertical, 6)
        .accessibilityElement(children: .combine)
    }
}

/// "George is nearby": a crew friend just came within a few hundred metres after a while away.
struct NearbyBanner: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if let a = model.nearby.last {
            HStack(spacing: 12) {
                Text(String(a.name.prefix(1)).uppercased()).font(.display(18)).foregroundStyle(Color.brandBlue)
                    .frame(width: 38, height: 38).background(Circle().fill(.white))
                VStack(alignment: .leading, spacing: 1) {
                    Text(a.title).font(.body(16, .heavy)).foregroundStyle(.white)
                    Text(a.text).font(.body(13)).foregroundStyle(.white.opacity(0.9)).lineLimit(2)
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 14).padding(.vertical, 10)
            .background(Brand.glow, in: RoundedRectangle(cornerRadius: 22))
            .compositingGroup() // the shadow of the shape only, not of the words on it
            .shadow(radius: 6, y: 3)
            .onTapGesture { model.nearby.last = nil }
            .task(id: a.title) {
                try? await Task.sleep(for: .seconds(20))
                model.nearby.last = nil
            }
        }
    }
}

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
        .background(Color(uiColor: .systemBackground), in: RoundedRectangle(cornerRadius: 20))
        .overlay(alignment: .topTrailing) {
            // Look around the map anyway: zoom into any ski area to see its slopes.
            if let onClose {
                Button(action: onClose) {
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
                Text(allowed ? model.speech.texts.youreNotAtASki : LocationWords.shared.title(sp: model.speech))
                    .font(.body(17, .bold)).foregroundStyle(Color.brandInk).multilineTextAlignment(.center)
                Text(allowed ? model.speech.texts.pistioWakesUpWhenYou
                     : LocationWords.shared.why(sp: model.speech))
                    .font(.body(14)).foregroundStyle(Color(uiColor: .secondaryLabel)).multilineTextAlignment(.center)
                if let n = model.autoResort.nearest {
                    Label(n.label(s: model.speech), systemImage: "mountain.2")
                        .font(.body(14, .semibold)).foregroundStyle(Color.brandInk).multilineTextAlignment(.center)
                }
                // Any ski area in the world: weather, slopes, lifts and webcams (a read-only visit).
                Button { model.showExplore = true } label: {
                    VStack(spacing: 2) {
                        Text(model.speech.texts.exploreResortsCaps).font(.display(20)).tracking(1)
                        Text(model.speech.texts.weatherSlopesLiftsAndWebcams)
                            .font(.body(12)).opacity(0.85).multilineTextAlignment(.center).fitLines(nil).fixedSize(horizontal: false, vertical: true)
                    }
                    .foregroundStyle(.white).frame(maxWidth: .infinity).padding(.vertical, 12).padding(.horizontal, 16)
                    .background(Brand.glow, in: RoundedRectangle(cornerRadius: 16))
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("exploreResorts")
                if let snow = FreshSnow.latest { FreshSnowRow(snow: snow) }
                if !allowed {
                    let blocked = model.recorder.authorization != .notDetermined
                    if blocked {
                        Text(LocationWords.shared.off(sp: model.speech)).font(.caption).foregroundStyle(Color(uiColor: .secondaryLabel))
                    }
                    Button {
                        Diag.log("ui", "tap", ["control": "find_me", "blocked": blocked])
                        model.locateMe()
                    } label: {
                        Label(blocked ? LocationWords.shared.openSettings(sp: model.speech) : LocationWords.shared.findMe(sp: model.speech),
                              systemImage: "location.fill")
                            .font(.body(16, .heavy)).foregroundStyle(Color.brandLink)
                            .frame(maxWidth: .infinity, minHeight: 52)
                            .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(Color.brandLink, lineWidth: 2))
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("findMe")
                } else if model.recorder.lastPoint == nil {
                    Text(model.speech.texts.waitingForYourLocation)
                        .font(.caption).foregroundStyle(Color(uiColor: .secondaryLabel))
                }
            }
        }
        .padding(24)
        .frame(maxWidth: .infinity)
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
                Diag.log("ui", "tap", ["control": "explore_card", "area": model.resorts.currentInfo?.id ?? ""])
                model.fitMeAndArea = nil
                if let box = model.resorts.currentInfo?.box { model.frameArea = box }
            }
            .accessibilityAddTraits(.isButton).accessibilityIdentifier("exploreCard")
            // The card's two round buttons: the slopes (the camera back on the area I'm exploring; "home" is the map's
            // own location button), and the area's page (conditions, webcams).
            HStack(spacing: 10) {
                Button {
                    Diag.log("ui", "tap", ["control": "explore_slopes", "area": model.resorts.currentInfo?.id ?? ""])
                    model.fitMeAndArea = nil
                    if let box = model.resorts.currentInfo?.box { model.frameArea = box }
                } label: {
                    Image(systemName: "mountain.2.fill").font(.title3).frame(width: 48, height: 48)
                        .background(Color.white.opacity(0.15), in: Circle())
                }
                .foregroundStyle(.white).accessibilityLabel(sp.texts.showTheSlopes)
                .accessibilityIdentifier("exploreSlopes")
                Button {
                    Diag.log("ui", "tap", ["control": "explore_info", "area": model.resorts.currentInfo?.id ?? ""])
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
            .font(.body(12, .bold)).foregroundStyle(.white).multilineTextAlignment(.center).fitLines(2, scale: 0.8)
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
                    Button(sp.texts.tryAgain) { model.resorts.retry() }
                        .font(.subheadline.weight(.bold)).buttonStyle(.borderedProminent).controlSize(.small)
                }
            }
            .padding(.horizontal, 12).padding(.vertical, 7)
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: typeSize.isAccessibilitySize ? 18 : 100))
        }
    }
}

/// Explore's hooks on the Ski map: GPS follows exploring or not, START shown/hidden is logged, and the location
/// button's fix frames me and the area together.
private struct ExploreHooks: ViewModifier {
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
