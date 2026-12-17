import XCTest
@testable import PistioCore

final class ImportTests: XCTestCase {
    func fixture(_ name: String) throws -> Data {
        let url = try XCTUnwrap(Bundle.module.url(forResource: name, withExtension: nil, subdirectory: "Fixtures"))
        return try Data(contentsOf: url)
    }

    func testSkizDeflatedArchive() throws {
        let r = try SkizParser.parse(fixture("sample.skiz"))
        XCTAssertEqual(r.name, "Poiana test day")
        XCTAssertEqual(r.points.count, 2040)
        XCTAssertEqual(r.points.first?.coordinate.latitude ?? 0, 45.59, accuracy: 1e-6)
        XCTAssertEqual(r.points.first?.altitude, 1000)
    }

    func testSegmentationAndStats() throws {
        let r = try SkizParser.parse(fixture("sample.skiz"))
        let day = SkiDay(source: .skiz, points: r.points)
        XCTAssertEqual(day.stats.liftRides, 2)
        XCTAssertEqual(day.stats.runs, 2)
        XCTAssertEqual(day.stats.verticalDescent, 600, accuracy: 60)
        XCTAssertEqual(day.stats.topSpeed, 6.7, accuracy: 0.5)
        XCTAssertGreaterThan(day.stats.breakTime, 100)
        XCTAssertEqual(day.segments.first?.kind, .lift)
    }

    func testGPXParsingWithNamespacesAndMissingTimes() throws {
        let gpx = """
        <?xml version="1.0" encoding="UTF-8"?>
        <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
          <trk><name>Morning</name><trkseg>
            <trkpt lat="45.1" lon="25.1"><ele>1500</ele><time>2024-02-01T09:00:01Z</time></trkpt>
            <trkpt lat="45.2" lon="25.2"><ele>1490</ele></trkpt>
            <trkpt lat="45.3" lon="25.3"><ele>1480.5</ele><time>2024-02-01T09:00:00.500Z</time></trkpt>
          </trkseg></trk>
        </gpx>
        """
        let r = try GPXParser.parse(Data(gpx.utf8))
        XCTAssertEqual(r.name, "Morning")
        XCTAssertEqual(r.points.count, 2) // untimed point dropped
        XCTAssertEqual(r.points.first?.altitude, 1480.5) // sorted by time
    }

    func testBulkImportSplitsDaysAndSkipsDuplicates() throws {
        var lines: [String] = []
        let base = 1_700_000_000.0
        for day in 0..<2 {
            for i in 0..<100 {
                let t = base + Double(day) * 86_400 + Double(i)
                lines.append("<trkpt lat=\"\(45 + Double(i) * 0.0001)\" lon=\"25\"><time>\(iso(t))</time></trkpt>")
            }
        }
        let gpx = "<gpx><trk><trkseg>\(lines.joined())</trkseg></trk></gpx>"
        let importer = TrackImporter()
        let first = importer.importFiles([("two-days.gpx", Data(gpx.utf8)), ("copy.GPX", Data(gpx.utf8))],
                                         existingFingerprints: [])
        XCTAssertEqual(first[0].status, .imported(days: 2))
        XCTAssertEqual(first[1].status, .duplicate)

        let again = importer.importFiles([("two-days.gpx", Data(gpx.utf8))],
                                         existingFingerprints: Set(first[0].days.map(\.fingerprint)))
        XCTAssertEqual(again[0].status, .duplicate)

        let bad = importer.importFiles([("notes.txt", Data("hello".utf8))], existingFingerprints: [])
        if case .failed = bad[0].status {} else { XCTFail("expected failure") }
    }

    func testCSVHeaderAndMillisecondsAndSwappedColumns() {
        let csv = """
        timestamp,latitude,longitude,altitude
        1700000000000,45.5,25.5,1200
        1700000001000,45.6,25.6,1190
        """
        let pts = SkizParser.parseNodesCSV(csv)
        XCTAssertEqual(pts.count, 2)
        XCTAssertEqual(pts[0].coordinate.latitude, 45.5)
        XCTAssertEqual(pts[0].time.timeIntervalSince1970, 1_700_000_000)
    }

    private func iso(_ t: Double) -> String {
        let f = ISO8601DateFormatter()
        return f.string(from: Date(timeIntervalSince1970: t))
    }
}
