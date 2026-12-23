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
            case .all: return texts.all
            case .slopes: return texts.slopesTitle
            case .lifts: return texts.lifts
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
                        Text(texts.ofSlopesAndLiftsHaveA(map: Int(map.namedCoverage * 100))
                             + "\n\(map.attribution)")
                    }
                }
            }
            .searchable(text: $query, prompt: texts.nameNumberOrColour)
            .safeAreaInset(edge: .top) {
                Picker(texts.type, selection: $filter) {
                    ForEach(Filter.allCases) { Text($0.label).tag($0) }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal)
            }
            .navigationTitle(texts.slopesLiftsTitle)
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
                Text(texts.closed).font(.caption.bold()).foregroundStyle(.red)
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
                LabeledContent(texts.status, value: statusLabel)
                LabeledContent(texts.source, value: sourceLabel)
                if let ref = way.ref { LabeledContent(texts.number, value: ref) }
            }
            Section {
                let sp = model.speech
                let names = sp.aliases?.forWay(wayId: way.id) ?? []
                if !names.isEmpty {
                    LabeledContent(sp.texts.youCallItTitle, value: names.map { "“\($0.phrase)”" }.joined(separator: ", "))
                }
                Button(sp.texts.addAName) { naming = true }
            } footer: {
                Text(model.speech.texts.thenSayTakeMeTo)
            }
            Section {
                Button(texts.showOnMap) { onShow(way) }
                if model.onLocation {
                    EndChoice(way: way) { end in
                        model.navigator.navigate(to: way, end: end)
                        onShow(way)
                    }
                }
            } footer: {
                Text(texts.routesRespectYourAbilityAnd(label: model.settings.ability.label))
            }
        }
        .navigationBarTitleDisplayMode(.inline) // no title: the name is the first row, whole
        .sheet(isPresented: $naming) { NicknameSheet(way: way) }
    }

    private var statusLabel: String {
        switch way.status {
        case OperatingStatus.open: return texts.openLabel
        case OperatingStatus.closed: return texts.closed
        default: return texts.unknown
        }
    }

    private var sourceLabel: String {
        switch way.provenance {
        case .official: return texts.resortTitle
        case .community: return texts.pistioCommunityVerified
        case .inferred: return texts.inferredNotVerifiedTitle
        default: return "OpenStreetMap"
        }
    }
}
