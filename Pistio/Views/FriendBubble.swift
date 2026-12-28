import SwiftUI
import Shared

/// A friend on the map: a bright round avatar with their initials, a thick white ring and a
/// shadow, a small tail pointing at where they are, and a name pill that reads on any map.
/// Stale positions fade and say how old they are.
struct FriendBubble: View {
    let name: String
    var picture: String? = nil
    var status: Color? = nil
    var statusSymbol: String? = nil
    /** On a lift: the kind of lift (a gondola, a chair…), drawn instead of [statusSymbol]. */
    var liftKind: LiftKind? = nil
    var updatedAt: Date? = nil
    var stale = false
    var concern = false
    /// The friend whose shared ride I follow: a teal halo.
    var highlight = false
    /// Up to two more who stand in the same place: their faces half behind this one.
    var beside: [FriendOnMap] = []
    /// The name pill's words for all of them.
    var shared: String? = nil

    var body: some View {
        VStack(spacing: 2) {
            ZStack(alignment: .bottomTrailing) {
                VStack(spacing: -3) {
                    Group {
                        if picture != nil && !concern {
                            Avatar(name: name, picture: picture, size: 38, ring: .white)
                        } else {
                            Text(initials)
                                .font(.system(size: 15, weight: .heavy, design: .rounded))
                                .foregroundStyle(.white)
                                .frame(width: 38, height: 38)
                                .background(Circle().fill(concern ? Color.red : Self.color(for: name)))
                                .overlay(Circle().stroke(.white, lineWidth: 3))
                        }
                    }
                    Triangle().fill(.white).frame(width: 12, height: 8)
                }
                .background(alignment: .top) {
                    ForEach(Array(beside.enumerated()), id: \.element.id) { i, f in
                        Avatar(name: f.name, picture: f.picture, size: 34, ring: .white).offset(x: i == 0 ? -31 : 31, y: 2)
                    }
                }
                .background(alignment: .top) { if highlight { Circle().stroke(Color.brandTeal, lineWidth: 3).frame(width: 50, height: 50).offset(y: -6) } }
                if let status, liftKind != nil || statusSymbol != nil {
                    Group {
                        if let liftKind { LiftIcon(kind: liftKind, size: 12) }
                        else if let statusSymbol { Image(systemName: statusSymbol).font(.system(size: 9, weight: .bold)) }
                    }
                        .foregroundStyle(.white)
                        .frame(width: 18, height: 18)
                        .background(Circle().fill(status))
                        .overlay(Circle().stroke(.white, lineWidth: 2))
                        .offset(x: 6, y: -6)
                }
            }
            .shadow(color: .black.opacity(0.35), radius: 3, y: 2)
            Text(label)
                .font(.caption2.weight(.bold))
                .dynamicTypeSize(...DynamicTypeSize.xxxLarge) // bigger, a name covers the slopes around it
                .foregroundStyle(Color.brandNavy)
                .lineLimit(1)
                .padding(.horizontal, 7).padding(.vertical, 2)
                .background(Capsule().fill(.white))
                .overlay(Capsule().stroke(Color.black.opacity(0.08)))
                .shadow(color: .black.opacity(0.25), radius: 2, y: 1)
        }
        .opacity(stale ? 0.6 : 1)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
    }

    private var shortName: String {
        name.replacingOccurrences(of: " (demo)", with: "").split(separator: " ").first.map(String.init) ?? name
    }

    private var label: String {
        if let shared { return shared }
        guard stale, let updatedAt else { return shortName }
        let mins = max(1, Int(Date().timeIntervalSince(updatedAt) / 60))
        return mins < 60 ? "\(shortName) · " + texts.minAgo(m: mins) : "\(shortName) · " + texts.hAgo(m: mins / 60)
    }

    private var initials: String {
        let parts = name.replacingOccurrences(of: " (demo)", with: "").split(separator: " ")
        let letters = parts.prefix(2).compactMap(\.first).map(String.init).joined()
        return letters.isEmpty ? "?" : letters.uppercased()
    }

    /// A stable, saturated colour per person (dark enough for white initials).
    static func color(for name: String) -> Color {
        let palette: [Color] = [
            Color(red: 0.91, green: 0.30, blue: 0.24), Color(red: 0.16, green: 0.50, blue: 0.73),
            Color(red: 0.56, green: 0.27, blue: 0.68), Color(red: 0.83, green: 0.33, blue: 0.0),
            Color(red: 0.09, green: 0.55, blue: 0.40), Color(red: 0.75, green: 0.22, blue: 0.47),
            Color(red: 0.20, green: 0.40, blue: 0.85), Color(red: 0.45, green: 0.45, blue: 0.10),
        ]
        let h = name.unicodeScalars.reduce(UInt32(5381)) { ($0 &* 33) &+ $1.value }
        return palette[Int(h % UInt32(palette.count))]
    }
}

/// Someone with a place on the map, as their marker shows them.
struct FriendOnMap: Identifiable {
    let id: String
    let name: String
    let at: Coordinate
    var picture: String?
    var status: Color? = nil
    var statusSymbol: String? = nil
    var liftKind: LiftKind? = nil
    var updatedAt: Date? = nil
    var stale = false
    var concern = false
}

/// One marker: a friend, or several standing together, the one seen last first. Never empty.
struct FriendsHere: Identifiable {
    let friends: [FriendOnMap]
    let label: String
    var id: String { friends[0].id }
}

/// A marker with several friends tapped: who they are and how long ago. A tap on one opens their card.
struct TogetherTapped: ViewModifier {
    @Environment(AppModel.self) private var model
    @Binding var ids: FriendsHere?
    @Binding var friend: FriendID?
    /// Opened once this sheet has gone: two can't swap in the same moment.
    @State private var picked: FriendID?

    func body(content: Content) -> some View {
        content.sheet(item: $ids, onDismiss: { if let picked { friend = picked }; picked = nil }) { here in
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    Text(model.speech.texts.friends).font(.body(20, .bold)).foregroundStyle(Color.brandInk).padding(.bottom, 8)
                    ForEach(here.friends) { f in
                        Button { Analytics.tap("map_friend", ["from": "together"]); picked = FriendID(id: f.id); ids = nil } label: {
                            HStack(spacing: 12) {
                                Avatar(name: f.name, picture: f.picture, size: 44)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(f.name.replacingOccurrences(of: " (demo)", with: "")).font(.body(17, .bold)).foregroundStyle(Color.brandInk).fitLines(2, scale: 0.8)
                                    if let at = f.updatedAt {
                                        Text(FriendLive.shared.ago(seconds: Date().timeIntervalSince(at), sp: model.speech)).font(.body(14)).foregroundStyle(.secondary)
                                    }
                                }
                                Spacer(minLength: 0)
                            }
                            .frame(minHeight: 64).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("togetherFriend")
                    }
                }
                .padding(20)
            }
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
            .presentationBackground(Color.brandPaper)
        }
    }
}

private struct Triangle: Shape {
    func path(in r: CGRect) -> Path {
        Path { p in p.move(to: CGPoint(x: r.minX, y: r.minY)); p.addLine(to: CGPoint(x: r.maxX, y: r.minY)); p.addLine(to: CGPoint(x: r.midX, y: r.maxY)); p.closeSubpath() }
    }
}
