#if DEBUG
import UIKit
import Shared

/// The screen tour (ScreenTourUITests) changes the running app from outside, so one walk photographs every screen in
/// more than one language without starting again: `app.pistio.tour.<switch>`, a Darwin notification.
/// Debug builds started with `-tourLang en` only.
@MainActor
enum TourSwitches {
    private static let languages = Lang.entries.map(\.tag)
    static let names = languages + ["still", "moving", "newslopes", "ownplace", "reelfriend", "reelgroup", "reelsay", "reelgo", "reelhush", "reelcard", "reelpin0", "reelpin1"]

    static let ownPlace = Notification.Name("app.pistio.tour.ownplace")

    static func listen() {
        guard let lang = UserDefaults.standard.string(forKey: "tourLang") else { return }
        turn(lang)
        turn("still")
        for name in names {
            CFNotificationCenterAddObserver(CFNotificationCenterGetDarwinNotifyCenter(), nil, { _, _, name, _, _ in
                guard let which = (name?.rawValue as String?)?.components(separatedBy: ".").last else { return }
                Task { @MainActor in TourSwitches.turn(which) }
            }, "app.pistio.tour.\(name)" as CFString, nil, .deliverImmediately)
        }
    }

    private static func turn(_ which: String) {
        switch which {
        case _ where languages.contains(which): AppModel.shared.settings.language = which
        // Sheets and pages come and go at once: a third of the tour was waiting for them to stop moving.
        case "still": UIView.setAnimationsEnabled(false)
        case "moving": UIView.setAnimationsEnabled(true)
        // The note about slopes skied off the map: it comes once, after a real day.
        case "newslopes": AppModel.shared.newSlopes.waiting = ""
        // The card of a place they added: a tap on its pin, under their own dot.
        case "ownplace": NotificationCenter.default.post(name: ownPlace, object: nil)
        case "reelfriend": ReelScene.push(1, from: ReelScene.people[0], to: AppModel.shared.userId, "Let's meet up! I'm on the slope below you 🎿")
        case "reelgroup": ReelScene.push(2, from: ReelScene.people[1], to: AppModel.shared.userId, "Last one to \(ReelScene.spot) buys the drinks 🍻", group: true)
        // "Take me to Folgarida", said and then done, through the app's own voice commands.
        case "reelsay": AppModel.shared.navigator.voiceInput.pretendHearing("Take me to Folgarida")
        case "reelgo":
            AppModel.shared.navigator.voiceInput.pretendHearing("")
            AppModel.shared.navigator.handleVoice("Take me to Folgarida", speak: false)
        // The answer's bubble away, for the whole route.
        case "reelcard": AppModel.shared.openFriendSheet = UserDefaults.standard.string(forKey: "reelCard")
        case "reelpin0": ReelScene.pin = 0
        case "reelpin1": ReelScene.pin = 1
        case "reelhush": AppModel.shared.navigator.hushed = true
        default: break
        }
    }
}
#endif
