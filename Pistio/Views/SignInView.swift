import SwiftUI
import AuthenticationServices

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
                Text(tr("YOUR CREW. YOUR RUNS.", "GAȘCA TA. PÂRTIA TA.")).font(.display(22)).foregroundStyle(Brand.glow).obliqueLikeTheSite().padding(.top, 18)
                    .opacity(shown ? 1 : 0)
                Spacer()
                PoweredByLaMonitori().opacity(shown ? 1 : 0).offset(y: shown ? 0 : 12).padding(.bottom, 40)
            }
        }
        .onAppear { withAnimation(.spring(response: 0.6, dampingFraction: 0.8)) { shown = true } }
        .preferredColorScheme(.dark)
    }
}

/// Sign in with Apple or Google, on the website's night sky with its poster headline.
struct SignInView: View {
    @Environment(AppModel.self) private var model
    @State private var reviewOpen = false

    var body: some View { trackedBody.tracked("SignInView") }

    @ViewBuilder private var trackedBody: some View {
        let account = model.account
        ZStack {
            NightSky()
            VStack(alignment: .leading, spacing: 0) {
                Image("Logo").renderingMode(.template).resizable().scaledToFit().frame(height: 40).foregroundStyle(.white)
                    .accessibilityLabel("Pistio")
                Spacer(minLength: 24)
                Text(tr("SKI & SNOWBOARD COMPANION", "PENTRU SCHI ȘI SNOWBOARD")).font(.body(13, .bold)).tracking(2).foregroundStyle(Color.brandTeal)
                VStack(alignment: .leading, spacing: -6) {
                    Text(tr("YOUR CREW.", "GAȘCA TA.")).foregroundStyle(.white)
                    Text(tr("YOUR RUNS.", "PÂRTIA TA.")).foregroundStyle(Brand.glow)
                    Text(tr("THE WHOLE", "TOT")).foregroundStyle(.white)
                    Text(tr("MOUNTAIN.", "MUNTELE.")).foregroundStyle(.white)
                }
                .font(.display(64)).minimumScaleFactor(0.6).lineLimit(1)
                .obliqueLikeTheSite()
                .padding(.top, 30)
                Text(tr("Record your day, get voice directions to any slope, and always know where your friends are.", "Îți înregistrezi ziua, vocea te duce la orice pârtie și știi mereu pe unde-ți sunt prietenii."))
                    .font(.body(16)).foregroundStyle(.white.opacity(0.8)).padding(.top, 14)
                Spacer(minLength: 24)
                VStack(spacing: 12) {
                    SignInWithAppleButton(.signIn) { account.configure($0) } onCompletion: { r in
                        account.signInWithApple(r)
                        Task { await model.connectServer() }
                    }
                    .signInWithAppleButtonStyle(.white)
                    .frame(maxWidth: .infinity, minHeight: 52, maxHeight: 52)
                    .clipShape(RoundedRectangle(cornerRadius: 26))
                    .disabled(account.busy)
                    Button {
                        Task { await account.signIn() }
                    } label: {
                        HStack(spacing: 10) {
                            GoogleMark().frame(width: 18, height: 18)
                            Text(tr("Sign in with Google", "Continuă cu Google")).font(.system(size: 19, weight: .medium))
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
                    Button(model.speech.t(en: "App reviewer? Sign in with email", ro: "Evaluator? Conectare cu email")) {
                        reviewOpen = true
                    }
                    .font(.caption).foregroundStyle(.white.opacity(0.55))
                    .disabled(account.busy)
                    #if DEBUG || PISTIO_REPLAY
                    Button("Developer sign-in (test builds only)") { account.continueAsDeveloper() }
                        .font(.caption).foregroundStyle(.white.opacity(0.7))
                    #endif
                    Text(tr("While you ski, friends at the same ski area as you see where you are. Off anytime in Settings.", "Cât schiezi, prietenii din aceeași zonă de schi văd unde ești. Oprești oricând din Setări."))
                        .font(.body(12)).foregroundStyle(.white.opacity(0.75)).multilineTextAlignment(.center)
                        .frame(maxWidth: .infinity)
                }
                PoweredByLaMonitori().frame(maxWidth: .infinity).padding(.top, 18)
            }
            .padding(.horizontal, 28).padding(.vertical, 16)
        }
        .preferredColorScheme(.dark)
        .sheet(isPresented: $reviewOpen) { ReviewerSignInSheet().presentationDetents([.medium]) }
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

    var body: some View {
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
                    SecureField(sp.t(en: "Password", ro: "Parolă"), text: $password)
                        .textContentType(.password)
                        .focused($focus, equals: .password).submitLabel(.go)
                        .onSubmit { if ready { submit() } }
                } footer: {
                    if let error { Text(error).foregroundStyle(.red) }
                }
                .disabled(busy)
                Section {
                    Button { submit() } label: {
                        HStack {
                            Text(sp.t(en: "Sign in", ro: "Conectare"))
                            if busy { Spacer(); ProgressView() }
                        }
                    }
                    .disabled(!ready)
                }
            }
            .navigationTitle(sp.t(en: "Reviewer sign-in", ro: "Conectare evaluator"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(sp.t(en: "Cancel", ro: "Anulează")) { dismiss() }.disabled(busy)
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
