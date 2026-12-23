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

private struct Triangle: Shape {
    func path(in r: CGRect) -> Path {
        Path { p in p.move(to: CGPoint(x: r.minX, y: r.minY)); p.addLine(to: CGPoint(x: r.maxX, y: r.minY)); p.addLine(to: CGPoint(x: r.midX, y: r.maxY)); p.closeSubpath() }
    }
}
