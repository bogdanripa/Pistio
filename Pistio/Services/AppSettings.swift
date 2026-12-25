import Foundation
import Observation
import CoreLocation
import UserNotifications
import UIKit
import Shared

/// User preferences persisted in UserDefaults.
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
    }

    var ability: Ability {
        didSet { UserDefaults.standard.set(ability.rawValue, forKey: "ability") }
    }
    /// "Avoid black slopes", "prefer red over black": per colour, used for every new itinerary.
    var routePrefs: RoutePreferences {
        didSet {
            let d = UserDefaults.standard
            d.set(routePrefs.green.name, forKey: "prefGreen")
            d.set(routePrefs.blue.name, forKey: "prefBlue"); d.set(routePrefs.red.name, forKey: "prefRed")
            d.set(routePrefs.black.name, forKey: "prefBlack")
        }
    }
    /// Onboarding's "How do you ski?" answered (or skipped).
    var askedLevel: Bool {
        didSet { UserDefaults.standard.set(askedLevel, forKey: "askedLevel") }
    }

    /// A level comes with sensible colours (a beginner avoids blacks); the skier can change them after.
    func setLevel(_ a: Ability) {
        ability = a
        switch a {
        case .beginner: routePrefs = RoutePreferences.companion.BEGINNER
        case .intermediate: routePrefs = RoutePreferences.companion.INTERMEDIATE
        case .advanced: routePrefs = RoutePreferences.companion.ADVANCED
        }
    }
    /// The name was confirmed (onboarding, or once for people who signed up before build 29).
    var nameConfirmed: Bool {
        didSet { UserDefaults.standard.set(nameConfirmed, forKey: "nameConfirmed") }
    }
    /// Agreed to the rules for typed messages (asked once, before the first one).
    var messageRulesAgreed: Bool {
        didSet { UserDefaults.standard.set(messageRulesAgreed, forKey: "messageRulesAgreed") }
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
        didSet { UserDefaults.standard.set(shareLiveLocation, forKey: "shareLiveLocation") }
    }
    /// A notification when a friend at the same ski area starts skiing (kept on the server too).
    var notifyFriendDays: Bool {
        didSet {
            UserDefaults.standard.set(notifyFriendDays, forKey: "notifyFriendDays")
            UserDefaults.standard.set(false, forKey: "notifyFriendDaysSynced")
        }
    }
    /// Separate opt-in for using (de-identified) traces for map discovery.
    /// "Count my pace in the median": off until the skier turns it on.
    var sharePace: Bool {
        didSet { UserDefaults.standard.set(sharePace, forKey: "sharePace") }
    }
    var contributeTraces: Bool {
        didSet { UserDefaults.standard.set(contributeTraces, forKey: "contributeTraces") }
    }
    /// "Find new slopes from my ski days": stretches skied off the map are sent (NewSlopes).
    var shareNewSlopes: Bool {
        didSet { UserDefaults.standard.set(shareNewSlopes, forKey: "shareNewSlopes") }
    }
    /// They know that these are sent: said once, before the first one goes.
    var newSlopesTold: Bool {
        didSet { UserDefaults.standard.set(newSlopesTold, forKey: "newSlopesTold") }
    }
    /// Pilot moderators can verify/reject community edits directly.
    var moderatorMode: Bool {
        didSet { UserDefaults.standard.set(moderatorMode, forKey: "moderatorMode") }
    }
    /// Spoken turn-by-turn guidance (answers to voice requests are always spoken).
    var voiceGuidance: Bool {
        didSet { UserDefaults.standard.set(voiceGuidance, forKey: "voiceGuidance") }
    }
    /// Remind me to start (and finish) recording when I'm at a ski area.
    var skiDayReminders: Bool {
        didSet { UserDefaults.standard.set(skiDayReminders, forKey: "skiDayReminders") }
    }
    /// Start recording by itself once it's clearly a ski day (a lift ride or a run at the ski area). Off: it only asks.
    var autoStartDay: Bool {
        didSet { UserDefaults.standard.set(autoStartDay, forKey: "autoStartDay") }
    }
    /// "system" (follow the phone), or a language's tag ("en", "ro", "it"…).
    var language: String {
        didSet { UserDefaults.standard.set(language, forKey: "language") }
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
        let base: RoutePreferences = lvl == .beginner ? .companion.BEGINNER : lvl == .intermediate ? .companion.INTERMEDIATE : .companion.ADVANCED
        routePrefs = RoutePreferences(green: choice("prefGreen", base.green), blue: choice("prefBlue", base.blue), red: choice("prefRed", base.red), black: choice("prefBlack", base.black))
        askedLevel = d.bool(forKey: "askedLevel") || d.string(forKey: "ability") != nil
        if let id = d.string(forKey: "userID") { deviceID = id } else {
            deviceID = UUID().uuidString
            d.set(deviceID, forKey: "userID")
        }
    }

    var profile: SkierProfile { routePrefs.applyTo(base: ability.profile) }
}
