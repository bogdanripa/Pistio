import SwiftUI
import MapKit
import Shared

struct LogbookView: View {
    @Environment(AppModel.self) private var model
    @State private var showImport = false
    @State private var export: ExportItem?
    /// `-openLatestDay YES` (test builds): the newest day opens by itself, for screenshots.
    @State private var debugDay: DaySummary?

    var body: some View { trackedBody.tracked("LogbookView") }

    @ViewBuilder private var trackedBody: some View {
        NavigationStack {
            List {
                if model.logbook.days.isEmpty {
                    ContentUnavailableView {
                        Label("No ski days yet", systemImage: "figure.skiing.downhill")
                    } description: {
                        Text("Press Start on the Ski tab, or bring your whole history from Ski Tracks or any GPX app.")
                    } actions: {
                        Button("Import past tracks") { showImport = true }.buttonStyle(.borderedProminent)
                    }
                } else {
                    Section {
                        HeroHeader(eyebrow: "\(model.logbook.days.count) days on snow", title: "Logbook") {
                            let life = model.logbook.lifetime
                            let label = Color.white.opacity(0.6)
                            HStack {
                                BigStat(value: Format.distance(life.verticalDescent), label: "Vertical", color: .white, labelColor: label)
                                BigStat(value: "\(life.runs)", label: "Runs", color: .white, labelColor: label)
                                BigStat(value: Format.speed(life.topSpeed), label: "Top speed", color: .brandTeal, labelColor: label)
                            }
                            .padding(.top, 14)
                        }
                    }
                    .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
                    ForEach(model.logbook.seasons, id: \.label) { season in
                        Section {
                            ForEach(season.days) { d in
                                NavigationLink { DayDetailView(summary: d) } label: { DayRow(day: d) }
                            }
                            .onDelete { idx in idx.map { season.days[$0].id }.forEach(model.logbook.delete) }
                        } header: {
                            Text("\(season.label) · \(season.days.count) \(season.days.count == 1 ? "day" : "days") · \(Format.distance(season.totals.verticalDescent)) vertical")
                        }
                    }
                }
            }
            .navigationTitle(model.logbook.days.isEmpty ? "Logbook" : "")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Button("Import tracks", systemImage: "square.and.arrow.down") { showImport = true }
                        Button("Export all as GPX", systemImage: "square.and.arrow.up") {
                            Task { export = (try? await model.logbook.exportAll()).map(ExportItem.init) }
                        }
                        Button("Recalculate statistics", systemImage: "arrow.clockwise") {
                            Task { await model.logbook.recomputeAll(map: model.map) }
                        }
                    } label: { Image(systemName: "ellipsis.circle") }
                }
            }
            .sheet(isPresented: $showImport) { ImportView() }
            // Saved days were counted with older rules (runs split at every stop, GPS spikes in the top speed):
            // recompute them once from their stored tracks whenever the shared rules change.
            .task(id: model.logbook.days.isEmpty) {
                let key = "logbook.statsVersion"
                let current = Int(StatsCalculator.shared.VERSION)
                guard !model.logbook.days.isEmpty, UserDefaults.standard.integer(forKey: key) < current else { return }
                await model.logbook.recomputeAll(map: model.map)
                UserDefaults.standard.set(current, forKey: key)
            }
            #if DEBUG
            // Simulator screenshots of the day view (launch with -seedSyntheticDay YES): a made-up day on the open map,
            // its first gondola ridden with a good fix only every 75 s. Never in App Store builds, never a real track.
            .task(id: model.map?.id) {
                guard UserDefaults.standard.bool(forKey: "seedSyntheticDay"), let map = model.map else { return }
                let gondolas = map.ways.values.filter { $0.type == .lift && $0.liftType == .gondola }
                guard let lift = gondolas.first(where: { $0.name?.contains("Spinale") == true })
                        ?? gondolas.max(by: { $0.length < $1.length }) else { return }
                let noon = Calendar.current.startOfDay(for: Date()).addingTimeInterval(12.5 * 3600).timeIntervalSince1970
                let points = DemoDay.shared.loggedDay(map: map, lift: lift, end: noon, cabinFix: 75)
                guard points.count > 20 else { return }
                model.logbook.add([PistioCore.shared.withLiftQueues(day: PistioCore.shared.recordedDay(points: points), map: map)])
            }
            #endif
            .sheet(item: $export) { item in
                ShareLink(item: item.url) { Label("Share export", systemImage: "square.and.arrow.up") }
                    .padding()
                    .presentationDetents([.height(120)])
            }
            .navigationDestination(item: $debugDay) { DayDetailView(summary: $0) }
            #if DEBUG || PISTIO_REPLAY
            .task(id: model.logbook.days.count) {
                if UserDefaults.standard.bool(forKey: "openLatestDay"), debugDay == nil, let d = model.logbook.days.first { debugDay = d }
            }
            #endif
        }
    }
}

struct ExportItem: Identifiable {
    let url: URL
    var id: String { url.absoluteString }
}

struct DayRow: View {
    let day: DaySummary
    var body: some View {
        let date = Date(timeIntervalSince1970: day.start)
        HStack(spacing: 14) {
            // A ticket-stub date: big day number, month underneath.
            VStack(spacing: 0) {
                Text(date.formatted(.dateTime.day())).font(.display(24)).foregroundStyle(.white)
                Text(date.formatted(.dateTime.month(.abbreviated)).uppercased()).font(.body(11, .bold)).foregroundStyle(Color.brandTeal)
            }
            .frame(width: 52).padding(.vertical, 6)
            .background(Brand.hero, in: RoundedRectangle(cornerRadius: 12))
            VStack(alignment: .leading, spacing: 2) {
                Text(day.name ?? Format.day(day.start)).font(.body(16, .bold)).lineLimit(1)
                Text("\(day.stats.runs) runs · \(Format.distance(day.stats.downhillDistance)) · \(Format.distance(day.stats.verticalDescent)) vertical"
                     + (day.queueTime >= 60 ? " · \(Format.duration(day.queueTime)) in queues" : ""))
                    .font(.body(13)).foregroundStyle(.secondary).lineLimit(1)
                if day.source != TrackSource.recorded { Text(day.source.name).font(.body(11, .bold)).foregroundStyle(Color.brandLink) }
            }
            Spacer(minLength: 0)
            VStack(alignment: .trailing, spacing: 0) {
                Text(String(format: "%.0f", day.stats.topSpeed * 3.6)).font(.display(24)).foregroundStyle(Color.brandLink)
                Text("KM/H TOP").font(.body(10, .bold)).foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 4)
    }
}

struct DayDetailView: View {
    @Environment(AppModel.self) private var model
    let summary: DaySummary
    @State private var day: SkiDay?
    @State private var insights: DayInsights?
    /// The ski area the day was skied in (not necessarily the one open now), for its slopes, numbers and lift names.
    @State private var resort: ResortMap?
    /// That area's run numbers and lift names, the day's own named from further out (PisteMapStyle.dayLabels).
    @State private var labels: LabelSet?
    @State private var selected: Int?
    @State private var fullscreen = false

    var body: some View { trackedBody.tracked("DayDetailView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        List {
            if let day, let ins = insights {
                Section {
                    ZStack(alignment: .topLeading) {
                        DayMapView(insights: ins, resort: resort, labels: labels, selected: selected, interactive: false)
                        // The small map only opens the big one.
                        Color.clear.contentShape(Rectangle()).onTapGesture { fullscreen = true }
                        if let selected { SelectionChip(insights: ins, index: selected).padding(10) }
                    }
                    .overlay(alignment: .bottomLeading) {
                        if !ins.speedLines.isEmpty {
                            SpeedLegend(scale: ins.speedScale)
                                .padding(.horizontal, 10).padding(.vertical, 6)
                                .background(.white.opacity(0.9), in: Capsule()).padding(10)
                        }
                    }
                    .overlay(alignment: .bottomTrailing) {
                        Button { fullscreen = true } label: {
                            Image(systemName: "arrow.up.left.and.arrow.down.right")
                                .font(.system(size: 15, weight: .bold)).foregroundStyle(Color.brandNavy)
                                .frame(width: 40, height: 40).background(.white, in: Circle()).shadow(radius: 2)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(sp.t(en: "Full-screen map", ro: "Hartă pe tot ecranul"))
                        .padding(10)
                    }
                    .frame(height: 280)
                    .listRowInsets(EdgeInsets())
                }
                Section(sp.t(en: "Stats", ro: "Statistici")) { StatsGrid(stats: ins.stats).padding(.vertical, 4) }
                if !ins.entries.isEmpty {
                    Section(sp.t(en: "Highlights", ro: "Repere")) {
                        DayHighlights(insights: ins) { i in withAnimation { selected = i } }
                            .listRowInsets(EdgeInsets())
                    }
                }
                if !day.liftQueues.isEmpty {
                    Section {
                        LiftQueuesCard(queues: day.liftQueues)
                    } header: {
                        Text(sp.t(en: "Lift queues", ro: "Cozi la lift"))
                    } footer: {
                        Text(sp.t(en: "Measured from your track: from slowing down near the bottom station until the ride started. Shared as live queue times with skiers at the resort.",
                                  ro: "Măsurat din traseul tău: de când ai încetinit lângă stația de jos până a pornit urcarea. Trimis ca timp de așteptare live pentru schiorii din stațiune."))
                    }
                }
                Section(sp.t(en: "Timeline", ro: "Cronologie")) {
                    ForEach(0..<ins.entries.count, id: \.self) { i in
                        EntryRow(insights: ins, index: i, selected: selected == i) {
                            withAnimation(.snappy) { selected = selected == i ? nil : i }
                        }
                        .listRowBackground(selected == i ? Color.brandBlue.opacity(0.08) : Color(uiColor: .secondarySystemGroupedBackground))
                    }
                }
                if let file = day.originalFileName {
                    Section(sp.t(en: "Imported", ro: "Importat")) {
                        LabeledContent(sp.t(en: "File", ro: "Fișier"), value: file)
                        LabeledContent(sp.t(en: "Points", ro: "Puncte"), value: "\(day.points.count)")
                    }
                }
            } else {
                ProgressView()
            }
        }
        .navigationTitle(Format.day(summary.start))
        .sensoryFeedback(.selection, trigger: selected)
        .fullScreenCover(isPresented: $fullscreen) {
            if let ins = insights { FullScreenDayView(insights: ins, resort: resort, labels: labels, title: Format.day(summary.start), selected: $selected) }
        }
        .task {
            let id = summary.id
            guard let d = model.logbook.day(id) else { return }
            day = d
            // The day's own ski area: the open one if the day is in it, else one on this phone (or downloaded once).
            let c = d.points.first?.coordinate
            let open = model.map.flatMap { m in c.flatMap { m.boundingBox?.expanded(metres: 2000).contains(c: $0) == true ? m : nil } }
            await show(d, on: open)
            if open == nil, let c, let other = await model.resorts.map(containing: c) { await show(d, on: other) }
        }
    }

    /// Draws the day on [map]: its slopes, numbers and lift names, and the runs recomputed against it.
    private func show(_ d: SkiDay, on map: ResortMap?) async {
        let known = map === model.map ? model.mapLabels : nil
        // Segments, stats and runs are recomputed from the stored track with the current rules.
        let (ins, all, set) = await Task.detached(priority: .userInitiated) { () -> (DayInsights, [MapLabel], LabelSet?) in
            let ins = DayInsights.companion.of(day: d, map: map)
            guard let map else { return (ins, [], nil) }
            let all = known ?? PisteMapStyle.shared.labels(map: map)
            return (ins, all, LabelSet(PisteMapStyle.shared.dayLabels(labels: all, ways: ins.pieces.compactMap(\.way))))
        }.value
        if let map, MapLayerCache.shared.layers(for: map) == nil { MapLayerCache.shared.prepare(map, labels: all) }
        resort = map
        labels = set
        insights = ins
    }
}

/// The day's track on the resort: each run in its slope's colour with a white edge, lifts dark and dashed,
/// over the faded piste map. With `selected` that run or lift stands out and the camera fits it.
private struct DayMapView: View {
    @Environment(AppModel.self) private var model
    let insights: DayInsights
    let resort: ResortMap?
    let labels: LabelSet?
    let selected: Int?
    var interactive = true
    @State private var position: MapCameraPosition = .automatic
    /// Like the live map: run numbers and lift names decluttered for the zoom, near what's in view.
    @State private var zoom: Double = 14
    @State private var viewBox: ViewBox?

    var body: some View {
        GeometryReader { geo in
        Map(position: $position, interactionModes: interactive ? .all : []) {
            if let resort, let layers = MapLayerCache.shared.layers(for: resort) {
                ResortOverlay(layers: layers, zoom: 13, faded: true)
                // Annotations: drawn above the track's lines, like on the live map.
                PisteLabels(labels: (labels ?? layers.labelSet).labels(zoom: zoom, view: viewBox))
            }
            DayTrackOverlay(insights: insights, selected: selected)
        }
        .mapStyle(.standard(elevation: .flat, pointsOfInterest: .excludingAll))
        .onMapCameraChange(frequency: .onEnd) { ctx in
            let z = (MapZoom.of(ctx.region, width: geo.size.width) * 4).rounded() / 4
            if z != zoom { zoom = z }
            if !(viewBox?.covers(ctx.region) ?? false) { viewBox = ViewBox(ctx.region, grow: 1) }
        }
        }
        .onAppear { fit(animated: false) }
        .onChange(of: selected) { fit(animated: true) }
    }

    private func fit(animated: Bool) {
        let box = selected.flatMap { i in i < insights.entries.count ? insights.entries[i].box : nil }
            ?? BoundingBox.companion.enclosing(coords: insights.points.map(\.coordinate))
        guard let box else { return }
        if animated { withAnimation(.easeInOut(duration: 0.6)) { position = .region(box.region) } } else { position = .region(box.region) }
    }
}

private struct DayTrackOverlay: MapContent {
    let insights: DayInsights
    let selected: Int?

    private struct Piece: Identifiable {
        let id: Int
        let coords: [CLLocationCoordinate2D]
        let color: Color
        let dashed: Bool
    }

    private struct Speed: Identifiable {
        let id: Int
        let coords: [CLLocationCoordinate2D]
        let band: Int
    }

    /// One piece of the day, drawn whole: a run's edge and colours (or its slope's colour), a lift's edge and dashes.
    private struct Unit: Identifiable {
        let id: String
        let lift: Bool
        let line: [CLLocationCoordinate2D]
        let color: Color
        let bands: [Speed]
    }

    var body: some MapContent {
        // A break has no track of its own: picking one marks the spot and leaves the whole day drawn.
        let focus = selected.flatMap { i in i < insights.entries.count && !insights.entries[i].isBreak ? i : nil }
        let off = insights.pieces.enumerated().filter { focus != nil && Int($0.element.entry) != focus }.map { i, p in
            Piece(id: i, coords: p.path.map(\.cl), color: Color(argb: p.color), dashed: p.dashed)
        }
        let dim = insights.speedLines.enumerated().filter { focus != nil && Int($0.element.entry) != focus }.map { i, l in
            Speed(id: i, coords: l.coordinates.map(\.cl), band: Int(l.band))
        }
        // The shown pieces in time order, each drawn whole: later runs cover the edges of earlier laps.
        let key = focus.map { "\($0)" } ?? "all"
        let units = insights.units.enumerated().compactMap { k, u -> Unit? in
            guard focus == nil || Int(u.entry) == focus else { return nil }
            let color = k < insights.pieces.count ? Color(argb: insights.pieces[k].color) : Color.track
            return Unit(id: "\(key).\(k)", lift: u.lift, line: u.line.map(\.cl), color: color,
                        bands: u.bands.enumerated().map { i, b in Speed(id: i, coords: b.coordinates.map(\.cl), band: Int(b.band)) })
        }
        // The live track's line (TrackStyle.WIDTH, thin like Ski Tracks), a touch wider for one picked run.
        let style = TrackStyle.shared
        let w: Double = focus == nil ? style.WIDTH : style.WIDTH * style.PICKED
        let round = StrokeStyle(lineWidth: w, lineCap: .round, lineJoin: .round)
        // Everything else steps back when one run or lift is picked.
        ForEach(off.filter(\.dashed)) { p in
            MapPolyline(coordinates: p.coords).stroke(p.color.opacity(0.22),
                style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round, dash: [5, 5]))
        }
        ForEach(dim) { l in
            MapPolyline(coordinates: l.coords).stroke(Color.speedBand(l.band).opacity(0.25), style: StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round))
        }
        // Descents coloured by speed (yellow slow → orange → red fast) over a thin light edge; lifts keep a white one.
        ForEach(units) { u in
            if u.lift {
                MapPolyline(coordinates: u.line).stroke(.white, style: StrokeStyle(lineWidth: w * 0.55 + 3, lineCap: .round, lineJoin: .round))
                    .mapOverlayLevel(level: .aboveLabels)
                MapPolyline(coordinates: u.line).stroke(u.color, style: StrokeStyle(lineWidth: w * 0.55, lineCap: .butt, dash: [6, 5]))
                    .mapOverlayLevel(level: .aboveLabels)
            } else {
                MapPolyline(coordinates: u.line).stroke(Color.trackCasing, style: StrokeStyle(lineWidth: style.casingWidth(width: w), lineCap: .round, lineJoin: .round))
                    .mapOverlayLevel(level: .aboveLabels)
                if u.bands.isEmpty {
                    MapPolyline(coordinates: u.line).stroke(u.color, style: round).mapOverlayLevel(level: .aboveLabels)
                }
                ForEach(u.bands) { l in
                    MapPolyline(coordinates: l.coords).stroke(Color.speedBand(l.band), style: round).mapOverlayLevel(level: .aboveLabels)
                }
            }
        }
        if let selected, selected < insights.entries.count {
            let e = insights.entries[selected]
            Annotation("", coordinate: insights.points[Int(e.startIndex)].coordinate.cl) {
                Circle().fill(Color.brandTeal).frame(width: 12, height: 12).overlay(Circle().stroke(.white, lineWidth: 2.5))
            }
            .annotationTitles(.hidden)
            Annotation("", coordinate: insights.points[Int(e.endIndex)].coordinate.cl) {
                Circle().fill(Color.brandNavy).frame(width: 12, height: 12).overlay(Circle().stroke(.white, lineWidth: 2.5))
            }
            .annotationTitles(.hidden)
        }
    }
}

/// The picked run or lift's name and numbers, over the map.
private struct SelectionChip: View {
    @Environment(AppModel.self) private var model
    let insights: DayInsights
    let index: Int

    var body: some View {
        if index < insights.entries.count {
            let e = insights.entries[index]
            HStack(spacing: 8) {
                EntryBadge(entry: e, size: 26)
                VStack(alignment: .leading, spacing: 0) {
                    Text(DayInsights.companion.title(e: e, sp: model.speech)).font(.body(14, .bold)).foregroundStyle(Color.brandNavy).lineLimit(1)
                    Text(DayInsights.companion.subtitle(e: e, sp: model.speech)).font(.body(12)).foregroundStyle(Color(white: 0.35)).lineLimit(1)
                }
            }
            .padding(.horizontal, 12).padding(.vertical, 8)
            .background(.white, in: RoundedRectangle(cornerRadius: 14))
            .shadow(color: .black.opacity(0.15), radius: 4, y: 2)
        }
    }
}

/// Full-screen map with the day's timeline in a drawer: a peek at the bottom, or dragged up most of the screen.
private struct FullScreenDayView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let insights: DayInsights
    let resort: ResortMap?
    let labels: LabelSet?
    let title: String
    @Binding var selected: Int?
    @State private var detent: PresentationDetent = .height(190)

    var body: some View { trackedBody.tracked("FullScreenDayView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        ZStack(alignment: .topLeading) {
            DayMapView(insights: insights, resort: resort, labels: labels, selected: selected).ignoresSafeArea()
            HStack(alignment: .top, spacing: 8) {
                Button { dismiss() } label: {
                    Image(systemName: "xmark").font(.system(size: 15, weight: .bold)).foregroundStyle(Color.brandNavy)
                        .frame(width: 40, height: 40).background(.white, in: Circle()).shadow(radius: 2)
                }
                .accessibilityLabel(sp.t(en: "Close map", ro: "Închide harta"))
                if let selected { SelectionChip(insights: insights, index: selected) }
            }
            .padding(12)
        }
        .sheet(isPresented: .constant(true)) {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(title.uppercased()).font(.display(24)).foregroundStyle(Color.brandInk)
                        Text("\(insights.stats.runs) \(sp.t(en: "runs", ro: "coborâri")) · \(Format.distance(insights.stats.downhillDistance)) \(sp.t(en: "skied", ro: "schiat")) · \(Format.distance(insights.stats.verticalDescent)) \(sp.t(en: "vertical", ro: "diferență de nivel")) · \(insights.stats.liftRides) \(sp.t(en: "lifts", ro: "urcări"))")
                            .font(.body(13)).foregroundStyle(.secondary)
                        if !insights.speedLines.isEmpty { SpeedLegend(scale: insights.speedScale).padding(.top, 4) }
                    }
                    .padding(.horizontal, 20).padding(.top, 18).padding(.bottom, 8)
                    LazyVStack(spacing: 0) {
                        ForEach(0..<insights.entries.count, id: \.self) { i in
                            EntryRow(insights: insights, index: i, selected: selected == i) {
                                withAnimation(.snappy) { selected = selected == i ? nil : i }
                            }
                            .padding(.horizontal, 20).padding(.vertical, 8)
                            .background(selected == i ? Color.brandBlue.opacity(0.08) : .clear)
                        }
                    }
                    .padding(.bottom, 24)
                }
            }
            .presentationDetents([.height(190), .fraction(0.72)], selection: $detent)
            .presentationBackgroundInteraction(.enabled(upThrough: .fraction(0.72)))
            .presentationDragIndicator(.visible)
            .interactiveDismissDisabled()
            .sensoryFeedback(.selection, trigger: selected)
        }
    }
}

/// A coloured square for a run (its slope's colour), dark for a lift, grey for a break.
private struct EntryBadge: View {
    let entry: DayEntry
    var size: CGFloat = 34

    var body: some View {
        let (bg, symbol): (Color, String) = entry.isRun ? (Color(argb: DayInsights.companion.colorOf(way: entry.way)), "figure.skiing.downhill")
            : entry.isLift ? (Color(argb: DayInsights.companion.LIFT), "")
            : (Color(white: 0.72), "pause.circle")
        Group {
            if entry.isLift {
                LiftIcon(kind: .of(entry.way?.liftType), size: size * 0.66)
            } else {
                Image(systemName: symbol).font(.system(size: size * 0.5, weight: .bold))
            }
        }
            .foregroundStyle(.white)
            .frame(width: size, height: size)
            .background(bg, in: RoundedRectangle(cornerRadius: size * 0.3))
    }
}

/// A timeline row named after its slope or lift; tapped, it shows it on the map and opens its numbers.
private struct EntryRow: View {
    @Environment(AppModel.self) private var model
    let insights: DayInsights
    let index: Int
    let selected: Bool
    let onTap: () -> Void

    var body: some View {
        let e = insights.entries[index]
        let sp = model.speech
        VStack(alignment: .leading, spacing: 0) {
            Button(action: onTap) {
                HStack(spacing: 12) {
                    EntryBadge(entry: e)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(DayInsights.companion.title(e: e, sp: sp)).font(.body(15, .bold))
                            .foregroundStyle(e.isBreak ? Color.secondary : Color.brandInk).lineLimit(1)
                        Text(DayInsights.companion.subtitle(e: e, sp: sp)).font(.body(13)).foregroundStyle(.secondary).lineLimit(1)
                    }
                    Spacer(minLength: 0)
                    Text(Format.time(e.start)).font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint(sp.t(en: "Shows it on the map", ro: "Arată pe hartă"))
            if selected { EntryDetail(insights: insights, entry: e).padding(.leading, 46).padding(.top, 10) }
        }
    }
}

/// The numbers of one run, lift ride or break, with a speed and altitude chart for runs.
private struct EntryDetail: View {
    @Environment(AppModel.self) private var model
    let insights: DayInsights
    let entry: DayEntry

    var body: some View {
        let sp = model.speech
        let e = entry
        VStack(alignment: .leading, spacing: 10) {
            if e.isRun {
                if e.slopes.count > 1 {
                    Text(DayInsights.companion.route(e: e, sp: sp)).font(.body(13, .semibold)).foregroundStyle(Color.brandLink)
                }
                Grid(alignment: .leading, horizontalSpacing: 12, verticalSpacing: 8) {
                    GridRow {
                        MiniStat(value: Format.distance(e.distance), label: sp.t(en: "Distance", ro: "Distanță"))
                        MiniStat(value: Format.distance(e.vertical), label: sp.t(en: "Vertical", ro: "Diferență"))
                        MiniStat(value: Format.duration(e.movingTime), label: sp.t(en: "Skiing", ro: "Pe schiuri"))
                    }
                    GridRow {
                        MiniStat(value: Format.speed(e.topSpeed), label: sp.t(en: "Top", ro: "Maximă"), color: .brandLink)
                        MiniStat(value: Format.speed(e.averageSpeed), label: sp.t(en: "Typical", ro: "Tipică"))
                        MiniStat(value: e.pause >= 30 ? Format.duration(e.pause) : "–", label: sp.t(en: "Stopped", ro: "Oprit"))
                    }
                }
                let profile = insights.profile(entry: e, maxSamples: 120)
                if profile.count > 2 {
                    ProfileChart(samples: profile, showSpeed: true).frame(height: 110)
                    HStack(spacing: 12) {
                        Label(sp.t(en: "Speed", ro: "Viteză"), systemImage: "circle.fill").foregroundStyle(Color.brandBlue)
                        Label(sp.t(en: "Altitude", ro: "Altitudine"), systemImage: "circle.fill").foregroundStyle(ProfileChart.altitude)
                    }
                    .font(.caption2).labelStyle(DotLabel())
                }
            } else if e.isLift {
                Grid(alignment: .leading, horizontalSpacing: 12) {
                    GridRow {
                        MiniStat(value: Format.duration(e.movingTime), label: sp.t(en: "Ride", ro: "Urcare"))
                        MiniStat(value: e.wait >= 30 ? Format.duration(e.wait) : sp.t(en: "None", ro: "Deloc"), label: sp.t(en: "Queue", ro: "Coadă"),
                                 color: e.wait >= 300 ? .brandSignal : .brandInk)
                        MiniStat(value: "+" + Format.distance(e.vertical), label: sp.t(en: "Climb", ro: "Diferență"))
                    }
                }
            }
            Text("\(Format.time(e.start)) – \(Format.time(e.end))").font(.caption).foregroundStyle(.secondary)
        }
        .padding(.bottom, 4)
    }
}

private struct DotLabel: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 4) { configuration.icon.font(.system(size: 7)); configuration.title.foregroundStyle(.secondary) }
    }
}

private struct MiniStat: View {
    let value: String
    let label: String
    var color: Color = .brandInk

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(value).font(.display(18)).foregroundStyle(color).lineLimit(1).minimumScaleFactor(0.7)
            Text(label.uppercased()).font(.body(10, .bold)).foregroundStyle(.secondary).lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Altitude as a soft area, speed (optional) as a blue line on top. Plain paths, no chart library.
private struct ProfileChart: View {
    static let altitude = Color(red: 0.60, green: 0.66, blue: 0.72)
    let samples: [ProfileSample]
    var showSpeed: Bool

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width, h = geo.size.height
            let t1 = max(samples.last?.seconds ?? 1, 1)
            let aMin = samples.map(\.altitude).min() ?? 0
            let aMax = max(samples.map(\.altitude).max() ?? 0, aMin + 20)
            let vMax = max(samples.map(\.speed).max() ?? 0, 5)
            let x = { (s: ProfileSample) in CGFloat(s.seconds / t1) * w }
            let yAlt = { (s: ProfileSample) in h - CGFloat((s.altitude - aMin) / (aMax - aMin)) * h * 0.9 }
            let ySpeed = { (s: ProfileSample) in h - CGFloat(s.speed / vMax) * h * 0.92 }
            ZStack {
                Path { p in
                    p.move(to: CGPoint(x: 0, y: h))
                    for s in samples { p.addLine(to: CGPoint(x: x(s), y: yAlt(s))) }
                    p.addLine(to: CGPoint(x: w, y: h)); p.closeSubpath()
                }
                .fill(LinearGradient(colors: [Self.altitude.opacity(0.55), Self.altitude.opacity(0.08)], startPoint: .top, endPoint: .bottom))
                Path { p in
                    for (i, s) in samples.enumerated() { i == 0 ? p.move(to: CGPoint(x: x(s), y: yAlt(s))) : p.addLine(to: CGPoint(x: x(s), y: yAlt(s))) }
                }
                .stroke(Self.altitude, lineWidth: 1.5)
                if showSpeed {
                    Path { p in
                        for (i, s) in samples.enumerated() { i == 0 ? p.move(to: CGPoint(x: x(s), y: ySpeed(s))) : p.addLine(to: CGPoint(x: x(s), y: ySpeed(s))) }
                    }
                    .stroke(Color.brandBlue, style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                }
            }
        }
    }
}

/// The day's best bits: longest and fastest run, most-skied slope, favourite lift, where the time went, altitude over the day.
private struct DayHighlights: View {
    @Environment(AppModel.self) private var model
    let insights: DayInsights
    let onOpen: (Int) -> Void

    var body: some View {
        let sp = model.speech
        let ins = insights
        let label = Color.white.opacity(0.65)
        VStack(alignment: .leading, spacing: 0) {
            Grid(alignment: .leading, horizontalSpacing: 12, verticalSpacing: 14) {
                GridRow {
                    tile(ins.longestRun.map { Format.distance($0.distance) } ?? "–", sp.t(en: "Longest run", ro: "Cea mai lungă"),
                         ins.longestRun.map { DayInsights.companion.title(e: $0, sp: sp) }, .white, label, ins.longestRun)
                    tile(ins.fastestRun.map { Format.speed($0.topSpeed) } ?? "–", sp.t(en: "Fastest run", ro: "Cea mai rapidă"),
                         ins.fastestRun.map { DayInsights.companion.title(e: $0, sp: sp) }, .brandTeal, label, ins.fastestRun)
                }
                GridRow {
                    tile(ins.mostSkiedSlope.map { "\($0.times)×" } ?? "–", sp.t(en: "Most skied", ro: "Cea mai schiată"),
                         ins.mostSkiedSlope.map { sp.shortName(way: $0.way) }, .white, label, nil)
                    tile(ins.favouriteLift.map { "\($0.rides)×" } ?? "–", sp.t(en: "Favourite lift", ro: "Liftul preferat"),
                         ins.favouriteLift.map { sp.shortName(way: $0.way) }, .white, label, nil)
                }
            }
            .padding(16)
            .background(Brand.hero)

            VStack(alignment: .leading, spacing: 8) {
                let split = ins.timeSplit
                let parts: [(String, Double, Color)] = [
                    (sp.t(en: "Skiing", ro: "Schi"), split.skiing, .brandBlue),
                    (sp.t(en: "Lifts", ro: "Lifturi"), split.lifts, Color(argb: DayInsights.companion.LIFT)),
                    (sp.t(en: "Queues", ro: "Cozi"), split.queues, .brandSignal),
                    (sp.t(en: "Breaks", ro: "Pauze"), split.breaks, Color(white: 0.72)),
                ]
                Text(sp.t(en: "Where the time went", ro: "Unde a mers timpul")).font(.body(14, .bold))
                GeometryReader { geo in
                    HStack(spacing: 0) {
                        ForEach(parts.indices, id: \.self) { i in
                            parts[i].2.frame(width: geo.size.width * split.fraction(part: parts[i].1))
                        }
                    }
                }
                .frame(height: 12).clipShape(Capsule())
                HStack(alignment: .top) {
                    ForEach(parts.indices, id: \.self) { i in
                        VStack(alignment: .leading, spacing: 0) {
                            HStack(spacing: 4) {
                                Circle().fill(parts[i].2).frame(width: 8, height: 8)
                                Text(parts[i].0.uppercased()).font(.body(10, .bold)).foregroundStyle(.secondary).lineLimit(1)
                            }
                            Text(parts[i].1 >= 30 ? Format.duration(parts[i].1) : "–").font(.display(16))
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                let profile = ins.altitudeProfile(maxSamples: 240)
                if profile.count > 2 {
                    Text(sp.t(en: "Altitude through the day", ro: "Altitudinea de-a lungul zilei")).font(.body(14, .bold)).padding(.top, 8)
                    ProfileChart(samples: profile, showSpeed: false).frame(height: 90)
                    HStack {
                        Text(Format.time(ins.points.first?.time ?? 0))
                        Spacer()
                        Text("\(Format.altitude(ins.stats.minAltitude?.doubleValue)) – \(Format.altitude(ins.stats.maxAltitude?.doubleValue))")
                        Spacer()
                        Text(Format.time(ins.points.last?.time ?? 0))
                    }
                    .font(.caption2).foregroundStyle(.secondary)
                }
            }
            .padding(16)
        }
    }

    private func tile(_ value: String, _ title: String, _ name: String?, _ color: Color, _ label: Color, _ entry: DayEntry?) -> some View {
        Button {
            if let entry, let i = insights.entries.firstIndex(of: entry) { onOpen(i) }
        } label: {
            VStack(alignment: .leading, spacing: 0) {
                Text(value).font(.display(26)).foregroundStyle(color).lineLimit(1).minimumScaleFactor(0.6)
                Text(title.uppercased()).font(.body(10, .bold)).tracking(0.8).foregroundStyle(label)
                if let name { Text(name).font(.body(12, .semibold)).foregroundStyle(.white).lineLimit(1) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .buttonStyle(.plain)
        .disabled(entry == nil)
    }
}

struct ImportView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var pickFiles = false
    @State private var pickFolder = false

    var body: some View { trackedBody.tracked("ImportView") }

    @ViewBuilder private var trackedBody: some View {
        @Bindable var settings = model.settings
        let importer = model.importer
        NavigationStack {
            List {
                Section {
                    Button("Choose files", systemImage: "doc.on.doc") { pickFiles = true }
                    Button("Choose a folder", systemImage: "folder") { pickFolder = true }
                } footer: {
                    Text("Supports Ski Tracks .skiz files and timestamped .gpx files — hundreds at once. "
                         + "Original dates and tracks are kept; re-importing the same files is safe. "
                         + "From Ski Tracks, export your backup, unzip it in Files, then choose the folder.")
                }
                if importer.isImporting {
                    Section {
                        ProgressView(value: Double(importer.processed), total: Double(max(importer.total, 1))) {
                            Text("Importing \(importer.processed) of \(importer.total)…")
                        }
                    }
                }
                if !importer.results.isEmpty {
                    let s = importer.summary
                    Section {
                        ForEach(Array(importer.results.enumerated()), id: \.offset) { _, r in
                            HStack {
                                Text(r.fileName).lineLimit(1)
                                Spacer()
                                status(r)
                            }
                        }
                    } header: {
                        Text("\(s.imported) days imported · \(s.duplicates) duplicates · \(s.failed) failed")
                    } footer: {
                        if s.failed > 0 { Button("Retry failed files") { importer.retryFailed() } }
                    }
                }
                Section {
                    Toggle("Help improve the map with my tracks", isOn: $settings.contributeTraces)
                } footer: {
                    Text("Optional. Aggregated, de-identified traces help find unmapped slopes and connections. "
                         + "Old tracks are never used to decide what is open or safe today. You can turn this off at any time.")
                }
            }
            .navigationTitle("Import history")
            .toolbar { Button("Done") { dismiss() } }
            .fileImporter(isPresented: $pickFiles, allowedContentTypes: [.data], allowsMultipleSelection: true) { result in
                if case .success(let urls) = result { importer.enqueue(urls: urls) }
            }
            .fileImporter(isPresented: $pickFolder, allowedContentTypes: [.folder], allowsMultipleSelection: false) { result in
                if case .success(let urls) = result { importer.enqueue(urls: urls) }
            }
        }
    }

    @ViewBuilder private func status(_ r: ImportItemResult) -> some View {
        switch r.status {
        case .imported: Text("\(r.dayCount) day\(r.dayCount == 1 ? "" : "s")").foregroundStyle(.green)
        case .duplicate: Text("Already imported").foregroundStyle(.secondary)
        default: Text(r.message ?? "Could not read file").foregroundStyle(.red).lineLimit(2).font(.caption)
        }
    }
}

/// The day's lift queues: a dark lift-ticket header with the totals, then one bar per ride, coloured from
/// walk-on green to long-wait red and scaled to the longest wait of the day.
struct LiftQueuesCard: View {
    @Environment(AppModel.self) private var model
    let queues: [LiftQueue]

    var body: some View {
        let sp = model.speech
        let totals = PistioCore.shared.queueTotals(queues: queues)
        let label = Color.white.opacity(0.65)
        let longest = max(totals.longest?.wait ?? 0, 60)
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                BigStat(value: Format.duration(totals.total), label: sp.t(en: "Queuing", ro: "La coadă"), color: .white, labelColor: label)
                BigStat(value: totals.longest.map { LiveReportStyle.shared.wait(seconds: $0.wait, sp: sp) } ?? "–",
                        label: sp.t(en: "Longest", ro: "Cea mai lungă"), color: totals.longest?.color ?? .white, labelColor: label)
                BigStat(value: "\(totals.queued)/\(totals.rides)", label: sp.t(en: "Rides with a wait", ro: "Cu așteptare"),
                        color: .white, labelColor: label)
            }
            .padding(.horizontal, 16).padding(.vertical, 14)
            .background(Brand.hero, in: RoundedRectangle(cornerRadius: 18))
            ForEach(Array(queues.enumerated()), id: \.offset) { _, q in
                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        Text(q.liftName).font(.body(15, .bold)).lineLimit(1)
                        Spacer()
                        Text(Format.time(q.boardedAt)).font(.caption).foregroundStyle(.secondary)
                        Text(LiveReportStyle.shared.wait(seconds: q.wait, sp: sp).uppercased()).font(.display(18))
                    }
                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            Capsule().fill(Color(.tertiarySystemFill))
                            Capsule().fill(q.color).frame(width: geo.size.width * min(1, max(0.04, q.wait / longest)))
                        }
                    }
                    .frame(height: 8)
                }
            }
        }
        .padding(.vertical, 6)
    }
}
