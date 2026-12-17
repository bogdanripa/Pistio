import SwiftUI
import MapKit
import Shared

extension Color {
    // Pistio brand (docs/brand); the accent colour is brand blue too.
    static let brandBlue = Color(red: 0 / 255, green: 69 / 255, blue: 251 / 255)
    static let brandTeal = Color(red: 0 / 255, green: 216 / 255, blue: 204 / 255)
    static let brandNavy = Color(red: 5 / 255, green: 24 / 255, blue: 64 / 255)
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

/// Slopes and lifts drawn on a SwiftUI `Map`.
struct ResortOverlay: MapContent {
    let map: ResortMap

    var body: some MapContent {
        ForEach(map.catalog) { way in
            if way.isLift {
                MapPolyline(coordinates: way.geometry.map(\.cl))
                    .stroke(.gray, style: StrokeStyle(lineWidth: 2, dash: [6, 4]))
            } else {
                MapPolyline(coordinates: way.geometry.map(\.cl))
                    .stroke(way.color.opacity(0.8), lineWidth: 3)
            }
        }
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
    let route: Route
    var body: some View {
        ForEach(Array(route.steps.enumerated()), id: \.offset) { i, step in
            HStack(alignment: .top, spacing: 12) {
                Text("\(i + 1)").font(.caption.bold()).frame(width: 22, height: 22)
                    .background(Circle().fill(.quaternary))
                VStack(alignment: .leading, spacing: 2) {
                    Text(step.instruction).font(.body)
                    Text("\(Format.distance(step.distance)) · \(Format.duration(step.duration))")
                        .font(.caption).foregroundStyle(.secondary)
                }
            }
        }
    }
}
