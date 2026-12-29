import SwiftUI
import Shared

/// "Share your day" under the day's map: makes the picture (DayPicture, the same as on Android) and opens the phone's share sheet.
struct ShareDayButton: View {
    @Environment(AppModel.self) private var model
    let insights: DayInsights
    let place: String?
    let date: String
    @State private var making = false
    @State private var failed = false
    @State private var picture: ExportItem?

    var body: some View {
        let sp = model.speech
        VStack(spacing: 6) {
            Button {
                Analytics.tap("share_day")
                guard !making else { return }
                making = true
                failed = false
                let (day, place, date) = (insights, place, date)
                Task {
                    let url = await Task.detached(priority: .userInitiated) { DayPictureFile.make(day, place: place, date: date, sp: sp) }.value
                    making = false
                    failed = url == nil
                    picture = url.map(ExportItem.init)
                }
            } label: {
                HStack(spacing: 10) {
                    // Same width while it's made, so nothing jumps.
                    ZStack {
                        Image(systemName: "square.and.arrow.up").font(.system(size: 18, weight: .bold)).opacity(making ? 0 : 1)
                        if making { ProgressView().tint(.white) }
                    }
                    Text(sp.texts.shareYourDay).font(.body(17, .heavy)).fitLines(2)
                }
                .foregroundStyle(.white)
                .padding(.horizontal, 16).padding(.vertical, 8)
                .frame(maxWidth: .infinity, minHeight: 56)
                .background(Color.brandBlue, in: RoundedRectangle(cornerRadius: 16))
                .contentShape(Rectangle())
            }
            .buttonStyle(TilePress())
            .sensoryFeedback(.impact(weight: .light), trigger: making) { _, now in now }
            .accessibilityIdentifier("shareDay")
            if failed { Text(sp.texts.couldntMakeThePicture).font(.body(14)).foregroundStyle(Color.brandSignal) }
        }
        .sheet(item: $picture) { ShareSheet(items: [$0.url], what: "day").presentationDetents([.medium, .large]) }
    }
}

/// Draws DayPicture into a PNG file: other apps get its name and show it before it's sent.
private enum DayPictureFile {
    static func make(_ day: DayInsights, place: String?, date: String, sp: Speech) -> URL? {
        let art = DayPicture.shared.art(day: day, place: place, date: date, sp: sp) { text, font, size in
            KotlinDouble(value: Double((text as NSString).size(withAttributes: [.font: uiFont(font, size.doubleValue)]).width))
        }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let size = CGSize(width: Int(DayPicture.shared.WIDTH), height: Int(DayPicture.shared.HEIGHT))
        let data = UIGraphicsImageRenderer(size: size, format: format).pngData { context in
            let ctx = context.cgContext
            ctx.setLineCap(.round)
            ctx.setLineJoin(.round)
            for s in art.shapes { draw(s, ctx) }
            for t in art.texts {
                let font = uiFont(t.font, t.size)
                (t.text as NSString).draw(at: CGPoint(x: t.x, y: t.y - font.ascender),
                                          withAttributes: [.font: font, .foregroundColor: UIColor(cgColor: color(t.color)), .kern: t.spacing])
            }
            // The logo with white letters: the picture is always night.
            UIImage(named: "Logo", in: nil, compatibleWith: UITraitCollection(userInterfaceStyle: .dark))?
                .draw(in: CGRect(x: art.logoX, y: art.logoY, width: art.logoWidth, height: art.logoHeight))
        }
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("share-day", isDirectory: true)
        let file = folder.appendingPathComponent(DayPicture.shared.fileName(place: place))
        do {
            try? FileManager.default.removeItem(at: folder) // the one made before
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try data.write(to: file)
            return file
        } catch {
            Diag.log("share_day", "failed", ["error": "\(error)"], level: "error")
            return nil
        }
    }

    private static func draw(_ s: ArtShape, _ ctx: CGContext) {
        let path = CGMutablePath()
        for p in s.steps {
            let to = CGPoint(x: p.x, y: p.y)
            switch p.kind {
            case ArtStep.companion.MOVE: path.move(to: to)
            case ArtStep.companion.LINE: path.addLine(to: to)
            case ArtStep.companion.CURVE: path.addCurve(to: to, control1: CGPoint(x: p.x1, y: p.y1), control2: CGPoint(x: p.x2, y: p.y2))
            default: path.closeSubpath()
            }
        }
        if s.fill != 0 {
            ctx.saveGState()
            ctx.addPath(path)
            if s.fillEnd == 0 {
                ctx.setFillColor(color(s.fill))
                ctx.fillPath()
            } else if let gradient = CGGradient(colorsSpace: CGColorSpace(name: CGColorSpace.sRGB), colors: [color(s.fill), color(s.fillEnd)] as CFArray, locations: nil) {
                ctx.clip()
                ctx.drawLinearGradient(gradient, start: CGPoint(x: 0, y: s.top), end: CGPoint(x: 0, y: s.bottom),
                                       options: [.drawsBeforeStartLocation, .drawsAfterEndLocation])
            }
            ctx.restoreGState()
        }
        if s.line != 0 {
            ctx.addPath(path)
            ctx.setStrokeColor(color(s.line))
            ctx.setLineWidth(s.width)
            ctx.strokePath()
        }
    }

    private static func uiFont(_ font: PictureFont, _ size: Double) -> UIFont {
        let name = font == PictureFont.display ? "Anton-Regular" : font == PictureFont.bold ? "Manrope-Bold" : "Manrope-SemiBold"
        return UIFont(name: name, size: size) ?? .systemFont(ofSize: size, weight: .bold)
    }

    private static func color(_ argb: Int64) -> CGColor {
        func part(_ shift: Int64) -> CGFloat { CGFloat((argb >> shift) & 0xFF) / 255 }
        return CGColor(srgbRed: part(16), green: part(8), blue: part(0), alpha: part(24))
    }
}
