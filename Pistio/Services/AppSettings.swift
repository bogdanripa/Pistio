import Foundation
import Observation
import CoreLocation
import UserNotifications
import UIKit
import Shared

/// User preferences persisted in UserDefaults. Every change is logged (`ui/setting`), except the name.
@MainActor
@Observable
final class AppSettings {
    enum Ability: String, CaseIterable, Identifiable {
        case beginner, intermediate, advanced
        var id: String { rawValue }
        @MainActor var label: String {
            switch self {
            case .beginner: return texts.beginner
            case .intermediate: return texts.intermediate
            case .advanced: return texts.advanced
            }
        }
        var profile: SkierProfile {
            switch self {
            case .beginner: return SkierProfile.companion.BEGINNER
            case .intermediate: return SkierProfile.companion.INTERMEDIATE
            case .advanced: return SkierProfile.companion.ADVANCED
            }
        }
        /// The level's own colours, before skis or snowboard.
        var prefs: RoutePreferences {
            switch self {
            case .beginner: return RoutePreferences.companion.BEGINNER
            case .intermediate: return RoutePreferences.companion.INTERMEDIATE
            case .advanced: return RoutePreferences.companion.ADVANCED
            }
        }
    }

    var ability: Ability {
        didSet { UserDefaults.standard.set(ability.rawValue, forKey: "ability"); if ability != oldValue { Analytics.setting("ability", ability.rawValue) } }
    }
    /// "Avoid black slopes", "prefer red over black": per colour, used for every new itinerary.
    var routePrefs: RoutePreferences {
        didSet {
            let d = UserDefaults.standard
            d.set(routePrefs.green.name, forKey: "prefGreen")
            d.set(routePrefs.blue.name, forKey: "prefBlue"); d.set(routePrefs.red.name, forKey: "prefRed")
            d.set(routePrefs.black.name, forKey: "prefBlack")
            for (name, new, old) in [("prefGreen", routePrefs.green, oldValue.green), ("prefBlue", routePrefs.blue, oldValue.blue),
                                     ("prefRed", routePrefs.red, oldValue.red), ("prefBlack", routePrefs.black, oldValue.black)] where new != old {
                Analytics.setting(name, new.name)
            }
        }
    }
    /// Onboarding's "How do you ski?" answered (or skipped).
    var askedLevel: Bool {
        didSet { UserDefaults.standard.set(askedLevel, forKey: "askedLevel"); if askedLevel != oldValue { Analytics.setting("askedLevel", askedLevel) } }
    }

    /// Skis or snowboard; nil until they say.
    private(set) var sport: Sport? {
        didSet { UserDefaults.standard.set(sport?.name, forKey: "sport"); if sport != oldValue { Analytics.setting("sport", sport?.name.lowercased() ?? "none") } }
    }
    /// "Skis or snowboard?" answered (or skipped): with the level, or once on its own for whoever had Pistio before it.
    var askedSport: Bool {
        didSet { UserDefaults.standard.set(askedSport, forKey: "askedSport"); if askedSport != oldValue { Analytics.setting("askedSport", askedSport) } }
    }

    /// A level comes with sensible colours (a beginner avoids blacks); the skier can change them after.
    func setLevel(_ a: Ability) {
        ability = a
        routePrefs = a.prefs.on(sport: sport)
    }

    /// Skis or snowboard decides the greens, unless they chose those themselves.
    func setSport(_ to: Sport) {
        routePrefs = routePrefs.changed(level: ability.prefs, from: sport, to: to)
        sport = to
    }
    /// The name was confirmed (onboarding, or once for people who signed up before build 29).
    var nameConfirmed: Bool {
        didSet { UserDefaults.standard.set(nameConfirmed, forKey: "nameConfirmed"); if nameConfirmed != oldValue { Analytics.setting("nameConfirmed", nameConfirmed) } }
    }
    /// Agreed to the rules for typed messages (asked once, before the first one).
    var messageRulesAgreed: Bool {
        didSet { UserDefaults.standard.set(messageRulesAgreed, forKey: "messageRulesAgreed"); if messageRulesAgreed != oldValue { Analytics.setting("messageRulesAgreed", messageRulesAgreed) } }
    }
    /// The account `displayName` belongs to; kept after signing out, so the same person gets it back.
    var nameOwner: String? {
        get { UserDefaults.standard.string(forKey: "nameOwner") }
        set { UserDefaults.standard.set(newValue, forKey: "nameOwner") }
    }
    var displayName: String {
        didSet { UserDefaults.standard.set(displayName, forKey: "displayName") }
    }
    var shareLiveLocation: Bool {
        didSet { UserDefaults.standard.set(shareLiveLocation, forKey: "shareLiveLocation"); if shareLiveLocation != oldValue { Analytics.setting("shareLiveLocation", shareLiveLocation) } }
    }
    /// A notification when a friend at the same ski area starts skiing (kept on the server too).
    var notifyFriendDays: Bool {
        didSet {
            UserDefaults.standard.set(notifyFriendDays, forKey: "notifyFriendDays")
            UserDefaults.standard.set(false, forKey: "notifyFriendDaysSynced")
            if notifyFriendDays != oldValue { Analytics.setting("notifyFriendDays", notifyFriendDays) }
        }
    }
    /// Separate opt-in for using (de-identified) traces for map discovery.
    /// "Count my pace in the median": off until the skier turns it on.
    var sharePace: Bool {
        didSet { UserDefaults.standard.set(sharePace, forKey: "sharePace"); if sharePace != oldValue { Analytics.setting("sharePace", sharePace) } }
    }
    var contributeTraces: Bool {
        didSet { UserDefaults.standard.set(contributeTraces, forKey: "contributeTraces"); if contributeTraces != oldValue { Analytics.setting("contributeTraces", contributeTraces) } }
    }
    /// "Find new slopes from my ski days": stretches skied off the map are sent (NewSlopes).
    var shareNewSlopes: Bool {
        didSet { UserDefaults.standard.set(shareNewSlopes, forKey: "shareNewSlopes"); if shareNewSlopes != oldValue { Analytics.setting("shareNewSlopes", shareNewSlopes) } }
    }
    /// They know that these are sent: said once, before the first one goes.
    var newSlopesTold: Bool {
        didSet { UserDefaults.standard.set(newSlopesTold, forKey: "newSlopesTold"); if newSlopesTold != oldValue { Analytics.setting("newSlopesTold", newSlopesTold) } }
    }
    /// They know what Pistio's team can see of theirs: said once, to whoever had Pistio before the privacy page said it.
    var staffAccessTold: Bool {
        didSet { UserDefaults.standard.set(staffAccessTold, forKey: "staffAccessTold"); if staffAccessTold != oldValue { Analytics.setting("staffAccessTold", staffAccessTold) } }
    }
    /// Pilot moderators can verify/reject community edits directly.
    var moderatorMode: Bool {
        didSet { UserDefaults.standard.set(moderatorMode, forKey: "moderatorMode"); if moderatorMode != oldValue { Analytics.setting("moderatorMode", moderatorMode) } }
    }
    /// Spoken turn-by-turn guidance (answers to voice requests are always spoken).
    var voiceGuidance: Bool {
        didSet { UserDefaults.standard.set(voiceGuidance, forKey: "voiceGuidance"); if voiceGuidance != oldValue { Analytics.setting("voiceGuidance", voiceGuidance) } }
    }
    /// Remind me to start (and finish) recording when I'm at a ski area.
    var skiDayReminders: Bool {
        didSet { UserDefaults.standard.set(skiDayReminders, forKey: "skiDayReminders"); if skiDayReminders != oldValue { Analytics.setting("skiDayReminders", skiDayReminders) } }
    }
    /// Start recording by itself once it's clearly a ski day (a lift ride or a run at the ski area). Off: it only asks.
    var autoStartDay: Bool {
        didSet { UserDefaults.standard.set(autoStartDay, forKey: "autoStartDay"); if autoStartDay != oldValue { Analytics.setting("autoStartDay", autoStartDay) } }
    }
    /// "system" (follow the phone), or a language's tag ("en", "ro", "it"…).
    var language: String {
        didSet { UserDefaults.standard.set(language, forKey: "language"); if language != oldValue { Analytics.setting("language", language) } }
    }
    /// Language for speech: the chosen one, or the phone's.
    var languageTag: String {
        language == "system" ? phoneLanguageTag : language
    }
    /// Install id, used only before sign-in.
    let deviceID: String

    init() {
        let d = UserDefaults.standard
        ability = Ability(rawValue: d.string(forKey: "ability") ?? "") ?? .intermediate
        displayName = d.string(forKey: "displayName") ?? "Me"
        nameConfirmed = d.bool(forKey: "nameConfirmed")
        messageRulesAgreed = d.bool(forKey: "messageRulesAgreed")
        shareLiveLocation = d.object(forKey: "shareLiveLocation") as? Bool ?? true  // on by default: the point is finding your friends
        notifyFriendDays = d.object(forKey: "notifyFriendDays") as? Bool ?? true
        sharePace = d.bool(forKey: "sharePace")
        contributeTraces = d.object(forKey: "contributeTraces") as? Bool ?? true
        // Whoever turned off "Help improve the map with my tracks" said no to this too.
        shareNewSlopes = d.object(forKey: "shareNewSlopes") as? Bool ?? d.object(forKey: "contributeTraces") as? Bool ?? true
        newSlopesTold = d.bool(forKey: "newSlopesTold")
        moderatorMode = d.bool(forKey: "moderatorMode")
        voiceGuidance = d.object(forKey: "voiceGuidance") as? Bool ?? true
        skiDayReminders = d.object(forKey: "skiDayReminders") as? Bool ?? true
        autoStartDay = d.object(forKey: "autoStartDay") as? Bool ?? true
        language = d.string(forKey: "language") ?? "system"
        func choice(_ k: String, _ fallback: SlopeChoice) -> SlopeChoice {
            d.string(forKey: k).flatMap { n in SlopeChoice.entries.first { $0.name == n } } ?? fallback
        }
        let lvl = Ability(rawValue: d.string(forKey: "ability") ?? "") ?? .intermediate
        let rides = d.string(forKey: "sport").flatMap { n in Sport.entries.first { $0.name == n } }
        sport = rides
        askedSport = d.bool(forKey: "askedSport")
        let base = lvl.prefs.on(sport: rides)
        routePrefs = RoutePreferences(green: choice("prefGreen", base.green), blue: choice("prefBlue", base.blue), red: choice("prefRed", base.red), black: choice("prefBlack", base.black))
        let asked = d.bool(forKey: "askedLevel") || d.string(forKey: "ability") != nil
        askedLevel = asked
        // A new install has the page as it is now. Kept at once: by the next launch it isn't new any more.
        let told = d.object(forKey: "staffAccessTold") as? Bool ?? !asked
        staffAccessTold = told
        d.set(told, forKey: "staffAccessTold")
        if let id = d.string(forKey: "userID") { deviceID = id } else {
            deviceID = UUID().uuidString
            d.set(deviceID, forKey: "userID")
        }
    }

    var profile: SkierProfile { routePrefs.applyTo(base: ability.profile) }
}
