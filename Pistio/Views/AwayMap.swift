import MapKit
import SwiftUI

/// Whether the app's maps are put away: Pistio is off the screen while a day records.
///
/// Leaving the screen, Apple's map sometimes takes gigabytes at once (138 MB to 3.4 GB, measured in the simulator),
/// and iOS then ends the app and the day with it (29 Dec 2026: three iPhones, `background_exits` memory_limit).
/// Without the map there's no such jump, and nothing is drawn in the pocket. Back on screen the maps are there again.
@MainActor @Observable
final class AwayMaps {
    static let shared = AwayMaps()
    private(set) var away = false

    /// [recording] is asked each time the app leaves the screen: without a day iOS puts the app to sleep, and the maps can stay.
    func watch(recording: @escaping @MainActor () -> Bool) {
        let center = NotificationCenter.default
        center.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { _ in
            MainActor.assumeIsolated { if recording() { AwayMaps.shared.set(true) } }
        }
        // Before the first frame, so that the map is drawing by the time people see it.
        for back in [UIApplication.willEnterForegroundNotification, UIApplication.didBecomeActiveNotification] {
            center.addObserver(forName: back, object: nil, queue: .main) { _ in MainActor.assumeIsolated { AwayMaps.shared.set(false) } }
        }
    }

    /// A day that starts by itself while the app is in the pocket.
    func dayStarted() { if UIApplication.shared.applicationState == .background { set(true) } }

    private func set(_ on: Bool) { if away != on { away = on } }
}

/// A map that isn't there while Pistio is off the screen during a day (see `AwayMaps`): plain snow in its place.
struct AwayMap<Content: View>: View {
    @ViewBuilder let map: () -> Content

    var body: some View {
        if AwayMaps.shared.away { Color.brandPowder } else { map() }
    }
}
