import SwiftUI
import Shared

/// A lift's icon, drawn from the outline the apps share (`LiftIcons` in shared/…/map/LiftKind.kt): SVG path data in a
/// 24×24 box, absolute M/L/H/V/Z only, filled nonzero (windows run the other way, so they stay open).
struct LiftGlyph: Shape {
    let kind: LiftKind

    func path(in rect: CGRect) -> Path {
        let s = min(rect.width, rect.height) / 24
        let dx = rect.midX - 12 * s, dy = rect.midY - 12 * s
        return Self.unit(kind).applying(CGAffineTransform(a: s, b: 0, c: 0, d: s, tx: dx, ty: dy))
    }

    /// The outlines in their 24×24 box, read once.
    private static let unitPaths: [String: Path] = Dictionary(uniqueKeysWithValues:
        [LiftKind.gondola, .chair, .cableCar, .drag, .generic].map { ($0.name, parse($0.iconPath)) })

    static func unit(_ kind: LiftKind) -> Path { unitPaths[kind.name] ?? parse(kind.iconPath) }

    static func parse(_ d: String) -> Path {
        var p = Path()
        var x: CGFloat = 0, y: CGFloat = 0
        let scanner = Scanner(string: d)
        scanner.charactersToBeSkipped = .whitespaces
        func num() -> CGFloat { CGFloat(scanner.scanDouble() ?? 0) }
        while !scanner.isAtEnd {
            guard let c = scanner.scanCharacter() else { break }
            switch c {
            case "M": x = num(); y = num(); p.move(to: CGPoint(x: x, y: y))
            case "L": x = num(); y = num(); p.addLine(to: CGPoint(x: x, y: y))
            case "H": x = num(); p.addLine(to: CGPoint(x: x, y: y))
            case "V": y = num(); p.addLine(to: CGPoint(x: x, y: y))
            case "Z": p.closeSubpath()
            default: break
            }
        }
        return p
    }
}

/// A pair of skis, for a ski rental on the map.
struct SkisGlyph: Shape {
    private static let unit = LiftGlyph.parse(LiftIcons.shared.SKIS)
    func path(in rect: CGRect) -> Path {
        Self.unit.applying(CGAffineTransform(a: rect.width / 24, b: 0, c: 0, d: rect.height / 24, tx: rect.minX, ty: rect.minY))
    }
}

extension LiftKind {
    static func of(_ type: LiftType?) -> LiftKind { LiftKind.companion.of(type: type) }

    /// For screen readers.
    @MainActor var spokenName: String {
        switch self {
        case .gondola: return texts.gondola
        case .chair: return texts.chairlift
        case .cableCar: return texts.cableCar
        case .drag: return texts.dragLift
        default: return texts.lift
        }
    }
}

/// A lift's icon at a given size, in the current foreground style.
struct LiftIcon: View {
    let kind: LiftKind
    var size: CGFloat = 18
    var body: some View {
        LiftGlyph(kind: kind).fill(style: FillStyle(eoFill: false))
            .frame(width: size, height: size)
            .accessibilityLabel(kind.spokenName)
    }
}

/// The lift tile: white icon on the near-black lift colour, with a faint light rim so it keeps an edge on dark surfaces.
struct LiftTile: View {
    let kind: LiftKind
    var size: CGFloat = 32
    var body: some View {
        LiftIcon(kind: kind, size: size * 0.72).foregroundStyle(.white)
            .frame(width: size, height: size)
            .background(RoundedRectangle(cornerRadius: size / 4).fill(Color(argb: PisteMapStyle.shared.LIFT)))
            .overlay(RoundedRectangle(cornerRadius: size / 4).strokeBorder(.white.opacity(0.35), lineWidth: 1))
    }
}
