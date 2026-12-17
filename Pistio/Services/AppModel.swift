import Foundation
import Observation
import CoreLocation
import Shared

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

    let account = AccountStore()
    /// Voice guidance and voice requests; set up in init (needs `self`).
    @ObservationIgnored private(set) var navigator: Navigator!
    @ObservationIgnored private(set) var watch: WatchBridge!
    /// "Waiting for the group" (observable itself).
    @ObservationIgnored private(set) var regroup: RegroupController!

    /// One model per app: Siri / Shortcuts intents reach it too.
    static let shared = AppModel()

    /// Author id for contributions and live location: the Google account.
    var userId: String { account.account?.userId ?? "device:\(settings.deviceID)" }

    private init() {
        importer = ImportCoordinator(logbook: logbook)
        navigator = Navigator(model: self)
        regroup = RegroupController(model: self)
        watch = WatchBridge(model: self)
        recorder.onLocation = { [weak self] point in self?.handle(point) }
        recorder.onFinishDay = { [weak self] day in self?.logbook.add([day]) }
        resorts.onChange = { [weak self] in self?.refreshMap() }
        contributions.onChange = { [weak self] in self?.refreshMap() }
    }

    @ObservationIgnored private var started = false

    /// Once per launch (the UI and Siri intents both call it).
    func start() async {
        guard !started else { return }
        started = true
        recorder.requestAuthorization()
        recorder.startMonitoring()
        logbook.load()
        contributions.load()
        await account.restore()
        await resorts.loadLastResort()
    }

    // MARK: Routing

    /// Routing conditions including fresh community reports for the current resort.
    var conditions: RoutingConditions {
        PistioCore.shared.conditions(now: Date().epoch,
                                     liftsCloseAt: settings.liftsCloseToday.map { KotlinDouble(value: $0.epoch) },
                                     contributions: contributions.items(for: resorts.current?.id))
    }

    /// The resort map with verified community corrections applied (rebuilt when either changes).
    private(set) var map: ResortMap?
    private(set) var router: Router?

    private func refreshMap() {
        guard let base = resorts.current else { map = nil; router = nil; return }
        let m = PistioCore.shared.applyCorrections(map: base, contributions: contributions.items(for: base.id),
                                                   now: Date().epoch)
        map = m
        router = Router(map: m)
        friends.refresh(around: m)
    }

    private func handle(_ point: TrackPoint) {
        if settings.shareLiveLocation { friends.publish(point, activity: recorder.currentActivity) }
        navigator.update(point)
        watch.push()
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
            case .beginner: return SkierProfile.companion.BEGINNER
            case .intermediate: return SkierProfile.companion.INTERMEDIATE
            case .advanced: return SkierProfile.companion.ADVANCED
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
    /// Spoken turn-by-turn guidance (answers to voice requests are always spoken).
    var voiceGuidance: Bool {
        didSet { UserDefaults.standard.set(voiceGuidance, forKey: "voiceGuidance") }
    }
    var liftsCloseHour: Int {
        didSet { UserDefaults.standard.set(liftsCloseHour, forKey: "liftsCloseHour") }
    }
    /// Install id, used only before sign-in.
    let deviceID: String

    init() {
        let d = UserDefaults.standard
        ability = Ability(rawValue: d.string(forKey: "ability") ?? "") ?? .intermediate
        displayName = d.string(forKey: "displayName") ?? "Me"
        shareLiveLocation = d.bool(forKey: "shareLiveLocation")
        contributeTraces = d.bool(forKey: "contributeTraces")
        moderatorMode = d.bool(forKey: "moderatorMode")
        voiceGuidance = d.object(forKey: "voiceGuidance") as? Bool ?? true
        liftsCloseHour = d.object(forKey: "liftsCloseHour") as? Int ?? 16
        if let id = d.string(forKey: "userID") { deviceID = id } else {
            deviceID = UUID().uuidString
            d.set(deviceID, forKey: "userID")
        }
    }

    var profile: SkierProfile { ability.profile }

    var liftsCloseToday: Date? {
        Calendar.current.date(bySettingHour: liftsCloseHour, minute: 0, second: 0, of: Date())
    }
}
