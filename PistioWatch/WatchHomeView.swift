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
                    Text(link.reachable ? s.text("watchSignInOnYourIphone") : s.text("watchOpenPistioOnYourIphone"))
                        .multilineTextAlignment(.center)
                } else if s.navigating {
                    navigating(s)
                } else if s.groupWaiting {
                    group(s)
                } else {
                    idle(s)
                }
                HStack(spacing: 8) {
                    TextFieldLink(prompt: Text(s.text("whereTo"))) {
                        Image(systemName: "mic.fill")
                    } onSubmit: { text in
                        link.sendVoice(text)
                    }
                    .tint(blue)
                    .accessibilityLabel(s.text("speakToPistio"))
                    if s.navigating {
                        Button { link.send(.stopNavigation) } label: { Image(systemName: "xmark") }
                            .accessibilityLabel(s.text("stopNavigation"))
                    } else if s.groupWaiting {
                        Button { link.send(.groupStop) } label: { Image(systemName: "person.3.sequence") }
                            .accessibilityLabel(s.text("watchStopWaitingForTheGroup"))
                    } else if s.recording {
                        Button { link.send(.stopRecording) } label: { Image(systemName: "stop.fill") }
                            .tint(.red)
                            .accessibilityLabel(s.text("stopRecording"))
                    } else if s.signedIn {
                        Button { link.send(.startRecording) } label: { Image(systemName: "record.circle") }
                            .accessibilityLabel(s.text("startRecording"))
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
        if let f = s.following {
            Text(f).font(.caption2.bold()).foregroundStyle(teal).multilineTextAlignment(.center).lineLimit(2)
        }
        if s.offRoute {
            Text(s.text("offRoute")).font(.headline).foregroundStyle(.orange)
        } else {
            if s.rerouting == true {
                Text(s.text("rerouting")).font(.caption.bold()).foregroundStyle(.orange)
            }
            Image(systemName: symbol(s.nextTurn))
                .font(.system(size: 34, weight: .bold))
                .foregroundStyle(teal)
            if let d = s.distanceToNext {
                Text(distance(d)).font(.title3.bold().monospacedDigit())
            }
            Text(s.nextShort ?? s.nextText ?? s.text("followTheRoute"))
                .font(.footnote).multilineTextAlignment(.center).lineLimit(3)
            if let r = s.remainingSeconds {
                Text("\(max(1, Int((r / 60).rounded()))) min " + (s.destination.map { s.text("watchTo", ["place": $0]) } ?? s.text("watchToGo")))
                    .font(.caption2).foregroundStyle(.secondary)
            }
            // Only what's still ahead: lines drop off as they're done.
            ForEach(Array((s.upcoming ?? []).dropFirst().prefix(3).enumerated()), id: \.offset) { _, line in
                Text(s.text("watchThen", ["next": line])).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
            }
        }
        Button { link.send(.repeatInstruction) } label: { Label(s.text("watchRepeat"), systemImage: "speaker.wave.2") }
            .font(.caption)
    }

    @ViewBuilder
    private func group(_ s: WatchSnapshot) -> some View {
        Text(s.groupHere == s.groupTotal ? s.text("everyoneHereWithYou") : s.text("watchGroupHere", ["here": s.groupHere, "total": s.groupTotal]))
            .font(.headline).foregroundStyle(teal)
        if let t = s.groupTogetherIn, t > 0 {
            Text(s.text("allIn") + " ~\(max(1, Int((t / 60).rounded()))) min").font(.title3.bold())
        }
        if let c = s.groupConcern {
            Text(c).font(.footnote).foregroundStyle(.red).multilineTextAlignment(.center)
        }
    }

    @ViewBuilder
    private func idle(_ s: WatchSnapshot) -> some View {
        if s.recording {
            HStack(spacing: 4) {
                // On a lift: that lift's icon (a gondola, a chair…), the same outline as on the phone's map.
                if let lift = s.lift { LiftAsset(kind: lift).frame(width: 18, height: 18) }
                Text(activity(s))
            }
            .font(.headline).foregroundStyle(teal)
            Text("\(s.text("runsCount", count: s.runs)) · \(String(format: "%.1f km", (s.skiedMetres ?? 0) / 1000))").font(.body.monospacedDigit())
            Text("↓ \(Int(s.verticalMetres.rounded())) m · \(s.text("maxShort")) \(Int((s.topSpeed * 3.6).rounded())) km/h").font(.caption2).foregroundStyle(.secondary)
            Button { link.send(s.paused ? .resumeRecording : .pauseRecording) } label: {
                Label(s.paused ? s.text("watchResume") : s.text("pause"), systemImage: s.paused ? "play.fill" : "pause.fill")
            }
            .font(.footnote)
        } else {
            Text(s.text("watchSayTakeMeToSlope"))
                .font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
            Button { link.send(.groupStart) } label: { Label(s.text("waitForTheGroup"), systemImage: "person.3") }
                .font(.footnote)
        }
    }

    private func activity(_ s: WatchSnapshot) -> String {
        if let status = s.status { return status }
        if s.paused { return s.text("watchPaused") }
        return switch s.activity { case "LIFT": s.text("onTheChairlift"); case "SKIING": s.text("onTheSlope"); default: s.text("isRecording") }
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

/// A lift's icon from the shared template assets (LiftIconAssets: `lift_gondola`, `lift_chair`, `lift_cable_car`,
/// `lift_drag`, `lift_generic`), tinted by the foreground style. An unknown kind shows the generic lift.
struct LiftAsset: View {
    let kind: String
    var body: some View {
        let known = ["gondola", "chair", "cable_car", "drag", "generic"]
        Image("lift_" + (known.contains(kind) ? kind : "generic")).renderingMode(.template).resizable().scaledToFit()
    }
}
