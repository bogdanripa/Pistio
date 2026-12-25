import SwiftUI
import Shared

/// "Report a problem": wrong map, danger, wrong hut info, a bad community report or name, offensive
/// content, or the app misbehaving. About a slope or lift, a hut, or in general.
/// "Closed for good" is one of the choices for a slope or lift, from anywhere: it's gone from my map at once, with Undo here.
struct ReportProblemSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var typeSize
    var way: MapWay? = nil
    var poi: PointOfInterest? = nil
    var contributionId: String? = nil
    @State private var kind: ProblemKind?
    /// "Closed for good" is picked instead of a [kind].
    @State private var closed = false
    @State private var text = ""
    @State private var sent = false
    /// Sent without signal: it waits on this phone and goes out once there's a connection.
    @State private var sentOffline = false

    private var kinds: [ProblemKind] {
        let c = ProblemReport.companion
        return way != nil ? c.forWay : poi != nil ? c.forPoi : c.general
    }

    var body: some View { trackedBody.tracked("ReportProblemSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                // Header like Contribute: kicker, title, what it's about, close.
                HStack(alignment: .top) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(sp.texts.reportAProblemCaps).font(.body(12, .bold)).tracking(1.5).foregroundStyle(Color.brandLink)
                        Text(sp.texts.whatsWrongCaps).font(.display(30)).foregroundStyle(Color.brandInk)
                        if let way {
                            // Large text: the name gets a line of its own, so words don't break.
                            let line = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6)) : AnyLayout(HStackLayout(spacing: 6))
                            line {
                                Text(sp.texts.aboutPart.trimmingCharacters(in: .whitespaces)).font(.body(15, .semibold)).foregroundStyle(.secondary)
                                WayBadge(way: way)
                            }
                        } else if let poi {
                            Text(sp.texts.aboutPart + sp.poiName(poi: poi, map: model.map)).font(.body(15, .semibold)).foregroundStyle(.secondary)
                        }
                    }
                    Spacer()
                    Button { Analytics.tap("problem_close"); dismiss() } label: {
                        Image(systemName: "xmark").font(.system(size: 15, weight: .bold)).foregroundStyle(Color.brandInk)
                            .frame(width: 36, height: 36).background(Circle().fill(Color(.secondarySystemGroupedBackground)))
                    }
                    .accessibilityLabel(sp.texts.close)
                }

                if sent, closed, let way {
                    closedForGood(way, sp)
                    doneButton(sp)
                } else if sent {
                    HStack(spacing: 14) {
                        Image(systemName: "checkmark.circle.fill").font(.system(size: 40)).foregroundStyle(Color.brandTeal)
                            .symbolEffect(.bounce, value: sent)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(sp.texts.thanksCaps).font(.display(24)).foregroundStyle(.white)
                            Text(sentOffline ? sp.texts.savedOfflineWellSendIt : sp.texts.reportsLikeThisKeepPistio)
                                .font(.body(14)).foregroundStyle(.white.opacity(0.85))
                        }
                    }
                    .padding(20).frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: 22, style: .continuous).fill(Brand.hero))
                    .transition(.scale(scale: 0.9).combined(with: .opacity))
                    doneButton(sp)
                } else {
                    ForEach(kinds, id: \.self) { k in
                        ProblemChoice(kind: k, selected: kind == k, sp: sp) { Analytics.tap("problem_kind", ["kind": k.name]); kind = k; closed = false }
                        if k == .mapWrong, let way {
                            if ClosedForGood.shared.about(way: way, all: said) == nil {
                                ProblemChoice(symbol: "nosign", label: sp.texts.closedForGood, hint: sp.texts.closedForGoodInvite,
                                              selected: closed) { Analytics.tap("problem_kind", ["kind": "closed_for_good"]); kind = nil; closed = true }
                                    .accessibilityIdentifier("closedForGood")
                            } else {
                                closedForGood(way, sp) // someone said so already: what's known, and my answer
                            }
                        }
                    }
                    if !closed { // that one needs no words, and where I am doesn't matter
                        TextField(sp.texts.tellUsMoreOptional, text: $text, axis: .vertical)
                            .lineLimit(3...6).font(.body(16))
                            .padding(14)
                            .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Color(.secondarySystemGroupedBackground)))
                        Text(sp.texts.yourLocationIsAttachedSo)
                            .font(.body(12)).foregroundStyle(.secondary)
                    }
                }
            }
            .padding(20)
        }
        .scrollDismissesKeyboard(.interactively)
        // Send stays above the keyboard while typing (build 41: the keyboard hid it).
        .safeAreaInset(edge: .bottom) {
            if !sent {
                Button { Analytics.tap("problem_send", ["kind": kind?.name, "closed": closed]); withAnimation(.spring(response: 0.4, dampingFraction: 0.7)) { send() } } label: {
                    Text(sp.texts.sendReport).font(.body(17, .bold)).frame(maxWidth: .infinity).padding(.vertical, 6)
                        .dynamicTypeSize(...DynamicTypeSize.accessibility1) // it stays over the list: bigger, it hid most choices on an iPhone SE
                }
                .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).tint(.brandBlue)
                .disabled(kind == nil && !closed)
                .accessibilityIdentifier("sendReport")
                .padding(.horizontal, 20).padding(.vertical, 10)
                .background(Color(.systemGroupedBackground))
            }
        }
        .sensoryFeedback(.success, trigger: sent)
        .background(Color(.systemGroupedBackground))
        .onAppear { if contributionId != nil { kind = .badReport } }
    }

    private var said: [Contribution] { model.map.map { model.contributions.items(for: $0.id) } ?? [] }

    private func closedForGood(_ way: MapWay, _ sp: Speech) -> some View {
        ClosedForGoodView(card: ClosedForGood.shared.card(way: way, all: said, online: Connectivity.shared.online,
                                                          now: Date().epoch, sp: sp)) { answer in
            withAnimation(.snappy) {
                model.closedForGood(way, answer)
                if answer == .undo { sent = false; closed = false }
            }
        }
    }

    private func doneButton(_ sp: Speech) -> some View {
        Button { Analytics.tap("problem_done"); dismiss() } label: {
            Text(sp.texts.done).font(.body(17, .bold)).frame(maxWidth: .infinity).padding(.vertical, 6)
        }
        .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).tint(.brandBlue)
    }

    private func send() {
        if closed, let way {
            model.closedForGood(way, .closed)
            sent = true
            return
        }
        guard let kind else { return }
        let coord = model.recorder.lastPoint?.coordinate ?? poi?.coordinate ?? way?.geometry.first
        model.problems.submit(ProblemReport.companion.create(
            kind: kind, text: text, authorId: model.userId, now: Date().epoch, resortId: model.map?.id,
            wayId: way?.id, poiId: poi?.id, contributionId: contributionId, coordinate: coord, client: ProblemReport.client))
        // Something someone added is wrong or offensive: stop showing it to me right away.
        if let contributionId, kind == .offensive || kind == .badReport {
            model.contributions.dispute(contributionId, by: model.userId)
        }
        sentOffline = !Connectivity.shared.online
        sent = true
    }
}

/// One kind of problem as a card: icon, label, and (when picked) what it covers.
private struct ProblemChoice: View {
    let symbol: String
    let label: String
    let hint: String
    var danger = false
    let selected: Bool
    let pick: () -> Void

    private static func symbol(_ kind: ProblemKind) -> String {
        switch kind {
        case .mapWrong: return "map"
        case .danger: return "exclamationmark.triangle.fill"
        case .hutInfo: return "house"
        case .badReport: return "flag"
        case .offensive: return "hand.raised"
        case .appBug: return "ladybug"
        default: return "ellipsis.bubble"
        }
    }

    var body: some View {
        // usage: logged by the caller
        Button(action: pick) {
            HStack(alignment: .center, spacing: 12) {
                Image(systemName: symbol).font(.system(size: 17, weight: .bold))
                    .foregroundStyle(selected ? .white : (danger ? Color.brandSignal : Color.brandBlue))
                    .frame(width: 38, height: 38)
                    .background(RoundedRectangle(cornerRadius: 11).fill(selected ? Color.brandBlue : Color.brandBlue.opacity(0.1)))
                VStack(alignment: .leading, spacing: 3) {
                    Text(label).font(.body(16, .bold)).foregroundStyle(Color.brandInk).multilineTextAlignment(.leading)
                    if selected, !hint.isEmpty {
                        Text(hint).font(.body(13)).multilineTextAlignment(.leading)
                            .foregroundStyle(danger ? Color.brandSignal : .secondary)
                    }
                }
                // The largest text would split "Something" in two.
                .dynamicTypeSize(...DynamicTypeSize.accessibility3)
                Spacer(minLength: 0)
                Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(selected ? Color.brandBlue : Color.secondary.opacity(0.5)).font(.system(size: 20))
            }
            .padding(12)
            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(Color(.secondarySystemGroupedBackground)))
            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).stroke(selected ? Color.brandBlue : .clear, lineWidth: 2))
        }
        .buttonStyle(.plain)
        .sensoryFeedback(.selection, trigger: selected)
    }
}

private extension ProblemChoice {
    init(kind: ProblemKind, selected: Bool, sp: Speech, pick: @escaping () -> Void) {
        self.init(symbol: Self.symbol(kind), label: kind.label(sp: sp), hint: kind.hint(sp: sp), danger: kind == .danger, selected: selected, pick: pick)
    }
}

extension ProblemReport {
    /// "ios 1.0.7": which app a report came from.
    static var client: String { "ios " + (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "") }
}
