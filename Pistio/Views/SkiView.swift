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

    private func showWanted() async {
        guard let w = model.wantedOnMap, let map = model.map, map.id == w.area else { return }
        // Two sheets can't swap in the same moment: after the page has gone.
        try? await Task.sleep(for: .milliseconds(650))
        guard !Task.isCancelled else { return }
        model.wantedOnMap = nil
        let waited = Date().timeIntervalSince(w.at)
        // The map took minutes, or a route is being planned by now: a card out of nowhere would only be in the way.
        guard waited < 60, model.previews.state == nil else {
            Diag.log("explore", "wanted_dropped", ["area": w.area, "reason": waited < 60 ? "preview" : "late", "wait_ms": Int(waited * 1000)])
            return
        }
        switch w.what {
        case .way(let id):
            let way = map.ways[id]
            Diag.log("explore", "wanted_way", ["area": w.area, "way": id, "found": way != nil, "wait_ms": Int(waited * 1000)], level: way == nil ? "warn" : "info")
            if let way { model.selectedWay = way }
        case .list(let lifts):
            Diag.log("explore", "wanted_list", ["area": w.area, "of": lifts ? "lifts" : "slopes", "wait_ms": Int(waited * 1000)])
            model.searchLifts = lifts
            showSearch = true
        }
    }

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
                Button(model.speech.texts.goThereAnyway) { Analytics.tap("go_anyway"); model.navigator.answerAnyway(true) }
                    .keyboardShortcut(.defaultAction) // the filled one
                Button(model.speech.texts.dontGoThere, role: .cancel) { Analytics.tap("dont_go_there"); model.navigator.answerAnyway(false) }
            }
            // A route picked on screen opens as an itinerary first (steps, time, distance, Start).
            .onChange(of: model.navigator.awaitingStart) { _, waiting in
                // After the slope/place sheet has gone.
                if waiting { Task { try? await Task.sleep(for: .milliseconds(650)); if model.navigator.awaitingStart { showRoute = true } } }
            }
            // Tapped on a resort page: its card or list, once that area's map is here.
            .task(id: Wanted(what: model.wantedOnMap, map: model.map?.id)) { await showWanted() }
    }
}

private struct Wanted: Hashable { let what: AppModel.WantedOnMap?; let map: String? }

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
    /// Several friends under one marker: tapped, who they are.
    @State private var together: FriendsHere?
    @State private var settle: Task<Void, Never>?
    @State private var awayDismissed = false
    /// The loading card I closed, by its area.
    @State private var loadingClosed: String?
    /// Around the visible map: labels outside it aren't drawn.
    @State private var viewBox: ViewBox?
    @State private var track = LiveTrackLayer()
    /// The view people had when they left the app: a map that was put away meanwhile comes back there.
    @State private var leftAt: MapCamera?
    /// Where the cards at the bottom begin, on the screen: guided, the map keeps me above them.
    @State private var cardsTop: CGFloat = .infinity
    /// The live drawer's height; pulled all the way up it covers the search bar and the cards.
    @State private var drawer: RecordingPanel.Stop = .peek
    @MainActor private static var openedFriend = false
    /// "Show on map": the friend framed on the map, their pin highlighted for a moment and their heading route drawn.
    @State private var shownFriend: String?
    @State private var spotlight: String?
    @State private var showConditions = false
    /// The step of a previewed route that's shown on its own.
    @State private var previewStep: Int?

    @Environment(\.dynamicTypeSize) private var typeSize
    /// A short phone (the iPhone SE's 667 pt; a 13 mini is 812): the friends nudge and the Start card together don't
    /// fit, and the search bar at the largest text sizes pushed itself under the status bar (build 41). The screen's
    /// height, not a measured frame: frames settle in steps, and the map's was under 680 pt even on an 18 Pro.
    private var compactHeight: Bool {
        ((UIApplication.shared.connectedScenes.first as? UIWindowScene)?.screen.bounds.height ?? 1_000) < 700
    }


    @Environment(\.colorScheme) private var scheme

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
        let opening = self.opening
        let awayPrompt = (model.map == nil || model.autoResort.away) && !awayDismissed && !model.autoResort.browsing && !here && opening == nil
        ZStack(alignment: .bottom) {
            mapOrSnow.ignoresSafeArea(edges: .top).modifier(MapVeil(area: opening?.id, open: model.map?.id, saved: model.resorts.isSaved))
            // Dark mode: night under the tab bar. Its glass over the light map was grey, too pale for the white names.
            if scheme == .dark {
                Color.clear.frame(height: 0).background(Color.brandNight, ignoresSafeAreaEdges: .bottom)
                    .allowsHitTesting(false).accessibilityHidden(true)
            }
            if !previewing { VStack(spacing: 8) {
                // On a short phone the drawer half way up leaves no room for the microphone: it waits for the peek.
                if !drawerFull, !(compactHeight && model.recorder.isRecording && drawer == .half), model.map != nil, opening == nil {
                    HStack {
                        Spacer()
                        VoiceButton()
                    }
                    .padding(.horizontal)
                }
                if !drawerFull { VStack(spacing: 8) {
                    // One card at a time: a meeting point asks for an answer, a shared ride can wait.
                    if let meet = model.meetUps.view.offer { MeetUpOfferCard(meetUp: meet) }
                    else if let offer = model.rideShares.offer { RideShareOfferCard(share: offer) }
                    if model.navigator.route != nil { GuidanceBanner(showSteps: $showRoute) }
                    else if model.meetUps.view.active?.ended == false {
                        MeetUpRow(goingThere: false).padding(12).overMap(.thinMaterial, in: RoundedRectangle(cornerRadius: 16))
                    }
                    if let g = model.regroup.summary { GroupCard(summary: g) }
                    if awayPrompt {
                        ResortPickerPrompt { withAnimation { awayDismissed = true } }
                    }
                    // "Skiing is better with friends": only when nothing else is on the map, and never while recording.
                    // Friends already skiing (on the Start card) say it better: then no nudge.
                    // A short screen with the Start card leaves no room for it: it waits for another open.
                    if !awayPrompt, opening == nil, !model.recorder.isRecording, model.rideShares.offer == nil,
                       model.meetUps.view.offer == nil, model.meetUps.view.active == nil, model.navigator.route == nil,
                       model.regroup.summary == nil, skiing.isEmpty, !(compactHeight && here), model.friendNudge.shows(.home) {
                        FriendNudgeCard(shaking: $shaking).transition(.move(edge: .bottom).combined(with: .opacity))
                    }
                }
                .padding(.horizontal)
                .onGeometryChange(for: CGFloat.self) { ($0.frame(in: .global).minY / 8).rounded() * 8 } action: { cardsTop = $0 } }
                // Away from a resort or only looking at one: no START (the away card, or the Exploring bar with
                // "Back to where I am"). START needs me in the area.
                if model.recorder.isRecording {
                    // Looking at another area while the day records: which one, and the way back (the location button).
                    if model.map != nil, model.autoResort.browsing { ExploringBar() }
                    RecordingPanel(stop: $drawer)
                }
                else if let opening {
                    AreaLoadingCard(info: opening) {
                        if model.autoResort.browsing { backToMe() } else { loadingClosed = opening.id; awayDismissed = true }
                    }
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
        .mapTopShade(dark: scheme == .dark) // under the search bar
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
        .modifier(TogetherTapped(ids: $together, friend: $friendSheet))
        .sheet(item: $friendSheet) { f in
            FriendSheet(friendId: f.id)
        }
        .sheet(isPresented: $showConditions) {
            if let info = model.resorts.currentInfo { ConditionsPanel(info: info).presentationDetents([.medium, .large]).presentationBackground(Color.brandPage) }
        }
        // Explore's "Open slope map": the whole area in view once.
        .onChange(of: model.frameArea) { _, box in
            guard let box else { return }
            model.frameArea = nil
            withAnimation { camera = .region(box.region) }
        }
        .sheet(isPresented: $reporting) { LiveReportSheet().presentationDetents([.large]).presentationBackground(Color.brandPaper) }
        .sheet(item: Binding(get: { model.navigator.nearbyPanel }, set: { model.navigator.nearbyPanel = $0 })) { panel in
            NearbySheet(panel: panel).presentationDetents(typeSize.isAccessibilitySize ? [.large] : [.fraction(0.42), .large])
                .presentationBackground(Color.brandPaper)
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
                .presentationBackground(Color.brandPage)
            }
        }
        .onChange(of: model.selectedWay?.id) { _, _ in
            if model.previews.holdCamera { model.previews.holdCamera = false; return }
            if let way = model.selectedWay, let box = BoundingBox.companion.enclosing(coords: way.geometry) {
                withAnimation { camera = .region(box.region) }
            }
        }
        .onChange(of: AwayMaps.shared.away) { _, away in
            // Moved by hand, only the map itself knew where it was.
            if away { if camera.positionedByUser, let leftAt { camera = .camera(leftAt) } }
            else { track.update(points: model.recorder.points, segments: model.recorder.liveSegments, state: model.recorder.liveState) }
        }
        // Your track: rebuilt from new fixes at most every couple of seconds (see LiveTrackLayer).
        // The live state too: on a lift, the newest stretch is drawn as the lift, not as a run (see LiveTrack).
        .onChange(of: model.recorder.points.count, initial: true) { _, _ in
            if AwayMaps.shared.away { return }
            track.update(points: model.recorder.points, segments: model.recorder.liveSegments, state: model.recorder.liveState)
        }
        .onChange(of: model.recorder.liveState) { _, _ in
            if AwayMaps.shared.away { return }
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
        .onChange(of: model.resorts.loading.isLoading || model.resorts.loading.failed != nil) { _, on in if !on { loadingClosed = nil } }
        // No area open yet: once, the map shows where I am (from whatever fix the app has, GPS or not).
        .onChange(of: model.recorder.lastPoint?.time, initial: true) { _, _ in
            guard !centredOnMe, model.map == nil, let me = model.recorder.lastPoint?.coordinate else { return }
            centredOnMe = true
            camera = .region(BoundingBox.companion.around(c: me, metres: 3_000).region)
        }
        // A new day opens the drawer at a peek, and so does a day that goes on after the app was closed: the map is what
        // people look at while skiing.
        .onChange(of: model.recorder.isRecording, initial: true) { _, _ in drawer = .peek }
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

    /// The resort whose map is on its way (or didn't open): the top bar and the card are about it, not about the one I'm
    /// leaving. Not while a day records, nor at my own resort with its map open: START stays.
    private var opening: ResortInfo? {
        guard !model.recorder.isRecording, model.autoResort.browsing || !model.atShownArea,
              let info = model.resorts.loading.takesOver(openId: model.resorts.currentInfo?.id), info.id != loadingClosed else { return nil }
        return info
    }

    private var topBar: some View {
        let opening = self.opening
        return VStack(alignment: .leading, spacing: 8) {
            // One line, three places to tap: search, the weather, where I am. How many slopes and lifts, and that the area
            // works offline, are in the list search opens (Bogdan, 28 Dec 2026: more room for the map).
            HStack(spacing: 0) {
                HStack(spacing: 10) {
                    Image(systemName: "magnifyingglass").foregroundStyle(Color.brandInk)
                    VStack(alignment: .leading, spacing: 0) {
                        let name = opening?.name ?? model.map?.name
                        Text(name ?? model.speech.texts.searchSkiAreas)
                            .font(.body(17, name == nil ? .regular : .bold))
                            .foregroundStyle(name == nil ? Color.secondary : Color.brandInk).fitLines(2, scale: 0.7)
                        OfflineBadge(onMap: true)
                    }
                    Spacer(minLength: 0)
                }
                .padding(.leading, 16).padding(.vertical, 6)
                .frame(minHeight: 48)
                .contentShape(Rectangle())
                .onTapGesture {
                    // An area open: its slopes and lifts. None (away): Explore, typing straight away.
                    if model.map != nil, opening == nil { Analytics.tap("top_search"); showSearch = true }
                    else { Analytics.tap("topbar_search_areas"); model.exploreSearch = true; model.showExplore = true }
                }
                .accessibilityElement(children: .combine)
                .accessibilityAddTraits(.isButton)
                .accessibilityIdentifier("topSearch")
                // "☁ −6°": at a ski area, or exploring one.
                if model.map != nil, opening == nil, !model.autoResort.away || model.autoResort.browsing, let info = model.resorts.currentInfo {
                    ConditionsLine(info: info) { showConditions = true }
                }
                locationButton
            }
            .overMap(in: RoundedRectangle(cornerRadius: 26))
            // On a short phone the route's card with Go reaches up over them: they wait until the route starts or closes.
            if model.map != nil, opening == nil, !(compactHeight && model.navigator.route != nil && model.navigator.awaitingStart) {
                ScrollView(.horizontal, showsIndicators: false) {
                HStack {
                    // Only on location: reporting, nearby places and the group need me there (exploring hides them).
                    if model.onLocation {
                    // Waze-style live report: warm and loud against the cold map, easy to hit with gloves on.
                    Button { Analytics.tap("report"); reporting = true } label: {
                        Label(model.speech.texts.report, systemImage: "megaphone.fill").fontWeight(.heavy)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(Color(argb: LiveReportStyle.shared.color(kind: .crowding)))
                    }
                    // After Report: a group's long name pushed it off the screen's edge.
                    SkiModeChip()
                    if model.onLocation {
                    Button { Analytics.tap("nearby_toilets"); model.navigator.reply(model.navigator.findNearby(.toilets)) } label: {
                        Label(model.speech.texts.toilets, systemImage: "toilet")
                    }
                    Button { Analytics.tap("nearby_food"); model.navigator.reply(model.navigator.findNearby(.food)) } label: {
                        Label(model.speech.texts.food, systemImage: "fork.knife")
                    }
                    if model.regroup.summary == nil, model.navigator.route == nil, !model.friends.friends.isEmpty, model.recorder.lastPoint != nil {
                        Button { Analytics.tap("wait_for_group"); model.navigator.reply(model.regroup.start()) } label: {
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
                .overMap(in: Capsule())
                }
                .scrollClipDisabled()
            }
            if opening == nil, model.resorts.isLoading || model.resorts.loading.failed != nil, model.map != nil || model.autoResort.browsing {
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
            Analytics.tap("my_location", ["mode": live ? "follow" : (model.autoResort.browsing ? "explore" : "away")])
            if live, model.recorder.allowed { withAnimation { camera = .userLocation(followsHeading: false, fallback: camera) } }
            else { backToMe() }
        } label: {
            Image(systemName: "location.fill").font(.system(size: 17, weight: .semibold)).foregroundStyle(Color.brandLink)
                .frame(width: 48, height: 48).contentShape(Rectangle())
        }
        .accessibilityLabel(model.speech.texts.myLocation)
        .accessibilityIdentifier("mapLocate")
        .padding(.trailing, 4)
    }

    private var mapOrSnow: some View {
        AwayMap { map }
        .sheet(item: $selectedPoi) { poi in
            PoiSheet(poi: model.map?.pointsOfInterest.first { $0.id == poi.id } ?? poi)
                .presentationDetents([.medium])
                .presentationBackground(Color.brandPaper)
        }
        #if DEBUG
        .onReceive(NotificationCenter.default.publisher(for: TourSwitches.ownPlace)) { _ in
            selectedPoi = model.map?.pointsOfInterest.first { MapPlaces.shared.added(poi: $0, all: model.contributions.all) != nil }
        }
        #endif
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
                        if model.previews.state == nil { Analytics.tap("map", ["poi": id]); selectedPoi = resort.pointsOfInterest.first { $0.id == id } }
                    } onWay: { id in
                        if model.previews.state == nil { Analytics.tap("map", ["way": id]); model.selectedWay = resort.ways[id] }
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
                if camera.positionedByUser, !model.previews.active { Analytics.mapMoved(metresAcross: ctx.region.span.latitudeDelta * 111_320) }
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
                leftAt = ctx.camera
                let view = BoundingBox(minLatitude: r.center.latitude - r.span.latitudeDelta / 2, minLongitude: r.center.longitude - r.span.longitudeDelta / 2,
                                       maxLatitude: r.center.latitude + r.span.latitudeDelta / 2, maxLongitude: r.center.longitude + r.span.longitudeDelta / 2)
                let byHand = camera.positionedByUser
                settle?.cancel()
                settle = Task {
                    try? await Task.sleep(for: .seconds(1))
                    if !Task.isCancelled, model.previews.state == nil { model.autoResort.cameraSettled(view, byHand: byHand) }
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
                Analytics.tap("map", ["way": way?.id])
                if let way { model.selectedWay = way }
            }
            // Muted base with real relief: tilt the map for a panorama like the printed one.
            .mapStyle(.standard(elevation: .realistic, emphasis: .muted, pointsOfInterest: .excludingAll))
            .environment(\.colorScheme, .light) // also in dark mode (Bogdan, 26 Dec 2026): black slopes must stay easy to see
            // The map runs under the status bar and the search bar; keep its controls (and its
            // centre) below them instead of under the clock.
            // A finger in that strip doesn't move the map: a preview has no search bar there, and wants all of it.
            .safeAreaPadding(.top, model.previews.active ? 0 : 116)
            .modifier(KeepMeInView(camera: $camera, map: geo.frame(in: .global), top: 116, cardsTop: cardsTop, stepsOpen: showRoute))
            .mapControls {
                if !model.previews.active {
                    MapCompass()
                    MapPitchToggle()
                    MapScaleView()
                }
            }
            .perfScript(camera: $camera)
            .onAppear { Perf.startFrameWatch() }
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

    /// Everyone on the map, those standing together under one marker (`FriendsTogether`). By the map's zoom in quarter
    /// steps, so a pan changes nothing.
    private var friendsHere: [FriendsHere] {
        let all: [FriendOnMap]
        if let g = model.regroup.summary {
            all = g.members.filter { $0.status != .paused }.map { m in
                FriendOnMap(id: m.id, name: m.name, at: m.position, picture: picture(m.id), concern: m.concern)
            }
        } else {
            all = model.friends.friends.filter { !$0.sharingPaused }.map { f in
                FriendOnMap(id: f.id, name: f.name, at: f.position, picture: picture(f.id), status: f.activity.color, statusSymbol: f.activity.symbol,
                            liftKind: LiveStatus.shared.friendLiftKind(activity: f.activity, map: model.map, at: f.position),
                            updatedAt: f.updatedAt, stale: f.isStale())
            }
        }
        guard let first = all.first else { return [] }
        let sp = model.speech
        let someone = all.map { f in
            FriendsTogether.Someone(id: f.id, name: f.name, at: f.at, stale: f.stale,
                                    minutesAgo: Int32(max(0, min(1_000_000, Date().timeIntervalSince(f.updatedAt ?? Date()) / 60))),
                                    alone: f.concern || f.id == model.rideShares.leaderId || f.id == spotlight)
        }
        let byId = Dictionary(all.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        return FriendsTogether.shared.of(all: someone, metresPerPoint: FriendsTogether.shared.metresPerPoint(latitude: first.at.latitude, zoom: zoom), sp: sp)
            .map { FriendsHere(friends: $0.compactMap { byId[$0.id] }, label: FriendsTogether.shared.label(together: $0, sp: sp)) }
            .filter { !$0.friends.isEmpty }
    }

    /// The other ski areas named on the map.
    private var otherAreas: [ResortInfo] { model.autoResort.names.filter { $0.id != model.map?.id } }

    @MapContentBuilder private var mapExtras: some MapContent {
            // Zoomed out: the ski areas around, by name. Tap one to fly there; its slopes load as you arrive.
            ForEach(otherAreas, id: \.id) { a in
                Annotation("", coordinate: a.box.center.cl, anchor: .center) {
                    AreaName(name: a.name).onTapGesture {
                        Analytics.tap("map_area_name", ["area": a.id])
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
                }
            }
            // Group mode or friends nearby: the service already shows only who the mode says. Whoever turned sharing off
            // has no place on the map (the friends list says "Location paused").
            ForEach(friendsHere) { h in
                let f = h.friends[0]
                Annotation("", coordinate: f.at.cl, anchor: .bottom) {
                    FriendBubble(name: f.name, picture: f.picture, status: f.status, statusSymbol: f.statusSymbol, liftKind: f.liftKind,
                                 updatedAt: f.updatedAt, stale: f.stale, concern: f.concern, highlight: f.id == model.rideShares.leaderId || f.id == spotlight,
                                 beside: Array(h.friends.dropFirst().prefix(2)), shared: h.friends.count > 1 ? h.label : nil)
                        .scaleEffect(f.id == spotlight ? 1.25 : 1, anchor: .bottom)
                        .animation(.spring(response: 0.35, dampingFraction: 0.5), value: spotlight)
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel(h.label)
                        .accessibilityAddTraits(.isButton)
                        .accessibilityIdentifier(h.friends.count > 1 ? "friendsTogether" : "friendOnMap")
                        .onTapGesture {
                            if h.friends.count > 1 { Analytics.tap("map_friends_together", ["n": h.friends.count]); together = h }
                            else { Analytics.tap("map_friend", ["group": model.regroup.summary != nil]); friendSheet = FriendID(id: f.id) }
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
            List { BrandRows {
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
            } }
            .brandList()
            // Always in reach: in the list, a warning and a long name pushed it off a small phone's half sheet.
            .safeAreaInset(edge: .bottom) {
                if model.navigator.route != nil, model.navigator.awaitingStart {
                    Button { Analytics.tap("route_go"); model.navigator.start(); showRoute = false } label: {
                        Label(model.speech.texts.go, systemImage: "location.north.fill").font(.headline).frame(maxWidth: .infinity, minHeight: 50)
                    }
                    .buttonStyle(.borderedProminent).tint(.brandBlue)
                    .accessibilityIdentifier("routeGo")
                    .padding(.horizontal, 16).padding(.vertical, 8)
                    .background(Color.brandPage)
                }
            }
            .navigationBarTitleDisplayMode(.inline)
            .contentMargins(.top, 0, for: .scrollContent)
            .toolbar { Button(model.speech.texts.done) { Analytics.tap("route_steps_done"); showRoute = false } }
            .solidTopBar()
        }
        // Before the start: tall enough for where to, how long and a warning, whole above Go, also on the smallest phone.
        .presentationDetents(!model.navigator.awaitingStart ? [.medium, .large] : typeSize.isAccessibilitySize ? [.large] : [.height(520), .large])
                .presentationBackground(Color.brandPaper)
    }
}

/// "George is nearby": a crew friend just came within a few hundred metres after a while away. One small line, and not
/// for long: it stands over the map, where the friend is. The notification says it too.
struct NearbyBanner: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if let a = model.nearby.last {
            HStack(spacing: 8) {
                Text(String(a.name.prefix(1)).uppercased()).font(.display(13)).foregroundStyle(Color.brandBlue)
                    .frame(width: 24, height: 24).background(Circle().fill(.white))
                Text(a.text).font(.body(14, .bold)).foregroundStyle(.white).lineLimit(typeSize.isAccessibilitySize ? 4 : 2)
            }
            .padding(.leading, 6).padding(.trailing, 14).padding(.vertical, 6)
            .background(Brand.glow, in: RoundedRectangle(cornerRadius: 18))
            .compositingGroup() // the shadow of the shape only, not of the words on it
            .shadow(radius: 4, y: 2)
            .contentShape(Rectangle())
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("nearbyBanner")
            .onTapGesture { Analytics.tap("nearby_banner_close"); model.nearby.last = nil }
            .task(id: a.title) {
                try? await Task.sleep(for: .seconds(8))
                if !Task.isCancelled { model.nearby.last = nil } // a second friend has their own 8 seconds
            }
        }
    }
}
