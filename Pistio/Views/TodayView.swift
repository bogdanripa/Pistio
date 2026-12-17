import SwiftUI
import MapKit
import Shared

struct TodayView: View {
    @Environment(AppModel.self) private var model
    @State private var camera: MapCameraPosition = .userLocation(fallback: .automatic)
    @State private var showSearch = false
    @State private var showSettings = false
    @State private var showRoute = false

    var body: some View {
        NavigationStack {
            ZStack(alignment: .bottom) {
                map
                VStack(spacing: 8) {
                    if let route = model.activeRoute { routeBanner(route) }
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
        Map(position: $camera) {
            UserAnnotation()
            if let resort = model.map { ResortOverlay(map: resort) }
            if let route = model.activeRoute {
                MapPolyline(coordinates: route.geometry.map(\.cl))
                    .stroke(Color.brandTeal, style: StrokeStyle(lineWidth: 7, lineCap: .round, lineJoin: .round))
            }
            ForEach(model.friends.friends) { f in
                Annotation(f.name, coordinate: f.position.cl) {
                    Image(systemName: f.activity.symbol)
                        .padding(6)
                        .background(Circle().fill(f.isStale() ? .gray : f.activity.color))
                        .foregroundStyle(.white)
                }
            }
            ForEach(model.contributions.activeReports(for: model.map?.id)) { r in
                Marker(r.kind.label, systemImage: "exclamationmark.triangle", coordinate: r.coordinate.cl)
                    .tint(.yellow)
            }
        }
        .mapStyle(.standard(elevation: .realistic, pointsOfInterest: .excludingAll))
        .mapControls {
            MapUserLocationButton()
            MapCompass()
            MapScaleView()
        }
    }

    private func routeBanner(_ route: Route) -> some View {
        HStack {
            Button { showRoute = true } label: {
                HStack {
                    Image(systemName: model.routeState == RouteProgress.State.offRoute ? "arrow.triangle.turn.up.right.circle" : "location.north.line")
                    VStack(alignment: .leading) {
                        Text(model.activeRouteTitle ?? "Route").font(.headline)
                        Text("\(route.summary) · \(Format.duration(route.duration))")
                            .font(.caption).lineLimit(1)
                    }
                    Spacer()
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            Button { model.follow(nil, title: "") } label: { Image(systemName: "xmark.circle.fill") }
                .buttonStyle(.plain)
                .accessibilityLabel("End route")
        }
        .padding(12)
        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 14))
    }

    private var routeSheet: some View {
        NavigationStack {
            List {
                if let route = model.activeRoute { RouteStepsView(route: route) }
            }
            .navigationTitle(model.activeRouteTitle ?? "Route")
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
