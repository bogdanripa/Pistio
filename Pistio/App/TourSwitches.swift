#if DEBUG
import UIKit
import Shared

/// The screen tour (ScreenTourUITests) changes the running app from outside, so one walk photographs every screen in
/// more than one language without starting again: `app.pistio.tour.<switch>`, a Darwin notification.
/// Debug builds started with `-tourLang en` only.
@MainActor
enum TourSwitches {
    private static let languages = Lang.entries.map(\.tag)
    static let names = languages + ["still", "moving", "newslopes", "staffaccess", "ownplace"]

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
        // What the team can see: said once, to accounts from before.
        case "staffaccess": AppModel.shared.demoStaffAccess = true
        // The card of a place they added: a tap on its pin, under their own dot.
        case "ownplace": NotificationCenter.default.post(name: ownPlace, object: nil)
        default: break
        }
    }
}
#endif
