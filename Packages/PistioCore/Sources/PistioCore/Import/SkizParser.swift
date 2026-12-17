import Foundation

/// Reads Ski Tracks `.skiz` files.
///
/// A `.skiz` file is a ZIP archive. The GPS track lives in `Nodes.csv`, one fix per line.
/// The column layout below is the commonly observed one, **not** a published spec:
///
///     timestamp, longitude, latitude, altitude, course, speed, hAccuracy, vAccuracy
///
/// where `timestamp` is Unix seconds. Because the format is undocumented, the parser is
/// defensive: it honours a header row if present, accepts millisecond timestamps, and swaps
/// latitude/longitude when the values only make sense the other way round. Validate against
/// real backups (see the build brief) and extend `columnLayout(for:)` as needed.
public enum SkizParser {
    public struct Result: Sendable {
        public var name: String?
        public var points: [TrackPoint]
    }

    public static func parse(_ data: Data) throws -> Result {
        let zip: ZipArchive
        do { zip = try ZipArchive(data: data) } catch { throw ImportError.unreadable("not a valid .skiz archive") }

        var name: String?
        if let trackEntry = zip.entry(named: "Track.xml"), let xml = try? zip.extract(trackEntry) {
            name = trackName(fromTrackXML: xml)
        }

        // Some exporters embed a GPX instead of / in addition to Nodes.csv.
        if let nodes = zip.entry(named: "Nodes.csv") {
            let csv = try zip.extract(nodes)
            let points = parseNodesCSV(String(decoding: csv, as: UTF8.self))
            if !points.isEmpty { return Result(name: name, points: points) }
        }
        if let gpxEntry = zip.entries.first(where: { $0.path.lowercased().hasSuffix(".gpx") }) {
            let gpx = try GPXParser.parse(zip.extract(gpxEntry))
            return Result(name: name ?? gpx.name, points: gpx.points)
        }
        throw ImportError.noTimestampedPoints
    }

    struct Layout { var time = 0, lon = 1, lat = 2, alt = 3, speed: Int? = 5, hAcc: Int? = 6 }

    static func columnLayout(header: [String]) -> Layout? {
        let h = header.map { $0.lowercased().trimmingCharacters(in: .whitespaces) }
        func idx(_ names: String...) -> Int? { h.firstIndex { names.contains($0) } }
        guard let t = idx("time", "timestamp", "date"),
              let lat = idx("lat", "latitude"),
              let lon = idx("lon", "lng", "longitude") else { return nil }
        return Layout(time: t, lon: lon, lat: lat, alt: idx("alt", "altitude", "elevation") ?? -1,
                      speed: idx("speed"), hAcc: idx("hacc", "horizontalaccuracy", "haccuracy"))
    }

    static func parseNodesCSV(_ text: String) -> [TrackPoint] {
        var lines = text.split(whereSeparator: \.isNewline).map(String.init)
        guard !lines.isEmpty else { return [] }
        var layout = Layout()
        let firstFields = lines[0].split(separator: ",").map(String.init)
        if Double(firstFields.first?.trimmingCharacters(in: .whitespaces) ?? "") == nil {
            if let l = columnLayout(header: firstFields) { layout = l }
            lines.removeFirst()
        }

        var points: [TrackPoint] = []
        points.reserveCapacity(lines.count)
        for line in lines {
            let f = line.split(separator: ",", omittingEmptySubsequences: false)
                .map { Double($0.trimmingCharacters(in: .whitespaces)) }
            func v(_ i: Int?) -> Double? { guard let i, i >= 0, i < f.count else { return nil }; return f[i] }
            guard var t = v(layout.time), var lat = v(layout.lat), var lon = v(layout.lon) else { continue }
            if t > 100_000_000_000 { t /= 1000 } // milliseconds
            if abs(lat) > 90, abs(lon) <= 90 { swap(&lat, &lon) }
            let coord = Coordinate(latitude: lat, longitude: lon)
            guard coord.isValid else { continue }
            let speed = v(layout.speed).flatMap { $0 >= 0 ? $0 : nil }
            let acc = v(layout.hAcc).flatMap { $0 >= 0 ? $0 : nil }
            points.append(TrackPoint(time: Date(timeIntervalSince1970: t), coordinate: coord,
                                     altitude: v(layout.alt), horizontalAccuracy: acc, speed: speed))
        }
        return points.sorted { $0.time < $1.time }
    }

    static func trackName(fromTrackXML data: Data) -> String? {
        let s = String(decoding: data, as: UTF8.self)
        // <track name="Day 3" ...> — avoid a full XML parse for one attribute.
        guard let r = s.range(of: #"name\s*=\s*"([^"]*)""#, options: .regularExpression) else { return nil }
        let match = s[r]
        guard let q1 = match.firstIndex(of: "\""), let q2 = match.lastIndex(of: "\""), q1 < q2 else { return nil }
        let name = String(match[match.index(after: q1)..<q2])
        return name.isEmpty ? nil : name
    }
}
