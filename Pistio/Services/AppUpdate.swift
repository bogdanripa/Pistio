import SwiftUI
import Shared

/// "A new version is available": this build and where it came from, and the newest build on that channel
/// (GET /api/app/latest). Asked when the app comes to the front, at most every few hours, never on a timer.
/// App Store installs only ever link to the App Store; TestFlight installs to TestFlight.
@MainActor @Observable
final class AppUpdate {
    struct Available: Equatable { let version: String; let build: Int; let url: URL }

    static let build = Int(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "") ?? 0
    static let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    /// appstore or testflight; nil for a developer build (no banner, no push).
    static let channel: String? = {
        #if DEBUG
        return nil
        #else
        return Bundle.main.appStoreReceiptURL?.lastPathComponent == "sandboxReceipt" ? "testflight" : "appstore"
        #endif
    }()

    private(set) var available: Available?
    @ObservationIgnored private var lastCheck = Date.distantPast

    /// The banner was closed: not again for this build.
    func dismiss() {
        if let a = available { UserDefaults.standard.set(a.build, forKey: "updateDismissedBuild") }
        available = nil
    }

    func check(_ server: PistioServer) async {
        guard let channel = Self.channel, Date().timeIntervalSince(lastCheck) > 4 * 3600 else { return }
        // No answer (no signal yet): asked again the next time the app comes to the front.
        guard let latest = await server.latestBuild(channel: channel), let link = URL(string: latest.url) else { return }
        lastCheck = Date()
        Diag.log("update", "checked", ["latest": Int(latest.build), "channel": channel])
        let dismissed = UserDefaults.standard.integer(forKey: "updateDismissedBuild")
        let build = Int(latest.build)
        guard build > Self.build, build > dismissed else { available = nil; return }
        // App Store builds go to the App Store page, whatever the server says.
        let url = channel == "appstore" ? URL(string: "https://apps.apple.com/app/pistio/id6848737771")! : link
        available = Available(version: latest.version, build: build, url: url)
        Diag.log("update", "available", ["build": build, "channel": channel])
    }
}

/// A slim banner over the app: "Pistio 1.0.2 (26) is out · Update".
struct UpdateBanner: View {
    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL

    var body: some View {
        if let a = model.update.available {
            let sp = model.speech
            HStack(spacing: 10) {
                Image(systemName: "arrow.down.circle.fill").font(.system(size: 20)).foregroundStyle(Color.brandTeal)
                Text(sp.texts.pistioIsOut(version: a.version, build: a.build))
                    .font(.body(14, .bold)).foregroundStyle(.white).lineLimit(1).minimumScaleFactor(0.8)
                Spacer(minLength: 4)
                Button(sp.texts.update) {
                    Diag.log("update", "open", ["build": a.build])
                    openURL(a.url)
                }
                .font(.body(14, .bold)).buttonStyle(.borderedProminent).tint(Color.brandTeal)
                Button { model.update.dismiss() } label: {
                    Image(systemName: "xmark").font(.system(size: 12, weight: .bold)).foregroundStyle(.white.opacity(0.7))
                }
                .accessibilityLabel(sp.texts.notNow)
            }
            .padding(.horizontal, 14).padding(.vertical, 10)
            .background(Color.brandNavy, in: RoundedRectangle(cornerRadius: 16))
            .compositingGroup() // the shadow of the shape only, not of the words on it
            .shadow(color: .black.opacity(0.2), radius: 6, y: 2)
            .padding(.horizontal, 12)
            .transition(.move(edge: .top).combined(with: .opacity))
        }
    }
}
