import Foundation

/// A WGS84 coordinate. Kept independent of CoreLocation so the core builds and tests anywhere.
public struct Coordinate: Codable, Hashable, Sendable {
    public var latitude: Double
    public var longitude: Double

    public init(latitude: Double, longitude: Double) {
        self.latitude = latitude
        self.longitude = longitude
    }

    public var isValid: Bool {
        (-90...90).contains(latitude) && (-180...180).contains(longitude)
            && !(latitude == 0 && longitude == 0)
    }

    /// Great-circle distance in metres (haversine).
    public func distance(to other: Coordinate) -> Double {
        let r = 6_371_008.8
        let lat1 = latitude * .pi / 180, lat2 = other.latitude * .pi / 180
        let dLat = lat2 - lat1
        let dLon = (other.longitude - longitude) * .pi / 180
        let a = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }
}

/// One recorded GPS fix.
public struct TrackPoint: Codable, Hashable, Sendable {
    public var time: Date
    public var coordinate: Coordinate
    /// Metres above sea level, if known.
    public var altitude: Double?
    /// Horizontal accuracy in metres, if known.
    public var horizontalAccuracy: Double?
    /// Device-reported speed in m/s, if known.
    public var speed: Double?

    public init(time: Date, coordinate: Coordinate, altitude: Double? = nil,
                horizontalAccuracy: Double? = nil, speed: Double? = nil) {
        self.time = time
        self.coordinate = coordinate
        self.altitude = altitude
        self.horizontalAccuracy = horizontalAccuracy
        self.speed = speed
    }
}

public struct BoundingBox: Codable, Hashable, Sendable {
    public var minLatitude: Double
    public var minLongitude: Double
    public var maxLatitude: Double
    public var maxLongitude: Double

    public init(minLatitude: Double, minLongitude: Double, maxLatitude: Double, maxLongitude: Double) {
        self.minLatitude = minLatitude
        self.minLongitude = minLongitude
        self.maxLatitude = maxLatitude
        self.maxLongitude = maxLongitude
    }

    public func contains(_ c: Coordinate) -> Bool {
        (minLatitude...maxLatitude).contains(c.latitude) && (minLongitude...maxLongitude).contains(c.longitude)
    }

    public var center: Coordinate {
        Coordinate(latitude: (minLatitude + maxLatitude) / 2, longitude: (minLongitude + maxLongitude) / 2)
    }

    public static func enclosing(_ coords: [Coordinate]) -> BoundingBox? {
        guard let first = coords.first else { return nil }
        var box = BoundingBox(minLatitude: first.latitude, minLongitude: first.longitude,
                              maxLatitude: first.latitude, maxLongitude: first.longitude)
        for c in coords.dropFirst() {
            box.minLatitude = min(box.minLatitude, c.latitude)
            box.maxLatitude = max(box.maxLatitude, c.latitude)
            box.minLongitude = min(box.minLongitude, c.longitude)
            box.maxLongitude = max(box.maxLongitude, c.longitude)
        }
        return box
    }
}

extension Array where Element == Coordinate {
    /// Length of a polyline in metres.
    public var pathLength: Double {
        guard count > 1 else { return 0 }
        var total = 0.0
        for i in 1..<count { total += self[i - 1].distance(to: self[i]) }
        return total
    }
}
