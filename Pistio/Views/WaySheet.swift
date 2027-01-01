import SwiftUI
import Shared

/// A tapped slope or lift: the slope card (approved mockup, Dec 22). A dark header in the slope's colour with its
/// name and a live line, TAKE ME TO (from afar it previews the way), "How is it right now?" one-tap tiles (only on location),
/// what's at the bottom, huts, and a quiet footer (nickname, fix the map, report a problem, source).
struct WaySheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize
    let way: MapWay
    let map: ResortMap
    var onPoi: (PointOfInterest) -> Void
    @State private var naming = false
    @State private var correcting = false
    @State private var problem = false
    @State private var adding = false
    @State private var thanks: String?
    /// Reports sent from this card, for the haptic.
    @State private var taps = 0

    var body: some View { trackedBody.tracked("WaySheet") }

    /// What the resort says is open here.
    private var board: LiveBoard? { model.boards.of(map.id) }

    /// Header stripe and badge colour: the slope's colour; lifts in brand blue (their grey reads as "off").
    private var accent: Color { way.isLift ? .brandBlue : way.color }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let d = WayDetails.companion.of(way: way, map: map, speech: sp)
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                header(d, sp: sp)
                VStack(alignment: .leading, spacing: 22) {
                    liftInfo(sp)
                    if !way.isLift, let card = board?.card(way: way, now: Date().epoch, sp: sp) {
                        BoardLine(card: card).padding(14)
                            .background(Color.brandCard, in: RoundedRectangle(cornerRadius: 18))
                    }
                    // Top or bottom? Each with how long it takes from here; from afar it previews the way.
                    VStack(alignment: .leading, spacing: 10) {
                        CardHeading(text: SlopeCard.shared.takeMeTo(sp: sp))
                        EndChoice(way: way) { end in
                            model.takeMe(to: way, end: end)
                            model.selectedWay = nil
                        }
                    }
                    .accessibilityElement(children: .contain)
                    .accessibilityIdentifier("takeMeTo")
                    if model.canReport { reportGrid(sp) }
                    NearbyReports(wayID: way.id, limit: 8, title: sp.texts.skierReports)
                    // Said under "Report a problem"; here only once someone has, so that others can agree and I can undo.
                    let said = model.contributions.items(for: map.id)
                    if ClosedForGood.shared.about(way: way, all: said) != nil {
                        ClosedForGoodView(card: ClosedForGood.shared.card(way: way, all: said, online: Connectivity.shared.online,
                                                                          now: Date().epoch, sp: sp)) { answer in
                            withAnimation(.snappy) { model.closedForGood(way, answer) }
                            taps += 1
                        }
                    }
                    // What the map has at the end of it. Another one there, or one too many: said here.
                    VStack(alignment: .leading, spacing: 10) {
                        CardHeading(text: d.leadsToLabel.uppercased())
                        if let end = way.geometry.last {
                            SpotRows(rows: MapFixes.shared.rows(d: d, map: map, all: said, sp: sp), sp: sp,
                                     pick: { model.selectedWay = $0 }, away: { model.notHere($0, at: end, from: way) },
                                     undo: { model.undoFix($0) }, missing: { adding = true })
                        }
                    }
                    links(d.reachedFromLabel, d.reachedFrom)
                    huts(d, sp: sp)
                    footer(sp)
                }
                .padding(.horizontal, 20).padding(.top, 22).padding(.bottom, 24)
            }
        }
        .background(Color.brandPage)
        .sensoryFeedback(.success, trigger: taps)
        .sheet(isPresented: $naming) { NicknameSheet(way: way) }
        .sheet(isPresented: $problem) { ReportProblemSheet(way: way) }
        .sheet(isPresented: $adding) {
            let name = sp.shortName(way: way)
            MissingSheet(sp: sp, place: way.isLift ? sp.texts.missingStartsAt(name: name) : sp.texts.missingStartsBelow(name: name)) {
                model.addMissing($0, start: way.geometry.last)
            }
        }
        .sheet(isPresented: $correcting) {
            CorrectionForm(way: way) { kind, value in
                model.submit(kind, way: way, value: value)
                thanks = sp.texts.thanksWeCheckItBefore
            }
        }
    }

    // MARK: header

    private func header(_ d: WayDetails, sp: Speech) -> some View {
        let now = Date().epoch
        let reports = model.contributions.all
        let live = SlopeCard.shared.hasLive(way: way, reports: reports, now: now)
        return VStack(alignment: .leading, spacing: 18) {
            // Large text: the name gets the card's whole width, under the badge (and clear of Close), and comes first.
            if typeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 8) {
                    badge
                    title(d)
                    facts(d)
                    called(sp)
                }
            } else {
                HStack(alignment: .top, spacing: 14) {
                    badge
                    VStack(alignment: .leading, spacing: 4) {
                        facts(d)
                        title(d)
                        called(sp)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.trailing, 60) // clear of the white stripe
                }
            }
            // The live line: the newest report on it, or an invitation. Dark glass so the stripe never sits behind white text.
            HStack(spacing: 10) {
                Circle().fill(live ? Color.brandTeal : Color.white.opacity(0.4)).frame(width: 10, height: 10)
                Text(SlopeCard.shared.liveLine(way: way, reports: reports, now: now, canReport: model.canReport, sp: sp))
                    .font(.body(14, .semibold)).foregroundStyle(.white).fitLines(nil)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 12).padding(.vertical, 10)
            .background(Color(red: 26 / 255, green: 35 / 255, blue: 56 / 255).opacity(0.82), in: RoundedRectangle(cornerRadius: 14))
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("slopeLiveLine")
        }
        .padding(.horizontal, 20).padding(.top, 28).padding(.bottom, 24)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(alignment: .topTrailing) {
            // Snowboard-graphic stripes: the slope's colour, then a thin white one.
            // Not at the accessibility text sizes: the name then runs into the stripes' corner.
            // A long name takes more lines, down where the stripes lean in: then they stand further right.
            let aside: CGFloat = d.title.count > 20 ? 50 : 0
            if !typeSize.isAccessibilitySize { ZStack(alignment: .topTrailing) {
                Rectangle().fill(accent.opacity(0.9)).frame(width: 160, height: 320).rotationEffect(.degrees(28)).offset(x: 110 + aside, y: -40)
                Rectangle().fill(.white.opacity(0.9)).frame(width: 14, height: 320).rotationEffect(.degrees(28)).offset(x: -56 + aside, y: -60)
            }
            .accessibilityHidden(true) }
        }
        .background(Color.brandNight)
        .clipShape(UnevenRoundedRectangle(bottomLeadingRadius: 28, bottomTrailingRadius: 28))
        .overlay(alignment: .topTrailing) {
            Button { Analytics.tap("way_close"); model.selectedWay = nil } label: {
                Image(systemName: "xmark").font(.system(size: 14, weight: .bold)).foregroundStyle(.white)
                    .frame(width: 32, height: 32).background(Circle().fill(Color.brandNight.opacity(0.6)))
                    .frame(width: 48, height: 48)
            }
            .accessibilityLabel(SlopeCard.shared.close(sp: sp))
            .accessibilityIdentifier("wayClose")
            .padding(.top, 8).padding(.trailing, 8)
        }
    }

    private func facts(_ d: WayDetails) -> some View {
        Text(SlopeCard.shared.kicker(facts: d.facts)).font(.body(12, .heavy)).tracking(1.6)
            .foregroundStyle(Color.brandTeal).fitLines(typeSize.isAccessibilitySize ? nil : 2, scale: 0.8)
    }

    private func title(_ d: WayDetails) -> some View {
        WholeWordsTitle(text: d.title.uppercased()).accessibilityAddTraits(.isHeader)
    }

    @ViewBuilder private func called(_ sp: Speech) -> some View {
        let names = sp.aliases?.forWay(wayId: way.id) ?? []
        if !names.isEmpty {
            Text(sp.texts.youCallIt + names.map { "“\($0.phrase)”" }.joined(separator: ", "))
                .font(.body(13, .semibold)).foregroundStyle(.white.opacity(0.8)).fitLines(nil)
        }
    }

    private var badge: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 18).fill(accent)
            RoundedRectangle(cornerRadius: 18).stroke(.white, lineWidth: 3)
            if let ref = way.ref, !way.isLift {
                Text(ref).font(.display(ref.count > 2 ? 28 : 40)).foregroundStyle(.white).minimumScaleFactor(0.5).lineLimit(1).padding(4)
            } else if way.isLift {
                LiftIcon(kind: .of(way.liftType), size: 40).foregroundStyle(.white)
            } else {
                Image(systemName: way.symbol).font(.system(size: 30, weight: .bold)).foregroundStyle(.white)
            }
        }
        .frame(width: 72, height: 72)
        .accessibilityHidden(true)
    }

    // MARK: lift waits

    @ViewBuilder private func liftInfo(_ sp: Speech) -> some View {
        if way.isLift {
            let queueNow = PistioCore.shared.queueEstimate(contributions: model.contributions.all, liftId: way.id, now: Date().epoch)
            // The wait the router counts on here (live, usual for this half hour, or your own usual),
            // and while a day is recording, your measured rides on it today.
            let info = LiftWaitInfo.companion.of(way: way, profile: model.routingProfile, conditions: model.conditions,
                                                 today: model.recorder.isRecording ? model.todayQueues : nil, sp: sp)
            let busy = model.conditions.busyLine(liftId: way.id, sp: sp)
            if let map = model.map {
                VStack(alignment: .leading, spacing: 8) {
                    if let card = board?.card(way: way, now: Date().epoch, sp: sp) { BoardLine(card: card) }
                    Label(LiftHours.companion.today(map: map, now: Date().epoch, board: board).liftLine(lift: way, sp: sp), systemImage: "clock.fill")
                        .font(.body(16, .bold)).foregroundStyle(Color.brandInk).fitLines(nil)
                        .accessibilityIdentifier("liftHours")
                    if let e = queueNow {
                        // "Typical queue now", from skiers' measured waits and reports in the last half hour.
                        HStack(spacing: 8) {
                            Circle().fill(Color(argb: LiveReportStyle.shared.queueColor(level: QueueLevel.companion.of(seconds: e.seconds))))
                                .frame(width: 10, height: 10)
                            Text(sp.texts.queueNow + LiveReportStyle.shared.wait(seconds: e.seconds, sp: sp))
                                .font(.body(16, .bold))
                            Text(LiveReportStyle.shared.age(seconds: Date().epoch - e.latestAt, sp: sp)
                                 + (e.samples > 1 ? sp.texts.skiersPart(samples: e.samples) : ""))
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    if !info.isEmpty {
                        LiftWaitRows(info: info, showExpected: !(queueNow != nil && info.source == "live"),
                                     title: sp.texts.yourRidesToday)
                    }
                    // "Busier than usual today (×1.4)", from today's waits against the usual ones.
                    if let busy {
                        Label(busy, systemImage: "person.3.fill").font(.body(14, .semibold)).foregroundStyle(Color.brandInk)
                    }
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.brandCard, in: RoundedRectangle(cornerRadius: 18))
            }
        }
    }

    // MARK: how is it right now

    private func reportGrid(_ sp: Speech) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                CardHeading(text: SlopeCard.shared.howIsIt(sp: sp))
                Spacer(minLength: 8)
                Text(SlopeCard.shared.oneTap(sp: sp)).font(.body(12, .bold)).foregroundStyle(.secondary)
            }
            let kinds = SlopeCard.shared.reportOrder
            EvenPairs(count: kinds.count) { reportTile(kinds[$0], sp: sp) }
            SentReport(way: way)
        }
    }

    /// One line: colour icon square + name; once sent it fills with its colour and shows a ✓.
    private func reportTile(_ k: ContributionKind, sp: Speech) -> some View {
        let on = LiveReports.shared.mine(contributions: model.contributions.all, user: model.userId, resortId: map.id,
                                         wayId: way.id, kind: k, now: Date().epoch) != nil
        return Button {
            Analytics.tap("live_report", ["kind": k.name, "way": way.id])
            guard !on else { return }
            withAnimation(.spring(response: 0.35, dampingFraction: 0.75)) {
                model.submit(k, way: way, value: "")
                taps += 1
            }
        } label: {
            HStack(spacing: 10) {
                Image(systemName: k.reportSymbol).font(.system(size: 17, weight: .bold))
                    .foregroundStyle(k.onReportColor)
                    .frame(width: 36, height: 36)
                    .background(RoundedRectangle(cornerRadius: 10).fill(on ? Color.white.opacity(0.25) : k.reportColor))
                Text(LiveReportStyle.shared.title(kind: k, sp: sp).uppercased()).font(.display(18))
                    .frame(maxWidth: .infinity, alignment: .leading).fitLines(2, scale: 0.7)
                if on { Text("✓").font(.body(16, .heavy)).accessibilityHidden(true) }
            }
            .foregroundStyle(on ? k.onReportColor : Color.brandInk)
            .padding(.horizontal, 12).padding(.vertical, 10)
            .frame(maxWidth: .infinity, minHeight: 60, maxHeight: .infinity, alignment: .leading)
            .background(on ? k.reportColor : Color.brandCard, in: RoundedRectangle(cornerRadius: 20))
            .overlay(RoundedRectangle(cornerRadius: 20).stroke(CardColor.pair(0x020B22, 0xFFFFFF), lineWidth: on ? 3 : 0))
            .compositingGroup() // the shadow of the shape only, not of the words on it
            .shadow(color: Color.brandNavy.opacity(0.12), radius: 0, x: 0, y: 2)
            .scaleEffect(on ? 1.03 : 1)
        }
        .buttonStyle(TilePress())
        .accessibilityLabel(LiveReportStyle.shared.title(kind: k, sp: sp))
        .accessibilityValue(on ? sp.texts.sent : "")
        .accessibilityIdentifier("slopeReport.\(k.name)")
    }

    // MARK: links, huts, footer

    /// "AT THE BOTTOM": chips with the way's colour badge. Several unnamed blue slopes read as one ("Blue slope ×3").
    @ViewBuilder private func links(_ title: String, _ ways: [MapWay]) -> some View {
        if !ways.isEmpty {
            let sp = model.speech
            let groups = Dictionary(grouping: ways) { sp.shortName(way: $0) }
            let names = ways.map { sp.shortName(way: $0) }.reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
            VStack(alignment: .leading, spacing: 10) {
                CardHeading(text: title.uppercased())
                ChipFlow(spacing: 8) {
                    ForEach(names, id: \.self) { name in
                        let same = groups[name] ?? []
                        Button { Analytics.tap("way_other", ["way": same.first?.id]); model.selectedWay = same.first } label: {
                            HStack(spacing: 8) {
                                if let w = same.first { MiniBadge(way: w) }
                                Text(same.count > 1 ? "\(name) ×\(same.count)" : name).font(.body(14, .bold))
                                    .foregroundStyle(Color.brandInk).fitName(scale: 0.85).multilineTextAlignment(.leading)
                            }
                            .padding(.horizontal, 14).padding(.vertical, 10)
                            .frame(minHeight: 48)
                            // Round ends on one line; not a capsule, whose ends would cut into a name on three.
                            .background(RoundedRectangle(cornerRadius: 24).fill(Color.brandCard))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    @ViewBuilder private func huts(_ d: WayDetails, sp: Speech) -> some View {
        if !d.huts.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                CardHeading(text: sp.texts.hutsAndBarsOnThe.uppercased())
                VStack(spacing: 0) {
                    ForEach(Array(d.huts.prefix(5).enumerated()), id: \.element.id) { i, p in
                        if i > 0 { Divider().padding(.leading, 14) }
                        Button { Analytics.tap("way_place", ["poi": p.id]); onPoi(p) } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(sp.poiName(poi: p, map: model.map)).font(.body(15, .bold)).foregroundStyle(Color.brandInk).fitName().multilineTextAlignment(.leading)
                                    Text([p.servesFood ? sp.texts.foodLower : (p.servesDrinks ? sp.texts.drinks : nil),
                                          p.toiletsAtSlopeLevel ? sp.texts.wcAtSlopeLevel : (p.hasToilets ? "WC" : nil)]
                                        .compactMap { $0 }.joined(separator: " · "))
                                        .font(.caption).foregroundStyle(.secondary)
                                }
                                Spacer(minLength: 8)
                                Image(systemName: "chevron.right").font(.caption.weight(.bold)).foregroundStyle(.tertiary)
                            }
                            .padding(14).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .background(Color.brandCard, in: RoundedRectangle(cornerRadius: 18))
            }
        }
    }

    private func footer(_ sp: Speech) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Divider()
            ChipFlow(spacing: 8) {
                footerButton("way_nickname", SlopeCard.shared.nickname(sp: sp)) { naming = true }
                footerButton("way_fix_map", SlopeCard.shared.fixMap(sp: sp)) { correcting = true }
                footerButton("report_problem", SlopeCard.shared.problem(sp: sp)) { problem = true }
            }
            if let thanks {
                Text(thanks).font(.caption).foregroundStyle(Color.brandLink)
            }
            if let from = source(sp) { Text(sp.texts.map + from).font(.body(12)).foregroundStyle(.secondary) }
        }
    }

    private func footerButton(_ control: String, _ title: String, action: @escaping () -> Void) -> some View {
        Button { Analytics.tap(control); action() } label: {
            Text(title).font(.body(14, .bold)).foregroundStyle(Color.brandLink)
                .padding(.vertical, 10).padding(.horizontal, 4).frame(minHeight: 48)
        }
        .buttonStyle(.plain)
    }

    /// Nil for OpenStreetMap, where nearly all come from: it is credited in More only (Bogdan, 28 Dec 2026).
    private func source(_ sp: Speech) -> String? {
        switch way.provenance {
        case .official: return sp.texts.resort
        case .community: return sp.texts.pistioCommunity
        case .inferred: return sp.texts.inferredNotVerified
        default: return nil
        }
    }
}

/// "Closed for good?" under "Report a problem", and on the slope card once someone said so: what's known, "It's closed" / "It still runs", and Undo.
struct ClosedForGoodView: View {
    let card: ClosedForGoodCard
    let say: (ClosedAnswer) -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    private var ink: Color { card.off ? .white : .brandInk }

    var body: some View {
        // Large text: the words get the card's whole width, under the icon, and the buttons stand under each other.
        let head = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 10)) : AnyLayout(HStackLayout(alignment: .top, spacing: 12))
        let buttons = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 10)) : AnyLayout(HStackLayout(spacing: 10))
        VStack(alignment: .leading, spacing: 12) {
            head {
                Image(systemName: "nosign").font(.system(size: 20, weight: .bold)).foregroundStyle(.white)
                    .frame(width: 44, height: 44)
                    .background(RoundedRectangle(cornerRadius: 12).fill(card.off ? Color.white.opacity(0.18) : Color(argb: 0xFF475569)))
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 4) {
                    Text(card.title.uppercased()).font(.display(20)).tracking(0.6).foregroundStyle(ink)
                        .fitLines(nil).accessibilityAddTraits(.isHeader)
                    Text(card.text).font(.body(14, .semibold)).foregroundStyle(ink.opacity(0.85)).fitLines(nil)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            buttons {
                if let t = card.closed { choice(t, .closed, fill: .brandBlue, ink: .white, edge: nil) }
                if let t = card.runs { choice(t, .runs, fill: .clear, ink: ink, edge: ink.opacity(0.35)) }
                if let t = card.undo {
                    choice(t, .undo, fill: .clear, ink: card.off ? .brandTeal : ink, edge: card.off ? .brandTeal : ink.opacity(0.35))
                }
            }
            .fixedSize(horizontal: false, vertical: true) // equally tall
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(card.off ? Color.brandNavy : Color.brandCard, in: RoundedRectangle(cornerRadius: 20))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("closedForGood")
    }

    private func choice(_ title: String, _ answer: ClosedAnswer, fill: Color, ink: Color, edge: Color?) -> some View {
        Button { Analytics.tap("closed_for_good", ["answer": answer.name]); say(answer) } label: {
            Text(title).font(.body(15, .heavy)).foregroundStyle(ink).fitLines(nil).multilineTextAlignment(.center)
                .padding(.horizontal, 12).padding(.vertical, 10)
                .frame(maxWidth: .infinity, minHeight: 48, maxHeight: .infinity)
                .background(RoundedRectangle(cornerRadius: 16).fill(fill))
                .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(edge ?? .clear, lineWidth: 1.5))
                .contentShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(TilePress())
        .accessibilityIdentifier("closedForGood.\(answer.name.lowercased())")
    }
}

/// Section titles on the slope card: Anton, navy (white in dark mode).
struct CardHeading: View {
    let text: String
    var body: some View {
        Text(text).font(.display(20)).tracking(0.6).foregroundStyle(Color.brandInk)
            .fitLines(2, scale: 0.8).accessibilityAddTraits(.isHeader)
    }
}

/// A way's small badge: its number on its colour, or a lift icon.
struct MiniBadge: View {
    let way: MapWay
    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 6).fill(way.isLift ? Color.brandBlue : way.color)
            if let ref = way.ref, !way.isLift {
                Text(ref).font(.display(13)).foregroundStyle(.white).minimumScaleFactor(0.5).lineLimit(1).padding(2)
            } else if way.isLift {
                LiftIcon(kind: .of(way.liftType), size: 14).foregroundStyle(.white)
            }
        }
        .frame(width: 22, height: 22)
        .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(Color.badgeEdge, lineWidth: 1))
        .accessibilityHidden(true)
    }
}

/// Wraps chips onto as many rows as they need (names are never cut).
struct ChipFlow: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? .infinity
        var x: CGFloat = 0, y: CGFloat = 0, row: CGFloat = 0, widest: CGFloat = 0
        for v in subviews {
            let s = v.sizeThatFits(ProposedViewSize(width: width, height: nil))
            if x > 0 && x + s.width > width { y += row + spacing; x = 0; row = 0 }
            x += s.width + spacing; row = max(row, s.height); widest = max(widest, x - spacing)
        }
        return CGSize(width: proposal.width ?? widest, height: y + row)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX, y = bounds.minY, row: CGFloat = 0
        for v in subviews {
            let s = v.sizeThatFits(ProposedViewSize(width: bounds.width, height: nil))
            if x > bounds.minX && x + s.width > bounds.maxX { y += row + spacing; x = bounds.minX; row = 0 }
            v.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(width: min(s.width, bounds.width), height: s.height))
            x += s.width + spacing; row = max(row, s.height)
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

/// "Take me to…": two big tiles, the top or the bottom of a slope (a lift's bottom or top station), each with its
/// time from here. The likely pick (a slope's top, a lift's bottom) is filled.
struct EndChoice: View {
    @Environment(AppModel.self) private var model
    let way: MapWay
    let go: (WayEnd) -> Void
    @State private var options: [EndOption] = []

    var body: some View {
        let sp = model.speech
        HStack(alignment: .top, spacing: 10) {
            ForEach([WayEnd.top, WayEnd.bottom], id: \.self) { end in
                let o = options.first { $0.end == end }
                let primary = way.isLift ? end == .bottom : end == .top
                Button { Analytics.tap("way_take_me", ["end": end.name]); go(end) } label: {
                    VStack(alignment: .leading, spacing: 6) {
                        Image(systemName: end == .top ? "mountain.2.fill" : "arrow.down.right")
                            .font(.system(size: 22, weight: .bold))
                        Text((o?.label ?? WayEnds.shared.label(way: way, end: end, sp: sp)).uppercased()).font(.display(28))
                            .fitLines(2, scale: 0.6).multilineTextAlignment(.leading)
                        // From afar there's no "from here".
                        if !model.fromAfar {
                            Text(o?.route.map { RouteAdvice.shared.about(seconds: $0.duration) }
                                 ?? (options.isEmpty ? "…" : SlopeCard.shared.fromTheLifts(sp: sp)))
                                .font(.body(13, .semibold)).opacity(0.85).fitLines(3, scale: 0.8)
                                .dynamicTypeSize(...DynamicTypeSize.accessibility1) // half a phone wide: bigger, "wyciągów" is cut
                        }
                    }
                    .padding(16)
                    .frame(maxWidth: .infinity, minHeight: model.fromAfar ? 80 : 104, maxHeight: .infinity, alignment: .topLeading)
                    .foregroundStyle(primary ? Color.white : Color.brandLink)
                    .background(RoundedRectangle(cornerRadius: 20).fill(primary ? Color.brandBlue : Color.brandCard))
                    .overlay(RoundedRectangle(cornerRadius: 20).stroke(Color.brandLink, lineWidth: primary ? 0 : 2))
                }
                .buttonStyle(TilePress())
                .accessibilityIdentifier(end == .top ? "takeMeTop" : "takeMeBottom")
            }
        }
        .fixedSize(horizontal: false, vertical: true) // both as tall as the taller one
        .task(id: way.id) {
            guard !model.fromAfar else { return }
            let found = await model.navigator.endOptions(way)
            if !Task.isCancelled { options = found }
        }
    }
}

/// Each part of a `HStack(alignment: .titleLine)` is centred on the first line of its WholeWordsTitle.
extension VerticalAlignment {
    private enum TitleLine: AlignmentID { static func defaultValue(in d: ViewDimensions) -> CGFloat { d[VerticalAlignment.center] } }
    static let titleLine = VerticalAlignment(TitleLine.self)
}

/// A title in Anton (scaled with the text size), a little smaller when its longest word
/// (PANORAMAABFAHRT) would otherwise break mid-word.
struct WholeWordsTitle: View {
    let text: String
    var size: CGFloat = 30
    @State private var width: CGFloat = 0

    /// Half the height of a capital letter as drawn.
    private var halfCaps: CGFloat {
        let drawn = UIFontMetrics(forTextStyle: .largeTitle).scaledValue(for: size * scale)
        return (UIFont(name: "Anton-Regular", size: drawn)?.capHeight ?? drawn * 0.86) / 2
    }

    private var scale: CGFloat {
        let scaled = UIFontMetrics(forTextStyle: .largeTitle).scaledValue(for: size)
        guard width > 0, let font = UIFont(name: "Anton-Regular", size: scaled) else { return 1 }
        let longest = text.split(separator: " ").map { ($0 as NSString).size(withAttributes: [.font: font]).width }.max() ?? 0
        return longest > width ? max(0.6, (width / longest) * 0.98) : 1
    }

    var body: some View {
        Text(text).font(.display(size * scale)).foregroundStyle(.white)
            .fitLines(nil).fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .alignmentGuide(.titleLine) { d in d[.firstTextBaseline] - halfCaps }
            .background(GeometryReader { g in Color.clear.onAppear { width = g.size.width }.onChange(of: g.size.width) { _, w in width = w } })
    }
}
