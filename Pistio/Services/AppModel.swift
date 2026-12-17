import Foundation
import Observation
import CoreLocation
import PistioCore

/// App-wide state. Each service is itself @Observable so views can observe what they read.
@MainActor
@Observable
final class AppModel {
    enum Tab: Hashable { case today, meetUp, logbook, contribute }

    var selectedTab: Tab = .today

    let settings = AppSettings()
    let recorder = LocationRecorder()
    let logbook = LogbookStore()
    let resorts = ResortStore()
    let contributions = ContributionStore()
    let friends: LiveLocationService = DemoFriendsService()
    let importer: ImportCoordinator

    /// Route the user is currently following (from search or a meet-up).
    var activeRoute: Route?
    var activeRouteTitle: String?
    var routeState: RouteProgress.State = .onRoute
    private var progress: RouteProgress?

    init() {
        importer = ImportCoordinator(logbook: logbook)
        recorder.onLocation = { [weak self] point in self?.handle(point) }
        recorder.onFinishDay = { [weak self] day in self?.logbook.add([day]) }
        resorts.onChange = { [weak self] in self?.refreshMap() }
        contributions.onChange = { [weak self] in self?.refreshMap() }
    }

    func start() async {
        recorder.requestAuthorization()
        recorder.startMonitoring()
        logbook.load()
        contributions.load()
        await resorts.loadLastResort()
    }

    // MARK: Routing

    /// Routing conditions including fresh community reports for the current resort.
    var conditions: RoutingConditions {
        var c = RoutingConditions(now: Date(), liftsCloseAt: settings.liftsCloseToday)
        c.apply(contributions.items(for: resorts.current?.id))
        return c
    }

    /// The resort map with verified community corrections applied (rebuilt when either changes).
    private(set) var map: ResortMap?
    private(set) var router: Router?

    private func refreshMap() {
        guard let base = resorts.current else { map = nil; router = nil; return }
        let m = base.applying(contributions.items(for: base.id))
        map = m
        router = Router(map: m)
        friends.refresh(around: m)
    }

    func navigate(to way: MapWay) {
        guard let map, let router, let me = recorder.lastPoint?.coordinate else { return }
        // A lift is joined at its bottom station; a slope at its start.
        guard let target = way.geometry.first, let node = map.nearestNode(to: target)?.node else { return }
        follow(router.route(from: me, toNode: node, profile: settings.profile, conditions: conditions),
               title: way.displayName)
    }

    func follow(_ route: Route?, title: String) {
        activeRoute = route
        activeRouteTitle = route == nil ? nil : title
        progress = route.map { RouteProgress(route: $0) }
        routeState = .onRoute
    }

    private func handle(_ point: TrackPoint) {
        if settings.shareLiveLocation { friends.publish(point, activity: recorder.currentActivity) }
        guard var p = progress else { return }
        routeState = p.update(position: point.coordinate)
        progress = p
        switch routeState {
        case .arrived:
            progress = nil
        case .offRoute:
            // Reroute from where the skier actually is, to the same destination.
            if let router, let route = activeRoute {
                let new = router.route(from: point.coordinate, toNode: route.destinationNode,
                                       profile: settings.profile, conditions: conditions)
                follow(new, title: activeRouteTitle ?? "")
                if new != nil { routeState = .onRoute }
            }
        case .onRoute:
            break
        }
    }
}

/// User preferences persisted in UserDefaults.
@MainActor
@Observable
final class AppSettings {
    enum Ability: String, CaseIterable, Identifiable {
        case beginner, intermediate, advanced
        var id: String { rawValue }
        var label: String { rawValue.capitalized }
        var profile: SkierProfile {
            switch self {
            case .beginner: return .beginner
            case .intermediate: return .intermediate
            case .advanced: return .advanced
            }
        }
    }

    var ability: Ability {
        didSet { UserDefaults.standard.set(ability.rawValue, forKey: "ability") }
    }
    var displayName: String {
        didSet { UserDefaults.standard.set(displayName, forKey: "displayName") }
    }
    var shareLiveLocation: Bool {
        didSet { UserDefaults.standard.set(shareLiveLocation, forKey: "shareLiveLocation") }
    }
    /// Separate opt-in for using (de-identified) traces for map discovery.
    var contributeTraces: Bool {
        didSet { UserDefaults.standard.set(contributeTraces, forKey: "contributeTraces") }
    }
    /// Pilot moderators can verify/reject community edits directly.
    var moderatorMode: Bool {
        didSet { UserDefaults.standard.set(moderatorMode, forKey: "moderatorMode") }
    }
    var liftsCloseHour: Int {
        didSet { UserDefaults.standard.set(liftsCloseHour, forKey: "liftsCloseHour") }
    }
    let userID: String

    init() {
        let d = UserDefaults.standard
        ability = Ability(rawValue: d.string(forKey: "ability") ?? "") ?? .intermediate
        displayName = d.string(forKey: "displayName") ?? "Me"
        shareLiveLocation = d.bool(forKey: "shareLiveLocation")
        contributeTraces = d.bool(forKey: "contributeTraces")
        moderatorMode = d.bool(forKey: "moderatorMode")
        liftsCloseHour = d.object(forKey: "liftsCloseHour") as? Int ?? 16
        if let id = d.string(forKey: "userID") { userID = id } else {
            userID = UUID().uuidString
            d.set(userID, forKey: "userID")
        }
    }

    var profile: SkierProfile { ability.profile }

    var liftsCloseToday: Date? {
        Calendar.current.date(bySettingHour: liftsCloseHour, minute: 0, second: 0, of: Date())
    }
}
