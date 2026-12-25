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
                    .onTapGesture { Analytics.tap("bump_dismiss"); if card.phase != .waiting && card.phase != .joining { dismissOrDecline(card) } }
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
                Button { Analytics.tap("bump_add_friend"); bump.confirm() } label: {
                    Label(sp.texts.addFriend, systemImage: "person.crop.circle.badge.plus")
                        .font(.body(18, .bold)).frame(maxWidth: .infinity).padding(.vertical, 12)
                        .background(RoundedRectangle(cornerRadius: 14).fill(Color.brandTeal))
                        .foregroundStyle(Color.brandNavy)
                }
                Button(sp.texts.notNow) { Analytics.tap("bump_not_now"); bump.decline() }
                    .font(.body(15, .bold)).foregroundStyle(.white.opacity(0.85))
            }
        case .waiting, .joining:
            ProgressView().tint(.white).padding(.vertical, 8)
        case .friends, .declined, .failed:
            Button(sp.texts.done) { Analytics.tap("bump_done"); bump.dismiss() }
                .buttonStyle(.borderedProminent).tint(.brandTeal).foregroundStyle(Color.brandNavy)
        }
    }

    private func dismissOrDecline(_ card: BumpToFriend.Card) {
        if card.phase == .ask { bump.decline() } else { bump.dismiss() }
    }

    private func title(_ c: BumpToFriend.Card, _ sp: Speech) -> String {
        switch c.phase {
        case .ask: sp.texts.addAsAFriend(name: c.name)
        case .waiting: sp.texts.waitingForWithName(name: c.name)
        case .joining: sp.texts.connecting
        case .friends: sp.texts.youAndAreNowFriendsWithName(name: c.name)
        case .declined: sp.texts.didntAddYou(name: c.name)
        case .failed: sp.texts.noConnection
        }
    }

    private func subtitle(_ c: BumpToFriend.Card, _ sp: Speech) -> String {
        switch c.phase {
        case .ask: sp.texts.youBumpedPhonesConfirmsOn(name: c.name)
        case .waiting: sp.texts.theyNeedToTapAdd
        case .joining: sp.texts.holdOnASecond
        case .friends: sp.texts.youCanSeeEachOther
        case .declined: sp.texts.bumpAgainOrSendA
        case .failed: sp.texts.checkYourInternetAndBump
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
