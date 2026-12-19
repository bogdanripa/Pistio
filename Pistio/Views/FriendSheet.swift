import SwiftUI
import CoreLocation
import Shared

/// Wraps a friend id for `.sheet(item:)`.
struct FriendID: Identifiable, Hashable { let id: String }

/// Tapping a friend (on the map or in Friends): where they are, how fresh that is, their battery,
/// how far away, and one tap to get a route to them.
struct FriendSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let friendId: String
    @State private var confirmRemove = false

    var body: some View {
        let sp = model.speech
        let now = Date()
        let saved = model.social.graph.friends.first { $0.id == friendId }
        let live = model.friends.friends.first { $0.id == friendId }
        let name = live?.name ?? saved?.name ?? ""
        let canSee = live.map { !$0.sharingPaused } ?? false

        let fresh = live.map { canSee && !$0.isStale(now: now) } ?? false
        let route = live.flatMap { canSee ? routeTo($0) : nil }

        VStack(alignment: .leading, spacing: 16) {
            // Hero: who, and what they're doing right now.
            HStack(spacing: 14) {
                Avatar(name: name, picture: saved?.picture, size: 68, ring: fresh ? Color.brandTeal : .white.opacity(0.3))
                VStack(alignment: .leading, spacing: 6) {
                    Text(name.uppercased()).font(.display(28)).foregroundStyle(.white).lineLimit(1).minimumScaleFactor(0.6)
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

            ShowOnMapButton(enabled: canSee, stale: live.map { $0.isStale(now: now) } ?? false,
                            ago: live.map { sp.minutes(seconds: KotlinDouble(value: now.timeIntervalSince($0.updatedAt))) } ?? "") {
                model.selectedTab = .ski
                dismiss()
                // After the sheet has gone, so the map is the one in front.
                Task { try? await Task.sleep(for: .milliseconds(350)); model.showFriendOnMap = friendId }
            }

            if saved != nil {
                Button(role: .destructive) { confirmRemove = true } label: {
                    Text(sp.t(en: "Remove friend", ro: "Șterge prietenul")).font(.body(14, .semibold))
                }
                .frame(maxWidth: .infinity)
                .confirmationDialog(sp.t(en: "Remove \(name)?", ro: "Ștergi pe \(name)?"), isPresented: $confirmRemove, titleVisibility: .visible) {
                    Button(sp.t(en: "Remove", ro: "Șterge"), role: .destructive) { model.social.removeFriend(friendId); dismiss() }
                } message: {
                    Text(sp.t(en: "You'll stop seeing each other on the map. You can add each other again anytime.",
                              ro: "Nu vă mai vedeți pe hartă. Vă puteți adăuga din nou oricând."))
                }
            }
            Spacer(minLength: 0)
        }
        .padding(18)
        .background(Color(.systemGroupedBackground))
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
            Text(value).font(.body(16, .bold)).foregroundStyle(tint).lineLimit(1).minimumScaleFactor(0.6)
            Text(label.uppercased()).font(.body(10, .bold)).tracking(0.8).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 6)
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
