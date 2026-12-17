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

        VStack(alignment: .leading, spacing: 18) {
            HStack(spacing: 14) {
                Avatar(name: name, picture: saved?.picture, size: 64,
                       ring: live.map { !$0.isStale(now: now) && canSee } ?? false ? Color.brandTeal : .gray.opacity(0.4))
                VStack(alignment: .leading, spacing: 4) {
                    Text(name).font(.display(26)).foregroundStyle(Color.brandNavy)
                    Text(headline(sp, live, saved, now)).font(.body(15)).foregroundStyle(.secondary)
                }
                Spacer()
            }

            if let live, canSee {
                HStack(spacing: 10) {
                    Fact(symbol: live.activity.symbol, text: activityText(sp, live))
                    if let d = distance(to: live) { Fact(symbol: "location.fill", text: sp.distance(m: d)) }
                    if let b = live.battery { Fact(symbol: b < 20 ? "battery.25" : "battery.75", text: "\(b)%") }
                }
                Button {
                    model.selectedTab = .ski
                    dismiss()
                    model.navigator.navigate(to: live.position, name: name, overview: true)
                } label: {
                    Label(sp.t(en: "Take me to \(name)", ro: "Du-mă la \(name)"), systemImage: "arrow.triangle.turn.up.right.diamond.fill")
                        .font(.body(17, .bold)).frame(maxWidth: .infinity).padding(.vertical, 6)
                }
                .buttonStyle(.borderedProminent).tint(.brandTeal).foregroundStyle(Color.brandNavy)
            }

            if saved != nil {
                Button(role: .destructive) { confirmRemove = true } label: {
                    Label(sp.t(en: "Remove friend", ro: "Șterge prietenul"), systemImage: "person.crop.circle.badge.minus")
                }
                .font(.body(15))
                .confirmationDialog(sp.t(en: "Remove \(name)?", ro: "Ștergi pe \(name)?"), isPresented: $confirmRemove, titleVisibility: .visible) {
                    Button(sp.t(en: "Remove", ro: "Șterge"), role: .destructive) { model.social.removeFriend(friendId); dismiss() }
                } message: {
                    Text(sp.t(en: "You'll stop seeing each other on the map. You can add each other again anytime.",
                              ro: "Nu vă mai vedeți pe hartă. Vă puteți adăuga din nou oricând."))
                }
            }
            Spacer(minLength: 0)
        }
        .padding(22)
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
        default: return sp.t(en: "Stopped", ro: "Oprit")
        }
    }

    private func distance(to f: Friend) -> Double? {
        guard let me = model.recorder.lastPoint?.coordinate ?? CLLocationManager().location.map({ Coordinate(latitude: $0.coordinate.latitude, longitude: $0.coordinate.longitude) })
        else { return nil }
        return CLLocation(latitude: me.latitude, longitude: me.longitude)
            .distance(from: CLLocation(latitude: f.position.latitude, longitude: f.position.longitude))
    }
}

private struct Fact: View {
    let symbol: String
    let text: String
    var body: some View {
        Label(text, systemImage: symbol)
            .font(.body(14, .bold)).lineLimit(1)
            .padding(.horizontal, 10).padding(.vertical, 7)
            .background(Capsule().fill(Color.brandBlue.opacity(0.1)))
            .foregroundStyle(Color.brandNavy)
    }
}
