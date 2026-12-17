import SwiftUI
import AuthenticationServices

/// Sign in with Google, or continue without an account (a local guest profile).
struct SignInView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let account = model.account
        VStack(spacing: 20) {
            Spacer()
            Image("Logo").resizable().scaledToFit().frame(height: 64).accessibilityLabel("Pistio")
            Text("Your crew, your runs, the whole mountain.").font(.title3).foregroundStyle(Color.brandNavy)
            Text("Record your days, find your way down by voice and meet your friends on the mountain.")
                .multilineTextAlignment(.center).foregroundStyle(.secondary)
                .padding(.horizontal)
            Spacer()
            SignInWithAppleButton(.signIn) { account.configure($0) } onCompletion: { r in
                account.signInWithApple(r)
                Task { await model.connectServer() }
            }
            .signInWithAppleButtonStyle(.black)
            .frame(maxWidth: .infinity, minHeight: 50, maxHeight: 50)
            .clipShape(RoundedRectangle(cornerRadius: 25))
            .disabled(account.busy)
            Button {
                Task { await account.signIn() }
            } label: {
                HStack(spacing: 12) {
                    GoogleMark().frame(width: 20, height: 20)
                    Text("Sign in with Google").font(.headline)
                }
                .frame(maxWidth: .infinity, minHeight: 50)
                .background(Color.white, in: RoundedRectangle(cornerRadius: 25))
                .overlay(RoundedRectangle(cornerRadius: 25).stroke(Color(white: 0.75)))
                .foregroundStyle(Color(white: 0.12))
            }
            .disabled(account.busy)
            if account.busy { ProgressView() }
            if let e = account.error { Text(e).font(.footnote).foregroundStyle(.red).multilineTextAlignment(.center) }
            #if DEBUG
            Button("Developer sign-in (debug builds only)") { account.continueAsDeveloper() }.font(.caption)
            if !account.isConfigured {
                Text("Add your Google client ids to Config/Secrets.xcconfig — see docs/google-sign-in.md.")
                    .font(.caption2).foregroundStyle(.secondary).multilineTextAlignment(.center)
            }
            #endif
            Text("We use the name and email from Apple or Google for your Pistio profile. While you ski, your live location is shared with your Pistio friends. Turn it off anytime in Settings.")
                .font(.caption).foregroundStyle(.secondary).multilineTextAlignment(.center)
        }
        .padding(28)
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
