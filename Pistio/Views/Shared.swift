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
    @ViewBuilder var trailing: Trailing
    @ViewBuilder var content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 2) {
                    if let eyebrow { Text(eyebrow.uppercased()).font(.body(13, .bold)).tracking(1.5).foregroundStyle(Color.brandTeal) }
                    Text(title.uppercased()).font(.display(40)).foregroundStyle(.white)
                }
                Spacer()
                trailing
            }
            content
        }
        .padding(.horizontal, 20).padding(.top, 12).padding(.bottom, 20)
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
            Text(value).font(.display(28)).foregroundStyle(color).lineLimit(1).minimumScaleFactor(0.6)
            Text(label.uppercased()).font(.body(11, .bold)).tracking(0.8).foregroundStyle(labelColor)
        }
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
        m >= 1000 ? String(format: "%.1f km", m / 1000) : "\(Int(m.rounded())) m"
    }
    static func speed(_ mps: Double) -> String { String(format: "%.0f km/h", mps * 3.6) }
    static func altitude(_ m: Double?) -> String { m.map { "\(Int($0.rounded())) m" } ?? "–" }
    static func duration(_ s: TimeInterval) -> String {
        guard s.isFinite else { return "–" }
        let mins = Int((s / 60).rounded())
        return mins >= 60 ? "\(mins / 60) h \(mins % 60) min" : "\(max(mins, 1)) min"
    }
    static func day(_ d: Date) -> String { d.formatted(date: .abbreviated, time: .omitted) }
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
        default: return difficulty?.color ?? .purple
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
    var label: String {
        switch self { case .skiing: return "Skiing"; case .lift: return "On a lift"; default: return "Stopped" }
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

    /// ARGB from the shared piste-map palette.
    init(argb: Int64) {
        let v = UInt32(truncatingIfNeeded: argb)
        self.init(.sRGB, red: Double((v >> 16) & 0xFF) / 255, green: Double((v >> 8) & 0xFF) / 255,
                  blue: Double(v & 0xFF) / 255, opacity: Double((v >> 24) & 0xFF) / 255)
    }
}

/// Slopes and lifts drawn like a printed piste map ([PisteMapStyle]): bold runs with a white edge in
/// the European colours, thin black lifts. [zoom] sets the line widths.
struct ResortOverlay: MapContent {
    let map: ResortMap
    var zoom: Double = 14

    private var style: PisteMapStyle { PisteMapStyle.shared }
    private var pistes: [MapWay] {
        map.catalog.filter { $0.type == .piste }.sorted { style.drawOrder(d: $0.difficulty) < style.drawOrder(d: $1.difficulty) }
    }
    private var lifts: [MapWay] { map.catalog.filter(\.isLift) }

    var body: some MapContent {
        let pw = style.pisteWidth(zoom: zoom), lw = style.liftWidth(zoom: zoom), cw = style.casingWidth(zoom: zoom)
        let round = { (w: Double) in StrokeStyle(lineWidth: w, lineCap: .round, lineJoin: .round) }
        ForEach(pistes) { way in
            MapPolyline(coordinates: way.geometry.map(\.cl)).stroke(Color(argb: style.CASING), style: round(pw + 2 * cw))
        }
        ForEach(pistes) { way in
            MapPolyline(coordinates: way.geometry.map(\.cl)).stroke(Color(argb: style.pisteColor(d: way.difficulty)), style: round(pw))
        }
        ForEach(lifts) { way in
            MapPolyline(coordinates: way.geometry.map(\.cl)).stroke(Color(argb: style.CASING), style: round(lw + 2 * cw))
            MapPolyline(coordinates: way.geometry.map(\.cl)).stroke(Color(argb: style.LIFT), lineWidth: lw)
        }
    }
}

/// Run numbers, lift names, station blocks, area names, huts and WCs, already decluttered for the zoom.
struct PisteLabels: MapContent {
    let labels: [MapLabel]
    var onPoi: (String) -> Void = { _ in }
    /// Run numbers and lift names sit on their line and catch the tap: open that slope or lift.
    var onWay: (String) -> Void = { _ in }

    var body: some MapContent {
        ForEach(labels) { l in
            Annotation("", coordinate: l.at.cl, anchor: .center) {
                PisteLabelView(label: l)
                    .offset(y: PisteMapStyle.shared.offsetY(symbol: l.symbol))
                    .onTapGesture { if let id = l.poiId { onPoi(id) } else if let id = l.wayId { onWay(id) } }
            }
            .annotationTitles(.hidden)
        }
    }
}

struct PisteLabelView: View {
    let label: MapLabel
    private var style: PisteMapStyle { PisteMapStyle.shared }

    var body: some View {
        switch label.symbol {
        case .station:
            Rectangle().fill(Color(argb: style.LIFT)).frame(width: 7, height: 7)
                .padding(1.5).background(Color.white)
        case .pisteNumber:
            Text(label.text)
                .font(.system(size: label.text.count > 2 ? 10 : 12, weight: .bold))
                .foregroundStyle(.white)
                .frame(width: 20, height: 20)
                .background(Circle().fill(Color(argb: style.pisteColor(d: label.difficulty))))
                .padding(1.5).background(Circle().fill(.white))
        case .pisteName:
            Text(label.text).font(.system(size: 11, weight: .bold).italic())
                .foregroundStyle(Color(argb: style.pisteColor(d: label.difficulty))).haloed()
        case .lift:
            Text(label.text).font(.system(size: 11, weight: .bold))
                .foregroundStyle(Color(argb: style.LIFT)).haloed()
                .offset(y: -8)
                .rotationEffect(.degrees(label.angle))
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
                if let level = label.toilets { WCTag(level: level, small: true).offset(x: 14, y: -10) }
            }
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
    let stats: SkiDayStats
    var body: some View {
        Grid(alignment: .leading, horizontalSpacing: 16, verticalSpacing: 12) {
            GridRow {
                StatTile(title: "Downhill", value: Format.distance(stats.downhillDistance))
                StatTile(title: "Vertical", value: Format.distance(stats.verticalDescent))
                StatTile(title: "Top speed", value: Format.speed(stats.topSpeed))
            }
            GridRow {
                StatTile(title: "Runs", value: "\(stats.runs)")
                StatTile(title: "Lifts", value: "\(stats.liftRides)")
                StatTile(title: "Avg speed", value: Format.speed(stats.averageSpeed))
            }
            GridRow {
                StatTile(title: "Skiing", value: Format.duration(stats.skiingTime))
                StatTile(title: "Breaks", value: Format.duration(stats.breakTime))
                StatTile(title: "Max altitude", value: Format.altitude(stats.maxAltitude?.doubleValue))
            }
        }
    }
}

/// Ordered slope/lift instructions.
struct RouteStepsView: View {
    @Environment(AppModel.self) private var model
    let route: Route
    /// Tapping a line: by default it closes the route and shows that slope or lift on the map.
    var onTap: ((MapWay) -> Void)? = nil

    var body: some View {
        let sp = model.speech
        // Pieces of the same slope merged and tiny links folded in: the plan you'd tell a friend.
        let legs = route.legs(map: model.map, minLink: 80)
        ForEach(Array(legs.enumerated()), id: \.offset) { _, leg in
            let way = model.map?.ways[leg.wayId]
            Button {
                if let way { (onTap ?? { model.selectedWay = $0 })(way) }
            } label: {
                HStack(spacing: 12) {
                    LegBadge(leg: leg)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(leg.instruction(s: sp)).font(.body(16, leg.type == .connector ? .medium : .bold)).foregroundStyle(Color.brandInk)
                        Text("\(Format.distance(leg.distance)) · \(Format.duration(leg.duration))")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer()
                    if way != nil { Image(systemName: "map").font(.footnote).foregroundStyle(.tertiary) }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
    }
}

/// Lifts and slopes look different at a glance: a dark cable-car tile for lifts, a disc in the
/// slope's colour for runs, a small grey walker for links.
struct LegBadge: View {
    let leg: RouteLeg
    var body: some View {
        switch leg.type {
        case .lift:
            Image(systemName: "cablecar.fill").font(.system(size: 15, weight: .bold)).foregroundStyle(.white)
                .frame(width: 30, height: 30).background(RoundedRectangle(cornerRadius: 8).fill(Color.brandNight))
                .overlay(RoundedRectangle(cornerRadius: 8).stroke(.white.opacity(0.6), lineWidth: 1))
        case .piste:
            Image(systemName: "figure.skiing.downhill").font(.system(size: 14, weight: .bold)).foregroundStyle(.white)
                .frame(width: 30, height: 30)
                .background(Circle().fill(Color(argb: PisteMapStyle.shared.pisteColor(d: leg.difficulty))))
                .overlay(Circle().stroke(.white, lineWidth: 1.5))
        default:
            Image(systemName: "figure.walk").font(.system(size: 13, weight: .semibold)).foregroundStyle(.secondary)
                .frame(width: 30, height: 30).background(Circle().fill(.quaternary))
        }
    }
}
