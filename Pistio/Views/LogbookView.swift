import SwiftUI
import MapKit
import Shared

struct LogbookView: View {
    @Environment(AppModel.self) private var model
    @State private var showImport = false
    @State private var export: ExportItem?

    var body: some View {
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
                            Task { await model.logbook.recomputeAll() }
                        }
                    } label: { Image(systemName: "ellipsis.circle") }
                }
            }
            .sheet(isPresented: $showImport) { ImportView() }
            .sheet(item: $export) { item in
                ShareLink(item: item.url) { Label("Share export", systemImage: "square.and.arrow.up") }
                    .padding()
                    .presentationDetents([.height(120)])
            }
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
                Text("\(day.stats.runs) runs · \(Format.distance(day.stats.verticalDescent)) vertical").font(.body(13)).foregroundStyle(.secondary)
                if day.source != TrackSource.recorded { Text(day.source.name).font(.body(11, .bold)).foregroundStyle(Color.brandBlue) }
            }
            Spacer(minLength: 0)
            VStack(alignment: .trailing, spacing: 0) {
                Text(String(format: "%.0f", day.stats.topSpeed * 3.6)).font(.display(24)).foregroundStyle(Color.brandBlue)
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

    var body: some View {
        List {
            if let day {
                Section {
                    Map(initialPosition: .automatic) {
                        ForEach(Array(day.segments.enumerated()), id: \.offset) { _, seg in
                            MapPolyline(coordinates: day.points[Int(seg.startIndex)...Int(seg.endIndex)].map(\.coordinate.cl))
                                .stroke(seg.kind.color, lineWidth: 3)
                        }
                    }
                    .frame(height: 280)
                    .listRowInsets(EdgeInsets())
                }
                Section("Stats") { StatsGrid(stats: day.stats).padding(.vertical, 4) }
                Section("Timeline") {
                    ForEach(Array(day.segments.enumerated()), id: \.offset) { _, seg in
                        HStack {
                            Label(seg.kind.label, systemImage: seg.kind.symbol).foregroundStyle(seg.kind.color)
                            Spacer()
                            Text("\(Format.time(seg.start)) · \(Format.duration(seg.duration))")
                                .font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                        }
                    }
                }
                if let file = day.originalFileName {
                    Section("Imported") {
                        LabeledContent("File", value: file)
                        LabeledContent("Points", value: "\(day.points.count)")
                    }
                }
            } else {
                ProgressView()
            }
        }
        .navigationTitle(Format.day(summary.start))
        .task {
            let id = summary.id
            day = model.logbook.day(id)
        }
    }
}

struct ImportView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var pickFiles = false
    @State private var pickFolder = false

    var body: some View {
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
