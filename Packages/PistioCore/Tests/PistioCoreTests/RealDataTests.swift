import XCTest
@testable import PistioCore

/// Smoke test against a real Overpass extract. Skipped unless PISTIO_OSM_JSON points at one,
/// e.g. `PISTIO_OSM_JSON=/path/poiana.json swift test --filter RealDataTests`.
final class RealDataTests: XCTestCase {
    func testRealResortExtract() throws {
        guard let path = ProcessInfo.processInfo.environment["PISTIO_OSM_JSON"] else {
            throw XCTSkip("Set PISTIO_OSM_JSON to an Overpass JSON extract")
        }
        let map = try OSMImporter.build(id: "real", name: "Real", overpassJSON: Data(contentsOf: URL(fileURLWithPath: path)))
        let router = Router(map: map)
        let lifts = map.catalog.filter(\.isLift)
        let pistes = map.catalog.filter { !$0.isLift }
        let connectors = map.ways.values.filter { $0.provenance == .inferred }.count
        print("nodes \(map.nodes.count) edges \(map.edges.count) lifts \(lifts.count) pistes \(pistes.count)"
              + " inferred connectors \(connectors) named \(Int(map.namedCoverage * 100))% POIs \(map.pointsOfInterest.count)")
        XCTAssertFalse(lifts.isEmpty)

        // From the bottom of every lift, how many lift bottoms can an intermediate reach?
        var reachable = 0
        for lift in lifts {
            let tree = router.tree(from: lift.geometry.first!, profile: .advanced)
            let n = lifts.filter { other in
                let node = map.nearestNode(to: other.geometry.first!)!.node
                return tree.reachable(node)
            }.count
            reachable += n
            print("  from \(lift.displayName): \(n)/\(lifts.count) lift bottoms reachable")
        }
        let top = lifts.first { $0.name == "Kanzel" } ?? lifts[0]
        let dest = lifts.first { $0.name == "Capra Neagră" } ?? lifts[1]
        if let r = router.route(from: top.geometry.last!, toNode: map.nearestNode(to: dest.geometry.first!)!.node, profile: .advanced) {
            print("  top of \(top.displayName) → bottom of \(dest.displayName): \(r.summary) (\(Int(r.duration / 60)) min)")
        } else { print("  no route top of \(top.displayName) → \(dest.displayName)") }
        XCTAssertGreaterThan(reachable, lifts.count)
    }
}
