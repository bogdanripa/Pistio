import SwiftUI
import MapKit
import Shared

/// The one big button, on a night-sky card. Arriving at a ski area it greets you by name
/// ("Welcome to Madonna di Campiglio"). Asks for location the first time.
struct StartPanel: View {
    @Environment(AppModel.self) private var model
    /// Friends already skiing here today: they take the tagline's place.
    var skiing: [Friend] = []
    var onSkiingTap: ([Friend]) -> Void = { _ in }
    @State private var loggedSkiing = 0
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let sp = model.speech
        let exploring = model.autoResort.browsing
        let welcome = exploring ? nil : model.autoResort.welcome
        let name = welcome ?? model.map?.name
        // Large text: START goes under the words (beside them it left "MAYRHOFEN HIPPA…" a third of the width).
        let stacked = typeSize >= .xxxLarge
        let layout = stacked ? AnyLayout(VStackLayout(alignment: .leading, spacing: 12)) : AnyLayout(HStackLayout(spacing: 14))
        layout {
            VStack(alignment: .leading, spacing: 3) {
                Text((exploring ? sp.texts.exploring : welcome != nil ? sp.texts.welcomeToTitle : name != nil ? sp.texts.todayAt
                      : sp.texts.readyToRide).uppercased())
                    .font(.body(13, .bold)).tracking(1.5).foregroundStyle(Color.brandTeal)
                Text((name ?? sp.texts.letsGo).uppercased())
                    .font(.display(32)).foregroundStyle(.white).fitLines(2, scale: 0.6)
                    .fixedSize(horizontal: false, vertical: true)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility1) // bigger, a long name leaves no map on a small phone
                if skiing.isEmpty {
                    Text(sp.texts.runsLiftsSpeedAndWhere)
                        .font(.body(15)).foregroundStyle(.white.opacity(0.72))
                        .fixedSize(horizontal: false, vertical: true) // wraps, never "…" (iPhone SE, build 41)
                } else {
                    FriendsSkiingRow(skiing: skiing, onTap: onSkiingTap).padding(.vertical, 2)
                }
                // Only what will really happen: both need location "Always".
                if model.presence.monitoring {
                    Label(model.settings.autoStartDay ? sp.texts.startsByItselfOnYour
                            : sp.texts.wellRemindYouIfYou, systemImage: "bell.fill")
                        .font(.body(13, .bold)).foregroundStyle(Color.brandTeal)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if model.recorder.authorization == .denied {
                    Text(sp.texts.locationIsOffAllowItIn)
                        .font(.body(12)).foregroundStyle(Color.brandSignal)
                }
            }
            if !stacked { Spacer(minLength: 0) }
            // A glowing ring around a gradient disc: the one thing to press.
            Button {
                Analytics.tap("start_day")
                model.autoResort.dismissWelcome()
                model.recorder.startRecording()
                // Developer demo (launch with -demoDay YES): a made-up morning on the open map; adding
                // -demoMidLift YES stops it 45 s into a lift ride (the live track on a lift), -demoKeep YES makes
                // it a day like any other, saved in the Logbook.
                let midLift = UserDefaults.standard.bool(forKey: "demoMidLift")
                if UserDefaults.standard.bool(forKey: "demoDay") || midLift, let resort = model.map,
                   let here = model.recorder.lastPoint?.coordinate {
                    var demo = DemoDay.shared.track(map: resort, from: here, end: Date().epoch)
                    #if DEBUG
                    if ReelScene.on, let morning = ReelScene.morning(on: resort, to: here) { demo = morning }
                    #endif
                    model.recorder.loadDemo(midLift
                                            ? DemoDay.shared.midLift(track: demo, end: Date().epoch, into: 45) : demo,
                                            demo: !UserDefaults.standard.bool(forKey: "demoKeep"))
                }
            } label: {
                Text("START").font(.display(26)).tracking(1.5).foregroundStyle(.white)
                    .frame(width: 96, height: 96)
                    .background(Circle().fill(Brand.glow))
                    .padding(8)
                    .background(Circle().fill(Color.brandTeal.opacity(0.16)))
            }
            .buttonStyle(.plain)
            .accessibilityLabel(sp.texts.startRecording)
            .accessibilityIdentifier("startButton")
            .frame(maxWidth: stacked ? .infinity : nil)
        }
        .nightPanel()
        // Seen: logged once per change in how many (no names).
        .onChange(of: skiing.count, initial: true) { _, n in
            if n > 0, n != loggedSkiing { Diag.log("friends_skiing", "impression", ["n": n]) }
            loggedSkiing = n
        }
    }
}

extension View {
    /// Night-sky bottom panel shared by Start and the live day.
    func nightPanel() -> some View {
        padding(.horizontal, 22).padding(.vertical, 18)
            .background(Brand.hero, in: UnevenRoundedRectangle(topLeadingRadius: 30, topTrailingRadius: 30))
            .shadow(color: .black.opacity(0.25), radius: 12, y: -2)
    }
}
