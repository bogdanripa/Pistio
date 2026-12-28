import SwiftUI
import AuthenticationServices
import Shared

/// The website's night sky: deep navy gradient, a scatter of stars, faint ridge lines.
struct NightSky: View {
    var body: some View {
        ZStack {
            LinearGradient(colors: [.brandNight, .brandNavy, Color(red: 10 / 255, green: 47 / 255, blue: 158 / 255)],
                           startPoint: .top, endPoint: .bottom)
            Canvas { ctx, size in
                var rng = SeededRandom(seed: 7)
                for _ in 0..<70 {
                    let x = rng.next() * size.width, y = rng.next() * size.height * 0.6
                    let r = 0.5 + rng.next() * 1.3
                    ctx.fill(Path(ellipseIn: CGRect(x: x, y: y, width: r * 2, height: r * 2)),
                             with: .color(.white.opacity(0.25 + rng.next() * 0.55)))
                }
                // Two faint mountain ridges across the lower half.
                for (i, base) in [0.62, 0.74].enumerated() {
                    var p = Path()
                    let h = size.height, w = size.width
                    p.move(to: CGPoint(x: 0, y: h * base))
                    let peaks: [(Double, Double)] = i == 0 ? [(0.18, -0.10), (0.34, -0.02), (0.55, -0.16), (0.78, -0.05), (1, -0.11)]
                                                           : [(0.12, -0.04), (0.40, -0.12), (0.63, -0.03), (0.86, -0.10), (1, -0.02)]
                    for (px, dy) in peaks { p.addLine(to: CGPoint(x: w * px, y: h * (base + dy))) }
                    p.addLine(to: CGPoint(x: w, y: h)); p.addLine(to: CGPoint(x: 0, y: h)); p.closeSubpath()
                    ctx.fill(p, with: .color(.white.opacity(i == 0 ? 0.035 : 0.05)))
                }
            }
        }
        .ignoresSafeArea()
    }
}

/// Small deterministic random numbers, so the stars don't jump on every redraw.
struct SeededRandom {
    private var state: UInt64
    init(seed: UInt64) { state = seed &* 6364136223846793005 &+ 1442695040888963407 }
    mutating func next() -> Double {
        state = state &* 6364136223846793005 &+ 1442695040888963407
        return Double((state >> 33) & 0xFFFFFF) / Double(0xFFFFFF)
    }
}

/// "Powered by" + La Monitori's logo on a white tile (their colours, readable on navy).
struct PoweredByLaMonitori: View {
    var dark = true
    var body: some View {
        HStack(spacing: 10) {
            Text("POWERED BY").font(.body(11, .bold)).tracking(1.6)
                .foregroundStyle(dark ? .white.opacity(0.7) : .secondary)
            Image("LaMonitori").resizable().scaledToFit().frame(height: 30)
                .padding(.horizontal, 8).padding(.vertical, 5)
                .background(RoundedRectangle(cornerRadius: 10).fill(.white))
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Powered by La Monitori")
    }
}

/// Cold-start splash (about 1.2 s): the logo rises in, then "powered by La Monitori".
struct SplashView: View {
    @State private var shown = false
    var body: some View {
        ZStack {
            NightSky()
            VStack(spacing: 0) {
                Spacer()
                Image("Logo").renderingMode(.template).resizable().scaledToFit().frame(height: 60).foregroundStyle(.white)
                    .scaleEffect(shown ? 1 : 0.85).opacity(shown ? 1 : 0)
                Text(texts.yourCrewYourRuns).font(.display(22)).foregroundStyle(Brand.glow).obliqueLikeTheSite().padding(.top, 18)
                    .opacity(shown ? 1 : 0)
                Spacer()
                PoweredByLaMonitori().opacity(shown ? 1 : 0).offset(y: shown ? 0 : 12).padding(.bottom, 40)
            }
        }
        .onAppear { withAnimation(.spring(response: 0.6, dampingFraction: 0.8)) { shown = true } }
        .environment(\.colorScheme, .dark) // the clock: NightWindow
    }
}

/// Sign in with Apple or Google, on the website's night sky with its poster headline.
struct SignInView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.scenePhase) private var phase
    @State private var reviewOpen = false
    @State private var linkCopied = false

    var body: some View { trackedBody.tracked("SignInView") }

    /// The invite takes the room of the text about the app on small phones, so the sign-in buttons stay on the first screen.
    private var invited: Bool { linkCopied || model.pendingInvite != nil }

    private var trackedBody: some View {
        ZStack {
            NightSky()
            // Small phones and Romanian (longer than English): first a smaller headline, then the page scrolls. Without
            // this the last lines were cut off with "…".
            ViewThatFits(in: .vertical) {
                content(headline: 64)
                content(headline: 50)
                if invited { content(headline: 50, about: false); content(headline: 36, about: false) }
                ScrollView { content(headline: invited ? 36 : 50, about: !invited) }
            }
        }
        .onAppear(perform: lookForLink)
        .onChange(of: phase) { _, now in if now == .active { lookForLink() } }
        .environment(\.colorScheme, .dark) // the clock: NightWindow
        .sheet(isPresented: $reviewOpen) { ReviewerSignInSheet().presentationDetents([.medium]) }
    }

    /// Whether a link was copied (the invite page does it on the way to the App Store). This doesn't read it, so iOS asks nothing.
    private func lookForLink() {
        UIPasteboard.general.detectPatterns(for: [.probableWebURL]) { found in
            let link = (try? found.get())?.contains(.probableWebURL) ?? false
            Task { @MainActor in linkCopied = link }
        }
    }

    private func content(headline: CGFloat, about: Bool = true) -> some View {
        let account = model.account
        return VStack(alignment: .leading, spacing: 0) {
            Image("Logo").renderingMode(.template).resizable().scaledToFit().frame(height: 40).foregroundStyle(.white)
                .accessibilityLabel("Pistio")
            Spacer(minLength: 24)
            Text(texts.skiSnowboardCompanion).font(.body(13, .bold)).tracking(2).foregroundStyle(Color.brandTeal)
            VStack(alignment: .leading, spacing: -6) {
                Text(texts.yourCrew).foregroundStyle(.white)
                Text(texts.yourRuns).foregroundStyle(Brand.glow)
                Text(texts.theWhole).foregroundStyle(.white)
                Text(texts.mountain).foregroundStyle(.white)
            }
            .font(.display(headline)).minimumScaleFactor(0.6).lineLimit(1)
            .obliqueLikeTheSite()
            .padding(.top, 30)
            if about {
                Text(texts.recordYourDayGetVoice)
                    .font(.body(16)).foregroundStyle(.white.opacity(0.8)).padding(.top, 14)
            }
            Spacer(minLength: 24)
            VStack(spacing: 12) {
                InviteAtSignIn(linkCopied: linkCopied)
                SignInWithAppleButton(.signIn) { account.configure($0) } onCompletion: { r in
                    account.signInWithApple(r)
                    Task { await model.connectServer() }
                }
                .signInWithAppleButtonStyle(.white)
                .frame(maxWidth: .infinity, minHeight: 52, maxHeight: 52)
                .clipShape(RoundedRectangle(cornerRadius: 26))
                .disabled(account.busy)
                Button {
                    Analytics.tap("sign_in_google")
                    Task { await account.signIn() }
                } label: {
                    HStack(spacing: 10) {
                        GoogleMark().frame(width: 18, height: 18)
                        Text(texts.signInWithGoogle).font(.system(size: 19, weight: .medium))
                    }
                    .frame(maxWidth: .infinity, minHeight: 52)
                    .background(Color.white, in: RoundedRectangle(cornerRadius: 26))
                    .foregroundStyle(.black)
                }
                .disabled(account.busy)
                if account.busy { ProgressView().tint(.white) }
                if let e = account.error {
                    Text(e).font(.footnote).foregroundStyle(Color(red: 1, green: 0.7, blue: 0.65)).multilineTextAlignment(.center)
                }
                // Store reviewers can't use Google sign-in: a quiet email/password way in for them.
                Button(model.speech.texts.appReviewerSignInWith) {
                    Analytics.tap("reviewer_sign_in")
                    reviewOpen = true
                }
                .font(.caption).foregroundStyle(.white.opacity(0.55))
                .disabled(account.busy)
                #if DEBUG || PISTIO_REPLAY
                Button("Developer sign-in (test builds only)") { Analytics.tap("developer_sign_in"); account.continueAsDeveloper() }
                    .font(.caption).foregroundStyle(.white.opacity(0.7))
                #endif
                Text(texts.whileYouSkiFriendsAtTheSame)
                    .font(.body(12)).foregroundStyle(.white.opacity(0.75)).multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true) // whole, never "…"
                    .frame(maxWidth: .infinity)
            }
            PoweredByLaMonitori().frame(maxWidth: .infinity).padding(.top, 18)
        }
        .padding(.horizontal, 28).padding(.vertical, 16)
    }
}

/// Above the sign-in buttons: who invited you, or, when a link was copied, a way to paste it. Apple's own Paste button is
/// the permission to read it.
private struct InviteAtSignIn: View {
    @Environment(AppModel.self) private var model
    let linkCopied: Bool
    @State private var wrong = false

    var body: some View {
        Group {
            if let link = model.pendingInvite, let text = Invites.shared.waiting(link: link, lang: model.speech.lang) {
                Label(text, systemImage: "person.2.fill")
                    .font(.body(16, .bold)).foregroundStyle(Color.brandTeal)
                    .frame(maxWidth: .infinity, alignment: .leading)
            } else if linkCopied {
                HStack(spacing: 12) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(texts.invitePasteTitle).font(.body(16, .bold)).foregroundStyle(.white)
                        Text(wrong ? texts.invitePasteWrong : texts.invitePasteText)
                            .font(.body(13)).foregroundStyle(.white.opacity(0.8))
                    }
                    .fixedSize(horizontal: false, vertical: true)
                    Spacer(minLength: 0)
                    // usage: AppModel.pasteInvite logs it
                    PasteButton(payloadType: String.self) { pasted in
                        Task { @MainActor in wrong = !model.pasteInvite(pasted.first ?? "") }
                    }
                    .buttonBorderShape(.capsule).controlSize(.large).tint(Color.brandBlue)
                }
                .padding(14)
                .background(.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 18))
            }
        }
    }
}

/// Email and password for the store reviewer account; errors show under the fields.
struct ReviewerSignInSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var email = ""
    @State private var password = ""
    @State private var error: String?
    @FocusState private var focus: Field?
    private enum Field { case email, password }

    var body: some View { trackedBody.tracked("ReviewerSignInSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let busy = model.account.busy
        let ready = !email.trimmingCharacters(in: .whitespaces).isEmpty && !password.isEmpty && !busy
        NavigationStack {
            Form {
                Section {
                    TextField("Email", text: $email)
                        .textContentType(.username).keyboardType(.emailAddress)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                        .focused($focus, equals: .email).submitLabel(.next)
                        .onSubmit { focus = .password }
                    SecureField(sp.texts.password, text: $password)
                        .textContentType(.password)
                        .focused($focus, equals: .password).submitLabel(.go)
                        .onSubmit { if ready { submit() } }
                } footer: {
                    if let error { Text(error).foregroundStyle(.red) }
                }
                .disabled(busy)
                Section {
                    Button { Analytics.tap("reviewer_submit"); submit() } label: {
                        HStack {
                            Text(sp.texts.signIn)
                            if busy { Spacer(); ProgressView() }
                        }
                    }
                    .disabled(!ready)
                }
            }
            .navigationTitle(sp.texts.reviewerSignIn)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(sp.texts.cancel) { Analytics.tap("reviewer_cancel"); dismiss() }.disabled(busy)
                }
            }
            .onChange(of: email) { error = nil }
            .onChange(of: password) { error = nil }
            .onAppear { focus = .email }
        }
    }

    private func submit() {
        error = nil
        Task {
            if let e = await model.account.signInReview(email: email, password: password, speech: model.speech) {
                error = e
            } else {
                dismiss()
                await model.connectServer()
            }
        }
    }
}

/// The four-colour Google "G", drawn so no image asset is needed.
struct GoogleMark: View {
    var body: some View {
        Canvas { ctx, size in
            let w = min(size.width, size.height)
            let line = w * 0.2
            let rect = CGRect(x: line / 2, y: line / 2, width: w - line, height: w - line)
            let center = CGPoint(x: rect.midX, y: rect.midY)
            func arc(_ from: Double, _ to: Double, _ color: Color) {
                var p = Path()
                p.addArc(center: center, radius: rect.width / 2, startAngle: .degrees(from), endAngle: .degrees(to), clockwise: false)
                ctx.stroke(p, with: .color(color), lineWidth: line)
            }
            arc(-40, 45, Color(red: 0.26, green: 0.52, blue: 0.96))   // blue
            arc(45, 140, Color(red: 0.20, green: 0.66, blue: 0.33))   // green
            arc(140, 215, Color(red: 0.98, green: 0.74, blue: 0.02))  // yellow
            arc(215, 320, Color(red: 0.92, green: 0.26, blue: 0.21))  // red
            var bar = Path()
            bar.move(to: center)
            bar.addLine(to: CGPoint(x: rect.maxX + line / 2, y: center.y))
            ctx.stroke(bar, with: .color(Color(red: 0.26, green: 0.52, blue: 0.96)), lineWidth: line)
        }
        .accessibilityHidden(true)
    }
}

extension View {
    /// The website's headline slant (`transform: skewY(-4deg)`, origin left): the line climbs to the right.
    /// Leave room above it: the right end rises by about 7% of the width.
    func obliqueLikeTheSite() -> some View {
        transformEffect(CGAffineTransform(a: 1, b: CGFloat(tan(-4 * Double.pi / 180)), c: 0, d: 1, tx: 0, ty: 0))
    }
}
