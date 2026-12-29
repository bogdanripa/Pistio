import SwiftUI
import MapKit
import Shared

struct LogbookView: View {
    @Environment(AppModel.self) private var model
    @State private var showImport = false
    @State private var export: ExportItem?
    /// The day just finished (or, in test builds with `-openLatestDay YES`, the newest one) opens by itself.
    @State private var shownDay: DaySummary?
    @State private var justFinished = false

    var body: some View { trackedBody.tracked("LogbookView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let words = LogbookWords.shared
        NavigationStack {
            List { BrandRows {
                if model.logbook.days.isEmpty {
                    // What will land here and the way to it; an old history can still be imported.
                    let here = model.onLocation
                    VStack(spacing: 14) {
                        Image(systemName: "figure.skiing.downhill").font(.system(size: 48, weight: .bold)).foregroundStyle(Color.brandLink)
                        Text(words.emptyTitle(sp: sp).uppercased()).font(.display(28)).foregroundStyle(Color.brandInk).multilineTextAlignment(.center)
                        Text(words.emptyText(here: here, sp: sp)).font(.body(16)).foregroundStyle(.secondary).multilineTextAlignment(.center)
                        Button {
                            Analytics.tap("go_to_start", ["here": here])
                            model.selectedTab = .ski
                            if !here { model.showExplore = true }
                        } label: {
                            Text(here ? words.goToStart(sp: sp) : words.explore(sp: sp)).font(.body(17, .bold)).foregroundStyle(.white)
                                .frame(maxWidth: .infinity, minHeight: 56).background(Color.brandBlue, in: Capsule())
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("logbookGo")
                        Button { Analytics.tap("import_past"); showImport = true } label: {
                            Text(words.importPast(sp: sp)).font(.body(15, .bold)).foregroundStyle(Color.brandLink)
                                .frame(minHeight: 48).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                    .frame(maxWidth: .infinity).padding(.vertical, 24)
                    .listRowBackground(Color.clear).listRowSeparator(.hidden)
                } else {
                    Section {
                        HeroHeader(eyebrow: words.daysOnSnow(n: Int32(model.logbook.days.count), sp: sp), title: words.title(sp: sp)) {
                            let life = model.logbook.lifetime
                            let label = Color.white.opacity(0.6)
                            HStack {
                                BigStat(value: Format.distance(life.verticalDescent), label: words.vertical(sp: sp), color: .white, labelColor: label)
                                BigStat(value: "\(life.runs)", label: words.runsLabel(sp: sp), color: .white, labelColor: label)
                                BigStat(value: Format.speed(life.topSpeed), label: words.topSpeed(sp: sp), color: .brandTeal, labelColor: label)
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
                            Text(words.season(label: season.label, days: Int32(season.days.count), vertical: season.totals.verticalDescent, sp: sp))
                        }
                    }
                }
            } }
            .brandList()
            .navigationTitle(model.logbook.days.isEmpty ? words.title(sp: sp) : "")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Button(words.importTracks(sp: sp), systemImage: "square.and.arrow.down") { Analytics.tap("import_tracks"); showImport = true }
                        Button(words.exportAll(sp: sp), systemImage: "square.and.arrow.up") {
                            Analytics.tap("export_all")
                            Task { export = (try? await model.logbook.exportAll()).map(ExportItem.init) }
                        }
                        Button(words.recalculate(sp: sp), systemImage: "arrow.clockwise") {
                            Analytics.tap("recalculate")
                            Task { await model.logbook.recomputeAll(map: model.map) }
                        }
                    } label: { Image(systemName: "ellipsis.circle").accessibilityLabel(words.more(sp: sp)) }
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
                ShareLink(item: item.url) { Label(words.shareExport(sp: sp), systemImage: "square.and.arrow.up") }
                    .padding()
                    .presentationDetents([.height(120)])
            }
            .navigationDestination(item: $shownDay) { DayDetailView(summary: $0) }
            .onChange(of: model.finishedDay, initial: true) { _, id in
                guard let id, let d = model.logbook.days.first(where: { $0.id == id }) else { return }
                model.finishedDay = nil
                justFinished = true
                shownDay = d
            }
            // "Who did you ski with?" waits until the day is closed.
            .onChange(of: shownDay) { _, d in if d == nil { afterFinish() } }
            .onChange(of: model.selectedTab) { _, tab in if tab != .logbook { afterFinish() } }
            #if DEBUG || PISTIO_REPLAY
            .task(id: model.logbook.days.count) {
                if UserDefaults.standard.bool(forKey: "openLatestDay"), shownDay == nil, let d = model.logbook.days.first { shownDay = d }
            }
            #endif
        }
    }
}

extension LogbookView {
    private func afterFinish() {
        guard justFinished else { return }
        justFinished = false
        model.friendNudge.dayFinished()
    }
}

struct ExportItem: Identifiable {
    let url: URL
    var id: String { url.absoluteString }
}

struct DayRow: View {
    @Environment(AppModel.self) private var model
    let day: DaySummary
    @Environment(\.dynamicTypeSize) private var typeSize
    var body: some View {
        let date = Date(timeIntervalSince1970: day.start)
        // Large text: the top speed joins the line under the name instead of a column beside it (which left the name a third of the row).
        let compact = typeSize.isAccessibilitySize
        let top = String(format: "%.0f", day.stats.topSpeed * 3.6)
        let sp = model.speech
        HStack(spacing: 14) {
            // A ticket-stub date: big day number, month underneath.
            VStack(spacing: 0) {
                Text(date.formatted(.dateTime.day())).font(.display(24)).foregroundStyle(.white)
                Text(date.formatted(.dateTime.month(.abbreviated).locale(Format.locale)).uppercased()).font(.body(11, .bold)).foregroundStyle(Color.brandTeal)
            }
            .frame(width: 52).padding(.vertical, 6)
            .background(Brand.hero, in: RoundedRectangle(cornerRadius: 12))
            VStack(alignment: .leading, spacing: 2) {
                Text(day.name ?? Format.day(day.start)).font(.body(16, .bold)).fitLines(3)
                Text(LogbookWords.shared.day(d: day, sp: sp) + (compact ? " · " + sp.texts.topLower + " \(top) km/h" : ""))
                    .font(.body(13)).foregroundStyle(.secondary).fitLines(nil)
                if day.source != TrackSource.recorded { Text(day.source.name).font(.body(11, .bold)).foregroundStyle(Color.brandLink) }
            }
            Spacer(minLength: 0)
            if !compact {
                VStack(alignment: .trailing, spacing: 0) {
                    Text(top).font(.display(24)).foregroundStyle(Color.brandLink)
                    Text(sp.texts.kmHTop).font(.body(10, .bold)).foregroundStyle(.secondary).fixedSize()
                }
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
        List { BrandRows {
            if let day, let ins = insights {
                Section {
                    // Where and when, together.
                    let place = summary.name ?? resort?.name
                    VStack(alignment: .leading, spacing: 2) {
                        Text((place ?? Format.day(summary.start)).uppercased()).font(.display(30)).foregroundStyle(Color.brandInk).fitLines(3, scale: 0.6)
                        if place != nil { Text(Format.day(summary.start)).font(.body(16, .semibold)).foregroundStyle(.secondary) }
                    }
                    .accessibilityElement(children: .combine).accessibilityAddTraits(.isHeader)
                    .listRowBackground(Color.clear).listRowInsets(EdgeInsets(top: 0, leading: 4, bottom: 0, trailing: 4))
                }
                Section {
                    ZStack(alignment: .topLeading) {
                        DayMapView(insights: ins, resort: resort, labels: labels, selected: selected, interactive: false)
                            // It never takes a touch, so a finger on it scrolls the page.
                            .allowsHitTesting(false)
                        // The small map only opens the big one.
                        Color.clear.contentShape(Rectangle()).onTapGesture { Analytics.tap("day_map"); fullscreen = true }
                            .accessibilityElement().accessibilityLabel(sp.texts.fullScreenMap).accessibilityIdentifier("dayMap")
                        if let selected { SelectionChip(insights: ins, index: selected).padding(10) }
                    }
                    .overlay(alignment: .bottomLeading) {
                        if !ins.speedLines.isEmpty {
                            SpeedLegend(scale: ins.speedScale)
                                .padding(.horizontal, 10).padding(.vertical, 6)
                                .background(.white.opacity(0.9), in: Capsule()).padding(10)
                                .environment(\.colorScheme, .light) // on the map, which is always light
                        }
                    }
                    .overlay(alignment: .bottomTrailing) {
                        Button { Analytics.tap("day_map_full_screen"); fullscreen = true } label: {
                            Image(systemName: "arrow.up.left.and.arrow.down.right")
                                .font(.system(size: 15, weight: .bold)).foregroundStyle(Color.brandNavy)
                                .frame(width: 48, height: 48).background(.white, in: Circle()).shadow(radius: 2)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(sp.texts.fullScreenMap)
                        .padding(10)
                    }
                    .frame(height: 280)
                    .listRowInsets(EdgeInsets())
                }
                if DayPicture.shared.has(day: ins) {
                    Section {
                        ShareDayButton(insights: ins, resort: resort, others: model.logbook.days.filter { $0.id != summary.id }.map(\.stats),
                                       place: summary.name ?? resort?.name, date: Format.day(summary.start))
                            .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
                    }
                }
                // The day's longest run, above the numbers: tapped, it lights up on the map.
                if let best = ins.longestRun, let i = ins.entries.firstIndex(of: best) {
                    Section {
                        Button { Analytics.tap("best_run"); withAnimation { selected = i } } label: {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(LogbookWords.shared.bestRun(sp: sp).uppercased()).font(.body(12, .bold)).tracking(1.2).foregroundStyle(Color.brandTeal)
                                Text(DayInsights.companion.title(e: best, sp: sp).uppercased()).font(.display(26)).foregroundStyle(.white).fitLines(3, scale: 0.6)
                                Text(DayInsights.companion.subtitle(e: best, sp: sp)).font(.body(15, .bold)).foregroundStyle(.white.opacity(0.85))
                            }
                            .multilineTextAlignment(.leading)
                            .frame(maxWidth: .infinity, alignment: .leading).padding(18).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityHint(LogbookWords.shared.bestRunHint(sp: sp))
                        .accessibilityIdentifier("bestRun")
                        .listRowInsets(EdgeInsets()).listRowBackground(Brand.hero)
                    }
                }
                Section(sp.texts.stats) { StatsGrid(stats: ins.stats).padding(.vertical, 4) }
                if !ins.entries.isEmpty {
                    Section(sp.texts.highlights) {
                        DayHighlights(insights: ins) { i in withAnimation { selected = i } }
                            .listRowInsets(EdgeInsets())
                    }
                }
                Section(sp.texts.timeline) {
                    ForEach(0..<ins.entries.count, id: \.self) { i in
                        EntryRow(insights: ins, index: i, selected: selected == i) {
                            withAnimation(.snappy) { selected = selected == i ? nil : i }
                        }
                        .listRowBackground(selected == i ? Color.brandPick : Color.brandCard)
                    }
                }
                if let file = day.originalFileName {
                    Section(sp.texts.imported) {
                        LabeledContent(sp.texts.file, value: file)
                        LabeledContent(sp.texts.pointsTitle, value: "\(day.points.count)")
                    }
                }
            } else {
                ProgressView()
            }
        } }
        .brandList()
        .navigationBarTitleDisplayMode(.inline)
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

/// The day's track on the resort: each run in its slope's colour with a white edge, lifts dark,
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
    @State private var stretch = LineNet.stretch(zoom: 14)
    @State private var viewBox: ViewBox?

    var body: some View {
        AwayMap {
        GeometryReader { geo in
        Map(position: $position, interactionModes: interactive ? .all : []) {
            if let resort, let layers = MapLayerCache.shared.layers(for: resort) {
                ResortOverlay(layers: layers, zoom: 13, faded: true, stretch: stretch, showClosed: false)
                // Annotations: drawn above the track's lines, like on the live map.
                PisteLabels(labels: (labels ?? layers.labelSet).labels(zoom: zoom, view: viewBox))
            }
            DayTrackOverlay(insights: insights, selected: selected)
        }
        .mapStyle(.standard(elevation: .flat, pointsOfInterest: .excludingAll))
        .environment(\.colorScheme, .light) // the map is light in dark mode too
        .onMapCameraChange(frequency: .onEnd) { ctx in
            let z = (MapZoom.of(ctx.region, width: geo.size.width) * 4).rounded() / 4
            if z != zoom { zoom = z }
            let s = LineNet.stretch(zoom: MapZoom.of(ctx.region, width: geo.size.width))
            if s != stretch { stretch = s }
            if !(viewBox?.covers(ctx.region) ?? false) { viewBox = ViewBox(ctx.region, grow: 0.5) }
        }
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
        let lift: Bool
    }

    private struct Speed: Identifiable {
        let id: Int
        let coords: [CLLocationCoordinate2D]
        let band: Int
    }

    /// One piece of the day, drawn whole: a run's edge and colours (or its slope's colour), a lift's edge and dark line.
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
            Piece(id: i, coords: p.path.map(\.cl), color: Color(argb: p.color), lift: p.lift)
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
        ForEach(off.filter(\.lift)) { p in
            MapPolyline(coordinates: p.coords).stroke(p.color.opacity(0.22),
                style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
        }
        ForEach(dim) { l in
            MapPolyline(coordinates: l.coords).stroke(Color.speedBand(l.band).opacity(0.25), style: StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round))
        }
        // Descents coloured by speed (yellow slow → orange → red fast) over a thin light edge; lifts keep a white one.
        ForEach(units) { u in
            if u.lift {
                MapPolyline(coordinates: u.line).stroke(.white, style: StrokeStyle(lineWidth: w * 0.55 + 3, lineCap: .round, lineJoin: .round))
                    .mapOverlayLevel(level: .aboveLabels)
                MapPolyline(coordinates: u.line).stroke(u.color, style: StrokeStyle(lineWidth: w * 0.55, lineCap: .round, lineJoin: .round))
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
                    Text(DayInsights.companion.title(e: e, sp: model.speech)).font(.body(14, .bold)).foregroundStyle(Color.brandNavy).fitName()
                    Text(DayInsights.companion.subtitle(e: e, sp: model.speech)).font(.body(12)).foregroundStyle(Color(white: 0.35)).fitLines(2)
                }
            }
            .padding(.horizontal, 12).padding(.vertical, 8)
            .background(.white, in: RoundedRectangle(cornerRadius: 14))
            .compositingGroup() // the shadow of the shape only, not of the words on it
            .shadow(color: .black.opacity(0.15), radius: 4, y: 2)
        }
    }
}

/// Full-screen map with the day's timeline in a drawer: a peek at the bottom, or dragged up most of the screen.
private struct FullScreenDayView: View {
    @Environment(\.colorScheme) private var scheme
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
            DayMapView(insights: insights, resort: resort, labels: labels, selected: selected).ignoresSafeArea().mapTopShade(dark: scheme == .dark)
            HStack(alignment: .top, spacing: 8) {
                Button { Analytics.tap("day_map_close"); dismiss() } label: {
                    Image(systemName: "xmark").font(.system(size: 15, weight: .bold)).foregroundStyle(Color.brandNavy)
                        .frame(width: 48, height: 48).background(.white, in: Circle()).shadow(radius: 2)
                }
                .accessibilityLabel(sp.texts.closeMap)
                if let selected { SelectionChip(insights: insights, index: selected) }
            }
            .padding(12)
        }
        .sheet(isPresented: .constant(true)) {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(title.uppercased()).font(.display(24)).foregroundStyle(Color.brandInk)
                        Text("\(insights.stats.runs) \(sp.texts.runsLower) · \(Format.distance(insights.stats.downhillDistance)) \(sp.texts.skied) · \(Format.distance(insights.stats.verticalDescent)) \(sp.texts.verticalLower) · \(insights.stats.liftRides) \(sp.texts.liftRidesLower)")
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
                            .background(selected == i ? Color.brandPick : .clear)
                        }
                    }
                    .padding(.bottom, 24)
                }
            }
            .presentationDetents([.height(190), .fraction(0.72)], selection: $detent)
            .presentationBackgroundInteraction(.enabled(upThrough: .fraction(0.72)))
            .presentationDragIndicator(.visible)
            .interactiveDismissDisabled()
            .presentationBackground(Color.brandPaper)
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
            .overlay(RoundedRectangle(cornerRadius: size * 0.3).strokeBorder(Color.badgeEdge, lineWidth: 1))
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
            Button(action: { Analytics.tap("day_entry"); onTap() }) {
                HStack(spacing: 12) {
                    EntryBadge(entry: e)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(DayInsights.companion.title(e: e, sp: sp)).font(.body(15, .bold))
                            .foregroundStyle(e.isBreak ? Color.secondary : Color.brandInk).fitLines(nil).fixedSize(horizontal: false, vertical: true)
                        Text(DayInsights.companion.subtitle(e: e, sp: sp)).font(.body(13)).foregroundStyle(.secondary).fitLines(nil).fixedSize(horizontal: false, vertical: true)
                    }
                    Spacer(minLength: 0)
                    Text(Format.time(e.start)).font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier(e.isLift ? "timelineLift" : "timelineEntry")
            .accessibilityHint(sp.texts.showsItOnTheMapTitle)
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
                        MiniStat(value: e.distance > 0 ? Format.distance(e.distance) : "–", label: sp.texts.distance)
                        MiniStat(value: Format.distance(e.vertical), label: sp.texts.vertical)
                        MiniStat(value: Format.duration(e.movingTime), label: sp.texts.timeOnSkis)
                    }
                    GridRow {
                        MiniStat(value: e.topSpeed > 0 ? Format.speed(e.topSpeed) : "–", label: sp.texts.topSpeedShort, color: .brandLink)
                        MiniStat(value: e.averageSpeed > 0 ? Format.speed(e.averageSpeed) : "–", label: sp.texts.typical)
                        MiniStat(value: e.pause >= 30 ? Format.duration(e.pause) : "–", label: sp.texts.stopped)
                    }
                }
                let profile = insights.profile(entry: e, maxSamples: 120)
                if profile.count > 2 {
                    ProfileChart(samples: profile, showSpeed: true).frame(height: 110)
                    HStack(spacing: 12) {
                        Label(sp.texts.speed, systemImage: "circle.fill").foregroundStyle(Color.brandLink)
                        Label(sp.texts.altitudeTitle, systemImage: "circle.fill").foregroundStyle(ProfileChart.altitude)
                    }
                    .font(.caption2).labelStyle(DotLabel())
                }
            } else if e.isLift {
                Grid(alignment: .leading, horizontalSpacing: 12) {
                    GridRow {
                        MiniStat(value: Format.duration(e.movingTime), label: sp.texts.ride)
                        MiniStat(value: e.wait >= 30 ? Format.duration(e.wait) : sp.texts.none, label: sp.texts.queueTitle,
                                 color: e.wait >= 300 ? .brandSignal : .brandInk)
                        MiniStat(value: "+" + Format.distance(e.vertical), label: sp.texts.climb)
                    }
                }
                // Every ride on this lift that day with its measured queue, this one in bold.
                if let id = e.way?.id {
                    let rides = LiftWaitInfo.companion.dayRides(entries: insights.entries, liftId: id, sp: sp)
                    if !rides.isEmpty {
                        LiftWaitRows(info: LiftWaitInfo(expected: nil, expectedLevel: nil, source: "", rides: rides),
                                     title: sp.texts.yourRidesOnThisLift, highlightAt: e.start)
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
            Text(value).font(.display(18)).foregroundStyle(color).fitLines(1, scale: 0.5)
            Text(label.uppercased()).font(.body(10, .bold)).foregroundStyle(.secondary).fitLines(2, scale: 0.7)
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
                    .stroke(Color.brandLink, style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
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
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let sp = model.speech
        let ins = insights
        let label = Color.white.opacity(0.65)
        VStack(alignment: .leading, spacing: 0) {
            Grid(alignment: .leading, horizontalSpacing: 12, verticalSpacing: 14) {
                GridRow {
                    tile(ins.longestRun.map { Format.distance($0.distance) } ?? "–", sp.texts.longestRun,
                         ins.longestRun.map { DayInsights.companion.title(e: $0, sp: sp) }, .white, label, ins.longestRun)
                    tile(ins.fastestRun.map { Format.speed($0.topSpeed) } ?? "–", sp.texts.fastestRun,
                         ins.fastestRun.map { DayInsights.companion.title(e: $0, sp: sp) }, .brandTeal, label, ins.fastestRun)
                }
                GridRow {
                    tile(ins.mostSkiedSlope.map { "\($0.times)×" } ?? "–", sp.texts.mostSkied,
                         ins.mostSkiedSlope.map { sp.shortName(way: $0.way) }, .white, label, nil)
                    tile(ins.favouriteLift.map { "\($0.rides)×" } ?? "–", sp.texts.favouriteLift,
                         ins.favouriteLift.map { sp.shortName(way: $0.way) }, .white, label, nil)
                }
            }
            .padding(16)
            .background(Brand.hero)

            VStack(alignment: .leading, spacing: 8) {
                let split = ins.timeSplit
                let parts: [(String, Double, Color)] = [
                    (sp.texts.skiingActivity, split.skiing, .brandLink),
                    (sp.texts.lifts, split.lifts, .liftInk),
                    (sp.texts.queues, split.queues, .brandSignal),
                    (sp.texts.breaks, split.breaks, Color(white: 0.72)),
                ]
                Text(sp.texts.whereTheTimeWent).font(.body(14, .bold))
                GeometryReader { geo in
                    HStack(spacing: 0) {
                        ForEach(parts.indices, id: \.self) { i in
                            parts[i].2.frame(width: geo.size.width * split.fraction(part: parts[i].1))
                        }
                    }
                }
                .frame(height: 12).clipShape(Capsule())
                // Four across with whole words; two by two when the text is larger.
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 0, alignment: .topLeading), count: typeSize > .large ? 2 : 4),
                          alignment: .leading, spacing: 8) {
                    ForEach(parts.indices, id: \.self) { i in
                        VStack(alignment: .leading, spacing: 0) {
                            HStack(spacing: 4) {
                                Circle().fill(parts[i].2).frame(width: 8, height: 8)
                                Text(parts[i].0.uppercased()).font(.body(10, .bold)).foregroundStyle(.secondary)
                                    .lineLimit(1).fixedSize()
                            }
                            Text(parts[i].1 >= 30 ? Format.duration(parts[i].1) : "–").font(.display(16))
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                let profile = ins.altitudeProfile(maxSamples: 240)
                if profile.count > 2 {
                    Text(sp.texts.altitudeThroughTheDay).font(.body(14, .bold)).padding(.top, 8)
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
            Analytics.tap("day_highlight")
            if let entry, let i = insights.entries.firstIndex(of: entry) { onOpen(i) }
        } label: {
            VStack(alignment: .leading, spacing: 0) {
                Text(value).font(.display(26)).foregroundStyle(color).lineLimit(1).minimumScaleFactor(0.6)
                Text(title.uppercased()).font(.body(10, .bold)).tracking(0.8).foregroundStyle(label)
                if let name { Text(name).font(.body(12, .semibold)).foregroundStyle(.white).multilineTextAlignment(.leading).fitLines(nil).fixedSize(horizontal: false, vertical: true) }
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
        let importer = model.importer
        let sp = model.speech
        let words = LogbookWords.shared
        NavigationStack {
            List { BrandRows {
                Section {
                    Button(words.chooseFiles(sp: sp), systemImage: "doc.on.doc") { Analytics.tap("import_choose_files"); pickFiles = true }
                    Button(words.chooseFolder(sp: sp), systemImage: "folder") { Analytics.tap("import_choose_folder"); pickFolder = true }
                } footer: {
                    Text(words.importHelp(sp: sp))
                }
                if importer.isImporting {
                    Section {
                        ProgressView(value: Double(importer.processed), total: Double(max(importer.total, 1))) {
                            Text(words.importing(done: Int32(importer.processed), total: Int32(importer.total), sp: sp))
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
                        Text(words.imported(days: Int32(s.imported), duplicates: Int32(s.duplicates), failed: Int32(s.failed), sp: sp))
                    } footer: {
                        if s.failed > 0 { Button(words.retryFailed(sp: sp)) { Analytics.tap("import_retry_failed"); importer.retryFailed() } }
                    }
                }
            } }
            .brandList()
            .navigationTitle(words.importTitle(sp: sp))
            .toolbar { Button(words.done(sp: sp)) { Analytics.tap("done"); dismiss() } }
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
        case .imported: Text(LogbookWords.shared.days(n: r.dayCount, sp: model.speech)).foregroundStyle(.green)
        case .duplicate: Text(LogbookWords.shared.already(sp: model.speech)).foregroundStyle(.secondary)
        default: Text(LogbookWords.shared.unreadable(sp: model.speech)).foregroundStyle(.red).lineLimit(2).font(.caption)
        }
    }
}
