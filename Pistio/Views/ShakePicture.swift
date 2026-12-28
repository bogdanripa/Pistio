import SwiftUI
import Shared

/// Two people shaking their phones (ShakeArt, shared with Android). As high as its place, without `top`, the strip
/// under the clock: only sky goes there. Give it `.id(moment)`: each moment starts at its beginning.
struct ShakePicture: View {
    let moment: ShakeMoment
    let top: CGFloat
    @Environment(\.accessibilityReduceMotion) private var still
    @State private var began = Date()
    @State private var resting = false

    var body: some View {
        TimelineView(.animation(minimumInterval: 1 / Double(ShakeArt.shared.FRAMES_PER_SECOND), paused: still || resting)) { time in
            Canvas { ctx, size in
                let scale = (size.height - top) / ShakeArt.shared.HEIGHT
                ctx.translateBy(x: (size.width - ShakeArt.shared.WIDTH * scale) / 2, y: top)
                ctx.scaleBy(x: scale, y: scale)
                let seconds = max(0, time.date.timeIntervalSince(began))
                for p in ShakeArt.shared.pieces(moment: moment, seconds: seconds, still: still) {
                    let layer = DrawnLayer.of(p.layer)
                    var c = ctx
                    c.concatenate(CGAffineTransform(a: p.a, b: p.b, c: p.c, d: p.d, tx: p.tx, ty: p.ty))
                    if let clip = layer.clip { c.clip(to: clip) }
                    c.opacity = p.alpha
                    for s in layer.shapes {
                        if let fill = s.fill { c.fill(s.path, with: fill) }
                        if let line = s.line { c.stroke(s.path, with: line, style: s.style) }
                    }
                }
            }
        }
        .clipped()
        .accessibilityHidden(true)
        .task {
            // Nothing is drawn any more once nothing moves.
            while !Task.isCancelled, ShakeArt.shared.moves(moment: moment, seconds: Date().timeIntervalSince(began)) {
                try? await Task.sleep(for: .milliseconds(500))
            }
            resting = true
        }
    }
}

/// A layer's outlines, prepared once.
@MainActor
private struct DrawnLayer {
    struct Shape {
        let path: Path
        let fill, line: GraphicsContext.Shading?
        let style: StrokeStyle
    }

    let clip: Path?
    let shapes: [Shape]

    private static var ready: [Int32: DrawnLayer] = [:]

    static func of(_ layer: ArtLayer) -> DrawnLayer {
        if let known = ready[layer.id] { return known }
        let made = DrawnLayer(clip: layer.clip.map(path), shapes: layer.shapes.map { s in
            let fill: GraphicsContext.Shading? = s.fill == 0 ? nil : s.fillEnd == 0 ? .color(color(s.fill))
                : .linearGradient(Gradient(colors: [color(s.fill), color(s.fillEnd)]),
                                  startPoint: CGPoint(x: 0, y: s.top), endPoint: CGPoint(x: 0, y: s.bottom))
            return Shape(path: path(s.steps), fill: fill, line: s.line == 0 ? nil : .color(color(s.line)),
                         style: StrokeStyle(lineWidth: s.width, lineCap: .round, lineJoin: .round))
        })
        ready[layer.id] = made
        return made
    }

    private static func path(_ steps: [ArtStep]) -> Path {
        var p = Path()
        for s in steps {
            let to = CGPoint(x: s.x, y: s.y)
            switch s.kind {
            case ArtStep.companion.MOVE: p.move(to: to)
            case ArtStep.companion.LINE: p.addLine(to: to)
            case ArtStep.companion.CURVE: p.addCurve(to: to, control1: CGPoint(x: s.x1, y: s.y1), control2: CGPoint(x: s.x2, y: s.y2))
            default: p.closeSubpath()
            }
        }
        return p
    }

    private static func color(_ argb: Int64) -> Color {
        func part(_ shift: Int64) -> Double { Double((argb >> shift) & 0xFF) / 255 }
        return Color(red: part(16), green: part(8), blue: part(0), opacity: part(24))
    }
}
