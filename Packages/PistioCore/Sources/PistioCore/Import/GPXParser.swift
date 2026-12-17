import Foundation
#if canImport(FoundationXML)
import FoundationXML
#endif

public enum ImportError: Error, Equatable, CustomStringConvertible {
    case unreadable(String)
    case noTimestampedPoints
    case unsupportedFormat(String)

    public var description: String {
        switch self {
        case .unreadable(let why): return "File could not be read: \(why)"
        case .noTimestampedPoints: return "File contains no timestamped GPS points"
        case .unsupportedFormat(let ext): return "Unsupported file type: \(ext)"
        }
    }
}

/// Parses GPX 1.0/1.1 track points (`trkpt`) and, as a fallback, route points (`rtept`).
/// Points without a timestamp are dropped: Pistio needs time to reconstruct days and speeds.
public final class GPXParser: NSObject, XMLParserDelegate {
    private var points: [TrackPoint] = []
    private var name: String?
    private var current: (lat: Double, lon: Double)?
    private var currentEle: Double?
    private var currentTime: Date?
    private var text = ""
    private var inTrackName = false
    private var depthStack: [String] = []

    public struct Result: Sendable {
        public var name: String?
        public var points: [TrackPoint]
    }

    public static func parse(_ data: Data) throws -> Result {
        let delegate = GPXParser()
        let parser = XMLParser(data: data)
        parser.delegate = delegate
        guard parser.parse() else {
            throw ImportError.unreadable(parser.parserError?.localizedDescription ?? "invalid XML")
        }
        let sorted = delegate.points.sorted { $0.time < $1.time }
        guard !sorted.isEmpty else { throw ImportError.noTimestampedPoints }
        return Result(name: delegate.name, points: sorted)
    }

    public func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?,
                       qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
        let el = Self.local(elementName)
        depthStack.append(el)
        text = ""
        if el == "trkpt" || el == "rtept" {
            if let lat = attributeDict["lat"].flatMap(Double.init), let lon = attributeDict["lon"].flatMap(Double.init) {
                current = (lat, lon)
                currentEle = nil
                currentTime = nil
            }
        }
    }

    public func parser(_ parser: XMLParser, foundCharacters string: String) {
        text += string
    }

    public func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?,
                       qualifiedName qName: String?) {
        let el = Self.local(elementName)
        defer { _ = depthStack.popLast() }
        let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
        switch el {
        case "ele" where current != nil:
            currentEle = Double(value)
        case "time" where current != nil:
            currentTime = ISO8601.parse(value)
        case "name" where name == nil && depthStack.dropLast().last == "trk":
            name = value.isEmpty ? nil : value
        case "trkpt", "rtept":
            if let c = current, let t = currentTime {
                let coord = Coordinate(latitude: c.lat, longitude: c.lon)
                if coord.isValid {
                    points.append(TrackPoint(time: t, coordinate: coord, altitude: currentEle))
                }
            }
            current = nil
        default:
            break
        }
        text = ""
    }

    private static func local(_ name: String) -> String {
        name.split(separator: ":").last.map(String.init) ?? name
    }
}

enum ISO8601 {
    nonisolated(unsafe) private static let withFraction: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return f
    }()
    nonisolated(unsafe) private static let plain: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime]
        return f
    }()

    static func parse(_ s: String) -> Date? {
        if let d = plain.date(from: s) ?? withFraction.date(from: s) { return d }
        // Some exporters omit the timezone designator; GPX mandates UTC so assume it.
        if !s.hasSuffix("Z"), !s.contains("+") {
            return plain.date(from: s + "Z") ?? withFraction.date(from: s + "Z")
        }
        return nil
    }
}
