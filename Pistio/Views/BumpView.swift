import SwiftUI
import Shared

/// The bump card, over whatever screen is open: two avatars meet with a ripple, then "Add Anca?" (one
/// tap), and "You and Anca are now friends" on both phones.
struct BumpView: View {
    @Environment(AppModel.self) private var model
    let bump: BumpToFriend

    var body: some View { trackedBody.tracked("BumpView") }

    @ViewBuilder private var trackedBody: some View {
        ZStack {
            if let card = bump.card {
                Color.black.opacity(0.45).ignoresSafeArea()
                    .onTapGesture { if card.phase != .waiting && card.phase != .joining { dismissOrDecline(card) } }
                    .transition(.opacity)
                content(card)
                    .padding(.horizontal, 22)
                    .transition(.scale(scale: 0.85).combined(with: .opacity))
            }
        }
        .animation(.spring(duration: 0.5, bounce: 0.3), value: bump.card)
    }

    private func content(_ card: BumpToFriend.Card) -> some View {
        let sp = model.speech
        return VStack(spacing: 16) {
            BumpAnimation(me: model.settings.displayName, mePicture: model.account.account?.pictureUrl,
                          them: card.name, themPicture: card.picture, joined: card.phase == .friends)
                .padding(.top, 6)
            Text(title(card, sp)).font(.display(28)).foregroundStyle(.white).multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            Text(subtitle(card, sp)).font(.body(15)).foregroundStyle(.white.opacity(0.8)).multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            buttons(card, sp)
        }
        .padding(24)
        .frame(maxWidth: 380)
        .background(
            RoundedRectangle(cornerRadius: 28, style: .continuous)
                .fill(LinearGradient(colors: [.brandNavy, .brandBlue], startPoint: .top, endPoint: .bottom))
                .shadow(color: .black.opacity(0.35), radius: 24, y: 10)
        )
    }

    @ViewBuilder
    private func buttons(_ card: BumpToFriend.Card, _ sp: Speech) -> some View {
        switch card.phase {
        case .ask:
            VStack(spacing: 10) {
                Button { bump.confirm() } label: {
                    Label(sp.t(en: "Add friend", ro: "Adaugă prieten"), systemImage: "person.crop.circle.badge.plus")
                        .font(.body(18, .bold)).frame(maxWidth: .infinity).padding(.vertical, 12)
                        .background(RoundedRectangle(cornerRadius: 14).fill(Color.brandTeal))
                        .foregroundStyle(Color.brandNavy)
                }
                Button(sp.t(en: "Not now", ro: "Nu acum")) { bump.decline() }
                    .font(.body(15, .bold)).foregroundStyle(.white.opacity(0.85))
            }
        case .waiting, .joining:
            ProgressView().tint(.white).padding(.vertical, 8)
        case .friends, .declined, .failed:
            Button(sp.t(en: "Done", ro: "Gata")) { bump.dismiss() }
                .buttonStyle(.borderedProminent).tint(.brandTeal).foregroundStyle(Color.brandNavy)
        }
    }

    private func dismissOrDecline(_ card: BumpToFriend.Card) {
        if card.phase == .ask { bump.decline() } else { bump.dismiss() }
    }

    private func title(_ c: BumpToFriend.Card, _ sp: Speech) -> String {
        switch c.phase {
        case .ask: sp.t(en: "Add \(c.name) as a friend?", ro: "Devii prieten cu \(c.name)?")
        case .waiting: sp.t(en: "Waiting for \(c.name)", ro: "Așteptăm pe \(c.name)")
        case .joining: sp.t(en: "Connecting…", ro: "Vă conectăm…")
        case .friends: sp.t(en: "You and \(c.name) are now friends", ro: "Tu și \(c.name) sunteți acum prieteni")
        case .declined: sp.t(en: "\(c.name) didn't add you", ro: "\(c.name) n-a confirmat")
        case .failed: sp.t(en: "No connection", ro: "Fără conexiune")
        }
    }

    private func subtitle(_ c: BumpToFriend.Card, _ sp: Speech) -> String {
        switch c.phase {
        case .ask: sp.t(en: "You bumped phones. \(c.name) confirms on their phone too.",
                        ro: "Ați atins telefoanele. Confirmă și \(c.name) pe telefonul lui.")
        case .waiting: sp.t(en: "They need to tap Add on their phone.", ro: "Trebuie să atingă Adaugă pe telefonul lui.")
        case .joining: sp.t(en: "Hold on a second.", ro: "O secundă.")
        case .friends: sp.t(en: "You can see each other on the map now.", ro: "Acum vă vedeți pe hartă.")
        case .declined: sp.t(en: "Bump again, or send a link instead.", ro: "Atingeți telefoanele din nou sau trimite un link.")
        case .failed: sp.t(en: "Check your internet and bump again.", ro: "Verifică internetul și atingeți telefoanele din nou.")
        }
    }
}

/// Two avatars slide in and touch with a ripple (the bump); once friends they overlap with a check.
private struct BumpAnimation: View {
    let me: String
    let mePicture: String?
    let them: String
    let themPicture: String?
    let joined: Bool
    @State private var met = false
    @State private var ripple = false

    var body: some View {
        ZStack {
            Circle().stroke(Color.brandTeal, lineWidth: 3)
                .frame(width: 90, height: 90)
                .scaleEffect(ripple ? 2.1 : 0.6)
                .opacity(ripple ? 0 : 0.9)
            Avatar(name: me, picture: mePicture, size: 78, ring: .white)
                .offset(x: met ? (joined ? -26 : -40) : -110)
                .rotationEffect(.degrees(met ? 0 : -12))
            Avatar(name: them, picture: themPicture, size: 78, ring: .brandTeal)
                .offset(x: met ? (joined ? 26 : 40) : 110)
                .rotationEffect(.degrees(met ? 0 : 12))
            if joined {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 30, weight: .bold))
                    .foregroundStyle(Color.brandTeal, .white)
                    .background(Circle().fill(Color.brandNavy).padding(2))
                    .offset(y: 38)
                    .transition(.scale.combined(with: .opacity))
            }
        }
        .frame(height: 120)
        .frame(maxWidth: .infinity)
        .clipped()
        .animation(.spring(duration: 0.45, bounce: 0.45), value: joined)
        .onAppear {
            withAnimation(.spring(duration: 0.55, bounce: 0.5)) { met = true }
            withAnimation(.easeOut(duration: 0.9).delay(0.25)) { ripple = true }
        }
        .onChange(of: joined) { _, j in
            guard j else { return }
            ripple = false
            withAnimation(.easeOut(duration: 0.9)) { ripple = true }
        }
    }
}
