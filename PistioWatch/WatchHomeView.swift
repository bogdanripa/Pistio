import SwiftUI

struct WatchHomeView: View {
    @Environment(PhoneLink.self) private var link

    private let blue = Color(red: 0, green: 0x45 / 255, blue: 0xFB / 255)
    private let teal = Color(red: 0, green: 0xD8 / 255, blue: 0xCC / 255)

    var body: some View {
        let s = link.state
        ScrollView {
            VStack(spacing: 6) {
                if !s.signedIn {
                    Text(link.reachable ? "Sign in on your iPhone" : "Open Pistio on your iPhone")
                        .multilineTextAlignment(.center)
                } else if s.navigating {
                    navigating(s)
                } else {
                    idle(s)
                }
                HStack(spacing: 8) {
                    TextFieldLink(prompt: Text("Where to?")) {
                        Image(systemName: "mic.fill")
                    } onSubmit: { text in
                        link.sendVoice(text)
                    }
                    .tint(blue)
                    .accessibilityLabel("Speak to Pistio")
                    if s.navigating {
                        Button { link.send(.stopNavigation) } label: { Image(systemName: "xmark") }
                            .accessibilityLabel("Stop navigation")
                    } else if s.recording {
                        Button { link.send(.stopRecording) } label: { Image(systemName: "stop.fill") }
                            .tint(.red)
                            .accessibilityLabel("Stop recording")
                    } else if s.signedIn {
                        Button { link.send(.startRecording) } label: { Image(systemName: "record.circle") }
                            .accessibilityLabel("Start recording")
                    }
                }
                .padding(.top, 4)
            }
            .frame(maxWidth: .infinity)
        }
        .navigationTitle(s.resort ?? "Pistio")
    }

    @ViewBuilder
    private func navigating(_ s: WatchSnapshot) -> some View {
        if s.offRoute {
            Text("Off route").font(.headline).foregroundStyle(.orange)
        } else {
            Image(systemName: symbol(s.nextTurn))
                .font(.system(size: 34, weight: .bold))
                .foregroundStyle(teal)
            if let d = s.distanceToNext {
                Text(distance(d)).font(.title3.bold().monospacedDigit())
            }
            Text(s.nextShort ?? s.nextText ?? "Follow the route")
                .font(.footnote).multilineTextAlignment(.center).lineLimit(3)
            if let r = s.remainingSeconds {
                Text("\(max(1, Int((r / 60).rounded()))) min to \(s.destination ?? "go")")
                    .font(.caption2).foregroundStyle(.secondary)
            }
        }
        Button { link.send(.repeatInstruction) } label: { Label("Repeat", systemImage: "speaker.wave.2") }
            .font(.caption)
    }

    @ViewBuilder
    private func idle(_ s: WatchSnapshot) -> some View {
        if s.recording {
            Text(activity(s.activity)).font(.headline).foregroundStyle(teal)
            Text("\(s.runs) runs · \(Int(s.verticalMetres.rounded())) m").font(.body.monospacedDigit())
            Text("Top \(Int((s.topSpeed * 3.6).rounded())) km/h").font(.caption2).foregroundStyle(.secondary)
        } else {
            Text("Say “take me to slope 32”")
                .font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
        }
    }

    private func activity(_ a: String?) -> String {
        switch a { case "LIFT": "On the lift"; case "SKIING": "Skiing"; default: "Recording" }
    }

    private func distance(_ m: Double) -> String {
        m >= 1000 ? String(format: "%.1f km", m / 1000) : "\(Int((m / 10).rounded() * 10)) m"
    }

    private func symbol(_ turn: String?) -> String {
        switch turn {
        case "LEFT": "arrow.turn.up.left"
        case "RIGHT": "arrow.turn.up.right"
        case "KEEP_LEFT": "arrow.up.left"
        case "KEEP_RIGHT": "arrow.up.right"
        default: "arrow.up"
        }
    }
}
