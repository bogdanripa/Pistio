import SwiftUI
import MapKit
import Shared

/// Home: the piste map edge to edge, a search bar on top and one big Start button at the bottom.
/// While recording, the Start button becomes the day's live stats. Tap any slope, lift or hut for details.
struct SkiView: View {
    @Environment(AppModel.self) private var model
    @State private var camera: MapCameraPosition = .userLocation(fallback: .automatic)
    @State private var showSearch = false
    @State private var showRoute = false
    @State private var zoom: Double = 14
    @State private var metresPerPoint: Double = 10
    @State private var selectedPoi: PointOfInterest?

    var body: some View {
        @Bindable var model = model
        ZStack(alignment: .bottom) {
            map.ignoresSafeArea(edges: .top)
            VStack(spacing: 8) {
                HStack { Spacer(); VoiceButton() }.padding(.horizontal)
                VStack(spacing: 8) {
                    if model.navigator.route != nil { GuidanceBanner(showSteps: $showRoute) }
                    if let g = model.regroup.summary { GroupCard(summary: g) }
                    if model.map == nil { ResortPickerPrompt() }
                }
                .padding(.horizontal)
                if model.recorder.isRecording { RecordingPanel() } else { StartPanel() }
            }
        }
        .safeAreaInset(edge: .top) { topBar }
        .sheet(isPresented: $showSearch) {
            SlopeSearchView { way in
                showSearch = false
                model.selectedWay = way
            }
        }
        .sheet(isPresented: $showRoute) { routeSheet }
        .sheet(item: $model.selectedWay) { way in
            if let map = model.map {
                WaySheet(way: way, map: map) { poi in
                    model.selectedWay = nil
                    selectedPoi = poi
                }
                .presentationDetents([.medium, .large])
            }
        }
        .onChange(of: model.selectedWay?.id) { _, _ in
            if let way = model.selectedWay, let box = BoundingBox.companion.enclosing(coords: way.geometry) {
                withAnimation { camera = .region(box.region) }
            }
        }
        .onChange(of: model.map?.id) { _, _ in
            // Open on where I am if I'm in this ski area, otherwise the whole area.
            if let me = model.recorder.lastPoint?.coordinate, model.map?.boundingBox?.contains(c: me) == true {
                camera = .region(BoundingBox.companion.around(c: me, metres: 1500).region)
            } else if let box = model.map?.boundingBox { camera = .region(box.region) }
        }
    }

    private var topBar: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Image(systemName: "magnifyingglass").foregroundStyle(Color.brandNavy)
                VStack(alignment: .leading, spacing: 0) {
                    Text(model.map?.name ?? model.speech.t(en: "Choose a ski area", ro: "Alege o zonă de schi"))
                        .font(.headline).foregroundStyle(Color.brandNavy).lineLimit(1)
                    if model.map != nil {
                        Text(model.speech.t(en: "Slopes, lifts, huts", ro: "Pârtii, instalații, cabane")).font(.caption).foregroundStyle(.secondary)
                    }
                }
                Spacer()
            }
            .padding(.horizontal, 16).padding(.vertical, 10)
            .background(.regularMaterial, in: Capsule())
            .contentShape(Capsule())
            .onTapGesture { if model.map != nil { showSearch = true } }
            if model.map != nil {
                HStack {
                    Button { model.navigator.announce(model.navigator.findNearby(.toilets), important: true) } label: {
                        Label(model.speech.t(en: "Toilets", ro: "Toalete"), systemImage: "toilet")
                    }
                    Button { model.navigator.announce(model.navigator.findNearby(.food), important: true) } label: {
                        Label(model.speech.t(en: "Food", ro: "Mâncare"), systemImage: "fork.knife")
                    }
                    if model.regroup.summary == nil, model.navigator.route == nil, !model.friends.friends.isEmpty, model.recorder.lastPoint != nil {
                        Button { model.navigator.announce(model.regroup.start(), important: true) } label: {
                            Label(model.speech.t(en: "Wait for group", ro: "Așteaptă grupul"), systemImage: "person.3")
                        }
                    }
                }
                .font(.subheadline)
                .buttonStyle(.bordered)
                .background(.regularMaterial, in: Capsule())
            }
        }
        .padding(.horizontal)
    }

    private var map: some View {
        GeometryReader { geo in
          MapReader { proxy in
            Map(position: $camera) {
                UserAnnotation()
                if let way = model.selectedWay {
                    // The tapped slope or lift glows so it's obvious which one the sheet is about.
                    MapPolyline(coordinates: way.geometry.map(\.cl))
                        .stroke(Color.brandTeal.opacity(0.6), style: StrokeStyle(lineWidth: 14, lineCap: .round, lineJoin: .round))
                }
                if let resort = model.map {
                    ResortOverlay(map: resort, zoom: zoom)
                    PisteLabels(labels: PisteMapStyle.shared.visible(labels: model.mapLabels, zoom: zoom)) { id in
                        selectedPoi = resort.pointsOfInterest.first { $0.id == id }
                    }
                }
                mapExtras
            }
            .onMapCameraChange(frequency: .onEnd) { ctx in
                zoom = MapZoom.of(ctx.region, width: geo.size.width)
                metresPerPoint = ctx.region.span.longitudeDelta * 111_320 * cos(ctx.region.center.latitude * .pi / 180) / max(geo.size.width, 1)
            }
            // Tap a slope or lift (within ~22 points of the line) for its details.
            .onTapGesture { point in
                guard let map = model.map, let c = proxy.convert(point, from: .local) else { return }
                if let way = map.nearestWay(to: Coordinate(latitude: c.latitude, longitude: c.longitude), maxDistance: 22 * metresPerPoint) {
                    model.selectedWay = way
                }
            }
            // Muted base with real relief: tilt the map for a panorama like the printed one.
            .mapStyle(.standard(elevation: .realistic, emphasis: .muted, pointsOfInterest: .excludingAll))
            .mapControls {
                MapUserLocationButton()
                MapCompass()
                MapPitchToggle()
                MapScaleView()
            }
            .sheet(item: $selectedPoi) { poi in
                PoiSheet(poi: model.map?.pointsOfInterest.first { $0.id == poi.id } ?? poi)
                    .presentationDetents([.medium])
            }
          }
        }
    }

    @MapContentBuilder private var mapExtras: some MapContent {
            if let route = model.navigator.route {
                MapPolyline(coordinates: route.geometry.map(\.cl))
                    .stroke(Color.brandTeal, style: StrokeStyle(lineWidth: 7, lineCap: .round, lineJoin: .round))
            }
            if let g = model.regroup.summary {
                ForEach(g.members, id: \.id) { m in
                    if let r = m.route {
                        MapPolyline(coordinates: r.geometry.map(\.cl)).stroke(Color.brandNavy.opacity(0.35), lineWidth: 4)
                    }
                    Annotation(m.name, coordinate: m.position.cl) {
                        Image(systemName: "figure.skiing.downhill")
                            .padding(6)
                            .background(Circle().fill(m.concern ? Color.red : Color.brandTeal))
                            .foregroundStyle(.white)
                    }
                }
            } else {
                ForEach(model.friends.friends) { f in
                    Annotation(f.name, coordinate: f.position.cl) {
                        Image(systemName: f.activity.symbol)
                            .padding(6)
                            .background(Circle().fill(f.isStale() ? .gray : f.activity.color))
                            .foregroundStyle(.white)
                    }
                }
            }
            ForEach(model.contributions.activeReports(for: model.map?.id)) { r in
                Marker(r.kind.label, systemImage: "exclamationmark.triangle", coordinate: r.coordinate.cl)
                    .tint(.yellow)
            }
    }

    private var routeSheet: some View {
        NavigationStack {
            List {
                if let route = model.navigator.route { RouteStepsView(route: route) }
            }
            .navigationTitle(model.navigator.title ?? "Route")
            .toolbar { Button("Done") { showRoute = false } }
        }
        .presentationDetents([.medium, .large])
    }
}

/// The one big button. Asks for location the first time.
struct StartPanel: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let sp = model.speech
        HStack(spacing: 16) {
            VStack(alignment: .leading, spacing: 4) {
                Text(sp.t(en: "Ready to ski?", ro: "Gata de schi?")).font(.title2.bold()).foregroundStyle(Color.brandNavy)
                Text(model.map.map { m in sp.t(en: "Record your day at \(m.name): runs, lifts, speed, and where your friends are.",
                                             ro: "Înregistrează ziua la \(m.name): coborâri, instalații, viteză și unde sunt prietenii.") }
                     ?? sp.t(en: "Records your runs, lifts and speed.", ro: "Înregistrează coborârile, instalațiile și viteza."))
                    .font(.subheadline).foregroundStyle(.secondary)
                if model.settings.skiDayReminders {
                    Label(sp.t(en: "We'll remind you if you forget", ro: "Îți amintim dacă uiți"), systemImage: "bell.fill")
                        .font(.caption.weight(.medium)).foregroundStyle(.teal)
                }
                if model.recorder.authorization == .denied {
                    Text(sp.t(en: "Location is off. Allow it in Settings to record.", ro: "Locația e oprită. Permite-o din Setări ca să înregistrezi."))
                        .font(.caption).foregroundStyle(.red)
                }
            }
            Spacer(minLength: 0)
            Button { model.recorder.startRecording() } label: {
                Text("START").font(.title3.weight(.black)).tracking(1)
                    .frame(width: 96, height: 96)
                    .background(Circle().fill(Color.brandBlue))
                    .foregroundStyle(.white)
                    .shadow(radius: 6, y: 3)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(sp.t(en: "Start recording", ro: "Pornește înregistrarea"))
        }
        .padding(20)
        .background(.regularMaterial, in: UnevenRoundedRectangle(topLeadingRadius: 28, topTrailingRadius: 28))
    }
}

/// Live day: what I'm doing, how long, the numbers, and a deliberate Finish.
struct RecordingPanel: View {
    @Environment(AppModel.self) private var model
    @State private var confirm = false

    var body: some View {
        let recorder = model.recorder
        let sp = model.speech
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Circle().fill(.red).frame(width: 10, height: 10)
                VStack(alignment: .leading, spacing: 0) {
                    Label(recorder.currentActivity.label, systemImage: recorder.currentActivity.symbol)
                        .font(.subheadline.weight(.medium)).foregroundStyle(recorder.currentActivity.color)
                    if let p = recorder.lastPoint, let way = model.map?.nearestWay(to: p.coordinate, maxDistance: 50) {
                        Text(sp.shortName(way: way)).font(.caption).foregroundStyle(.secondary)
                    }
                }
                Spacer()
                if let start = recorder.points.first?.time {
                    Text(Date(timeIntervalSince1970: start), style: .timer)
                        .font(.title.bold().monospacedDigit()).foregroundStyle(Color.brandNavy)
                }
            }
            HStack {
                StatTile(title: sp.t(en: "Downhill", ro: "Coborâre"), value: Format.distance(recorder.liveStats.downhillDistance))
                StatTile(title: sp.t(en: "Runs", ro: "Coborâri"), value: "\(recorder.liveStats.runs)")
                StatTile(title: sp.t(en: "Top", ro: "Maxim"), value: Format.speed(recorder.liveStats.topSpeed))
                StatTile(title: sp.t(en: "Vertical", ro: "Diferență"), value: Format.distance(recorder.liveStats.verticalDescent))
            }
            Button(role: .destructive) { confirm = true } label: {
                Text(sp.t(en: "Finish ski day", ro: "Încheie ziua de schi")).frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered)
        }
        .padding(20)
        .background(.regularMaterial, in: UnevenRoundedRectangle(topLeadingRadius: 28, topTrailingRadius: 28))
        .confirmationDialog(sp.t(en: "Finish your ski day?", ro: "Închei ziua de schi?"), isPresented: $confirm, titleVisibility: .visible) {
            Button(sp.t(en: "Finish and save", ro: "Închei și salvezi")) { recorder.stopRecording() }
            Button(sp.t(en: "Keep recording", ro: "Continui"), role: .cancel) {}
        }
    }
}

struct ResortPickerPrompt: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(spacing: 12) {
            if model.resorts.isLoading {
                ProgressView("Downloading slopes and lifts…")
            } else {
                Image("Logo").resizable().scaledToFit().frame(height: 44).accessibilityLabel("Pistio")
                Text("The Waze for skiing.").font(.subheadline).foregroundStyle(Color.brandNavy)
                Text("Choose a ski area").font(.headline).padding(.top, 4)
                ForEach(model.resorts.presets) { r in
                    Button(r.name) { Task { await model.resorts.select(r) } }
                        .buttonStyle(.bordered)
                }
                Button(model.speech.t(en: "Around me", ro: "Lângă mine")) {
                    if let c = model.recorder.lastPoint?.coordinate { Task { await model.resorts.loadArea(around: c) } }
                }
                .disabled(model.recorder.lastPoint == nil)
                if model.recorder.lastPoint == nil {
                    Text(model.speech.t(en: "\"Around me\" works once your location is known.", ro: "„Lângă mine” merge după ce îți știm locația."))
                        .font(.caption).foregroundStyle(.secondary)
                }
                if let e = model.resorts.lastError { Text(e).font(.caption).foregroundStyle(.red) }
            }
        }
        .padding(24)
        .frame(maxWidth: .infinity)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 20))
    }
}
