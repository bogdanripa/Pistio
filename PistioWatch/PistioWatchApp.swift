import SwiftUI

/// Apple Watch companion: the next instruction at a glance, a tap on the wrist before each turn,
/// and dictated requests ("take me to slope 32") sent to the iPhone, which does GPS, routing and speech.
@main
struct PistioWatchApp: App {
    @State private var link = PhoneLink()

    var body: some Scene {
        WindowGroup {
            WatchHomeView().environment(link)
        }
    }
}
