import SwiftUI
import MapKit
import Shared

extension Color {
    // Pistio brand (docs/brand); the accent colour is brand blue too.
    static let brandBlue = Color(red: 0 / 255, green: 69 / 255, blue: 251 / 255)
    static let brandTeal = Color(red: 0 / 255, green: 216 / 255, blue: 204 / 255)
    static let brandNavy = Color(red: 5 / 255, green: 24 / 255, blue: 64 / 255)
    /// Night sky behind hero headers and the Start panel.
    static let brandNight = Color(red: 2 / 255, green: 11 / 255, blue: 34 / 255)
    static let brandPowder = Color(red: 243 / 255, green: 246 / 255, blue: 251 / 255)
    /// Warnings and Finish (instead of a stock red).
    static let brandSignal = Color(red: 1, green: 77 / 255, blue: 46 / 255)
    static let brandIce = Color(red: 217 / 255, green: 249 / 255, blue: 246 / 255)
}

/// Pistio's look: night-to-blue hero gradients, poster type (Anton) over a clean sans (Manrope).
enum Brand {
    static let hero = LinearGradient(colors: [.brandNight, .brandNavy, Color(red: 10 / 255, green: 47 / 255, blue: 158 / 255)],
                                     startPoint: .topLeading, endPoint: .bottomTrailing)
    static let glow = LinearGradient(colors: [.brandBlue, Color(red: 0, green: 145 / 255, blue: 1), .brandTeal],
                                     startPoint: .leading, endPoint: .trailing)
}

extension Font {
    /// Anton: condensed poster type for titles and big numbers.
    static func display(_ size: CGFloat) -> Font { .custom("Anton-Regular", size: size, relativeTo: .largeTitle) }
    /// Manrope for everything else.
    static func body(_ size: CGFloat, _ weight: Font.Weight = .medium) -> Font {
        let name: String
        switch weight {
        case .heavy, .black: name = "Manrope-ExtraBold"
        case .bold: name = "Manrope-Bold"
        case .semibold: name = "Manrope-SemiBold"
        default: name = "Manrope-Medium"
        }
        return .custom(name, size: size, relativeTo: .body)
    }
}

/// Stylised ridge line for hero headers (not any real mountain).
struct Ridge: Shape {
    var mirrored = false
    var top: CGFloat = 0.12, scale: CGFloat = 0.9
    private static let points: [(CGFloat, CGFloat)] = [(0, 0.78), (0.08, 0.62), (0.16, 0.70), (0.27, 0.44), (0.34, 0.55), (0.43, 0.30),
        (0.52, 0.48), (0.60, 0.40), (0.70, 0.58), (0.78, 0.36), (0.87, 0.52), (0.94, 0.46), (1, 0.60)]
    func path(in r: CGRect) -> Path {
        Path { p in
            p.move(to: CGPoint(x: r.minX, y: r.maxY))
            for (x, y) in Self.points {
                p.addLine(to: CGPoint(x: r.minX + (mirrored ? 1 - x : x) * r.width, y: r.minY + (y * scale + top) * r.height))
            }
            p.addLine(to: CGPoint(x: r.maxX, y: r.maxY))
            p.closeSubpath()
        }
    }
}

/// Night-sky header with mountains and a poster-style title (Friends, Logbook, More).
struct HeroHeader<Trailing: View, Content: View>: View {
    var eyebrow: String?
    var title: String
    /// Room above the words, more on a page with a button up there.
    var top: CGFloat = 12
    @ViewBuilder var trailing: Trailing
    @ViewBuilder var content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 2) {
                    if let eyebrow { Text(eyebrow.uppercased()).font(.body(13, .bold)).tracking(1.5).foregroundStyle(Color.brandTeal) }
                    WholeWordsTitle(text: title.uppercased(), size: 40)
                }
                trailing
            }
            content
        }
        .padding(.horizontal, 20).padding(.top, top).padding(.bottom, 20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            ZStack {
                Brand.hero
                Ridge().fill(.white.opacity(0.05))
                Ridge(mirrored: true, top: 0.5, scale: 0.5)
                    .fill(LinearGradient(colors: [Color.brandTeal.opacity(0.18), .clear], startPoint: .top, endPoint: .bottom))
            }
            .ignoresSafeArea(edges: .top)
        }
    }
}

extension HeroHeader where Trailing == EmptyView {
    init(eyebrow: String?, title: String, @ViewBuilder content: () -> Content) {
        self.init(eyebrow: eyebrow, title: title, trailing: { EmptyView() }, content: content)
    }
}

extension HeroHeader where Trailing == EmptyView, Content == EmptyView {
    init(eyebrow: String?, title: String) {
        self.init(eyebrow: eyebrow, title: title, trailing: { EmptyView() }, content: { EmptyView() })
    }
}

/// A big poster number with a small label underneath.
struct BigStat: View {
    var value: String
    var label: String
    var color: Color = .brandInk
    var labelColor: Color = .secondary

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(value).font(.display(28)).foregroundStyle(color).fitLines(1, scale: 0.5)
            // One word per line at most: shrink rather than break "VERTICAL" into "VERTIC / AL".
            Text(label.uppercased()).font(.body(11, .bold)).tracking(0.8).foregroundStyle(labelColor).fitLines(2, scale: 0.6)
        }
        // Three across: bigger, "DIFERENȚĂ" would break in the middle.
        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Uppercase blue section title.
struct SectionLabel: View {
    var text: String
    var body: some View {
        Text(text.uppercased()).font(.body(13, .bold)).tracking(1.2).foregroundStyle(Color.brandLink)
    }
}

enum Format {
    static func distance(_ m: Double) -> String {
        m >= 1000 ? String(format: "%.1f km", locale: locale, m / 1000) : "\(Int(m.rounded())) m"
    }
    static func speed(_ mps: Double) -> String { String(format: "%.0f km/h", mps * 3.6) }
    static func speedNumber(_ mps: Double) -> String { String(format: "%.0f", mps * 3.6) }
    static func distanceNumber(_ m: Double) -> String { m >= 1000 ? String(format: "%.1f", locale: locale, m / 1000) : "\(Int(m.rounded()))" }
    static func distanceUnit(_ m: Double) -> String { m >= 1000 ? "km" : "m" }
    static func altitude(_ m: Double?) -> String { m.map { "\(Int($0.rounded())) m" } ?? "–" }
    static func duration(_ s: TimeInterval) -> String {
        guard s.isFinite else { return "–" }
        let mins = Int((s / 60).rounded())
        return mins >= 60 ? "\(mins / 60) h \(mins % 60) min" : "\(max(mins, 1)) min"
    }
    /// Dates in the app's language, which can differ from the phone's.
    static var locale: Locale {
        let chosen = UserDefaults.standard.string(forKey: "language") ?? "system"
        return Locale(identifier: chosen == "system" ? phoneLanguageTag : chosen)
    }
    static func day(_ d: Date) -> String { d.formatted(Date.FormatStyle(date: .abbreviated, time: .omitted, locale: locale)) }
    static func time(_ d: Date) -> String { d.formatted(date: .omitted, time: .shortened) }
    /// Kotlin epoch seconds.
    static func day(_ epoch: Double) -> String { day(epoch.date) }
    static func time(_ epoch: Double) -> String { time(epoch.date) }
}

extension Coordinate {
    var cl: CLLocationCoordinate2D { CLLocationCoordinate2D(latitude: latitude, longitude: longitude) }
}

extension BoundingBox {
    var region: MKCoordinateRegion {
        MKCoordinateRegion(center: center.cl,
                           span: MKCoordinateSpan(latitudeDelta: (maxLatitude - minLatitude) * 1.3 + 0.002,
                                                  longitudeDelta: (maxLongitude - minLongitude) * 1.3 + 0.002))
    }
}

extension PisteDifficulty {
    var color: Color {
        switch self {
        case .novice: return .green
        case .easy: return .blue
        case .intermediate: return .red
        case .advanced, .expert: return .black
        default: return .orange // freeride
        }
    }
}

extension MapWay {
    var color: Color {
        switch type {
        case .lift: return .gray
        case .connector: return .secondary
        default: return signedDifficulty?.color ?? .purple // the colour its name and signs say
        }
    }

    var symbol: String {
        switch type {
        case .lift:
            switch liftType {
            case .gondola?, .cableCar?, .mixedLift?, .funicular?: return "cablecar"
            case .chairLift?: return "chair.lounge"
            default: return "arrow.up.forward"
            }
        case .connector: return "figure.walk"
        default: return "figure.skiing.downhill"
        }
    }
}

extension ActivityKind {
    @MainActor var label: String {
        switch self {
        case .skiing: return texts.friendIsSkiing
        case .lift: return texts.onALift
        default: return texts.friendIsStandingStill
        }
    }
    var symbol: String {
        switch self { case .skiing: return "figure.skiing.downhill"; case .lift: return "cablecar"; default: return "pause.circle" }
    }
    var color: Color {
        switch self { case .skiing: return .blue; case .lift: return .orange; default: return .gray }
    }
}

extension Color {
    /// Brand navy for text on light surfaces, near-white in dark mode: use it for text and icons on
    /// system backgrounds, sheets and materials (brandNavy stays for text on teal or white chips).
    static let brandInk = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor(white: 0.95, alpha: 1) : UIColor(red: 5/255, green: 24/255, blue: 64/255, alpha: 1) })

    /// Brand blue for text and icons: brighter in dark mode, where the brand blue is too dark to read.
    static let brandLink = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 0.45, green: 0.62, blue: 1, alpha: 1) : UIColor(red: 0, green: 69/255, blue: 251/255, alpha: 1) })

    // Surfaces: iOS's own in light, Night and Navy in dark (never grey; docs/design-system.md, "Dark and light").
    /// Behind cards and lists.
    static let brandPage = surface(.systemGroupedBackground, 0x020B22)
    /// A card on [brandPage].
    static let brandCard = surface(.secondarySystemGroupedBackground, 0x0B1F4D)
    /// A plain sheet or page.
    static let brandPaper = surface(.systemBackground, 0x020B22)
    /// A tile on [brandPaper].
    static let brandTile = surface(.secondarySystemBackground, 0x0B1F4D)
    /// Ice behind words in [brandInk]. (Ice itself stays light in dark mode, for chips with navy words.)
    static let brandSoft = CardColor.pair(0xD9F9F6, 0x12386B)
    /// What's picked in a list, and quiet blue buttons.
    static let brandPick = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? CardColor.rgb(0x7EA2FF).withAlphaComponent(0.22) : CardColor.rgb(0x0045FB).withAlphaComponent(0.10) })
    /// Around a slope's badge: a black one would vanish on Navy.
    static let badgeEdge = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor(white: 1, alpha: 0.45) : .clear })

    /// Lifts in a chart: black like on the map, pale in dark mode, where black would vanish on Navy.
    static let liftInk = CardColor.pair(0x17171C, 0xD5DCEB)

    /// The hint in an empty text box: iOS's own in light, which is too faint on Navy.
    static let brandHint = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? CardColor.rgb(0x93A3C4) : UIColor.placeholderText.resolvedColor(with: $0) })

    private static func surface(_ light: UIColor, _ dark: UInt32) -> Color {
        Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? CardColor.rgb(dark) : light.resolvedColor(with: $0) })
    }

    /// ARGB from the shared piste-map palette.
    init(argb: Int64) {
        let v = UInt32(truncatingIfNeeded: argb)
        self.init(.sRGB, red: Double((v >> 16) & 0xFF) / 255, green: Double((v >> 8) & 0xFF) / 255,
                  blue: Double(v & 0xFF) / 255, opacity: Double((v >> 24) & 0xFF) / 255)
    }
}

/// The rows of a List or Form: Navy cards in dark mode, iOS's own in light. A row with its own background keeps it.
struct BrandRows<Content: View>: View {
    @Environment(\.colorScheme) private var scheme
    @ViewBuilder var content: Content
    var body: some View { Group { content }.listRowBackground(scheme == .dark ? Color.brandCard : nil) }
}

private struct BrandList: ViewModifier {
    @Environment(\.colorScheme) private var scheme
    func body(content: Content) -> some View {
        content.scrollContentBackground(scheme == .dark ? .hidden : .automatic)
            .background { if scheme == .dark { Color.brandPage.ignoresSafeArea() } }
    }
}

private struct SolidTopBar: ViewModifier {
    @Environment(\.colorScheme) private var scheme
    let color: Color?
    func body(content: Content) -> some View {
        content.toolbarBackground(color ?? (scheme == .dark ? Color.brandPage : Color(.systemGroupedBackground)), for: .navigationBar)
            .toolbarBackground(.visible, for: .navigationBar)
            .modifier(HardTopEdge())
    }
}

/// Since iOS 26 the bar's buttons float as glass whatever its background: a hard edge keeps the rows out from under them.
private struct HardTopEdge: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) { content.scrollEdgeEffectStyle(.hard, for: .top) } else { content }
    }
}

/// What floats over the map (search, chips, cards). The map is light in both modes, and glass over it would be a muddy
/// grey in dark mode: there it's solid Navy.
private struct OverMap<S: InsettableShape>: ViewModifier {
    @Environment(\.colorScheme) private var scheme
    let shape: S
    let light: Material
    func body(content: Content) -> some View {
        if scheme == .dark {
            content.background(CardColor.tile, in: shape).overlay(shape.strokeBorder(.white.opacity(0.12), lineWidth: 1).allowsHitTesting(false))
        } else {
            content.background(light, in: shape)
        }
    }
}

/// While the splash or the sign-in page shows, the whole window is dark, for a white clock on their night sky. Set on the
/// window by hand: `preferredColorScheme` could stay dark for the clock and the map's shade after the page was gone.
struct NightWindow: UIViewRepresentable {
    let on: Bool

    final class Probe: UIView {
        var on = false { didSet { apply() } }
        override func didMoveToWindow() { super.didMoveToWindow(); apply() }
        /// After SwiftUI's own update: set during it, the change could get lost, and the clock and the map's shade stayed
        /// dark in light mode (seen at the largest text).
        private func apply() {
            DispatchQueue.main.async { [weak self] in
                guard let self else { return }
                window?.overrideUserInterfaceStyle = on ? .dark : .unspecified
            }
        }
    }

    func makeUIView(context: Context) -> Probe { let v = Probe(); v.isUserInteractionEnabled = false; v.on = on; return v }
    func updateUIView(_ v: Probe, context: Context) { if v.on != on { v.on = on } }
}

/// The phone's clock is white in dark mode, and the map under it light. Always there, clear in light mode: added and
/// removed with the mode, it stayed over the map after dark was switched off.
private struct MapTopShade: View {
    let dark: Bool
    /// The clock's height: the window's own, because a search bar over the map adds to the view's.
    private static var clock: CGFloat {
        UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow?.safeAreaInsets.top }.first ?? 50
    }

    var body: some View {
        LinearGradient(colors: [Color.brandNight.opacity(0.85), Color.brandNight.opacity(0.6), .clear], startPoint: .top, endPoint: .bottom)
            .frame(height: Self.clock + 28).frame(maxHeight: .infinity, alignment: .top)
            .ignoresSafeArea()
            .opacity(dark ? 1 : 0)
            .allowsHitTesting(false).accessibilityHidden(true)
    }
}

extension View {
    /// The page behind a List or Form (its rows: [BrandRows]).
    func brandList() -> some View { modifier(BrandList()) }
    /// A sheet's top bar that scrolled content goes under, not through: since iOS 26 its buttons float as glass over the
    /// rows, and at the largest text Cancel or OK stood on a chip or a step's name (and took the swipes meant for it).
    func solidTopBar(_ color: Color? = nil) -> some View { modifier(SolidTopBar(color: color)) }
    func overMap(_ light: Material = .regularMaterial, in shape: some InsettableShape) -> some View { modifier(OverMap(shape: shape, light: light)) }
    func mapTopShade(dark: Bool) -> some View { overlay { MapTopShade(dark: dark) } }
}

/// Slopes and lifts drawn like a printed piste map ([PisteMapStyle]): bold runs with a white edge in
/// the European colours, thin black lifts. [zoom] sets the line widths and how simplified the lines are.
/// Drawn from the area's pre-built [MapLayers]: one overlay per colour, so a zoom step restyles about ten
/// overlays in the biggest area, not thousands.
struct ResortOverlay: MapContent {
    let layers: MapLayers
    var zoom: Double = 14
    /// Your own track is on top: slopes and lifts step back (thinner, see-through).
    var faded: Bool = false
    /// [LineNet.stretch] at the map's exact zoom: divided out, so lines are as wide as asked.
    let stretch: Double
    /// Around the visible map, for leaving out lines where each is an overlay of its own.
    var view: ViewBox? = nil
    /// What's closed today is dotted and quiet. Not on a past day's map: that isn't about today.
    var showClosed: Bool = true

    private var style: PisteMapStyle { PisteMapStyle.shared }

    var body: some MapContent {
        let _ = Perf.count("resortOverlay.body")
        let _ = Perf.once("first.overlay")
        if LineNet.supported { nets } else { lines }
    }

    /// Before iOS 27: two overlays per slope and lift.
    @MapContentBuilder private var lines: some MapContent {
        let k = faded ? 0.6 : 1.0, a = faded ? 0.4 : 1.0
        let pw = style.pisteWidth(zoom: zoom) * k, lw = style.liftWidth(zoom: zoom) * k, cw = style.casingWidth(zoom: zoom) * k
        let casing = Color(argb: style.CASING).opacity(a), lift = Color(argb: style.LIFT).opacity(a)
        let quietEdge = Color(argb: style.CLOSED_EDGE).opacity(a), edge = 2 * style.CLOSED_EDGE_WIDTH * k
        let sw = style.closedWidth(zoom: zoom) * k, dw = style.closedLiftWidth(zoom: zoom) * k
        let pistes = layers.lines(layers.pistes.filter { !isClosed($0.closed) }, zoom: zoom, view: view)
        let lifts = layers.lines(layers.lifts.filter { !isClosed($0.closed) }, zoom: zoom, view: view)
        // Not only those near the view: one added while panning would land on top of what's open.
        let shutPistes = layers.lines(layers.pistes.filter { isClosed($0.closed) }, zoom: zoom, view: nil)
        let shutLifts = layers.lines(layers.lifts.filter { isClosed($0.closed) }, zoom: zoom, view: nil)
        // Closed today: under everything that's open. All the edges first, so none cuts another line's dots.
        ForEach(shutPistes, id: \.id) { l in MapPolyline(coordinates: l.coords).stroke(quietEdge, style: round(sw + edge)) }
        ForEach(shutLifts, id: \.id) { l in MapPolyline(coordinates: l.coords).stroke(quietEdge, style: round(dw + edge)) }
        ForEach(shutPistes, id: \.id) { l in MapPolyline(coordinates: l.coords).stroke(l.quiet.opacity(a), style: dots(sw)) }
        ForEach(shutLifts, id: \.id) { l in MapPolyline(coordinates: l.coords).stroke(l.quiet.opacity(a), style: dots(dw)) }
        ForEach(pistes, id: \.id) { l in
            MapPolyline(coordinates: l.coords).stroke(casing, style: round(pw + 2 * cw))
        }
        ForEach(pistes, id: \.id) { l in
            MapPolyline(coordinates: l.coords).stroke(l.color.opacity(a), style: round(pw))
        }
        ForEach(lifts, id: \.id) { l in
            MapPolyline(coordinates: l.coords).stroke(casing, style: round(lw + 2 * cw))
            MapPolyline(coordinates: l.coords).stroke(lift, style: StrokeStyle(lineWidth: lw))
        }
    }

    private func isClosed(_ closed: Bool) -> Bool { closed && showClosed }

    private func round(_ width: Double) -> StrokeStyle { StrokeStyle(lineWidth: width, lineCap: .round, lineJoin: .round) }

    /// Closed today: small round dots ([PisteMapStyle.closedDots]). [stretch]: what MapKit will make them bigger by.
    private func dots(_ width: Double, stretch: Double = 1) -> StrokeStyle {
        StrokeStyle(lineWidth: width / stretch, lineCap: .round, lineJoin: .round,
                    dash: style.closedDots(width: width).map { CGFloat($0.doubleValue / stretch) })
    }

    /// The dots of closed slopes or lifts, [width] wide. MapKit paints a dashed line on tiles, like a [LineNet], and
    /// stretches them: without dividing that out the dots came out up to three times too big. It also softens dots this
    /// small, so they get the full colour here: see-through on top of that they were much paler than on Android.
    private func closedLines(_ lines: [MapLayers.Closed], width: Double, opacity: Double) -> some MapContent {
        ForEach(lines) { l in
            MapPolyline(coordinates: l.coords).stroke(l.color.opacity(opacity), style: dots(width, stretch: stretch))
        }
    }

    /// A past day's map isn't about today, so what's closed now is a whole line there ([width] wide on [edge] white).
    private func wholeLines(_ lines: [MapLayers.Closed], width: Double, edge: Double, opacity: Double) -> some MapContent {
        ForEach(lines) { l in
            MapPolyline(coordinates: l.coords).stroke(Color(argb: style.CASING).opacity(opacity), style: round(width + 2 * edge))
            MapPolyline(coordinates: l.coords).stroke(l.color.opacity(opacity), style: round(width))
        }
    }

    @MapContentBuilder private var nets: some MapContent {
        let k = (faded ? 0.6 : 1.0) / stretch, a = faded ? 0.4 : 1.0
        let pw = style.pisteWidth(zoom: zoom) * k, lw = style.liftWidth(zoom: zoom) * k, cw = style.casingWidth(zoom: zoom) * k
        let casing = Color(argb: style.CASING).opacity(a), lift = Color(argb: style.LIFT).opacity(a)
        let quietEdge = Color(argb: style.CLOSED_EDGE).opacity(a), edge = 2 * style.CLOSED_EDGE_WIDTH * k
        let sw = style.closedWidth(zoom: zoom) * k, dw = style.closedLiftWidth(zoom: zoom) * k
        // The whole level is replaced at once, so its overlays are always added in this order.
        ForEach([layers.level(zoom: zoom)], id: \.id) { level in
            // Closed today: under everything that's open. All the edges first, so none cuts another line's dots.
            if showClosed {
                if let e = level.closedSlopeEdge { NetOverlay(net: e, color: quietEdge, width: sw + edge) }
                if let e = level.closedLiftEdge { NetOverlay(net: e, color: quietEdge, width: dw + edge) }
                closedLines(level.closedSlopes, width: sw * stretch, opacity: a)
                closedLines(level.closedLifts, width: dw * stretch, opacity: a)
            } else {
                wholeLines(level.closedSlopes, width: pw * stretch, edge: cw * stretch, opacity: a)
            }
            if let slopes = level.slopes { NetOverlay(net: slopes, color: casing, width: pw + 2 * cw) }
            ForEach(level.colors) { c in NetOverlay(net: c.net, color: c.color.opacity(a), width: pw) }
            if !showClosed { wholeLines(level.closedLifts, width: lw * stretch, edge: cw * stretch, opacity: a) }
            if let lifts = level.lifts {
                NetOverlay(net: lifts, color: casing, width: lw + 2 * cw)
                NetOverlay(net: lifts, color: lift, width: lw)
            }
        }
    }
}

/// One [LineNet] in one colour.
private struct NetOverlay: MapContent {
    let net: LineNet
    let color: Color
    let width: Double

    var body: some MapContent {
        MapPolygon(net).foregroundStyle(.clear)
            .stroke(color, style: StrokeStyle(lineWidth: width, lineCap: .round, lineJoin: .round))
    }
}

/// One run or lift ride of today's track, ready to draw ([TrackUnit]): a run's edge and its speed colours, or a lift's cable.
struct TrackUnitLines: Identifiable {
    struct Band: Identifiable { let id: Int; let band: Int; let coords: [CLLocationCoordinate2D] }
    /// Changes whenever the map must add it again (see LiveTrackLayer): the map then puts it back in drawing order.
    let id: String
    let lift: Bool
    let line: [CLLocationCoordinate2D]
    let bands: [Band]
}

/// Today's track, as Swift lines ready to draw: run by run and lift by lift in time order, each whole.
/// Rebuilt from [LiveSpeedTrack] (incremental) at most every couple of seconds, not on every redraw.
struct TrackLines: Equatable {
    var version = 0
    var units: [TrackUnitLines] = []
    static func == (a: TrackLines, b: TrackLines) -> Bool { a.version == b.version }
}

@MainActor @Observable
final class LiveTrackLayer {
    private(set) var lines = TrackLines()
    @ObservationIgnored private let speed = LiveSpeedTrack()
    @ObservationIgnored private var last = Date.distantPast
    @ObservationIgnored private var pending: Task<Void, Never>?
    @ObservationIgnored private var segmentCount = -1
    @ObservationIgnored private var state: ActivityKind?
    /// What each finished unit looked like when last drawn (by its first fix), and the newest unit's first fix.
    @ObservationIgnored private var drawn: [Int32: Int] = [:]
    @ObservationIgnored private var drawnNewest: Int32 = -1
    /// Bumped when a unit already on the map changed: every unit then gets a new identity, so the map adds them all
    /// again, in drawing order. Otherwise finished runs keep theirs and are left alone.
    @ObservationIgnored private var epoch = 0

    /// New fixes or a new analysis: redraw now if it's been a while (or the analysis or live state changed), else
    /// shortly. [state] is the live state: on a lift, the newest stretch is drawn as the lift (see LiveTrack).
    func update(points: [TrackPoint], segments: [ActivitySegment], state: ActivityKind?) {
        if points.count < 2 { if lines.version != 0 || !lines.units.isEmpty { lines = TrackLines(version: lines.version + 1) }; return }
        let wait = 2.0 - Date().timeIntervalSince(last)
        let stateChanged = state != self.state
        latestState = state
        if wait <= 0 || segments.count != segmentCount || stateChanged {
            rebuild(points, segments)
        } else if pending == nil {
            pending = Task { [weak self] in
                try? await Task.sleep(for: .seconds(wait))
                guard let self, !Task.isCancelled else { return }
                self.pending = nil
                self.rebuild(self.latest().points, self.latest().segments)
            }
        }
        latestPoints = points; latestSegments = segments
    }

    @ObservationIgnored private var latestPoints: [TrackPoint] = []
    @ObservationIgnored private var latestSegments: [ActivitySegment] = []
    @ObservationIgnored private var latestState: ActivityKind?
    private func latest() -> (points: [TrackPoint], segments: [ActivitySegment]) { (latestPoints, latestSegments) }

    /// A cheap fingerprint of a unit's drawing: its kind, ends and how many points and colours it has.
    private static func signature(_ u: TrackUnit) -> Int {
        var h = Hasher()
        h.combine(u.lift); h.combine(u.line.count); h.combine(u.bands.count)
        if let a = u.line.first, let b = u.line.last { h.combine(a.latitude); h.combine(a.longitude); h.combine(b.latitude); h.combine(b.longitude) }
        for b in u.bands { h.combine(b.band); h.combine(b.coordinates.count) }
        return h.finalize()
    }

    private func rebuild(_ points: [TrackPoint], _ segments: [ActivitySegment]) {
        pending?.cancel(); pending = nil
        last = Date(); segmentCount = segments.count; state = latestState
        let t = Perf.time("track.rebuild") { () -> TrackLines in
            // Thin out very long days so the map stays smooth (~3000 points drawn at most).
            let l = speed.update(points: points, segments: segments, state: state, maxPoints: 3000)
            let units = l.units
            // The map adds a new or changed line on top of the others, whatever the order here. So: finished runs keep
            // their identity (and their place) while they don't change, the newest one is added again on top each
            // time, and if a finished one changed (a new speed scale, the analysis split the day differently) all
            // are added again, in order.
            var now: [Int32: Int] = [:]
            for u in units.dropLast() { now[u.start] = Self.signature(u) }
            let changed = drawn.contains { start, sig in start != drawnNewest && now[start] != sig }
            if changed { epoch += 1 }
            drawn = now
            drawnNewest = units.last?.start ?? -1
            let newest = units.count - 1
            let version = lines.version + 1
            return TrackLines(version: version, units: units.enumerated().map { k, u in
                TrackUnitLines(id: k == newest ? "\(epoch).\(u.start).v\(version)" : "\(epoch).\(u.start)", lift: u.lift,
                               line: u.line.map(\.cl),
                               bands: u.bands.enumerated().map { i, b in .init(id: i, band: Int(b.band), coords: b.coordinates.map(\.cl)) })
            })
        }
        lines = t
    }
}

/// Where you skied: one connected line, descents coloured by speed (yellow slow → orange → clear red fast, [SpeedBands])
/// over a thin light edge, thin like Ski Tracks so crossing laps stay apart (the slopes are faded while recording);
/// lifts you rode as a thinner dark line with a light line along it, so a ride up never looks like a descent. [LiveTrack] also
/// draws a climb the live analysis hasn't confirmed yet (still on the gondola) as a lift.
/// Run by run and lift by lift in time order, each whole and opaque ([TrackUnit]): a later lap covers the edges of the
/// earlier ones, so laps never stack into a dark band. Above the slopes whatever order the map adds lines in (the
/// slopes are redrawn as the camera moves); run numbers and lift names are annotations, on top of both.
struct TrackOverlay: MapContent {
    let lines: TrackLines
    var width: Double = TrackStyle.shared.WIDTH

    var body: some MapContent {
        let _ = Perf.count("trackOverlay.body")
        let style = TrackStyle.shared
        let round = StrokeStyle(lineWidth: width, lineCap: .round, lineJoin: .round)
        let edge = StrokeStyle(lineWidth: style.casingWidth(width: width), lineCap: .round, lineJoin: .round)
        let cable = StrokeStyle(lineWidth: width * style.LIFT_CABLE + 2, lineCap: .round, lineJoin: .round)
        let core = StrokeStyle(lineWidth: width * style.LIFT_CORE, lineCap: .round, lineJoin: .round)
        ForEach(lines.units) { u in
            if u.lift {
                MapPolyline(coordinates: u.line).stroke(Color.trackLiftCasing, style: cable).mapOverlayLevel(level: .aboveLabels)
                MapPolyline(coordinates: u.line).stroke(Color.trackLiftCore, style: core).mapOverlayLevel(level: .aboveLabels)
            } else {
                MapPolyline(coordinates: u.line).stroke(Color.trackCasing, style: edge).mapOverlayLevel(level: .aboveLabels)
                ForEach(u.bands) { b in
                    MapPolyline(coordinates: b.coords).stroke(Color.speedBand(b.band), style: round).mapOverlayLevel(level: .aboveLabels)
                }
            }
        }
    }
}

extension Color {
    private static let speedBands: [Color] = SpeedBands.shared.COLORS.map { Color(argb: $0.int64Value) }
    /// Speed band [b] of [SpeedBands]: yellow (slow) → orange → red (fast).
    static func speedBand(_ b: Int) -> Color { speedBands[max(0, min(b, speedBands.count - 1))] }
    /// The light edge under the speed colours.
    static let trackCasing = Color(argb: SpeedBands.shared.CASING)
}

/// "slow → fast" for a speed-coloured track: the gradient with the day's km/h at each end.
struct SpeedLegend: View {
    let scale: SpeedBands.Scale
    var body: some View {
        HStack(spacing: 6) {
            Text(Format.speed(scale.slow)).font(.caption2.weight(.semibold)).foregroundStyle(.secondary)
            LinearGradient(colors: (0..<Int(SpeedBands.shared.COUNT)).map(Color.speedBand), startPoint: .leading, endPoint: .trailing)
                .frame(width: 90, height: 6).clipShape(Capsule())
            Text(Format.speed(scale.fast)).font(.caption2.weight(.semibold)).foregroundStyle(.secondary)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(texts.speedSlowToFast(speed: Format.speed(scale.slow), speed2: Format.speed(scale.fast)))
    }
}

extension Color {
    /// Your own track's accent (run numbers): the vermilion of the speed scale, not a piste colour.
    static let track = Color(argb: 0xFFF2541B)
    /// Lift rides on your track: a light line along a dark cable.
    static let trackLiftCasing = Color(red: 0.17, green: 0.18, blue: 0.21)
    static let trackLiftCore = Color(red: 0.90, green: 0.91, blue: 0.92)
}

/// Run numbers, lift names, station blocks, area names, huts and WCs, already decluttered for the zoom.
struct PisteLabels: MapContent {
    let labels: [MapLayers.Label]
    var onPoi: (String) -> Void = { _ in }
    /// Run numbers and lift names sit on their line and catch the tap: open that slope or lift.
    var onWay: (String) -> Void = { _ in }

    var body: some MapContent {
        ForEach(labels) { l in
            Annotation("", coordinate: l.at, anchor: .center) {
                PisteLabelView(label: l)
                    .offset(y: l.offsetY)
                    // usage: logged by the caller
                    .onTapGesture { if let id = l.poiId { onPoi(id) } else if let id = l.wayId { onWay(id) } }
            }
            .annotationTitles(.hidden)
        }
    }
}

struct PisteLabelView: View {
    let label: MapLayers.Label
    private var style: PisteMapStyle { PisteMapStyle.shared }
    private var liftInk: Color { Color(argb: label.closed ? style.CLOSED_LIFT_TEXT : style.LIFT) }

    var body: some View {
        switch label.symbol {
        case .station:
            Rectangle().fill(Color(argb: style.LIFT)).frame(width: 7, height: 7)
                .padding(1.5).background(Color.white)
        case .pisteNumber:
            Text(label.text)
                .font(.system(size: label.text.count > 2 ? 10 : 12, weight: .bold))
                .foregroundStyle(label.closed ? Color(argb: style.pisteColor(d: label.difficulty)) : .white)
                .frame(width: 20, height: 20)
                .background {
                    // Closed today: a ring instead of a filled disc.
                    if label.closed { Circle().strokeBorder(Color(argb: style.closedColor(color: style.pisteColor(d: label.difficulty))), lineWidth: 1.25) }
                    else { Circle().fill(Color(argb: style.pisteColor(d: label.difficulty))) }
                }
                .padding(1.5).background(Circle().fill(.white))
        case .pisteName:
            Text(label.text).font(.system(size: 11, weight: .bold).italic())
                .foregroundStyle(Color(argb: style.pisteColor(d: label.difficulty))).haloed()
        case .lift:
            // The lift's icon ahead of its name, kept upright whatever the cable's angle.
            HStack(spacing: 3) {
                LiftIcon(kind: label.liftKind ?? .generic, size: 11.7).foregroundStyle(.white)
                    .frame(width: 15, height: 15)
                    .background(RoundedRectangle(cornerRadius: 3.5).fill(liftInk))
                    .padding(1.5).background(RoundedRectangle(cornerRadius: 4.5).fill(.white))
                    .rotationEffect(.degrees(-label.angle))
                    .padding(-1.5)
                Text(label.text).font(.system(size: 11, weight: .bold))
                    .foregroundStyle(liftInk).haloed()
            }
                .offset(y: -8)
                .rotationEffect(.degrees(label.angle))
        case .town:
            // Taps go through to the slope or lift under the name.
            Text(label.text).font(.system(size: style.TOWN_SIZE, weight: .semibold))
                .foregroundStyle(Color(argb: style.AREA_TEXT)).haloed().allowsHitTesting(false)
        case .area:
            Text(label.text).font(.system(size: 19, weight: .bold, design: .serif))
                .foregroundStyle(Color(argb: style.AREA_TEXT)).haloed()
        case .restaurant, .bar:
            ZStack(alignment: .topTrailing) {
                Image(systemName: label.symbol == .bar ? "wineglass.fill" : "house.fill")
                    .font(.system(size: 11, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 20, height: 20)
                    .background(RoundedRectangle(cornerRadius: 4).fill(Color(argb: label.symbol == .bar ? style.BAR : style.HUT)))
                    .padding(1.5).background(RoundedRectangle(cornerRadius: 5).fill(.white))
                // No "WC" tag on huts and bars: too much on the map. Their sheet still says so.
            }
        case .rental:
            SkisGlyph().fill(.white).frame(width: 14, height: 14)
                .frame(width: 20, height: 20)
                .background(RoundedRectangle(cornerRadius: 4).fill(Color(argb: style.RENTAL)))
                .padding(1.5).background(RoundedRectangle(cornerRadius: 5).fill(.white))
        default: // toilets
            WCTag(level: label.toilets ?? .unknown, small: false)
        }
    }
}

/// "WC", green when the toilets are at slope level: no stairs in ski boots.
struct WCTag: View {
    let level: ToiletLevel
    let small: Bool
    var body: some View {
        Text("WC").font(.system(size: small ? 8 : 10, weight: .heavy)).foregroundStyle(.white)
            .padding(.horizontal, small ? 3 : 4).padding(.vertical, small ? 1 : 2)
            .background(RoundedRectangle(cornerRadius: 3).fill(Color(argb: level == .slopeLevel ? PisteMapStyle.shared.WC_SLOPE_LEVEL : PisteMapStyle.shared.WC)))
            .padding(1).background(RoundedRectangle(cornerRadius: 4).fill(.white))
    }
}

extension View {
    /// White outline around text, as printed maps do over the relief.
    func haloed() -> some View {
        shadow(color: .white, radius: 0, x: 1, y: 1).shadow(color: .white, radius: 0, x: -1, y: -1)
            .shadow(color: .white, radius: 0, x: 1, y: -1).shadow(color: .white, radius: 0, x: -1, y: 1)
    }
}

enum MapZoom {
    /// Web Mercator zoom of a visible region `width` points wide, to match the shared label rules.
    static func of(_ region: MKCoordinateRegion, width: CGFloat) -> Double {
        guard region.span.longitudeDelta > 0, width > 0 else { return 14 }
        return log2(360 * Double(width) / 256 / region.span.longitudeDelta)
    }
}

struct StatTile: View {
    let title: String
    let value: String
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value).font(.title3.monospacedDigit().weight(.semibold))
            Text(title).font(.caption).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct StatsGrid: View {
    @Environment(AppModel.self) private var model
    let stats: SkiDayStats

    var body: some View {
        let rows: [[(DayStat, String)]] = [
            [(.downhill, Format.distance(stats.downhillDistance)), (.vertical, Format.distance(stats.verticalDescent)), (.topSpeed, Format.speed(stats.topSpeed))],
            [(.runs, "\(stats.runs)"), (.lifts, "\(stats.liftRides)"), (.typicalSpeed, Format.speed(stats.averageSpeed))],
            [(.skiing, Format.duration(stats.skiingTime)), (.breaks, Format.duration(stats.breakTime)), (.maxAltitude, Format.altitude(stats.maxAltitude?.doubleValue))],
        ]
        Grid(alignment: .leading, horizontalSpacing: 16, verticalSpacing: 12) {
            ForEach(rows.indices, id: \.self) { r in
                GridRow {
                    ForEach(rows[r].indices, id: \.self) { c in
                        StatTile(title: LogbookWords.shared.stat(s: rows[r][c].0, sp: model.speech), value: rows[r][c].1)
                    }
                }
            }
        }
    }
}

/// The itinerary as people read it: ride, ski down, ride, ski down. Lifts, slopes and walks look different;
/// with `focus` the lines can be tapped to show that part on the map, with `away` swiped left: that lift or slope isn't there.
struct RouteStepsView: View {
    @Environment(AppModel.self) private var model
    let route: Route
    var focus: Binding<Int?>? = nil
    var away: ((ItineraryLeg) -> Void)? = nil
    /// Closed for now, though the route goes that way (a preview that ignores closures).
    var closedNow: ((ItineraryLeg) -> Bool)? = nil

    var body: some View { trackedBody.tracked("RouteStepsView") }

    @ViewBuilder private var trackedBody: some View {
        let legs = Itinerary.shared.legs(route: route, ways: model.map?.ways ?? [:], sp: model.speech)
        ForEach(Array(legs.enumerated()), id: \.offset) { i, leg in
            let selected = focus?.wrappedValue == i
            if let focus {
                Button { Analytics.tap("route_leg", ["leg": i, "open": !selected]); withAnimation { focus.wrappedValue = selected ? nil : i } } label: { LegRow(leg: leg, selected: selected, closedNow: closedNow?(leg) ?? false) }
                    .buttonStyle(.plain)
                    .listRowBackground(selected ? Color.brandPick : Color.brandCard)
                    .accessibilityHint(selected ? texts.showsTheWholeRoute : texts.showsThisPartOnThe)
                    .accessibilityIdentifier(leg.kind == .walk ? "stepWalk" : "step")
                    .swipeActions(edge: .trailing) {
                        if let away, leg.kind != .walk { Button(model.speech.texts.notHere) { Analytics.tap("not_here", ["from": "route"]); away(leg) }.tint(.red) }
                    }
            } else {
                LegRow(leg: leg, selected: false)
            }
        }
    }
}

struct LegRow: View {
    let leg: ItineraryLeg
    let selected: Bool
    var closedNow = false

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            LegIcon(leg: leg)
            VStack(alignment: .leading, spacing: 2) {
                if leg.kind == .walk {
                    Text("\(leg.title) \(Format.distance(leg.distance))").font(.subheadline).foregroundStyle(.secondary)
                } else {
                    Text(leg.title).font(.body.weight(.semibold)).foregroundStyle(Color.brandInk)
                        .dynamicTypeSize(...DynamicTypeSize.accessibility4) // bigger, an iPhone SE splits "Tappenalmbah-n"
                    Text(leg.rideLine(sp: AppModel.shared.speech) ?? (leg.kind == .ride ? texts.ride + " · \(Format.duration(leg.duration))"
                         : "\(Format.distance(leg.distance)) · \(Format.duration(leg.duration))"))
                        .font(.caption).foregroundStyle(.secondary)
                    if closedNow { Text(texts.previewClosedNowLabel).font(.caption.weight(.bold)).foregroundStyle(.orange) }
                }
            }
            Spacer(minLength: 0)
            if selected { Image(systemName: "scope").foregroundStyle(Color.brandLink) }
        }
        .padding(.vertical, leg.kind == .walk ? 0 : 3)
        .contentShape(Rectangle())
    }
}

/// Lifts: dark tile with the lift's symbol. Slopes: a disc in the slope's colour. Walks: small and grey.
struct LegIcon: View {
    let leg: ItineraryLeg
    var body: some View {
        switch leg.kind {
        case .ride:
            LiftTile(kind: .of(leg.liftType))
        case .ski:
            Image(systemName: "figure.skiing.downhill").font(.system(size: 15, weight: .semibold)).foregroundStyle(.white)
                .frame(width: 32, height: 32)
                .background(Circle().fill(Color(argb: PisteMapStyle.shared.pisteColor(d: leg.difficulty))))
                .overlay(Circle().stroke(.white, lineWidth: 1.5))
        default:
            Image(systemName: "figure.walk").font(.system(size: 13)).foregroundStyle(.secondary).frame(width: 32, height: 22)
        }
    }
}

/// The route on the map: lifts as a dark cable with a white line along it, slopes in their colours, walks thin grey,
/// all on a teal band so the way stands out from the piste map. A focused leg stays bright, the rest dims.
struct RouteOverlay: MapContent {
    let route: Route
    let ways: [String: MapWay]
    let focus: Int?

    var body: some MapContent {
        let legs = Itinerary.shared.legs(route: route, ways: ways)
        let segs = Array(Itinerary.shared.segments(route: route, ways: ways, legs: legs).enumerated())
        ForEach(segs, id: \.offset) { _, seg in
            RouteSegmentLine(seg: seg, dim: focus != nil && focus != Int(seg.leg))
        }
        ForEach(segs.filter { $0.element.kind == .ride }, id: \.offset) { _, seg in
            let dim = focus != nil && focus != Int(seg.leg)
            if let a = seg.points.first { Annotation("", coordinate: a.cl) { LiftStation().opacity(dim ? 0.4 : 1) } }
            if let b = seg.points.last { Annotation("", coordinate: b.cl) { LiftStation().opacity(dim ? 0.4 : 1) } }
        }
    }
}

struct RouteSegmentLine: MapContent {
    let seg: RouteSegment
    let dim: Bool
    var body: some MapContent {
        let line = seg.points.map(\.cl)
        let o = dim ? 0.35 : 1.0
        let round = { (w: Double) in StrokeStyle(lineWidth: w, lineCap: .round, lineJoin: .round) }
        MapPolyline(coordinates: line).stroke(Color.brandTeal.opacity(dim ? 0.2 : 0.9), style: round(seg.kind == .walk ? 9 : 15))
        switch seg.kind {
        case .ride:
            MapPolyline(coordinates: line).stroke(Color(argb: PisteMapStyle.shared.LIFT).opacity(o), lineWidth: 5)
            MapPolyline(coordinates: line).stroke(.white.opacity(o), style: round(1.5))
        case .ski:
            MapPolyline(coordinates: line).stroke(.white.opacity(o), style: round(10))
            MapPolyline(coordinates: line).stroke(Color(argb: PisteMapStyle.shared.pisteColor(d: seg.difficulty)).opacity(o), style: round(6))
        default:
            MapPolyline(coordinates: line).stroke(Color.gray.opacity(o), style: round(3))
        }
    }
}

struct LiftStation: View {
    var body: some View {
        Circle().fill(.white).frame(width: 10, height: 10)
            .overlay(Circle().stroke(Color(argb: PisteMapStyle.shared.LIFT), lineWidth: 3))
    }
}
