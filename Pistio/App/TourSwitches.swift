#if DEBUG
import UIKit
import Shared

/// The screen tour (ScreenTourUITests) changes the running app from outside, so one walk photographs every screen in
/// both languages and both looks without starting again: `app.pistio.tour.<switch>`, a Darwin notification.
/// Debug builds started with `-tourLang en` only.
@MainActor
enum TourSwitches {
    static let names = ["en", "ro", "dark", "light", "still", "moving"]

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
        case "en", "ro": AppModel.shared.settings.language = which
        case "dark": look(.dark)
        case "light": look(.unspecified)
        // Sheets and pages come and go at once: a third of the tour was waiting for them to stop moving.
        case "still": UIView.setAnimationsEnabled(false)
        case "moving": UIView.setAnimationsEnabled(true)
        default: break
        }
    }

    private static func look(_ style: UIUserInterfaceStyle) {
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            scene.windows.forEach { $0.overrideUserInterfaceStyle = style }
        }
    }
}
#endif
