import SwiftUI
import MapKit
import PistioCore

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

extension MapWay {
    var color: Color {
        switch kind {
        case .lift: return .gray
        case .connector: return .secondary
        case .piste(let d):
            switch d {
            case .novice: return .green
            case .easy: return .blue
            case .intermediate: return .red
            case .advanced, .expert: return .black
            case .freeride: return .orange
            case nil: return .purple
            }
        }
    }

    var symbol: String {
        switch kind {
        case .lift(let t):
            switch t {
            case .gondola, .cableCar, .mixedLift, .funicular: return "cablecar"
            case .chairLift: return "chair.lounge"
            default: return "arrow.up.forward"
            }
        case .piste: return "figure.skiing.downhill"
        case .connector: return "figure.walk"
        }
    }

    var kindLabel: String {
        switch kind {
        case .lift(let t): return t.displayName
        case .piste(let d): return d.map { "\($0.displayColorName) slope" } ?? "slope (difficulty unknown)"
        case .connector: return "connector"
        }
    }
}

extension ActivityKind {
    var label: String {
        switch self { case .skiing: return "Skiing"; case .lift: return "On a lift"; case .stopped: return "Stopped" }
    }
    var symbol: String {
        switch self { case .skiing: return "figure.skiing.downhill"; case .lift: return "cablecar"; case .stopped: return "pause.circle" }
    }
    var color: Color {
        switch self { case .skiing: return .blue; case .lift: return .orange; case .stopped: return .gray }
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
                StatTile(title: "Max altitude", value: Format.altitude(stats.maxAltitude))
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
                    Text(stepTitle(step)).font(.body)
                    Text("\(Format.distance(step.distance)) · \(Format.duration(step.duration))")
                        .font(.caption).foregroundStyle(.secondary)
                }
            }
        }
    }

    private func stepTitle(_ s: RouteStep) -> String {
        switch s.kind {
        case .lift: return "Take \(s.title)"
        case .piste: return "Ski \(s.title)"
        case .connector: return s.title
        }
    }
}
