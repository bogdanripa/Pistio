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

    var body: some View {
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
            Image(systemName: way.symbol)
                .foregroundStyle(.white)
                .frame(width: 30, height: 30)
                .background(RoundedRectangle(cornerRadius: 7).fill(way.color))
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

    var body: some View {
        List {
            Section {
                SlopeRow(way: way)
                LabeledContent("Status", value: way.status.name.capitalized)
                LabeledContent("Source", value: sourceLabel)
                if let ref = way.ref { LabeledContent("Number", value: ref) }
            }
            Section {
                Button("Show on map") { onShow(way) }
                Button("Navigate here") {
                    model.navigator.navigate(to: way)
                    onShow(way)
                }
                .disabled(model.recorder.lastPoint == nil)
            } footer: {
                Text("Routes respect your ability (\(model.settings.ability.label)) and avoid closed slopes and lifts. "
                     + "Always follow on-mountain signage and closures.")
            }
        }
        .navigationTitle(way.displayName)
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
