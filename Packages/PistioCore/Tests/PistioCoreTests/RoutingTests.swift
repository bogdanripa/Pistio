import XCTest
@testable import PistioCore

/// A tiny synthetic resort:
///
///   T1 (top of Fortini chairlift) ── red 53 ──► B1 (bottom of Fortini)
///   T1 ── black 7 ──► (ends 14 m short of B1: must be snapped)
///   T1 ── blue 12 ──► B2 (bottom of Ursul drag lift) ── Ursul ──► T2 ── blue 14 ──► B1
///   Restaurant "Cabana" next to T1.
enum SampleResort {
    static let json = """
    {"elements":[
      {"type":"node","id":1,"lat":45.000,"lon":25.000},
      {"type":"node","id":2,"lat":45.010,"lon":25.000},
      {"type":"node","id":3,"lat":45.005,"lon":25.002},
      {"type":"node","id":4,"lat":45.005,"lon":24.999},
      {"type":"node","id":5,"lat":45.0001,"lon":25.0001},
      {"type":"node","id":6,"lat":45.009,"lon":25.006},
      {"type":"node","id":7,"lat":45.004,"lon":25.009},
      {"type":"node","id":8,"lat":45.000,"lon":25.010},
      {"type":"node","id":9,"lat":45.006,"lon":25.010},
      {"type":"node","id":10,"lat":45.003,"lon":25.006},
      {"type":"node","id":11,"lat":45.0101,"lon":25.0001,"tags":{"amenity":"restaurant","name":"Cabana"}},
      {"type":"way","id":100,"nodes":[1,2],"tags":{"aerialway":"chair_lift","name":"Fortini"}},
      {"type":"way","id":101,"nodes":[2,3,1],"tags":{"piste:type":"downhill","piste:difficulty":"intermediate"}},
      {"type":"way","id":102,"nodes":[2,4,5],"tags":{"piste:type":"downhill","piste:difficulty":"advanced","ref":"7"}},
      {"type":"way","id":103,"nodes":[2,6,7,8],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"12"}},
      {"type":"way","id":104,"nodes":[8,9],"tags":{"aerialway":"drag_lift","name":"Ursul"}},
      {"type":"way","id":105,"nodes":[9,10,1],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"14"}},
      {"type":"way","id":106,"nodes":[2,6],"tags":{"aerialway":"pylon"}},
      {"type":"relation","id":900,"members":[{"type":"way","ref":101,"role":""}],
       "tags":{"route":"piste","piste:type":"downhill","ref":"53","name":"Lupului"}}
    ]}
    """

    static func map() throws -> ResortMap {
        try OSMImporter.build(id: "sample", name: "Sample", overpassJSON: Data(json.utf8))
    }
    static let top = Coordinate(latitude: 45.010, longitude: 25.000)
    static let bottom = Coordinate(latitude: 45.000, longitude: 25.000)
    static let ursulBottom = Coordinate(latitude: 45.000, longitude: 25.010)
}

final class RoutingTests: XCTestCase {
    var map: ResortMap!
    var router: Router!

    override func setUpWithError() throws {
        map = try SampleResort.map()
        router = Router(map: map)
    }

    func node(_ c: Coordinate) -> Int { map.nearestNode(to: c)!.node }

    func testCatalogAndRelationInheritance() {
        XCTAssertEqual(map.catalog.count, 6) // 4 pistes + 2 lifts; pylon ignored
        XCTAssertEqual(map.search("53").first?.displayName, "Red 53 Lupului")
        XCTAssertEqual(map.search("fortini").first?.isLift, true)
        XCTAssertEqual(Set(map.search("blue").compactMap(\.ref)), ["12", "14"])
        XCTAssertEqual(map.search("red 53").count, 1)
    }

    func testIntermediateTakesRedRun() throws {
        let r = try XCTUnwrap(router.route(from: SampleResort.top, toNode: node(SampleResort.bottom), profile: .intermediate))
        XCTAssertEqual(r.summary, "Red 53 Lupului")
    }

    func testBeginnerAvoidsRedAndBlack() throws {
        let r = try XCTUnwrap(router.route(from: SampleResort.top, toNode: node(SampleResort.bottom), profile: .beginner))
        XCTAssertEqual(r.summary, "Blue 12 → Drag lift Ursul → Blue 14")
    }

    func testBlackRunEndIsSnappedToLiftBottom() throws {
        // Black 7 stops 14 m short of the Fortini bottom station; the importer bridges the gap.
        let red = try XCTUnwrap(map.search("53").first)
        let blue = try XCTUnwrap(map.search("12").first)
        let cond = RoutingConditions(closedWays: [red.id, blue.id])
        let r = try XCTUnwrap(router.route(from: SampleResort.top, toNode: node(SampleResort.bottom),
                                           profile: .advanced, conditions: cond))
        XCTAssertEqual(r.summary, "Black 7")
        XCTAssertEqual(r.steps.count, 2) // black run + inferred connector
    }

    func testClosureReroutes() throws {
        let red = try XCTUnwrap(map.search("53").first)
        let cond = RoutingConditions(closedWays: [red.id])
        let r = try XCTUnwrap(router.route(from: SampleResort.top, toNode: node(SampleResort.bottom),
                                           profile: .intermediate, conditions: cond))
        XCTAssertFalse(r.summary.contains("53"))
    }

    func testLiftsClosedMakesTopUnreachable() {
        let cond = RoutingConditions(now: Date(), liftsCloseAt: Date().addingTimeInterval(-1))
        XCTAssertNil(router.route(from: SampleResort.bottom, toNode: node(SampleResort.top),
                                  profile: .advanced, conditions: cond))
        XCTAssertNotNil(router.route(from: SampleResort.bottom, toNode: node(SampleResort.top), profile: .advanced))
    }

    func testMeetUpPlanAndRecommendation() throws {
        let a = Participant(id: "a", displayName: "A", position: SampleResort.top, profile: .advanced)
        let b = Participant(id: "b", displayName: "B", position: SampleResort.ursulBottom, profile: .beginner)
        let planner = MeetUpPlanner(router: router)

        let plan = planner.plan([a, b], to: node(SampleResort.bottom), name: "Fortini bottom")
        XCTAssertEqual(plan.unreachable, [])
        XCTAssertEqual(Set(plan.routes.keys), ["a", "b"])
        XCTAssertEqual(plan.routes["b"]?.summary, "Drag lift Ursul → Blue 14")

        let options = planner.recommend([a, b])
        XCTAssertFalse(options.isEmpty)
        let best = try XCTUnwrap(options.first)
        XCTAssertLessThanOrEqual(best.latestArrival, plan.latestArrival + 60)
        XCTAssertTrue(options.allSatisfy { $0.unreachable.isEmpty })
    }

    func testRouteProgressDetectsDeviation() throws {
        let r = try XCTUnwrap(router.route(from: SampleResort.top, toNode: node(SampleResort.bottom), profile: .intermediate))
        var progress = RouteProgress(route: r)
        XCTAssertEqual(progress.update(position: Coordinate(latitude: 45.005, longitude: 25.002)), .onRoute)
        let off = Coordinate(latitude: 45.005, longitude: 25.012)
        _ = progress.update(position: off)
        _ = progress.update(position: off)
        XCTAssertEqual(progress.update(position: off), .offRoute)
        XCTAssertEqual(progress.update(position: SampleResort.bottom), .arrived)
    }

    func testVerifiedContributionsUpdateCatalogAndRouting() throws {
        let red = try XCTUnwrap(map.search("53").first)
        var rename = Contribution(kind: .name, resortID: "sample", wayID: red.id,
                                  coordinate: SampleResort.top, value: "Kanzel", authorID: "u1")
        XCTAssertEqual(ModerationPolicy().evaluate(rename), .pending)
        XCTAssertEqual(map.applying([rename]).ways[red.id]?.name, "Lupului") // unverified: no change
        rename.confirmations.formUnion(["u2", "u3"])
        XCTAssertEqual(ModerationPolicy().evaluate(rename), .verified)
        let updated = map.applying([rename])
        XCTAssertEqual(updated.ways[red.id]?.name, "Kanzel")
        XCTAssertEqual(updated.ways[red.id]?.provenance, .community)

        let fortini = try XCTUnwrap(map.search("fortini").first)
        let queue = Contribution(kind: .longQueue, resortID: "sample", wayID: fortini.id,
                                 coordinate: SampleResort.bottom, value: "15 min", authorID: "u1")
        var cond = RoutingConditions()
        cond.apply([queue])
        XCTAssertEqual(cond.queueDelay[fortini.id], 900)

        let stale = Contribution(kind: .closure, resortID: "sample", wayID: red.id, coordinate: SampleResort.top,
                                 value: "", authorID: "u1", createdAt: Date().addingTimeInterval(-5 * 3600))
        XCTAssertEqual(ModerationPolicy().evaluate(stale), .expired)
    }

    func testDifficultyParsing() {
        XCTAssertEqual(PisteDifficulty.parse("red"), .intermediate)
        XCTAssertEqual(PisteDifficulty.parse("Albastră"), .easy)
        XCTAssertEqual(PisteDifficulty.parse("advanced"), .advanced)
        XCTAssertNil(PisteDifficulty.parse("purple"))
    }
}
