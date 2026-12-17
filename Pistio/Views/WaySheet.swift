import SwiftUI
import Shared

/// A tapped slope or lift: what it is, where it leads, huts on it, and what you can do.
struct WaySheet: View {
    @Environment(AppModel.self) private var model
    let way: MapWay
    let map: ResortMap
    var onPoi: (PointOfInterest) -> Void
    @State private var naming = false
    @State private var correcting = false
    @State private var problem = false
    @State private var thanks: String?

    var body: some View {
        let sp = model.speech
        let d = WayDetails.companion.of(way: way, map: map, speech: sp)
        NavigationStack {
            List {
                Section {
                    HStack(spacing: 14) {
                        ZStack {
                            RoundedRectangle(cornerRadius: 12).fill(way.color).frame(width: 48, height: 48)
                            if let ref = way.ref, !way.isLift {
                                Text(ref).font(.title3.weight(.black)).foregroundStyle(.white)
                            } else {
                                Image(systemName: way.symbol).foregroundStyle(.white)
                            }
                        }
                        VStack(alignment: .leading, spacing: 2) {
                            Text(d.title).font(.title3.bold())
                            Text(d.facts).font(.subheadline).foregroundStyle(.secondary)
                            let names = sp.aliases?.forWay(wayId: way.id) ?? []
                            if !names.isEmpty {
                                Text(sp.t(en: "You call it ", ro: "Îi spuneți ") + names.map { "“\($0.phrase)”" }.joined(separator: ", "))
                                    .font(.caption).foregroundStyle(Color.brandLink)
                            }
                        }
                    }
                    if way.isLift, let e = PistioCore.shared.queueEstimate(contributions: model.contributions.all, liftId: way.id, now: Date().epoch) {
                        // "Typical queue now", from skiers' measured waits and reports in the last half hour.
                        HStack(spacing: 8) {
                            Circle().fill(Color(argb: LiveReportStyle.shared.queueColor(level: QueueLevel.companion.of(seconds: e.seconds))))
                                .frame(width: 10, height: 10)
                            Text(sp.t(en: "Queue now: ", ro: "Coada acum: ") + LiveReportStyle.shared.wait(seconds: e.seconds, sp: sp))
                                .font(.body(16, .bold))
                            Text(LiveReportStyle.shared.age(seconds: Date().epoch - e.latestAt, sp: sp)
                                 + (e.samples > 1 ? sp.t(en: " · \(e.samples) skiers", ro: " · \(e.samples) schiori") : ""))
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    HStack {
                        Button(way.isLift ? sp.t(en: "Take me to it", ro: "Du-mă la ea") : sp.t(en: "Take me there", ro: "Du-mă acolo")) {
                            _ = model.navigator.navigate(to: way)
                            model.selectedWay = nil
                        }
                        // Works without a fix too: the navigator previews from the middle of the area.
                        .buttonStyle(.borderedProminent)
                        Button(sp.t(en: "Nickname", ro: "Poreclă")) { naming = true }.buttonStyle(.bordered)
                    }
                }
                links(d.leadsToLabel, d.leadsTo)
                links(d.reachedFromLabel, d.reachedFrom)
                if !d.huts.isEmpty {
                    Section(sp.t(en: "Huts and bars on the way", ro: "Cabane și baruri pe drum")) {
                        ForEach(d.huts.prefix(5), id: \.id) { p in
                            Button { onPoi(p) } label: {
                                VStack(alignment: .leading) {
                                    Text(p.name ?? p.displayName)
                                    Text([p.servesFood ? sp.t(en: "food", ro: "mâncare") : (p.servesDrinks ? sp.t(en: "drinks", ro: "băuturi") : nil),
                                          p.toiletsAtSlopeLevel ? sp.t(en: "WC at slope level", ro: "WC la nivelul pârtiei") : (p.hasToilets ? "WC" : nil)]
                                        .compactMap { $0 }.joined(separator: " · "))
                                        .font(.caption).foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                }
                Section {
                    ForEach(ContributionKind.companion.quickReports, id: \.self) { k in
                        Button(LiveReportStyle.shared.title(kind: k, sp: sp)) {
                            model.submit(k, way: way, value: k == .longQueue ? "15 min" : "")
                            thanks = sp.t(en: "Thanks! Others nearby will be asked to confirm.", ro: "Mulțumim! Alții din zonă vor fi rugați să confirme.")
                        }
                    }
                    if let thanks { Text(thanks).font(.caption).foregroundStyle(Color.brandLink) }
                } header: {
                    Text(sp.t(en: "Report", ro: "Raportează"))
                }
                Section {
                    Button(sp.t(en: "Something wrong? Correct it", ro: "Ceva greșit? Corectează")) { correcting = true }
                    Button { problem = true } label: {
                        Label(sp.t(en: "Report a problem", ro: "Raportează o problemă"), systemImage: "flag")
                    }
                } footer: {
                    Text(sp.t(en: "Source: ", ro: "Sursa: ") + source(sp))
                }
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { Button(sp.t(en: "Done", ro: "Gata")) { model.selectedWay = nil } }
        }
        .sheet(isPresented: $naming) { NicknameSheet(way: way) }
        .sheet(isPresented: $problem) { ReportProblemSheet(way: way) }
        .sheet(isPresented: $correcting) {
            CorrectionForm(way: way) { kind, value in
                model.submit(kind, way: way, value: value)
                thanks = sp.t(en: "Thanks! It changes the map once others confirm.", ro: "Mulțumim! Harta se schimbă după ce confirmă și alții.")
            }
        }
    }

    /// Several unnamed blue slopes read as one row ("Unnamed blue slope ×3").
    @ViewBuilder private func links(_ title: String, _ ways: [MapWay]) -> some View {
        if !ways.isEmpty {
            let sp = model.speech
            let groups = Dictionary(grouping: ways) { sp.shortName(way: $0) }
            let names = ways.map { sp.shortName(way: $0) }.reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
            Section(title) {
                ForEach(names, id: \.self) { name in
                    let same = groups[name] ?? []
                    Button { model.selectedWay = same.first } label: {
                        HStack {
                            Circle().fill(same.first?.color ?? .gray).frame(width: 12, height: 12)
                            Text(same.count > 1 ? "\(name) ×\(same.count)" : name)
                        }
                    }
                }
            }
        }
    }

    private func source(_ sp: Speech) -> String {
        switch way.provenance {
        case .official: return sp.t(en: "resort", ro: "stațiunea")
        case .community: return sp.t(en: "Pistio community", ro: "comunitatea Pistio")
        case .inferred: return sp.t(en: "inferred, not verified", ro: "dedus, neverificat")
        default: return "OpenStreetMap"
        }
    }
}
