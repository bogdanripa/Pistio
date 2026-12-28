import SwiftUI
import CoreMotion
import CoreLocation
import CoreImage.CIFilterBuiltins
import Shared

/// Shake to add a friend who's standing next to you: both open this screen and shake. The server
/// pairs shakes by time and place (iPhone and Android alike), each side confirms, and you're friends.
struct ShakeView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize
    /// Falls back to the invite link ("send a link instead").
    var sendLink: () -> Void

    private enum Phase: Equatable {
        case ready, searching, found([ShakePerson]), confirming(ShakePerson)
        case friends(String), nobody, declined(String), failed
    }
    @State private var phase: Phase = .ready
    @State private var shaker = ShakeDetector()
    @State private var qrLink: String?
    @State private var searching: Task<Void, Never>?

    var body: some View { trackedBody.tracked("ShakeView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        GeometryReader { screen in
            // The picture stays, with the X on it; the words scroll under it when they have to: a small phone, large text.
            let high = min(screen.size.width * 0.8, screen.size.height * (textSize.isAccessibilitySize ? 0.26 : 0.38))
            let clock = screen.safeAreaInsets.top
            VStack(spacing: 0) {
                ShakePicture(moment: moment, top: clock)
                    .id(moment)
                    .frame(height: high + clock)
                    .clipShape(UnevenRoundedRectangle(bottomLeadingRadius: 28, bottomTrailingRadius: 28))
                ScrollView {
                    VStack(spacing: 18) {
                        Spacer(minLength: 14)
                        Text(title(sp)).font(.display(30)).foregroundStyle(.white).multilineTextAlignment(.center)
                        Text(subtitle(sp)).font(.body(16)).foregroundStyle(.white.opacity(0.8)).multilineTextAlignment(.center)
                        if phase == .ready {
                            // Bump to add a friend (BumpToFriend): iPhone to iPhone, no shaking needed.
                            Label(sp.texts.bothOnIphoneJustTouch, systemImage: "iphone.gen3.radiowaves.left.and.right")
                                .font(.body(14, .bold)).foregroundStyle(Color.brandTeal).multilineTextAlignment(.center)
                        }

                        switch phase {
                        case .found(let people):
                            VStack(spacing: 10) {
                                ForEach(people) { p in
                                    Button { Analytics.tap("shake_pick_person"); confirm(p) } label: {
                                        HStack {
                                            Avatar(name: p.name, picture: p.picture, size: 42)
                                            Text(people.count == 1 ? sp.texts.addWithName(name: p.name) : p.name)
                                                .font(.body(18, .bold))
                                            Spacer()
                                            Image(systemName: "person.crop.circle.badge.plus")
                                        }
                                        .padding(.horizontal, 14).padding(.vertical, 10)
                                        .frame(maxWidth: .infinity)
                                        .background(RoundedRectangle(cornerRadius: 14).fill(Color.brandTeal))
                                        .foregroundStyle(Color.brandNavy)
                                    }
                                }
                                Button(sp.texts.noneOfThemShakeAgain) { Analytics.tap("shake_none_of_them"); phase = .ready }
                                    .font(.body(15, .bold)).foregroundStyle(.white.opacity(0.85)).padding(.top, 4)
                            }
                        case .friends:
                            Button(sp.texts.done) { Analytics.tap("shake_done"); dismiss() }
                                .font(.body(16, .bold)).controlSize(.large)
                                .buttonStyle(.borderedProminent).tint(.brandTeal).foregroundStyle(Color.brandNavy)
                        case .nobody, .declined, .failed:
                            Button(sp.texts.shakeAgain) { Analytics.tap("shake_again"); phase = .ready }
                                .font(.body(16, .bold)).controlSize(.large)
                                .buttonStyle(.borderedProminent).tint(.brandTeal).foregroundStyle(Color.brandNavy)
                        case .ready:
                            // For anyone who can't shake (or a phone in a mitten): same as a shake.
                            Button(sp.texts.tapInsteadOfShaking) { Analytics.tap("shake_tap_instead"); shook("tap") }
                                .font(.body(15, .bold)).foregroundStyle(.white.opacity(0.85))
                        default:
                            ProgressView().tint(.white)
                        }
                        Spacer()
                        if !isFriends {
                            // Next to you but no Pistio yet: they scan this with the camera, install, and open it again.
                            Button {
                                Analytics.tap("shake_show_qr")
                                let r = model.social.createInvite(meId: model.userId, meName: model.settings.displayName, group: nil,
                                                                  resortId: model.map?.id)
                                qrLink = r.link
                            } label: {
                                Label(sp.texts.theyDontHavePistioShow, systemImage: "qrcode")
                                    .font(.body(15, .bold))
                            }
                            .foregroundStyle(Color.brandTeal)
                        }
                        if !isFriends {
                            Button { Analytics.tap("shake_send_link"); dismiss(); sendLink() } label: {
                                Label(sp.texts.notNextToYouSend, systemImage: "link")
                                    .font(.body(15, .bold))
                            }
                            .foregroundStyle(.white)
                        }
                    }
                    .padding(.horizontal, 24).padding(.bottom, 24)
                    .frame(maxWidth: .infinity, minHeight: screen.size.height - high)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
            .ignoresSafeArea(edges: .top)
        }
        // The way out, in every state: a full-screen cover can't be swiped away.
        .overlay(alignment: .topTrailing) {
            Button { Analytics.tap("shake_close"); dismiss() } label: {
                // White, so it stands out from the night sky and the moving picture.
                Image(systemName: "xmark").font(.system(size: 17, weight: .heavy)).foregroundStyle(Color.brandNight)
                    .frame(width: 40, height: 40).background(Circle().fill(.white))
                    .frame(width: 48, height: 48).contentShape(Rectangle())
            }
            .buttonStyle(TilePress())
            .accessibilityLabel(sp.texts.close)
            .accessibilityIdentifier("shakeClose")
            .padding(.top, 10).padding(.horizontal, 10)
        }
        .background(Color.brandNight.ignoresSafeArea())
        // Became friends by touching phones: this screen has done its job, like Done after a shake.
        .onChange(of: BumpToFriend.shared.card) { old, new in
            if old?.phase == .friends, new == nil { dismiss() }
        }
        .sheet(isPresented: Binding(get: { qrLink != nil }, set: { if !$0 { qrLink = nil } })) {
            if let qrLink { InviteQRView(link: qrLink).presentationDetents([.large]) }
        }
        .onAppear { shaker.start { if canShake { shook("shake") } }; BumpToFriend.shared.addFriendScreen(true) }
        .onDisappear { searching?.cancel(); shaker.stop(); BumpToFriend.shared.addFriendScreen(false) }
    }

    /// Shaking again after "nobody found" just works: no button to tap first while the friend is already shaking.
    private var canShake: Bool {
        switch phase {
        case .ready, .nobody, .declined, .failed: true
        default: false
        }
    }

    private var isFriends: Bool { if case .friends = phase { true } else { false } }

    /// What the picture shows: a friend appears for real only once they are one.
    private var moment: ShakeMoment {
        switch phase {
        case .ready: .show
        case .searching: .looking
        case .friends: .friends
        case .found, .confirming, .nobody, .declined, .failed: .rest
        }
    }

    private func title(_ sp: Speech) -> String {
        switch phase {
        case .ready: sp.texts.shakeTogether
        case .searching: sp.texts.looking
        case .found(let p): p.count == 1 ? sp.texts.found(p: p[0].name)
                                         : sp.texts.whosYourFriend
        case .confirming(let p): sp.texts.waitingForWithName(name: p.name)
        case .friends(let n): sp.texts.youAndAreFriends(name: n)
        case .nobody: sp.texts.nobodyFound
        case .declined(let n): sp.texts.didntConfirm(name: n)
        case .failed: sp.texts.noConnection
        }
    }

    private func subtitle(_ sp: Speech) -> String {
        switch phase {
        case .ready: sp.texts.bothOfYouOpenThisScreen
        case .searching: sp.texts.keepThisScreenOpenFor
        case .found(let p): p.count == 1 ? sp.texts.tapToConfirmTheyConfirm
                                         : sp.texts.severalPeopleShookAtThe
        case .confirming: sp.texts.theyNeedToConfirmYou
        case .friends: sp.texts.youCanSeeEachOther
        case .nobody: sp.texts.shakeAtTheSameMoment
        case .declined: sp.texts.shakeAgainOrSendA
        case .failed: sp.texts.checkYourInternetAndTry
        }
    }

    private func shook(_ how: String) {
        phase = .searching
        UIImpactFeedbackGenerator(style: .heavy).impactOccurred()
        let loc = CLLocationManager().location
        let fresh = loc.map { -$0.timestamp.timeIntervalSinceNow < 600 } ?? false
        let began = Date()
        let ms = { Int(-began.timeIntervalSinceNow * 1000) }
        Diag.log("friends", "shake_sent", ["how": how, "position": fresh, "accuracy": fresh ? loc.map { Int($0.horizontalAccuracy) } : nil,
                                           "age_s": fresh ? loc.map { Int(-$0.timestamp.timeIntervalSinceNow) } : nil, "session": model.server.hasSession])
        searching = Task {
            // Straight to the server: the friend is shaking right now, and a full sync first costs a second or more.
            if !model.server.hasSession { await model.connectServer() }
            // Already friends: leave them out silently (the server does too); one new person left goes straight to confirm.
            let friendIds = Set(model.social.graph.friends.map { $0.id })
            let search = AskAgain(forS: AskAgain.companion.SEARCH_S)
            var asks = 0
            var failure = 0
            while !Task.isCancelled {
                var status = 200
                do {
                    let people = try await model.server.shake(lat: fresh ? loc?.coordinate.latitude : nil,
                                                              lon: fresh ? loc?.coordinate.longitude : nil,
                                                              accuracy: fresh ? loc?.horizontalAccuracy : nil, again: asks > 0)
                        .filter { !friendIds.contains($0.id) }
                    if !people.isEmpty {
                        phase = .found(people)
                        Diag.log("friends", "shake_answer", ["found": people.count, "ms": ms(), "asks": asks + 1])
                        UINotificationFeedbackGenerator().notificationOccurred(.success)
                        return
                    }
                } catch {
                    status = PistioServer.status(of: error)
                    failure = (error as NSError).code
                }
                asks += 1
                guard let pause = search.pauseS(elapsedS: -began.timeIntervalSinceNow, status: Int32(status)) else { break }
                if pause.doubleValue > 0 { try? await Task.sleep(for: .seconds(pause.doubleValue)) }
            }
            guard !Task.isCancelled else { return }
            phase = search.answered ? .nobody : .failed
            if search.answered { Diag.log("friends", "shake_answer", ["found": 0, "ms": ms(), "asks": asks]) }
            else { Diag.log("friends", "shake_failed", ["error": failure, "ms": ms(), "asks": asks], level: "warn") }
        }
    }

    private func confirm(_ p: ShakePerson) {
        phase = .confirming(p)
        Task {
            let began = Date()
            let wait = AskAgain(forS: AskAgain.companion.CONFIRM_S)
            var graph: SocialGraph?
            while true {
                var status = 200
                do { graph = try await model.server.pickShake(p.id) } catch { status = PistioServer.status(of: error) }
                guard graph == nil, let pause = wait.pauseS(elapsedS: -began.timeIntervalSinceNow, status: Int32(status)) else { break }
                if pause.doubleValue > 0 { try? await Task.sleep(for: .seconds(pause.doubleValue)) }
            }
            if let graph {
                model.social.apply(server: graph)
                phase = .friends(p.name)
                UINotificationFeedbackGenerator().notificationOccurred(.success)
            } else if await alreadyFriends(p) {
                // The answer can get lost (poor signal on a lift, a server hiccup) after the friendship
                // was made: check the friends list before saying it failed.
                phase = .friends(p.name)
            } else {
                phase = wait.answered ? .declined(p.name) : .failed
            }
            let how = switch phase { case .friends: "friends"; case .declined: "not_confirmed"; default: "failed" }
            Diag.log("friends", "shake_confirmed", ["result": how])
        }
    }

    /// Re-reads the friends list from the server: true when [p] is a friend now.
    private func alreadyFriends(_ p: ShakePerson) async -> Bool {
        guard let graph = try? await model.server.social() else { return false }
        model.social.apply(server: graph)
        return graph.friends.contains { $0.id == p.id }
    }
}

extension View {
    /// The shake screen over this page. On the page itself, never on a card or a list's row: "Add your first friend"
    /// leaves the page the moment there is a friend, and took the shake screen with it, or closed and opened it again.
    func shakeScreen(_ shaking: Binding<Bool>) -> some View { modifier(ShakeScreen(shaking: shaking)) }
}

private struct ShakeScreen: ViewModifier {
    @Environment(AppModel.self) private var model
    @Binding var shaking: Bool
    @State private var message: String?

    func body(content: Content) -> some View {
        content
            .fullScreenCover(isPresented: $shaking) {
                ShakeView { DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { shareLink() } }
            }
            .sheet(isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
                if let message { ShareSheet(items: [message], what: "invite").presentationDetents([.medium, .large]) }
            }
    }

    private func shareLink() {
        let r = model.social.createInvite(meId: model.userId, meName: model.settings.displayName, group: nil, resortId: model.map?.id)
        message = Invites.shared.message(invite: r.invite, link: r.link, lang: model.speech.lang)
    }
}

/// A fresh invite as a QR code, for a friend standing next to you without the app.
struct InviteQRView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let link: String

    var body: some View { trackedBody.tracked("InviteQRView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        VStack(spacing: 20) {
            Text(sp.texts.scanWithTheCamera).font(.display(28)).foregroundStyle(Color.brandInk)
            if let image = Self.qr(link) {
                Image(uiImage: image).interpolation(.none).resizable().scaledToFit()
                    .frame(maxWidth: 280).padding(16).background(Color.white).clipShape(RoundedRectangle(cornerRadius: 16))
            }
            Text(sp.texts.yourFriendPointsTheirPhone)
                .font(.body(15)).multilineTextAlignment(.center).foregroundStyle(.secondary)
            Button(sp.texts.done) { Analytics.tap("qr_done"); dismiss() }.buttonStyle(.borderedProminent).tint(.brandBlue)
        }
        .padding(24)
    }

    static func qr(_ text: String) -> UIImage? {
        let f = CIFilter.qrCodeGenerator()
        f.message = Data(text.utf8)
        f.correctionLevel = "M"
        guard let out = f.outputImage?.transformed(by: CGAffineTransform(scaleX: 10, y: 10)),
              let cg = CIContext().createCGImage(out, from: out.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
}

/// Fires once per shake (a few strong jolts within a second), from the accelerometer.
@MainActor
final class ShakeDetector {
    private let motion = CMMotionManager()
    private var counter = ShakeCounter()

    func start(_ onShake: @escaping @MainActor () -> Void) {
        guard motion.isAccelerometerAvailable else { return }
        counter = ShakeCounter()
        motion.accelerometerUpdateInterval = 1.0 / 50
        motion.startAccelerometerUpdates(to: .main) { [weak self] data, _ in
            guard let self, let a = data?.acceleration else { return }
            let g = (a.x * a.x + a.y * a.y + a.z * a.z).squareRoot()
            if self.counter.feed(g: g, at: Date().timeIntervalSince1970) { onShake() }
        }
    }

    func stop() {
        guard motion.isAccelerometerActive else { return }
        motion.stopAccelerometerUpdates()
        // A shake too gentle to count shows here and nowhere else.
        Diag.log("friends", "shake_felt", ["shakes": Int(counter.shakeCount), "jolts": Int(counter.joltCount),
                                           "strongest_g": (counter.strongest * 10).rounded() / 10])
    }
}
