import SwiftUI
import Shared

/// Searchable catalog of slopes and lifts: by name, number or colour ("53", "red", "Kanzel").
struct SlopeSearchView: View {
    @Environment(AppModel.self) private var model
    @State private var query = ""
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var filter: Filter = .all
    @State private var found: [MapWay] = []
    @State private var adding = false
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
            List { BrandRows {
                if let map = model.map {
                    let sp = model.speech
                    let said = model.contributions.items(for: map.id)
                    // As they were when the list opened: one swiped away stays where it was, grey, with Undo.
                    let rows = MapFixes.shared.list(found: found, map: map, all: said, user: model.userId, sp: sp,
                                                    before: query.trimmingCharacters(in: .whitespaces).isEmpty,
                                                    slopes: filter != .lifts, lifts: filter != .slopes)
                    Section {
                        ForEach(rows, id: \.way.id) { r in row(r, sp: sp) }
                        ForEach(MapFixes.shared.waiting(all: said, resortId: map.id)) { c in
                            if let m = MapFixes.shared.missing(c: c) {
                                UndoRow(sp: sp, undo: { model.undoFix(c) }) {
                                    SlopeRow(way: m.way(id: c.id), detail: MapFixes.shared.waitingText(m: m, sp: sp))
                                }
                            }
                        }
                    }
                    Section {
                        MissingLink(text: sp.texts.addMissing) { Analytics.tap("add_missing"); adding = true }
                    } header: {
                        if rows.contains(where: { !$0.gone && $0.added == nil }) { FixHint(text: sp.texts.notHereListHint).textCase(nil) }
                    } footer: {
                        Text(texts.ofSlopesAndLiftsHaveA(map: Int(map.namedCoverage * 100)))
                    }
                }
            } }
            .brandList()
            .onChange(of: "\(filter.rawValue)|\(model.map?.id ?? "")|\(query)", initial: true) { found = model.map.map(results) ?? [] }
            .onAppear { if let l = model.searchLifts { filter = l ? .lifts : .slopes; model.searchLifts = nil } }
            .sheet(isPresented: $adding) {
                let start = model.canReport ? model.recorder.lastPoint?.coordinate : nil
                MissingSheet(sp: model.speech, place: start == nil ? nil : model.speech.texts.missingStartsHere) { model.addMissing($0, start: start) }
            }
            .searchable(text: $query, prompt: texts.nameNumberOrColour)
            // Since iOS 26 the field floats as glass at the bottom: the rows under it showed through the field and around it.
            .modifier(SolidSearchEdge())
            .safeAreaInset(edge: .top) {
                VStack(alignment: .leading, spacing: 8) {
                    Picker(texts.type, selection: $filter) {
                        ForEach(Filter.allCases) { Text($0.label).tag($0) }
                    }
                    .pickerStyle(.segmented)
                    // How many are open and that it all works offline: here, not over the map. At the largest text sizes
                    // it steps aside while typing, so that the results above the keyboard still have room (iPhone SE).
                    if let m = model.map, query.isEmpty || !typeSize.isAccessibilitySize {
                        let counts = Text(AreaCounts.companion.of(map: m, board: model.boards.of(m.id), now: Date().epoch).label(s: model.speech))
                            .font(.caption).foregroundStyle(.secondary)
                        ViewThatFits(in: .horizontal) {
                            HStack(spacing: 8) { counts.lineLimit(1).fixedSize(); OfflineBadge().lineLimit(1).fixedSize() }
                            VStack(alignment: .leading, spacing: 0) { counts; OfflineBadge() }
                        }
                    }
                }
                .padding(.horizontal).padding(.bottom, 6)
                .background(Color.brandPage)
            }
            .navigationTitle(texts.slopesLiftsTitle)
            .navigationBarTitleDisplayMode(.inline)
        }
    }

    @ViewBuilder private func row(_ r: ListRow, sp: Speech) -> some View {
        let way = r.way
        if r.gone {
            UndoRow(sp: sp, undo: { model.closedForGood(way, .undo) }) { SlopeRow(way: way, detail: sp.texts.offYourMapShort, showsClosed: false).opacity(0.7) }
        } else if let mine = r.added {
            UndoRow(sp: sp, undo: { model.undoFix(mine) }) { SlopeRow(way: way) }
        } else {
            NavigationLink { SlopeDetailView(way: way, onShow: onShow) } label: { SlopeRow(way: way) }
                .swipeActions(edge: .trailing) {
                    Button(sp.texts.notHere) { Analytics.tap("not_here", ["from": "search", "way": way.id]); model.closedForGood(way, .closed) }.tint(.red)
                }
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
    var detail: String? = nil
    /// Not beside Undo: the detail already says it, and a long name needs the room.
    var showsClosed = true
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
                Text(detail ?? "\(AppModel.shared.speech.kindLabel(way: way)) · \(Format.distance(way.length))")
                    .font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            if showsClosed, way.status == OperatingStatus.closed {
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

    var body: some View { trackedBody.tracked("SlopeDetailView") }

    @ViewBuilder private var trackedBody: some View {
        List { BrandRows {
            Section {
                SlopeRow(way: way)
                // The resort's word for today, when there is one; the map only ever knows what's closed for good.
                let now = Date().epoch
                let said = way.status == OperatingStatus.closed ? nil : model.boards.of(model.map?.id)?.card(way: way, now: now, sp: model.speech)
                LabeledContent(texts.status, value: said?.title ?? statusLabel)
                if let source = said?.source ?? sourceLabel { LabeledContent(texts.source, value: source) }
                if let ref = way.ref { LabeledContent(texts.number, value: ref) }
            }
            let names = model.speech.aliases?.forWay(wayId: way.id) ?? []
            if !names.isEmpty {
                Section {
                    LabeledContent(texts.youCallItTitle, value: names.map { "“\($0.phrase)”" }.joined(separator: ", "))
                }
            }
            Section {
                Button(texts.showOnMap) { Analytics.tap("way_show_on_map", ["way": way.id]); onShow(way) }
                EndChoice(way: way) { end in
                    model.takeMe(to: way, end: end)
                    onShow(way)
                }
            } footer: {
                Text(texts.routesRespectYourAbilityAnd(label: model.settings.ability.label))
            }
        } }
        .brandList()
        .navigationBarTitleDisplayMode(.inline) // no title: the name is the first row, whole
    }

    private var statusLabel: String {
        switch way.status {
        case OperatingStatus.open: return texts.openLabel
        case OperatingStatus.closed: return texts.closed
        default: return texts.unknown
        }
    }

    /// Nil for OpenStreetMap: it is credited in More only (Bogdan, 28 Dec 2026).
    private var sourceLabel: String? {
        switch way.provenance {
        case .official: return texts.resortTitle
        case .community: return texts.pistioCommunityVerified
        case .inferred: return texts.inferredNotVerifiedTitle
        default: return nil
        }
    }
}

/// A hard, solid edge behind the floating search field (iOS 26 and later); nothing to do before.
private struct SolidSearchEdge: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) { content.scrollEdgeEffectStyle(.hard, for: .bottom) } else { content }
    }
}
