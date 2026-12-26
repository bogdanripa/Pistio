import SwiftUI
import Shared

/// "Skiing is better with friends": the card on Ski, the empty Friends list and the prompt after a finished day.
/// When each shows is the shared `FriendNudge` policy (see FriendNudgeController).

/// Three skiers, one of them you, and a "+": the nudge's picture.
struct FriendsIllustration: View {
    var size: CGFloat = 120

    var body: some View {
        let small = size * 0.42, big = size * 0.56
        ZStack {
            Circle().fill(Color.brandTeal.opacity(0.18)).frame(width: size, height: size)
            person("person.fill", fill: .brandBlue, d: small).offset(x: -size * 0.3, y: size * 0.1)
            person("person.fill", fill: .brandNavy, d: small).offset(x: size * 0.3, y: size * 0.1)
            person("figure.skiing.downhill", fill: .brandTeal, d: big, ink: .brandNavy).offset(y: -size * 0.04)
            Image(systemName: "plus").font(.system(size: size * 0.13, weight: .black)).foregroundStyle(Color.brandNavy)
                .frame(width: size * 0.24, height: size * 0.24)
                .background(Circle().fill(.white))
                .overlay(Circle().stroke(Color.brandTeal, lineWidth: max(2, size * 0.02)))
                .offset(x: size * 0.24, y: -size * 0.3)
        }
        .frame(width: size * 1.15, height: size)
        .accessibilityHidden(true)
    }

    private func person(_ symbol: String, fill: Color, d: CGFloat, ink: Color = .white) -> some View {
        Image(systemName: symbol).font(.system(size: d * 0.46, weight: .bold)).foregroundStyle(ink)
            .frame(width: d, height: d)
            .background(Circle().fill(fill))
            .overlay(Circle().stroke(.white, lineWidth: max(2, d * 0.06)))
    }
}

/// The three ways to add a friend, one tap each: shake phones (right here), show a QR code (no Pistio yet),
/// or send an invite link (anywhere).
struct FriendNudgeActions: View {
    @Environment(AppModel.self) private var model
    let place: FriendNudgePlace
    /// On the blue card / night sheet (true) or on a light list (false).
    var onDark = true
    /// Any of the three was tapped (the after-day sheet then counts it as answered).
    var onAction: () -> Void = {}
    /// Opens the page's shake screen (shakeScreen).
    @Binding var shaking: Bool
    @State private var qrLink: String?
    @State private var message: String?

    var body: some View {
        let sp = model.speech
        HStack(spacing: 8) {
            action(sp.texts.shake, "iphone.radiowaves.left.and.right", primary: true) {
                Analytics.tap("friend_nudge_shake"); model.friendNudge.tapped("shake", place); shaking = true
            }
            action(sp.texts.myQr, "qrcode") {
                Analytics.tap("friend_nudge_qr"); model.friendNudge.tapped("qr", place)
                qrLink = model.social.createInvite(meId: model.userId, meName: model.settings.displayName, group: nil, resortId: model.map?.id).link
            }
            action(sp.texts.sendLink, "square.and.arrow.up") {
                Analytics.tap("friend_nudge_link"); model.friendNudge.tapped("link", place); shareLink()
            }
        }
        .sheet(isPresented: Binding(get: { qrLink != nil }, set: { if !$0 { qrLink = nil } })) {
            if let qrLink { InviteQRView(link: qrLink).presentationDetents([.large]) }
        }
        .sheet(isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
            if let message { ShareSheet(items: [message], what: "invite").presentationDetents([.medium, .large]) }
        }
    }

    private func action(_ title: String, _ icon: String, primary: Bool = false, _ run: @escaping () -> Void) -> some View {
        // usage: logged by the caller
        Button { onAction(); run() } label: {
            VStack(spacing: 4) {
                Image(systemName: icon).font(.system(size: 19, weight: .bold))
                Text(title).font(.body(13, .heavy)).multilineTextAlignment(.center).fitLines(2, scale: 0.7)
            }
            .frame(maxWidth: .infinity, minHeight: 56)
            .foregroundStyle(primary ? Color.brandNavy : onDark ? .white : Color.brandInk)
            .background(RoundedRectangle(cornerRadius: 14).fill(primary ? Color.brandTeal : onDark ? .white.opacity(0.16) : Color.brandSoft))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(onDark && !primary ? .white.opacity(0.28) : .clear, lineWidth: 1))
            .contentShape(RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(.plain)
    }

    private func shareLink() {
        let r = model.social.createInvite(meId: model.userId, meName: model.settings.displayName, group: nil, resortId: model.map?.id)
        message = Invites.shared.message(invite: r.invite, link: r.link, lang: model.speech.lang)
    }
}

/// On the Ski home screen above Start, with fewer than two friends and not while recording. Dismissible; it
/// comes back after a few days.
struct FriendNudgeCard: View {
    @Environment(AppModel.self) private var model
    @Binding var shaking: Bool

    var body: some View {
        let copy = model.friendNudge.copy(.home)
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top, spacing: 10) {
                FriendsIllustration(size: 54)
                VStack(alignment: .leading, spacing: 3) {
                    Text(copy.title.uppercased()).font(.display(22)).foregroundStyle(.white)
                        .lineLimit(2).minimumScaleFactor(0.8).fixedSize(horizontal: false, vertical: true)
                    Text(copy.text).font(.body(13)).foregroundStyle(.white.opacity(0.88))
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 18)
            }
            FriendNudgeActions(place: .home, shaking: $shaking)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            ZStack {
                LinearGradient(colors: [.brandBlue, Color(red: 10 / 255, green: 47 / 255, blue: 158 / 255)], startPoint: .topLeading, endPoint: .bottomTrailing)
                Ridge(mirrored: true, top: 0.45, scale: 0.6).fill(.white.opacity(0.07))
            }
            .clipShape(RoundedRectangle(cornerRadius: 22))
        }
        .overlay(alignment: .topTrailing) {
            Button {
                Analytics.tap("friend_nudge_close")
                withAnimation { model.friendNudge.dismissed(.home) }
            } label: {
                Image(systemName: "xmark").font(.system(size: 13, weight: .bold)).foregroundStyle(.white)
                    .frame(width: 28, height: 28).background(Circle().fill(.white.opacity(0.2)))
            }
            .padding(10)
            .accessibilityLabel(model.speech.texts.notNow)
        }
        .shadow(color: .black.opacity(0.25), radius: 10, y: 3)
        .onAppear { model.friendNudge.shown(.home) }
    }
}

/// The empty Friends list: a picture, why, and the three ways to add someone.
struct FriendsEmptyState: View {
    @Environment(AppModel.self) private var model
    @Binding var shaking: Bool

    var body: some View {
        let sp = model.speech
        let copy = model.friendNudge.copy(.friends)
        VStack(spacing: 14) {
            FriendsIllustration(size: 116).padding(.top, 6)
            Text(copy.title.uppercased()).font(.display(28)).foregroundStyle(Color.brandInk).multilineTextAlignment(.center)
            Text(copy.text).font(.body(15)).foregroundStyle(Color(uiColor: .secondaryLabel)).multilineTextAlignment(.center)
            FriendNudgeActions(place: .friends, onDark: false, shaking: $shaking)
            Text(sp.texts.nextToYouShakeNo)
                .font(.body(12)).foregroundStyle(Color(uiColor: .secondaryLabel)).multilineTextAlignment(.center)
        }
        .padding(.vertical, 18).padding(.horizontal, 16)
        .frame(maxWidth: .infinity)
        .onAppear { model.friendNudge.shown(.friends) }
    }
}

/// After a finished day: "Who did you ski with today?".
struct AfterDayFriendsSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var answered = false
    @State private var shaking = false

    var body: some View { trackedBody.tracked("AfterDayFriendsSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let copy = model.friendNudge.copy(.afterDay)
        VStack(spacing: 16) {
            FriendsIllustration(size: 110).padding(.top, 8)
            Text(copy.title.uppercased()).font(.display(30)).foregroundStyle(.white).multilineTextAlignment(.center)
            Text(copy.text).font(.body(15)).foregroundStyle(.white.opacity(0.85)).multilineTextAlignment(.center)
            FriendNudgeActions(place: .afterDay, onAction: { answered = true }, shaking: $shaking)
            Button(sp.texts.notNow) {
                Analytics.tap("friend_nudge_not_now")
                answered = true
                model.friendNudge.dismissed(.afterDay)
                dismiss()
            }
            .font(.body(15, .bold)).foregroundStyle(.white.opacity(0.8))
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Brand.hero.ignoresSafeArea())
        .shakeScreen($shaking)
        .onAppear { model.friendNudge.shown(.afterDay) }
        .onDisappear {
            // Swiped away without choosing: a dismissal too.
            if !answered { model.friendNudge.dismissed(.afterDay) }
        }
    }
}
