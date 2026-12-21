import SwiftUI
import CoreLocation
import Shared

/// Wraps a friend id for `.sheet(item:)`.
struct FriendID: Identifiable, Hashable { let id: String }

/// Tapping a friend (on the map or in Friends): where they are, how fresh that is, their battery,
/// how far away, one tap to get a route to them, and one-tap messages ("You OK?", "Wait for me") with the
/// conversation underneath.
struct FriendSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let friendId: String

    var body: some View { trackedBody.tracked("FriendSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let now = Date()
        let saved = model.social.graph.friends.first { $0.id == friendId }
        let live = model.friends.friends.first { $0.id == friendId }
        let name = live?.name ?? saved?.name ?? ""
        let canSee = live.map { !$0.sharingPaused } ?? false

        let fresh = live.map { canSee && !$0.isStale(now: now) } ?? false
        let route = live.flatMap { canSee ? routeTo($0) : nil }
        let thread = model.messages.thread(with: friendId)
        let suggestions = quickSuggestions(live, canSee: canSee, fresh: fresh, name: name, route: route, thread: thread, now: now)
        let question = QuickMessages.shared.pendingQuestion(thread: thread, meId: model.userId, now: now.epoch)

        ScrollView {
        VStack(alignment: .leading, spacing: 16) {
            // Hero: who, and what they're doing right now.
            HStack(spacing: 14) {
                Avatar(name: name, picture: saved?.picture, size: 68, ring: fresh ? Color.brandTeal : .white.opacity(0.3))
                VStack(alignment: .leading, spacing: 6) {
                    Text(name.uppercased()).font(.display(28)).foregroundStyle(.white).fitLines(2, scale: 0.6)
                    HStack(spacing: 6) {
                        if fresh { LiveDot() }
                        Text(headline(sp, live, saved, now)).font(.body(14, .semibold))
                            .foregroundStyle(.white.opacity(0.8)).lineLimit(2)
                    }
                }
                Spacer(minLength: 0)
            }
            .padding(18)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 24, style: .continuous).fill(Brand.hero))

            if !name.isEmpty {
                QuickMessageBar(friendId: friendId, name: name, suggestions: suggestions, question: question)
            }

            if let live, canSee, let h = live.heading {
                FriendHeadingRow(heading: h, updatedAt: live.updatedAt)
            }

            if let live, canSee {
                // Facts: equal columns, number big, unit small.
                HStack(spacing: 0) {
                    FriendStat(value: activityText(sp, live), label: sp.t(en: "Now", ro: "Acum"), symbol: live.activity.symbol)
                    if let d = distance(to: live) {
                        FriendStat(value: sp.distance(m: d), label: sp.t(en: "Away", ro: "Distanță"), symbol: "location.fill")
                    }
                    if let b = live.battery {
                        VStack(spacing: 6) {
                            BatteryGlyph(percent: b, charging: live.charging, updatedAt: live.updatedAt, size: 14)
                            Text(sp.t(en: "Battery", ro: "Baterie").uppercased()).font(.body(10, .bold)).tracking(0.8).foregroundStyle(.secondary)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.horizontal, 6)
                    }
                }
                .padding(.vertical, 14)
                .background(RoundedRectangle(cornerRadius: 20, style: .continuous).fill(Color(.secondarySystemGroupedBackground)))

                // Directions only when I'm at the ski area (not exploring it from afar, not at home).
                if model.onLocation {
                Button {
                    model.selectedTab = .ski
                    dismiss()
                    model.navigator.navigate(to: live.position, name: name, overview: true)
                } label: {
                    VStack(spacing: 2) {
                        Label(sp.t(en: "Take me to \(name)", ro: "Du-mă la \(name)"), systemImage: "arrow.triangle.turn.up.right.diamond.fill")
                            .font(.body(17, .bold))
                        if let route {
                            Text(RouteAdvice.shared.about(seconds: route.duration) + " · " + RouteAdvice.shared.detailLine(route: route, sp: sp))
                                .font(.body(13, .semibold)).opacity(0.8)
                        }
                    }
                    .frame(maxWidth: .infinity).padding(.vertical, 8)
                }
                .buttonStyle(.borderedProminent).tint(.brandTeal).foregroundStyle(Color.brandNight)
                .buttonBorderShape(.capsule)
                }
            }

            ShowOnMapButton(enabled: canSee, stale: live.map { $0.isStale(now: now) } ?? false,
                            ago: live.map { sp.minutes(seconds: KotlinDouble(value: now.timeIntervalSince($0.updatedAt))) } ?? "") {
                model.selectedTab = .ski
                dismiss()
                // After the sheet has gone, so the map is the one in front.
                Task { try? await Task.sleep(for: .milliseconds(350)); model.showFriendOnMap = friendId }
            }

            if !thread.isEmpty {
                QuickThreadView(messages: thread, meId: model.userId) { m, pin in
                    model.selectedTab = .ski
                    dismiss()
                    model.navigator.navigate(to: pin, name: m.place ?? name, overview: true)
                }
            } else if !name.isEmpty {
                Text(QuickMessages.shared.emptyLine(name: name, sp: sp)).font(.body(13, .semibold)).foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity)
            }
        }
        .padding(18)
        }
        .background(Color(.systemGroupedBackground))
        .onAppear { model.visibleFriendSheet = friendId }
        .onDisappear { if model.visibleFriendSheet == friendId { model.visibleFriendSheet = nil } }
    }

    /// The 3–4 messages worth one tap right now (Shared `QuickMessages`): from what they and I are doing.
    private func quickSuggestions(_ live: Friend?, canSee: Bool, fresh: Bool, name: String, route: Route?,
                                  thread: [QuickMessage], now: Date) -> [QuickSuggestion] {
        let rec = model.recorder, nav = model.navigator
        let mine = rec.lastPoint?.coordinate
        let toFriend = nav.isNavigating && nav.title == name
        let me = QuickMeNow(
            position: mine,
            activity: rec.isRecording ? rec.liveState : nil,
            stillForS: rec.isRecording ? QuickMessages.shared.stillFor(recent: Array(rec.points.suffix(150)), now: now.epoch) : nil,
            route: nav.isNavigating && !toFriend ? nav.route : nil,
            navigatingToFriend: toFriend,
            etaToFriendS: toFriend ? KotlinDouble(value: nav.remainingSeconds) : route.map { KotlinDouble(value: $0.duration) },
            heading: model.headingTo)
        let friend = QuickFriendNow(
            position: canSee ? live?.position : nil,
            activity: canSee ? live?.activity : nil,
            fresh: fresh,
            stillForS: (canSee ? live?.stillSince : nil).map { KotlinDouble(value: now.timeIntervalSince($0)) },
            heading: canSee ? live?.heading : nil)
        return QuickMessages.shared.suggest(map: model.map, me: me, friend: friend, thread: thread, meId: model.userId,
                                            now: now.epoch, sp: model.speech)
    }

    /// The way to them, for "≈ 6 min · 1.2 km · 1 lift" on the button.
    private func routeTo(_ f: Friend) -> Route? {
        guard let map = model.map, let router = model.router, let me = model.recorder.lastPoint?.coordinate,
              map.boundingBox?.contains(c: me) == true, let node = map.nearestNode(to: f.position) else { return nil }
        return router.directions(from: me, riding: model.navigator.ridingLift(at: me), toNode: node.int32Value, profile: model.routingProfile, conditions: model.conditions)
    }

    private func headline(_ sp: Speech, _ live: Friend?, _ saved: Shared.Friend?, _ now: Date) -> String {
        guard let live else {
            if let saved { return sp.t(en: "Not sharing location right now · friends since \(Format.day(Date(timeIntervalSince1970: saved.since)))",
                                       ro: "Nu își partajează locația acum · prieteni din \(Format.day(Date(timeIntervalSince1970: saved.since)))") }
            return ""
        }
        if live.sharingPaused { return sp.t(en: "Location paused", ro: "Locație pe pauză") }
        let ago = sp.minutes(seconds: KotlinDouble(value: now.timeIntervalSince(live.updatedAt)))
        return live.isStale(now: now) ? sp.t(en: "Last seen \(ago) ago", ro: "Văzut ultima dată acum \(ago)")
                                      : sp.t(en: "Live · updated \(ago) ago", ro: "Live · actualizat acum \(ago)")
    }

    private func activityText(_ sp: Speech, _ f: Friend) -> String {
        if let way = f.currentWay { return way }
        switch f.activity {
        case .skiing: return sp.t(en: "Skiing", ro: "Schiază")
        case .lift: return sp.t(en: "On a lift", ro: "Pe teleschi")
        default: return sp.t(en: "Paused", ro: "Pauză")
        }
    }

    private func distance(to f: Friend) -> Double? {
        guard let me = model.recorder.lastPoint?.coordinate ?? CLLocationManager().location.map({ Coordinate(latitude: $0.coordinate.latitude, longitude: $0.coordinate.longitude) })
        else { return nil }
        return CLLocation(latitude: me.latitude, longitude: me.longitude)
            .distance(from: CLLocation(latitude: f.position.latitude, longitude: f.position.longitude))
    }
}

/// One fact about a friend: a small icon, the value, a caps label. Columns share the width.
private struct FriendStat: View {
    let value: String
    let label: String
    let symbol: String
    var tint: Color = .brandInk
    var body: some View {
        VStack(spacing: 4) {
            Image(systemName: symbol).font(.system(size: 15, weight: .bold)).foregroundStyle(Color.brandBlue)
            Text(value).font(.body(16, .bold)).foregroundStyle(tint).multilineTextAlignment(.center).fitLines(2, scale: 0.6)
            Text(label.uppercased()).font(.body(10, .bold)).tracking(0.8).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 6)
    }
}

/// "You OK? 🙂" "ETA?" "Wait for me": one tap each. Replies to their open question come first, in teal, under it.
private struct QuickMessageBar: View {
    @Environment(AppModel.self) private var model
    let friendId: String
    let name: String
    let suggestions: [QuickSuggestion]
    let question: QuickMessage?

    var body: some View {
        let sp = model.speech
        VStack(alignment: .leading, spacing: 8) {
            if let q = question {
                Text("\(FriendsSkiing.shared.firstName(name: name)): \(QuickMessages.shared.text(m: q, sp: sp))")
                    .font(.body(14, .bold)).foregroundStyle(q.code == QuickCode.needHelp.wire ? Color.red : Color.brandInk)
                    .lineLimit(2)
            } else {
                Text(QuickMessages.shared.sectionTitle(sp: sp).uppercased()).font(.body(10, .bold)).tracking(0.8).foregroundStyle(.secondary)
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(Array(suggestions.enumerated()), id: \.offset) { _, s in
                        Button { model.messages.send(s, to: friendId) } label: {
                            HStack(spacing: 4) {
                                if s.code == .here || (s.spot != nil && s.code != .needHelp) { Image(systemName: "mappin").font(.system(size: 12, weight: .bold)) }
                                Text(s.label).font(.body(15, .bold)).lineLimit(1)
                            }
                            .padding(.horizontal, 14).padding(.vertical, 9)
                            .foregroundStyle(s.isReply ? (s.code == .needHelp ? Color.white : Color.brandNight) : Color.brandInk)
                            .background(Capsule().fill(s.isReply ? (s.code == .needHelp ? Color.red : Color.brandTeal) : Color(.secondarySystemGroupedBackground)))
                        }
                        .buttonStyle(.plain)
                        .accessibilityHint(sp.t(en: "Sends it to \(name)", ro: "I-l trimite lui \(name)"))
                    }
                }
            }
        }
    }
}

/// The conversation, slim: mine on the right in teal, theirs on the left; a pinned one opens the way there.
private struct QuickThreadView: View {
    @Environment(AppModel.self) private var model
    let messages: [QuickMessage]
    let meId: String
    let go: (QuickMessage, Coordinate) -> Void

    var body: some View { trackedBody.tracked("QuickThreadView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        VStack(spacing: 6) {
            ForEach(messages.suffix(8), id: \.id) { m in
                let mine = m.fromId == meId
                let help = m.code == QuickCode.needHelp.wire
                HStack {
                    if mine { Spacer(minLength: 48) }
                    VStack(alignment: mine ? .trailing : .leading, spacing: 2) {
                        Button { if let pin = m.pin { go(m, pin) } } label: {
                            HStack(spacing: 5) {
                                if m.pin != nil { Image(systemName: "mappin.circle.fill").font(.system(size: 13, weight: .bold)) }
                                Text(QuickMessages.shared.text(m: m, sp: sp)).font(.body(14, .semibold)).multilineTextAlignment(mine ? .trailing : .leading)
                            }
                            .padding(.horizontal, 12).padding(.vertical, 7)
                            .foregroundStyle(help ? Color.white : (mine ? Color.brandNight : Color.brandInk))
                            .background(RoundedRectangle(cornerRadius: 16, style: .continuous)
                                .fill(help ? Color.red : (mine ? Color.brandTeal.opacity(m.isPending ? 0.5 : 0.9) : Color(.secondarySystemGroupedBackground))))
                        }
                        .buttonStyle(.plain).disabled(m.pin == nil)
                        Text([Format.time(m.at), mine ? QuickMessages.shared.stateLine(m: m, sp: sp) : nil].compactMap { $0 }.joined(separator: " · "))
                            .font(.body(11, .medium)).foregroundStyle(m.isFailed ? Color.red : Color.secondary)
                    }
                    if !mine { Spacer(minLength: 48) }
                }
            }
        }
    }
}

/// A teal dot that breathes: this friend's position is live.
private struct LiveDot: View {
    @State private var on = false
    var body: some View {
        Circle().fill(Color.brandTeal).frame(width: 8, height: 8)
            .background(Circle().fill(Color.brandTeal.opacity(0.5)).scaleEffect(on ? 2.4 : 1).opacity(on ? 0 : 1))
            .onAppear { withAnimation(.easeOut(duration: 1.4).repeatForever(autoreverses: false)) { on = true } }
            .accessibilityHidden(true)
    }
}
