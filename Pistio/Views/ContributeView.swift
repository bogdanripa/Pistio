import SwiftUI
import PistioCore

/// Waze-style contributions: quick condition reports, "what is this called?" prompts for
/// unnamed slopes/lifts nearby, corrections, and a confirm/dispute queue.
struct ContributeView: View {
    @Environment(AppModel.self) private var model
    @State private var correcting: MapWay?
    @State private var thanks: String?

    var body: some View {
        NavigationStack {
            List {
                if let map = model.map {
                    if let way = unnamedNearby(map) { NamePrompt(way: way) { submit(.name, way: way, value: $0) } }
                    reportSection(map)
                    queueSection(map)
                    Section {
                        NavigationLink("Correct a slope or lift") {
                            WayPicker(map: map) { correcting = $0 }
                        }
                    } footer: {
                        Text("Names, numbers and difficulty change the map after independent confirmations "
                             + "(or moderator review). New paths are never added to routing until validated.")
                    }
                } else {
                    ContentUnavailableView("No ski area loaded", systemImage: "mountain.2",
                                           description: Text("Choose a ski area on the Today tab."))
                }
            }
            .navigationTitle("Contribute")
            .sheet(item: $correcting) { way in CorrectionForm(way: way) { kind, value in submit(kind, way: way, value: value) } }
            .alert(thanks ?? "", isPresented: Binding(get: { thanks != nil }, set: { if !$0 { thanks = nil } })) {}
        }
    }

    /// Only prompt when the skier is stationary next to an unnamed feature.
    private func unnamedNearby(_ map: ResortMap) -> MapWay? {
        guard let p = model.recorder.lastPoint, (p.speed ?? 0) < 1.5,
              let way = map.nearestWay(to: p.coordinate, maxDistance: 40), !way.isNamed else { return nil }
        return way
    }

    @ViewBuilder private func reportSection(_ map: ResortMap) -> some View {
        let here = model.recorder.lastPoint.flatMap { map.nearestWay(to: $0.coordinate, maxDistance: 60) }
        Section {
            let kinds: [Contribution.Kind] = [.closure, .longQueue, .icy, .crowding, .hazard]
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 100))], spacing: 10) {
                ForEach(kinds, id: \.self) { kind in
                    Button(kind.label) { submit(kind, way: here, value: kind == .longQueue ? "15 min" : "") }
                        .buttonStyle(.bordered)
                        .disabled(model.recorder.lastPoint == nil)
                }
            }
            .padding(.vertical, 4)
        } header: {
            Text(here.map { "Report on \($0.displayName)" } ?? "Report a condition here")
        } footer: {
            Text("Reports expire automatically. Official resort closures always take priority.")
        }
    }

    @ViewBuilder private func queueSection(_ map: ResortMap) -> some View {
        let pending = model.contributions.pending(for: map.id)
        let me = model.settings.userID
        if !pending.isEmpty {
            Section("Needs confirmation") {
                ForEach(pending) { c in
                    VStack(alignment: .leading, spacing: 6) {
                        Text("\(c.kind.label): \(c.value.isEmpty ? "reported" : c.value)").font(.headline)
                        Text("\(c.wayID.flatMap { map.ways[$0]?.displayName } ?? "Location") · \(Format.time(c.createdAt)) · \(c.confirmations.count) confirmed")
                            .font(.caption).foregroundStyle(.secondary)
                        HStack {
                            Button("Confirm") { model.contributions.confirm(c.id, by: me) }
                                .disabled(c.confirmations.contains(me))
                            Button("Wrong") { model.contributions.dispute(c.id, by: me) }
                                .disabled(c.disputes.contains(me))
                            if model.settings.moderatorMode {
                                Spacer()
                                Button("Approve") { model.contributions.moderate(c.id, approve: true) }.tint(.green)
                                Button("Reject") { model.contributions.moderate(c.id, approve: false) }.tint(.red)
                            }
                        }
                        .buttonStyle(.bordered)
                        .font(.caption)
                    }
                }
            }
        }
        let active = model.contributions.activeReports(for: map.id)
        if !active.isEmpty {
            Section("Active reports") {
                ForEach(active) { c in
                    LabeledContent(c.kind.label, value: c.wayID.flatMap { map.ways[$0]?.displayName } ?? Format.time(c.createdAt))
                }
            }
        }
    }

    private func submit(_ kind: Contribution.Kind, way: MapWay?, value: String) {
        guard let map = model.map else { return }
        let p = model.recorder.lastPoint
        let coord = p?.coordinate ?? way?.geometry.first ?? map.boundingBox?.center ?? Coordinate(latitude: 0, longitude: 0)
        model.contributions.submit(Contribution(kind: kind, resortID: map.id, wayID: way?.id, coordinate: coord,
                                                value: value, authorID: model.settings.userID,
                                                reporterAccuracy: p?.horizontalAccuracy))
        thanks = "Thanks! Others nearby will be asked to confirm."
    }
}

struct NamePrompt: View {
    let way: MapWay
    var onSubmit: (String) -> Void
    @State private var value = ""

    var body: some View {
        Section {
            TextField(way.isLift ? "Lift name, e.g. Fortini" : "Slope number or name, e.g. 53", text: $value)
            Button("Send") { onSubmit(value.trimmingCharacters(in: .whitespaces)); value = "" }
                .disabled(value.trimmingCharacters(in: .whitespaces).isEmpty)
        } header: {
            Text(way.isLift ? "What is this lift called?" : "Which slope is this?")
        } footer: {
            Text("You're next to an unnamed \(way.kindLabel). Only answer while stopped.")
        }
    }
}

struct WayPicker: View {
    let map: ResortMap
    var onPick: (MapWay) -> Void
    @State private var query = ""

    var body: some View {
        List(map.search(query)) { way in
            Button { onPick(way) } label: { SlopeRow(way: way) }.buttonStyle(.plain)
        }
        .searchable(text: $query)
        .navigationTitle("Choose")
    }
}

struct CorrectionForm: View {
    let way: MapWay
    var onSubmit: (Contribution.Kind, String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var kind: Contribution.Kind = .name
    @State private var value = ""
    @State private var difficulty: PisteDifficulty = .intermediate

    var body: some View {
        NavigationStack {
            Form {
                Section { SlopeRow(way: way) }
                Picker("What's wrong", selection: $kind) {
                    Text("Name").tag(Contribution.Kind.name)
                    Text("Number").tag(Contribution.Kind.number)
                    if !way.isLift { Text("Difficulty").tag(Contribution.Kind.difficulty) }
                }
                if kind == .difficulty {
                    Picker("Difficulty", selection: $difficulty) {
                        ForEach(PisteDifficulty.allCases, id: \.self) { Text($0.displayColorName.capitalized).tag($0) }
                    }
                } else {
                    TextField(kind == .number ? "Official number" : "Correct name", text: $value)
                }
            }
            .navigationTitle("Correction")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Send") {
                        onSubmit(kind, kind == .difficulty ? difficulty.rawValue : value)
                        dismiss()
                    }
                    .disabled(kind != .difficulty && value.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
    }
}
