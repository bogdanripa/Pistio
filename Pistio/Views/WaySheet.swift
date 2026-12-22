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

    var body: some View { trackedBody.tracked("WaySheet") }

    @ViewBuilder private var trackedBody: some View {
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
                            } else if way.isLift {
                                LiftIcon(kind: .of(way.liftType), size: 30).foregroundStyle(.white)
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
                    NearbyReports(wayID: way.id, limit: 8, title: sp.t(en: "Skier reports", ro: "Raportări de la schiori"))
                    let queueNow = way.isLift ? PistioCore.shared.queueEstimate(contributions: model.contributions.all, liftId: way.id, now: Date().epoch) : nil
                    if let e = queueNow {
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
                    if way.isLift {
                        // The wait the router counts on here (live, usual for this half hour, or your own usual),
                        // and while a day is recording, your measured rides on it today.
                        let info = LiftWaitInfo.companion.of(way: way, profile: model.routingProfile, conditions: model.conditions,
                                                             today: model.recorder.isRecording ? model.todayQueues : nil, sp: sp)
                        if !info.isEmpty {
                            LiftWaitRows(info: info, showExpected: !(queueNow != nil && info.source == "live"),
                                         title: sp.t(en: "Your rides today", ro: "Urcările tale azi"))
                        }
                    }
                    // Top or bottom? Each with how long it takes from here. Only when I'm there (not exploring).
                    if model.onLocation {
                        EndChoice(way: way) { end in
                            model.navigator.navigate(to: way, end: end)
                            model.selectedWay = nil
                        }
                        .accessibilityIdentifier("takeMeTo")
                    }
                    Button(sp.t(en: "Give it a nickname", ro: "Dă-i o poreclă")) { naming = true }.buttonStyle(.borderless)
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
                if model.canReport { Section {
                    ForEach(ContributionKind.companion.quickReports, id: \.self) { k in
                        Button(LiveReportStyle.shared.title(kind: k, sp: sp)) {
                            model.submit(k, way: way, value: k == .longQueue ? "15 min" : "")
                            thanks = sp.t(en: "Saved. Waiting for community confirmation.", ro: "Salvat. Așteptăm confirmarea comunității.")
                        }
                    }
                    if let thanks { Text(thanks).font(.caption).foregroundStyle(Color.brandLink) }
                } header: {
                    Text(sp.t(en: "Report", ro: "Raportează"))
                } }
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

    /// Several unnamed blue slopes read as one row ("Blue slope ×3").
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


/// A lift's queue, compactly: the wait to expect (a dot coloured by how bad), then your rides on it with
/// their measured waits ("10:42 · 3 min wait"), [highlightAt] (a ride's boarding time) in bold.
struct LiftWaitRows: View {
    let info: LiftWaitInfo
    var showExpected = true
    let title: String
    var highlightAt: Double? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if showExpected, let e = info.expected {
                HStack(spacing: 8) {
                    Circle().fill(Self.color(info.expectedLevel ?? QueueLevel.companion.of(seconds: 0))).frame(width: 10, height: 10)
                    Text(e).font(.subheadline.weight(.semibold))
                }
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("liftWaitExpected")
            }
            if !info.rides.isEmpty {
                Text(title.uppercased()).font(.caption2.weight(.bold)).tracking(0.8).foregroundStyle(.secondary).padding(.top, 2)
                ForEach(Array(info.rides.enumerated()), id: \.offset) { _, r in
                    HStack(spacing: 8) {
                        Circle().fill(Self.color(r.level)).frame(width: 8, height: 8)
                        Text(r.line).font(.subheadline.monospacedDigit())
                            .fontWeight(highlightAt == r.boardedAt ? .bold : .regular)
                    }
                    .accessibilityElement(children: .combine)
                    .accessibilityIdentifier("liftRideWait")
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    static func color(_ level: QueueLevel) -> Color { Color(argb: LiveReportStyle.shared.queueColor(level: level)) }
}

/// "Take me to…": the top or the bottom of a slope, a lift's bottom or top station, each with its time.
struct EndChoice: View {
    @Environment(AppModel.self) private var model
    let way: MapWay
    let go: (WayEnd) -> Void
    @State private var options: [EndOption] = []

    var body: some View {
        let sp = model.speech
        VStack(alignment: .leading, spacing: 6) {
            // "Busier than usual today (×1.4)", from today's waits against the usual ones.
            if way.isLift, let busy = model.conditions.busyLine(liftId: way.id, sp: sp) {
                Label(busy, systemImage: "person.3.fill").font(.subheadline.weight(.semibold)).foregroundStyle(Color.brandInk)
            }
            Text(sp.t(en: "TAKE ME TO…", ro: "DU-MĂ LA…")).font(.caption.weight(.bold)).tracking(1.2).foregroundStyle(Color.brandBlue)
            HStack(spacing: 8) {
                ForEach([WayEnd.top, WayEnd.bottom], id: \.self) { end in
                    let o = options.first { $0.end == end }
                    let primary = way.isLift ? end == .bottom : end == .top
                    Button { go(end) } label: {
                        VStack(spacing: 2) {
                            Text(o?.label ?? WayEnds.shared.label(way: way, end: end, sp: sp)).font(.subheadline.weight(.bold))
                                .multilineTextAlignment(.center).fitLines(2, scale: 0.8)
                            Text(o?.route.map { RouteAdvice.shared.about(seconds: $0.duration) }
                                 ?? (options.isEmpty ? "…" : sp.t(en: "from the lifts", ro: "de la instalații")))
                                .font(.caption).multilineTextAlignment(.center).fitLines(2, scale: 0.8)
                        }
                        .padding(.vertical, 6).padding(.horizontal, 4)
                        .frame(maxWidth: .infinity, minHeight: 50)
                        .foregroundStyle(primary ? .white : Color.brandBlue)
                        .background(RoundedRectangle(cornerRadius: 14).fill(primary ? Color.brandBlue : Color.brandBlue.opacity(0.1)))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .task(id: way.id) {
            let nav = model.navigator, w = way
            options = nav.endOptions(w)
        }
    }
}
