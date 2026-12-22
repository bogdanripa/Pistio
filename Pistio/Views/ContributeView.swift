import SwiftUI
import Shared

/// Waze-style contributions: one-tap condition tiles, live reports with "still true?", a "what is this called?"
/// card next to an unnamed slope or lift (only while stopped), map facts waiting for confirmation, and corrections.
struct ContributeView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var correcting: MapWay?
    @State private var thanks = 0

    var body: some View { trackedBody.tracked("ContributeView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    header(sp: sp)
                    if let map = model.map {
                        if let way = unnamedNearby(map) { NamePrompt(way: way) { submit(.nameFix, way: way, value: $0) } }
                        ReportTiles(way: model.recorder.lastPoint.flatMap { PistioCore.shared.liveReportPin(map: map, at: $0.coordinate) })
                        NearbyReports(limit: 8, title: sp.texts.liveOnTheMountain)
                        pending(map, sp: sp)
                        NavigationLink { WayPicker(map: map) { correcting = $0 } } label: { correctCard(sp: sp) }
                            .buttonStyle(.plain)
                        Text(sp.texts.mapFixesGoLiveOnce)
                            .font(.caption).foregroundStyle(.secondary)
                    } else {
                        ContentUnavailableView(sp.texts.noSkiAreaHere, systemImage: "mountain.2",
                                               description: Text(sp.texts.opensWhenYoureAtA))
                    }
                }
                .padding(.horizontal, 20).padding(.bottom, 24)
            }
            .background(Color.brandPowder.ignoresSafeArea())
            .toolbar(.hidden, for: .navigationBar)
            .sheet(item: $correcting) { way in CorrectionForm(way: way) { kind, value in submit(kind, way: way, value: value) } }
            .sensoryFeedback(.success, trigger: thanks)
        }
    }

    /// Tight header (no big empty nav bar): kicker, poster title, where you are, close.
    private func header(sp: Speech) -> some View {
        let here = model.recorder.lastPoint.flatMap { p in model.map?.nearestWay(to: p.coordinate, maxDistance: 60) }
        return HStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 4) {
                Text(sp.texts.contribute.uppercased()).font(.body(13, .bold)).tracking(1.5).foregroundStyle(Color.brandBlue)
                Text(sp.texts.whatsItLikeHere.uppercased()).font(.display(30)).foregroundStyle(Color.brandNavy)
                HStack(spacing: 6) {
                    Image(systemName: "location.fill").font(.system(size: 12, weight: .bold)).foregroundStyle(Color.brandBlue)
                    if let here {
                        Text(sp.texts.near).font(.body(14, .bold)).foregroundStyle(.secondary)
                        WayBadge(way: here)
                    } else {
                        Text(model.recorder.lastPoint == nil ? sp.texts.waitingForGps
                             : sp.texts.atYourSpot)
                            .font(.body(14, .bold)).foregroundStyle(.secondary)
                    }
                }
            }
            Spacer(minLength: 8)
            Button { dismiss() } label: {
                Image(systemName: "xmark").font(.system(size: 14, weight: .bold)).foregroundStyle(Color.brandNavy)
                    .frame(width: 34, height: 34).background(Circle().fill(.white))
            }
            .accessibilityLabel(sp.texts.close)
        }
        .padding(.top, 20)
    }

    private func correctCard(sp: Speech) -> some View {
        HStack(spacing: 14) {
            Image(systemName: "pencil.and.list.clipboard").font(.system(size: 20, weight: .bold)).foregroundStyle(Color.brandBlue)
                .frame(width: 44, height: 44).background(RoundedRectangle(cornerRadius: 12).fill(Color.brandBlue.opacity(0.1)))
            VStack(alignment: .leading, spacing: 2) {
                Text(sp.texts.correctASlopeOrLift).font(.body(16, .bold)).foregroundStyle(Color.brandNavy)
                Text(sp.texts.nameNumberColourLandmark).font(.body(13)).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            Image(systemName: "chevron.right").font(.system(size: 14, weight: .bold)).foregroundStyle(.tertiary)
        }
        .padding(14)
        .background(RoundedRectangle(cornerRadius: 20).fill(.white))
    }

    /// Map facts others sent, waiting for a second pair of eyes.
    @ViewBuilder private func pending(_ map: ResortMap, sp: Speech) -> some View {
        let items = model.contributions.pending(for: map.id).filter { !$0.kind.isLiveReport }
        let me = model.userId
        if !items.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                SectionLabel(text: sp.texts.needsASecondLook)
                ForEach(items) { c in
                    VStack(alignment: .leading, spacing: 10) {
                        HStack(spacing: 10) {
                            Text(c.kind.label(sp: sp).uppercased()).font(.body(12, .heavy)).tracking(0.8).foregroundStyle(Color.brandBlue)
                            Text(LiveReportStyle.shared.age(seconds: Date().epoch - c.createdAt, sp: sp)).font(.body(12, .bold)).foregroundStyle(.secondary)
                            Spacer(minLength: 0)
                        }
                        Text(c.value.isEmpty ? sp.texts.reportedTitle : "“\(c.value)”").font(.body(17, .bold)).foregroundStyle(Color.brandNavy)
                        if let way = c.wayId.flatMap({ map.ways[$0] }) { WayBadge(way: way) }
                        HStack(spacing: 8) {
                            Button(sp.texts.looksRight) { model.contributions.confirm(c.id, by: me) }
                                .buttonStyle(.borderedProminent).disabled(c.confirmations.contains(me))
                            Button(sp.texts.wrong) { model.contributions.dispute(c.id, by: me) }
                                .buttonStyle(.bordered).disabled(c.disputes.contains(me))
                        }
                        .font(.body(14, .bold)).controlSize(.regular)
                    }
                    .padding(14)
                    .background(RoundedRectangle(cornerRadius: 20).fill(.white))
                }
            }
        }
    }

    /// Only prompt when the skier is stationary next to an unnamed feature.
    private func unnamedNearby(_ map: ResortMap) -> MapWay? {
        guard let p = model.recorder.lastPoint, (p.speed?.doubleValue ?? 0) < 1.5,
              let way = map.nearestWay(to: p.coordinate, maxDistance: 40), !way.isNamed else { return nil }
        return way
    }

    private func submit(_ kind: ContributionKind, way: MapWay?, value: String) {
        guard let map = model.map else { return }
        let p = model.recorder.lastPoint
        let coord = p?.coordinate ?? way?.geometry.first ?? map.boundingBox?.center ?? Coordinate(latitude: 0, longitude: 0)
        model.contributions.submit(Contribution.companion.create(
            kind: kind, resortId: map.id, wayId: way?.id, coordinate: coord, value: value,
            authorId: model.userId, now: Date().epoch, reporterAccuracy: p?.horizontalAccuracy, poiId: nil))
        thanks += 1
    }
}

/// "Which slope is this?" next to an unnamed one, as a bold card.
struct NamePrompt: View {
    let way: MapWay
    var onSubmit: (String) -> Void
    @Environment(AppModel.self) private var model
    @State private var value = ""
    @State private var sent = false

    var body: some View {
        let sp = model.speech
        VStack(alignment: .leading, spacing: 10) {
            Label(sent ? sp.texts.thanksOthersWillConfirm
                  : way.isLift ? sp.texts.whatIsThisLiftCalled
                  : sp.texts.whichSlopeIsThis,
                  systemImage: sent ? "checkmark.circle.fill" : "questionmark.bubble.fill")
                .font(.body(17, .heavy)).foregroundStyle(.white)
            if !sent {
                HStack(spacing: 8) {
                    TextField(way.isLift ? sp.texts.eGFortini : sp.texts.numberOrNameEG, text: $value)
                        .font(.body(16)).padding(.horizontal, 12).padding(.vertical, 10)
                        .background(RoundedRectangle(cornerRadius: 12).fill(.white)).foregroundStyle(Color.brandNavy)
                    Button {
                        onSubmit(value.trimmingCharacters(in: .whitespaces)); value = ""
                        withAnimation(.spring) { sent = true }
                    } label: {
                        Image(systemName: "paperplane.fill").font(.system(size: 16, weight: .bold)).foregroundStyle(Color.brandNavy)
                            .frame(width: 44, height: 44).background(Circle().fill(Color.brandTeal))
                    }
                    .disabled(value.trimmingCharacters(in: .whitespaces).isEmpty)
                }
                Text(sp.texts.youreNextToAnUnnamed(kindLabel: way.kindLabel, kindLabel2: sp.kindLabel(way: way)))
                    .font(.caption).foregroundStyle(.white.opacity(0.75))
            }
        }
        .padding(16)
        .background(Brand.hero, in: RoundedRectangle(cornerRadius: 22))
    }
}

struct WayPicker: View {
    let map: ResortMap
    var onPick: (MapWay) -> Void
    @State private var query = ""

    var body: some View {
        List(map.search(query: query)) { way in
            Button { onPick(way) } label: { SlopeRow(way: way) }.buttonStyle(.plain)
        }
        .searchable(text: $query)
        .navigationTitle(texts.choose)
    }
}

struct CorrectionForm: View {
    let way: MapWay
    private var placeholder: String {
        switch kind {
        case .number: return texts.officialNumber
        case .landmark: return way.isLift ? texts.eGTheBlueBubble : texts.eGTheRedHut
        default: return texts.correctName
        }
    }
    var onSubmit: (ContributionKind, String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var kind: ContributionKind = .nameFix
    @State private var value = ""
    @State private var difficulty: PisteDifficulty = .intermediate

    var body: some View {
        NavigationStack {
            Form {
                Section { SlopeRow(way: way) }
                Picker(texts.whatsWrongTitle, selection: $kind) {
                    Text(ContributionKind.nameFix.label(sp: AppModel.shared.speech)).tag(ContributionKind.nameFix)
                    Text(ContributionKind.number.label(sp: AppModel.shared.speech)).tag(ContributionKind.number)
                    if !way.isLift { Text(ContributionKind.difficulty.label(sp: AppModel.shared.speech)).tag(ContributionKind.difficulty) }
                    Text(ContributionKind.landmark.label(sp: AppModel.shared.speech)).tag(ContributionKind.landmark)
                }
                if kind == .difficulty {
                    Picker(texts.difficulty, selection: $difficulty) {
                        ForEach(PistioCore.shared.difficulties, id: \.self) { Text(AppModel.shared.speech.colour(d: $0).capitalized).tag($0) }
                    }
                } else {
                    TextField(placeholder, text: $value)
                }
                if kind == .landmark {
                    Text(texts.voiceGuidanceSaysThisWhen)
                        .font(.caption).foregroundStyle(.secondary)
                }
            }
            .navigationTitle(kind == .landmark ? texts.landmark : texts.correction)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(texts.cancel) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(texts.send) {
                        onSubmit(kind, kind == .difficulty ? difficulty.osmValue : value)
                        dismiss()
                    }
                    .disabled(kind != .difficulty && value.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
    }
}
