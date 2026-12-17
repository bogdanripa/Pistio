import SwiftUI
import MapKit
import Shared

struct TodayView: View {
    @Environment(AppModel.self) private var model
    @State private var camera: MapCameraPosition = .userLocation(fallback: .automatic)
    @State private var showSearch = false
    @State private var showSettings = false
    @State private var showRoute = false
    @State private var zoom: Double = 14
    @State private var selectedPoi: PointOfInterest?

    var body: some View {
        NavigationStack {
            ZStack(alignment: .bottom) {
                map
                VStack(spacing: 8) {
                    HStack { Spacer(); VoiceButton() }
                    if model.navigator.route != nil { GuidanceBanner(showSteps: $showRoute) }
                    if let g = model.regroup.summary {
                        GroupCard(summary: g)
                    } else if model.navigator.route == nil, !model.friends.friends.isEmpty,
                              model.map != nil, model.recorder.lastPoint != nil {
                        Button {
                            model.navigator.announce(model.regroup.start(), important: true)
                        } label: {
                            Label("Wait for the group here", systemImage: "person.3")
                        }
                        .buttonStyle(.bordered)
                        .background(.thinMaterial, in: Capsule())
                    }
                    RecordingCard()
                }
                .padding()
            }
            .navigationTitle(model.map?.name ?? "Pistio")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button { showSettings = true } label: { Image(systemName: "gearshape") }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button { showSearch = true } label: { Image(systemName: "magnifyingglass") }
                        .disabled(model.map == nil)
                }
            }
            .sheet(isPresented: $showSearch) {
                SlopeSearchView { way in
                    showSearch = false
                    if let box = BoundingBox.companion.enclosing(coords: way.geometry) { camera = .region(box.region) }
                }
            }
            .sheet(isPresented: $showSettings) { SettingsView() }
            .sheet(isPresented: $showRoute) { routeSheet }
            .overlay {
                if model.map == nil { ResortPickerPrompt() }
            }
            .onChange(of: model.map?.id) { _, _ in
                if let box = model.map?.boundingBox { camera = .region(box.region) }
            }
        }
    }

    private var map: some View {
        GeometryReader { geo in
            Map(position: $camera) {
                UserAnnotation()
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
            }
            // Muted base with real relief: tilt the map for a panorama like the printed one.
            .mapStyle(.standard(elevation: .realistic, emphasis: .muted, pointsOfInterest: .excludingAll))
            .mapControls {
                MapUserLocationButton()
                MapCompass()
                MapPitchToggle()
                MapScaleView()
            }
            .overlay(alignment: .topLeading) {
                if model.map != nil {
                    HStack {
                        Button { model.navigator.announce(model.navigator.findNearby(.toilets), important: true) } label: {
                            Label(model.speech.t(en: "Nearest WC", ro: "Toaletă"), systemImage: "toilet")
                        }
                        Button { model.navigator.announce(model.navigator.findNearby(.food), important: true) } label: {
                            Label(model.speech.t(en: "Food", ro: "Mâncare"), systemImage: "fork.knife")
                        }
                    }
                    .buttonStyle(.bordered)
                    .background(.thinMaterial, in: Capsule())
                    .padding(8)
                }
            }
            .sheet(item: $selectedPoi) { poi in
                PoiSheet(poi: model.map?.pointsOfInterest.first { $0.id == poi.id } ?? poi)
                    .presentationDetents([.medium])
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

struct RecordingCard: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let recorder = model.recorder
        VStack(alignment: .leading, spacing: 10) {
            if recorder.isRecording {
                HStack {
                    Label(recorder.currentActivity.label, systemImage: recorder.currentActivity.symbol)
                        .foregroundStyle(recorder.currentActivity.color)
                    Spacer()
                    if let p = recorder.lastPoint, let way = model.map?.nearestWay(to: p.coordinate, maxDistance: 50) {
                        Text(way.displayName).font(.caption).foregroundStyle(.secondary)
                    }
                }
                .font(.subheadline.weight(.medium))
                HStack {
                    StatTile(title: "Downhill", value: Format.distance(recorder.liveStats.downhillDistance))
                    StatTile(title: "Runs", value: "\(recorder.liveStats.runs)")
                    StatTile(title: "Top", value: Format.speed(recorder.liveStats.topSpeed))
                    StatTile(title: "Vertical", value: Format.distance(recorder.liveStats.verticalDescent))
                }
            }
            Button {
                recorder.isRecording ? recorder.stopRecording() : recorder.startRecording()
            } label: {
                Label(recorder.isRecording ? "Finish ski day" : "Start recording",
                      systemImage: recorder.isRecording ? "stop.fill" : "record.circle")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .tint(recorder.isRecording ? .red : .accentColor)
            if recorder.authorization == .denied {
                Text("Location access is off. Enable it in Settings to record.")
                    .font(.caption).foregroundStyle(.red)
            }
        }
        .padding()
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16))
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
                Button("Ski area around me") {
                    if let c = model.recorder.lastPoint?.coordinate { Task { await model.resorts.loadArea(around: c) } }
                }
                .disabled(model.recorder.lastPoint == nil)
                if let e = model.resorts.lastError { Text(e).font(.caption).foregroundStyle(.red) }
            }
        }
        .padding(24)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 20))
        .padding()
    }
}
