import SwiftUI
import Shared

/// Searchable catalog of slopes and lifts: by name, number or colour ("53", "red", "Kanzel").
struct SlopeSearchView: View {
    @Environment(AppModel.self) private var model
    @State private var query = ""
    @State private var filter: Filter = .all
    var onShow: (MapWay) -> Void

    enum Filter: String, CaseIterable, Identifiable {
        case all, slopes, lifts
        var id: String { rawValue }
        @MainActor var label: String {
            switch self {
            case .all: return tr("All", "Toate")
            case .slopes: return tr("Slopes", "Pârtii")
            case .lifts: return tr("Lifts", "Instalații")
            }
        }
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
                        Text(tr("\(Int(map.namedCoverage * 100))% of slopes and lifts have a name or number. Know a missing one? Add it from the Contribute tab.",
                                "\(Int(map.namedCoverage * 100))% din pârtii și instalații au nume sau număr. Știi vreunul care lipsește? Adaugă-l din Contribuie.")
                             + "\n\(map.attribution)")
                    }
                }
            }
            .searchable(text: $query, prompt: tr("Name, number or colour", "Nume, număr sau culoare"))
            .safeAreaInset(edge: .top) {
                Picker(tr("Type", "Tip"), selection: $filter) {
                    ForEach(Filter.allCases) { Text($0.label).tag($0) }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal)
            }
            .navigationTitle(tr("Slopes & lifts", "Pârtii și instalații"))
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
                Text(AppModel.shared.speech.shortName(way: way))
                Text("\(AppModel.shared.speech.kindLabel(way: way)) · \(Format.distance(way.length))")
                    .font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            if way.status == OperatingStatus.closed {
                Text(tr("Closed", "Închis")).font(.caption.bold()).foregroundStyle(.red)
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
                LabeledContent(tr("Status", "Stare"), value: statusLabel)
                LabeledContent(tr("Source", "Sursă"), value: sourceLabel)
                if let ref = way.ref { LabeledContent(tr("Number", "Număr"), value: ref) }
            }
            Section {
                let sp = model.speech
                let names = sp.aliases?.forWay(wayId: way.id) ?? []
                if !names.isEmpty {
                    LabeledContent(sp.t(en: "You call it", ro: "Îi zici"), value: names.map { "“\($0.phrase)”" }.joined(separator: ", "))
                }
                Button(sp.t(en: "Add a name", ro: "Adaugă un nume")) { naming = true }
            } footer: {
                Text(model.speech.t(en: "Then say “take me to N1” and guidance says “Take N1, the Fortini chairlift”.",
                                    ro: "Apoi zi „du-mă la N1” și ghidarea spune „Ia N1, telescaunul Fortini”."))
            }
            Section {
                Button(tr("Show on map", "Arată pe hartă")) { onShow(way) }
                if model.onLocation {
                    EndChoice(way: way) { end in
                        model.navigator.navigate(to: way, end: end)
                        onShow(way)
                    }
                }
            } footer: {
                Text(tr("Routes respect your ability (\(model.settings.ability.label)) and avoid closed slopes and lifts. "
                        + "Always follow on-mountain signage and closures.",
                        "Traseele țin cont de nivelul tău (\(model.settings.ability.label)) și ocolesc ce e închis. "
                        + "Pe munte, semnele și închiderile au mereu ultimul cuvânt."))
            }
        }
        .navigationTitle(model.speech.shortName(way: way))
        .sheet(isPresented: $naming) { NicknameSheet(way: way) }
    }

    private var statusLabel: String {
        switch way.status {
        case OperatingStatus.open: return tr("Open", "Deschis")
        case OperatingStatus.closed: return tr("Closed", "Închis")
        default: return tr("Unknown", "Nu știm")
        }
    }

    private var sourceLabel: String {
        switch way.provenance {
        case .official: return tr("Resort", "Stațiune")
        case .community: return tr("Pistio community (verified)", "Comunitatea Pistio (verificat)")
        case .inferred: return tr("Inferred — not verified", "Dedus, neverificat")
        default: return "OpenStreetMap"
        }
    }
}
