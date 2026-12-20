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
    /// Falls back to the invite link ("send a link instead").
    var sendLink: () -> Void

    private enum Phase: Equatable {
        case ready, searching, found([PistioServer.ShakePerson]), confirming(PistioServer.ShakePerson)
        case friends(String), nobody, declined(String), failed
    }
    @State private var phase: Phase = .ready
    @State private var shaker = ShakeDetector()
    @State private var qrLink: String?

    var body: some View { trackedBody.tracked("ShakeView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        VStack(spacing: 22) {
            Spacer(minLength: 8)
            Image(systemName: icon).font(.system(size: 72, weight: .bold)).foregroundStyle(Color.brandTeal)
                .symbolEffect(.bounce, value: phase == .searching)
            Text(title(sp)).font(.display(30)).foregroundStyle(.white).multilineTextAlignment(.center)
            Text(subtitle(sp)).font(.body(16)).foregroundStyle(.white.opacity(0.8)).multilineTextAlignment(.center)
            if phase == .ready {
                // Bump to add a friend (BumpToFriend): iPhone to iPhone, no shaking needed.
                Label(sp.t(en: "Both on iPhone? Just touch the tops of your phones together.",
                           ro: "Amândoi pe iPhone? Atingeți telefoanele cap la cap."), systemImage: "iphone.gen3.radiowaves.left.and.right")
                    .font(.body(14, .bold)).foregroundStyle(Color.brandTeal).multilineTextAlignment(.center)
            }

            switch phase {
            case .found(let people):
                VStack(spacing: 10) {
                    ForEach(people) { p in
                        Button { confirm(p) } label: {
                            HStack {
                                Avatar(name: p.name, picture: p.picture, size: 42)
                                Text(people.count == 1 ? sp.t(en: "Add \(p.name)", ro: "Adaugă pe \(p.name)") : p.name)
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
                    Button(sp.t(en: "None of them, shake again", ro: "Niciunul, scutură din nou")) { phase = .ready }
                        .font(.body(15, .bold)).foregroundStyle(.white.opacity(0.85)).padding(.top, 4)
                }
            case .friends:
                Button(sp.t(en: "Done", ro: "Gata")) { dismiss() }
                    .buttonStyle(.borderedProminent).tint(.brandTeal).foregroundStyle(Color.brandNavy)
            case .nobody, .declined, .failed:
                Button(sp.t(en: "Shake again", ro: "Scutură din nou")) { phase = .ready }
                    .buttonStyle(.borderedProminent).tint(.brandTeal).foregroundStyle(Color.brandNavy)
            case .ready:
                // For anyone who can't shake (or a phone in a mitten): same as a shake.
                Button(sp.t(en: "Tap instead of shaking", ro: "Atinge în loc să scuturi")) { shook() }
                    .font(.body(15, .bold)).foregroundStyle(.white.opacity(0.85))
            default:
                ProgressView().tint(.white)
            }
            Spacer()
            if !isFriends {
                // Next to you but no Pistio yet: they scan this with the camera, install, and open it again.
                Button {
                    let r = model.social.createInvite(meId: model.userId, meName: model.settings.displayName, group: nil,
                                                      resortId: model.map?.id)
                    qrLink = r.link
                } label: {
                    Label(sp.t(en: "They don't have Pistio? Show a QR code", ro: "N-are Pistio? Arată un cod QR"), systemImage: "qrcode")
                        .font(.body(15, .bold))
                }
                .foregroundStyle(Color.brandTeal)
            }
            if !isFriends {
                Button { dismiss(); sendLink() } label: {
                    Label(sp.t(en: "Not next to you? Send a link", ro: "Nu e lângă tine? Trimite un link"), systemImage: "link")
                        .font(.body(15, .bold))
                }
                .foregroundStyle(.white)
            }
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LinearGradient(colors: [.brandNavy, .brandBlue], startPoint: .top, endPoint: .bottom).ignoresSafeArea())
        .sheet(isPresented: Binding(get: { qrLink != nil }, set: { if !$0 { qrLink = nil } })) {
            if let qrLink { InviteQRView(link: qrLink).presentationDetents([.large]) }
        }
        .onAppear { shaker.start { if phase == .ready { shook() } }; BumpToFriend.shared.addFriendScreen(true) }
        .onDisappear { shaker.stop(); BumpToFriend.shared.addFriendScreen(false) }
    }

    private var isFriends: Bool { if case .friends = phase { true } else { false } }

    private var icon: String {
        switch phase {
        case .friends: "person.2.fill"
        case .nobody, .failed, .declined: "hand.raised.fill"
        case .found, .confirming: "person.crop.circle.badge.questionmark"
        default: "iphone.radiowaves.left.and.right"
        }
    }

    private func title(_ sp: Speech) -> String {
        switch phase {
        case .ready: sp.t(en: "Shake together", ro: "Scuturați împreună")
        case .searching: sp.t(en: "Looking…", ro: "Căutăm…")
        case .found(let p): p.count == 1 ? sp.t(en: "Found \(p[0].name)", ro: "L-am găsit pe \(p[0].name)")
                                         : sp.t(en: "Who's your friend?", ro: "Cine e prietenul tău?")
        case .confirming(let p): sp.t(en: "Waiting for \(p.name)", ro: "Așteptăm pe \(p.name)")
        case .friends(let n): sp.t(en: "You and \(n) are friends", ro: "Tu și \(n) sunteți prieteni")
        case .nobody: sp.t(en: "Nobody found", ro: "N-am găsit pe nimeni")
        case .declined(let n): sp.t(en: "\(n) didn't confirm", ro: "\(n) n-a confirmat")
        case .failed: sp.t(en: "No connection", ro: "Fără conexiune")
        }
    }

    private func subtitle(_ sp: Speech) -> String {
        switch phase {
        case .ready: sp.t(en: "Both of you open this screen and shake your phones at the same time. iPhone or Android, it doesn't matter.",
                          ro: "Deschideți amândoi ecranul acesta și scuturați telefoanele în același timp. iPhone sau Android, nu contează.")
        case .searching: sp.t(en: "Keep this screen open for a few seconds.", ro: "Ține ecranul deschis câteva secunde.")
        case .found(let p): p.count == 1 ? sp.t(en: "Tap to confirm. They confirm on their phone too.", ro: "Atinge ca să confirmi. Confirmă și el pe telefonul lui.")
                                         : sp.t(en: "Several people shook at the same time. Pick yours.", ro: "Au scuturat mai mulți în același timp. Alege-l pe al tău.")
        case .confirming: sp.t(en: "They need to confirm you on their phone.", ro: "Trebuie să te confirme și el pe telefonul lui.")
        case .friends: sp.t(en: "You can see each other on the map now.", ro: "Acum vă vedeți pe hartă.")
        case .nobody: sp.t(en: "Shake at the same moment, standing next to each other.", ro: "Scuturați în același moment, unul lângă altul.")
        case .declined: sp.t(en: "Shake again, or send a link instead.", ro: "Scuturați din nou sau trimite un link.")
        case .failed: sp.t(en: "Check your internet and try again.", ro: "Verifică internetul și încearcă din nou.")
        }
    }

    private func shook() {
        phase = .searching
        UIImpactFeedbackGenerator(style: .heavy).impactOccurred()
        let loc = CLLocationManager().location
        let fresh = loc.map { -$0.timestamp.timeIntervalSinceNow < 600 } ?? false
        Task {
            await model.connectServer()
            do {
                // Already friends: leave them out silently (the server does too); one new person left goes straight to confirm.
                let friendIds = Set(model.social.graph.friends.map { $0.id })
                let people = try await model.server.shake(lat: fresh ? loc?.coordinate.latitude : nil,
                                                          lon: fresh ? loc?.coordinate.longitude : nil,
                                                          accuracy: fresh ? loc?.horizontalAccuracy : nil)
                    .filter { !friendIds.contains($0.id) }
                phase = people.isEmpty ? .nobody : .found(people)
                if !people.isEmpty { UINotificationFeedbackGenerator().notificationOccurred(.success) }
            } catch { phase = .failed }
        }
    }

    private func confirm(_ p: PistioServer.ShakePerson) {
        phase = .confirming(p)
        Task {
            do {
                if let graph = try await model.server.pickShake(p.id) {
                    model.social.apply(server: graph)
                    phase = .friends(p.name)
                    UINotificationFeedbackGenerator().notificationOccurred(.success)
                } else {
                    phase = await alreadyFriends(p) ? .friends(p.name) : .declined(p.name)
                }
            } catch {
                // The answer can get lost (poor signal on a lift, a server hiccup) after the friendship
                // was made: check the friends list before saying it failed.
                phase = await alreadyFriends(p) ? .friends(p.name) : .failed
            }
        }
    }

    /// Re-reads the friends list from the server: true when [p] is a friend now.
    private func alreadyFriends(_ p: PistioServer.ShakePerson) async -> Bool {
        guard let graph = try? await model.server.social() else { return false }
        model.social.apply(server: graph)
        return graph.friends.contains { $0.id == p.id }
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
            Text(sp.t(en: "Scan with the camera", ro: "Scanează cu camera")).font(.display(28)).foregroundStyle(Color.brandInk)
            if let image = Self.qr(link) {
                Image(uiImage: image).interpolation(.none).resizable().scaledToFit()
                    .frame(maxWidth: 280).padding(16).background(Color.white).clipShape(RoundedRectangle(cornerRadius: 16))
            }
            Text(sp.t(en: "Your friend points their phone camera at this code. Without Pistio they get the download page; once it's installed, they open the link again (or scan again) and you're friends on both phones.",
                      ro: "Prietenul tău îndreaptă camera telefonului spre cod. Fără Pistio ajunge la pagina de descărcare; după instalare deschide din nou linkul (sau scanează iar) și sunteți prieteni pe ambele telefoane."))
                .font(.body(15)).multilineTextAlignment(.center).foregroundStyle(.secondary)
            Button(sp.t(en: "Done", ro: "Gata")) { dismiss() }.buttonStyle(.borderedProminent).tint(.brandBlue)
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
    private var peaks: [Date] = []
    private var lastShake = Date.distantPast
    private var above = false

    func start(_ onShake: @escaping @MainActor () -> Void) {
        guard motion.isAccelerometerAvailable else { return }
        motion.accelerometerUpdateInterval = 1.0 / 50
        motion.startAccelerometerUpdates(to: .main) { [weak self] data, _ in
            guard let self, let a = data?.acceleration else { return }
            let g = (a.x * a.x + a.y * a.y + a.z * a.z).squareRoot()
            let now = Date()
            // Count jolts, not samples: a jolt is the moment the force crosses 2.2 g.
            if g > 2.2 {
                if !self.above { self.peaks.append(now); self.above = true }
            } else if g < 1.5 {
                self.above = false
            }
            self.peaks.removeAll { now.timeIntervalSince($0) > 1 }
            if self.peaks.count >= 3 && now.timeIntervalSince(self.lastShake) > 3 {
                self.peaks.removeAll()
                self.lastShake = now
                onShake()
            }
        }
    }

    func stop() { motion.stopAccelerometerUpdates() }
}
