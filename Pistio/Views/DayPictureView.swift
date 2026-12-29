import SwiftUI
import Shared

/// "Share your day" under the day's map: shows a picture of it (DayPicture, the same as on Android), to share or swap for another.
struct ShareDayButton: View {
    @Environment(AppModel.self) private var model
    let insights: DayInsights
    let resort: ResortMap?
    /// The skier's other days: what stands out against them comes up more often.
    let others: [SkiDayStats]
    let date: String
    @State private var open = false

    var body: some View {
        Button {
            Analytics.tap("share_day")
            open = true
        } label: {
            Label(model.speech.texts.shareYourDay, systemImage: "square.and.arrow.up").font(.body(17, .heavy)).fitLines(2)
                .foregroundStyle(.white)
                .padding(.horizontal, 16).padding(.vertical, 8)
                .frame(maxWidth: .infinity, minHeight: 56)
                .background(Color.brandBlue, in: RoundedRectangle(cornerRadius: 16))
                .contentShape(Rectangle())
        }
        .buttonStyle(TilePress())
        .accessibilityIdentifier("shareDay")
        .sheet(isPresented: $open) { ShareDaySheet(insights: insights, resort: resort, others: others, date: date) }
    }
}

/// The picture before it's sent: Share is the big button; the round arrow on its corner draws another one, with other numbers.
private struct ShareDaySheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let insights: DayInsights
    let resort: ResortMap?
    let others: [SkiDayStats]
    let date: String
    @State private var seen: [DayPictureLook] = []
    @State private var picture: DayPictureFile.Made?
    @State private var making = false
    @State private var failed = false
    @State private var sharing: ExportItem?

    var body: some View {
        let sp = model.speech
        VStack(spacing: 14) {
            HStack {
                Spacer()
                Button { Analytics.tap("share_day_close"); dismiss() } label: {
                    Image(systemName: "xmark").font(.system(size: 16, weight: .bold)).foregroundStyle(Color.brandInk)
                        .frame(width: 48, height: 48).contentShape(Rectangle())
                }
                .accessibilityLabel(sp.texts.close)
                .accessibilityIdentifier("shareDayClose")
            }
            .frame(height: 40)
            Spacer(minLength: 0)
            ZStack {
                RoundedRectangle(cornerRadius: 18).fill(Color.brandNavy)
                if let picture {
                    Image(uiImage: picture.image).resizable().scaledToFit().clipShape(RoundedRectangle(cornerRadius: 18))
                        .accessibilityLabel(sp.texts.shareYourDay)
                        .id(seen.count).transition(.opacity)
                } else if failed {
                    Text(sp.texts.couldntMakeThePicture).font(.body(15)).foregroundStyle(.white).multilineTextAlignment(.center).padding(24)
                } else {
                    ProgressView().tint(.white)
                }
            }
            .aspectRatio(CGFloat(DayPicture.shared.WIDTH) / CGFloat(DayPicture.shared.HEIGHT), contentMode: .fit)
            // On the corner, off the words. It's the app's, never on the picture that's sent.
            .overlay(alignment: .topTrailing) {
                Button { Analytics.tap("share_day_another"); another() } label: {
                    ZStack {
                        Circle().fill(.white).shadow(color: .black.opacity(0.3), radius: 6, y: 2)
                        if making && picture != nil { ProgressView().tint(Color.brandBlue) }
                        else { Image(systemName: "arrow.clockwise").font(.system(size: 19, weight: .bold)).foregroundStyle(Color.brandBlue) }
                    }
                    .frame(width: 48, height: 48).contentShape(Circle())
                }
                .buttonStyle(TilePress())
                .disabled(making)
                .sensoryFeedback(.impact(weight: .light), trigger: seen.count)
                .accessibilityLabel(sp.texts.anotherPicture)
                .accessibilityIdentifier("shareDayAnother")
                .offset(x: 12, y: -14)
            }
            Spacer(minLength: 0)
            Button {
                guard let picture else { return }
                Analytics.tap("share_day_send", ["style": picture.style])
                sharing = ExportItem(url: picture.url)
            } label: {
                Label(sp.texts.shareEvent, systemImage: "square.and.arrow.up").font(.body(18, .heavy)).fitLines(1)
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity, minHeight: 58)
                    .background(Color.brandBlue.opacity(picture == nil ? 0.45 : 1), in: RoundedRectangle(cornerRadius: 16))
                    .contentShape(Rectangle())
            }
            .buttonStyle(TilePress())
            .disabled(picture == nil || making)
            .accessibilityIdentifier("shareDaySend")
        }
        .padding(.horizontal, 24).padding(.top, 8).padding(.bottom, 16)
        .presentationDetents([.large])
        .onAppear { if picture == nil { another() } }
        .sheet(item: $sharing) { ShareSheet(items: [$0.url], what: "day").presentationDetents([.medium, .large]) }
    }

    private func another() {
        guard !making else { return }
        making = true
        failed = false
        let (day, resort, others, known, date, seen, sp) = (insights, resort, others, model.autoResort.known, date, seen, model.speech)
        Task {
            let made = await Task.detached(priority: .userInitiated) {
                let place = DayPicture.shared.place(day: day, known: known, catalog: SkiAreas.catalog)
                let look = DayPicture.shared.next(day: day, map: resort, others: others, seen: seen)
                return (look, DayPictureFile.make(day, map: resort, look: look, place: place, date: date, sp: sp))
            }.value
            making = false
            withAnimation(.easeOut(duration: 0.2)) {
                self.seen.append(made.0)
                if let new = made.1 { picture = new }
            }
            failed = made.1 == nil
        }
    }
}

/// Draws DayPicture into a PNG file: other apps get its name and show it before it's sent.
private enum DayPictureFile {
    struct Made {
        let url: URL
        let image: UIImage
        let style: String
    }

    static func make(_ day: DayInsights, map: ResortMap?, look: DayPictureLook, place: String?, date: String, sp: Speech) -> Made? {
        let art = DayPicture.shared.art(day: day, map: map, look: look, place: place, date: date, sp: sp) { text, font, size in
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
            guard let image = UIImage(data: data) else { return nil }
            return Made(url: file, image: image, style: look.style.name.lowercased())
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
