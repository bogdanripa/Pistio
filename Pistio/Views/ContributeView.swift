import SwiftUI
import Shared

/// Waze-style contributions: one-tap condition tiles, live reports with "still true?", a "what is this called?"
/// card next to an unnamed slope or lift (only while stopped) and map facts waiting for confirmation. Fixing a slope or lift is on its own card.
struct ContributeView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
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
                        Text(sp.texts.mapFixesGoLiveOnce)
                            .font(.caption).foregroundStyle(.secondary)
                    } else {
                        ContentUnavailableView(sp.texts.noSkiAreaHere, systemImage: "mountain.2",
                                               description: Text(sp.texts.opensWhenYoureAtA))
                    }
                }
                .padding(.horizontal, 20).padding(.bottom, 24)
            }
            .background(CardColor.page.ignoresSafeArea())
            .toolbar(.hidden, for: .navigationBar)
            .sensoryFeedback(.success, trigger: thanks)
        }
    }

    /// Tight header (no big empty nav bar): kicker, poster title, where you are, close.
    private func header(sp: Speech) -> some View {
        let here = model.recorder.lastPoint.flatMap { p in model.map?.nearestWay(to: p.coordinate, maxDistance: 60) }
        return HStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 4) {
                Text(sp.texts.contribute.uppercased()).font(.body(13, .bold)).tracking(1.5).foregroundStyle(Color.brandLink)
                Text(sp.texts.whatsItLikeHere.uppercased()).font(.display(30)).foregroundStyle(Color.brandInk)
                HStack(spacing: 6) {
                    Image(systemName: "location.fill").font(.system(size: 12, weight: .bold)).foregroundStyle(Color.brandLink)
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
            Button { Analytics.tap("close"); dismiss() } label: {
                Image(systemName: "xmark").font(.system(size: 14, weight: .bold)).foregroundStyle(Color.brandInk)
                    .frame(width: 34, height: 34).background(Circle().fill(CardColor.tile))
            }
            .accessibilityLabel(sp.texts.close)
        }
        .padding(.top, 20)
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
                            Text(c.kind.label(sp: sp).uppercased()).font(.body(12, .heavy)).tracking(0.8).foregroundStyle(Color.brandLink)
                            Text(LiveReportStyle.shared.age(seconds: Date().epoch - c.createdAt, sp: sp)).font(.body(12, .bold)).foregroundStyle(.secondary)
                            Spacer(minLength: 0)
                        }
                        Text(c.value.isEmpty ? sp.texts.reportedTitle : "“\(c.value)”").font(.body(17, .bold)).foregroundStyle(Color.brandInk)
                        if let way = c.wayId.flatMap({ map.ways[$0] }) { WayBadge(way: way) }
                        HStack(spacing: 8) {
                            Button(sp.texts.looksRight) { Analytics.tap("looks_right", ["kind": c.kind.name]); model.contributions.confirm(c.id, by: me) }
                                .buttonStyle(.borderedProminent).tint(.brandBlue).disabled(c.confirmations.contains(me))
                            Button(sp.texts.wrong) { Analytics.tap("wrong", ["kind": c.kind.name]); model.contributions.dispute(c.id, by: me) }
                                .buttonStyle(.bordered).disabled(c.disputes.contains(me))
                        }
                        .font(.body(14, .bold)).controlSize(.regular)
                    }
                    .padding(14)
                    .background(RoundedRectangle(cornerRadius: 20).fill(CardColor.tile))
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
                        .environment(\.colorScheme, .light) // white in dark mode too, so its hint stays grey on white
                    Button {
                        Analytics.tap("name_unnamed_way")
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
            Form { BrandRows {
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
                    TextField(placeholder, text: $value, prompt: Text(placeholder).foregroundStyle(Color.brandHint))
                }
                if kind == .landmark {
                    Text(texts.voiceGuidanceSaysThisWhen)
                        .font(.caption).foregroundStyle(.secondary)
                }
            } }
            .brandList()
            .navigationTitle(kind == .landmark ? texts.landmark : texts.correction)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(texts.cancel) { Analytics.tap("correction_cancel"); dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(texts.send) {
                        Analytics.tap("correction_send")
                        onSubmit(kind, kind == .difficulty ? difficulty.osmValue : value)
                        dismiss()
                    }
                    .disabled(kind != .difficulty && value.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
    }
}
