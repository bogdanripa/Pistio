import Foundation
import Shared

/// What the skier says about the map: reports, corrections, missing places, nicknames.
extension AppModel {
    func syncReports() async {
        guard let map = resorts.current else { return }
        await contributions.syncReports(map: map, currentUser: { self.userId }, server: server, foreground: friends.foreground)
    }

    /// "The toilets here are at slope level / up or down stairs / there are none" (nil level: none).
    func reportToilets(at poi: PointOfInterest, level: ToiletLevel?) {
        guard let map else { return }
        contributions.submit(Contribution.companion.toilets(poi: poi, level: level, resortId: map.id, authorId: userId, now: Date().epoch))
    }

    /// A quick report or correction about `way` ("closed", "long queue", "it's called …").
    func submit(_ kind: ContributionKind, way: MapWay?, value: String) {
        guard let map else { return }
        let p = recorder.lastPoint
        let coord = p?.coordinate ?? way?.geometry.first ?? map.boundingBox?.center ?? Coordinate(latitude: 0, longitude: 0)
        contributions.submit(Contribution.companion.create(
            kind: kind, resortId: map.id, wayId: way?.id, coordinate: coord, value: value,
            authorId: userId, now: Date().epoch, reporterAccuracy: p?.horizontalAccuracy, poiId: nil))
    }

    /// "Closed for good?" about `way`, from anywhere. It goes to the server at once if it can, else with the next round.
    func closedForGood(_ way: MapWay, _ answer: ClosedAnswer) {
        guard let map else { return }
        // One I added myself is only on my map: it goes by taking it back, and nobody else has it to vote on.
        if let mine = MapFixes.shared.added(way: way, all: contributions.items(for: map.id)) {
            if answer == .closed { undoFix(mine) }
            return
        }
        contributions.closedForGood(way, answer, on: map, by: userId)
        Diag.log("report", "closed_for_good", ["answer": answer.name, "way": way.id])
        Task { await syncReports() }
    }

    /// `way` doesn't start at `spot` (the end of `from`): my routes don't send me onto it there, and the team hears.
    func notHere(_ way: MapWay, at spot: Coordinate, from: MapWay) {
        guard let map else { return }
        contributions.submit(MapFixes.shared.notHere(way: way, spot: spot, from: from, resortId: map.id, user: userId, now: Date().epoch))
        Diag.log("map_fix", "not_here", ["way": way.id, "from": from.id])
    }

    /// The same about a line of the route's steps: the way there is planned again without it.
    func notHere(_ leg: ItineraryLeg, on route: Route) {
        guard let map, let c = MapFixes.shared.notHere(leg: leg, route: route, map: map, user: userId, now: Date().epoch) else { return }
        contributions.submit(c)
        Diag.log("map_fix", "not_here", ["way": c.wayId, "from": "route"])
    }

    /// A slope or lift the map doesn't have. `start` nil: they aren't there and said where in words.
    func addMissing(_ m: MissingWay, start: Coordinate?) {
        guard let map, let at = start ?? map.boundingBox?.center else { return }
        contributions.submit(MapFixes.shared.missing(m: m, start: at, resortId: map.id, user: userId, now: Date().epoch))
        Diag.log("map_fix", "missing", ["lift": m.lift, "placed": m.placed, "named": !m.label.isEmpty])
    }

    /// A restaurant, bar or toilets the map doesn't have, right where I'm standing.
    func addPlace(_ m: MissingPlace, at spot: Coordinate) {
        guard let map else { return }
        contributions.submit(MapPlaces.shared.missing(m: m, at: spot, resortId: map.id, user: userId, now: Date().epoch))
        Diag.log("map_fix", "place", ["kind": m.kind.name, "named": !m.name.isEmpty, "toilets": m.toilets?.name])
    }

    /// Undo of [notHere], [addMissing] or [addPlace]. `replan`: said next to a route, which may go that way again.
    func undoFix(_ c: Contribution, replan: Bool = false) {
        if replan { navigator.replanOnNextMap() }
        contributions.remove(c)
        problems.takeBack(c)
        Diag.log("map_fix", "undo", ["kind": c.kind.name, "way": c.wayId])
    }

    /// One-tap live report ("crowded", "accident", …) where I am, about `way` (the lift or slope I'm on, or the one
    /// picked instead; nil: just the spot).
    /// Never silent: `problem` says why nothing was sent (no ski area or position yet, or already reported).
    func report(_ kind: ContributionKind, way: MapWay?) -> (sent: Bool, way: MapWay?, problem: String?) {
        let sp = speech
        guard let map else {
            Diag.log("report", "no_area", ["kind": kind.name], level: "warn")
            return (false, nil, sp.texts.reportsWorkOnceYoureAt)
        }
        guard let p = recorder.lastPoint else {
            Diag.log("report", "no_position", ["kind": kind.name], level: "warn")
            return (false, nil, sp.texts.waitingForYourPositionTry)
        }
        guard canReport else {
            Diag.log("report", "not_on_site", ["kind": kind.name], level: "warn")
            return (false, nil, sp.texts.youCanReportOnceYoure)
        }
        // The same report twice in ten minutes is a double tap, not news.
        if LiveReports.shared.mine(contributions: contributions.all, user: userId, resortId: map.id, wayId: way?.id, kind: kind, now: Date().epoch) != nil {
            Diag.log("report", "duplicate", ["kind": kind.name, "way": way?.id])
            return (false, way, sp.texts.alreadyReportedThanks)
        }
        contributions.submit(Contribution.companion.create(
            kind: kind, resortId: map.id, wayId: way?.id, coordinate: p.coordinate, value: "",
            authorId: userId, now: Date().epoch, reporterAccuracy: p.horizontalAccuracy, poiId: nil))
        Diag.log("report", "saved", ["kind": kind.name, "way": way?.id])
        return (true, way, nil)
    }

    /// Saves a nickname for `way` (or the lift/slope I'm on) and says what was understood.
    func teach(phrase: String, way: MapWay?, scope: AliasScope, groupId: String?) -> String {
        let target = way ?? recorder.lastPoint.flatMap { p in map?.nearestWay(to: p.coordinate, maxDistance: 40) }
        if let target, let map {
            social.addAlias(resortId: map.id, wayId: target.id, phrase: phrase, scope: scope, groupId: groupId,
                            meId: userId, meName: settings.displayName)
        }
        return VoiceCommands.shared.taught(phrase: phrase, way: target, scope: scope, speech: speech)
    }
}
