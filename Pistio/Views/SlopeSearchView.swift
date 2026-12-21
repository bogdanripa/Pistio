import SwiftUI
import Shared

/// Searchable catalog of slopes and lifts: by name, number or colour ("53", "red", "Kanzel").
struct SlopeSearchView: View {
    @Environment(AppModel.self) private var model
    @State private var query = ""
    @State private var filter: Filter = .all
    var onShow: (MapWay) -> Void

    enum Filter: String, CaseIterable, Identifiable {
        case all = "All", slopes = "Slopes", lifts = "Lifts"
        var id: String { rawValue }
    }

    var body: some View { trackedBody.tracked("SlopeSearchView") }

    @ViewBuilder private var trackedBody: some View {
        NavigationStack {
            List {
                if let map = model.map {
                    Section {
                        ForEach(results(map)) { way in
                            NavigationLink { SlopeDetailView(way: way, onShow: onShow) } label: { SlopeRow(way: way) }
                        }
                    } footer: {
                        Text("\(Int(map.namedCoverage * 100))% of slopes and lifts have a name or number. "
                             + "Coverage is incomplete — help fill it in from the Contribute tab.\n\(map.attribution)")
                    }
                }
            }
            .searchable(text: $query, prompt: "Name, number or colour")
            .safeAreaInset(edge: .top) {
                Picker("Type", selection: $filter) {
                    ForEach(Filter.allCases) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal)
            }
            .navigationTitle("Slopes & lifts")
            .navigationBarTitleDisplayMode(.inline)
        }
    }

    private func results(_ map: ResortMap) -> [MapWay] {
        map.search(query: query).filter {
            switch filter {
            case .all: return true
            case .slopes: return !$0.isLift
            case .lifts: return $0.isLift
            }
        }
    }
}

struct SlopeRow: View {
    let way: MapWay
    var body: some View {
        HStack(spacing: 12) {
            if way.isLift {
                LiftTile(kind: .of(way.liftType), size: 30)
            } else {
                Image(systemName: way.symbol)
                    .foregroundStyle(.white)
                    .frame(width: 30, height: 30)
                    .background(RoundedRectangle(cornerRadius: 7).fill(way.color))
            }
            VStack(alignment: .leading) {
                Text(way.displayName)
                Text("\(way.kindLabel) · \(Format.distance(way.length))")
                    .font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            if way.status == OperatingStatus.closed {
                Text("Closed").font(.caption.bold()).foregroundStyle(.red)
            }
        }
    }
}

struct SlopeDetailView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let way: MapWay
    var onShow: (MapWay) -> Void
    @State private var naming = false

    var body: some View { trackedBody.tracked("SlopeDetailView") }

    @ViewBuilder private var trackedBody: some View {
        List {
            Section {
                SlopeRow(way: way)
                LabeledContent("Status", value: way.status.name.capitalized)
                LabeledContent("Source", value: sourceLabel)
                if let ref = way.ref { LabeledContent("Number", value: ref) }
            }
            Section {
                let sp = model.speech
                let names = sp.aliases?.forWay(wayId: way.id) ?? []
                if !names.isEmpty {
                    LabeledContent(sp.t(en: "You call it", ro: "Îi spuneți"), value: names.map { "“\($0.phrase)”" }.joined(separator: ", "))
                }
                Button(sp.t(en: "Add a name", ro: "Adaugă un nume")) { naming = true }
            } footer: {
                Text(model.speech.t(en: "Then say “take me to N1” and guidance says “Take N1, the Fortini chairlift”.",
                                    ro: "Apoi spuneți „du-mă la N1” și ghidarea spune „Luați N1, telescaunul Fortini”."))
            }
            Section {
                Button("Show on map") { onShow(way) }
                if model.onLocation {
                    EndChoice(way: way) { end in
                        model.navigator.navigate(to: way, end: end)
                        onShow(way)
                    }
                }
            } footer: {
                Text("Routes respect your ability (\(model.settings.ability.label)) and avoid closed slopes and lifts. "
                     + "Always follow on-mountain signage and closures.")
            }
        }
        .navigationTitle(way.displayName)
        .sheet(isPresented: $naming) { NicknameSheet(way: way) }
    }

    private var sourceLabel: String {
        switch way.provenance {
        case .official: return "Resort"
        case .community: return "Pistio community (verified)"
        case .inferred: return "Inferred — not verified"
        default: return "OpenStreetMap"
        }
    }
}
