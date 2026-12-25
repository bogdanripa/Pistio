import AppIntents
import Shared

// Siri, Shortcuts and the Action button. "Hey Siri, navigate with Pistio" → "Where to?" →
// "slope 32". Works with AirPods and from the lock screen; the answer is read out by Siri
// and then Pistio's own guidance takes over.

struct NavigateIntent: AppIntent {
    static let title: LocalizedStringResource = "Navigate with Pistio"
    static let description = IntentDescription("Get spoken directions to a slope, lift or restaurant.")

    @Parameter(title: "Destination", requestValueDialog: "Where to?")
    var destination: String

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        Diag.log("siri", "intent", ["name": UsageTrail.companion.snake(s: "Navigate")])
        let model = AppModel.shared
        await model.start()
        let reply = model.navigator.handleVoice("take me to \(destination)", speak: false)
        return .result(dialog: IntentDialog(stringLiteral: reply))
    }
}

struct AskPistioIntent: AppIntent {
    static let title: LocalizedStringResource = "Ask Pistio"
    static let description = IntentDescription("Ask anything Pistio understands: “how long”, “repeat”, “where am I”, “stop recording”.")

    @Parameter(title: "Request", requestValueDialog: "What would you like?")
    var request: String

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        Diag.log("siri", "intent", ["name": UsageTrail.companion.snake(s: "AskPistio")])
        let model = AppModel.shared
        await model.start()
        return .result(dialog: IntentDialog(stringLiteral: model.navigator.handleVoice(request, speak: false)))
    }
}

struct StopNavigationIntent: AppIntent {
    static let title: LocalizedStringResource = "Stop Pistio navigation"

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        Diag.log("siri", "intent", ["name": UsageTrail.companion.snake(s: "StopNavigation")])
        AppModel.shared.navigator.stop()
        return .result(dialog: "Navigation stopped.")
    }
}

struct StartRecordingIntent: AppIntent {
    static let title: LocalizedStringResource = "Start recording my ski day"

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        Diag.log("siri", "intent", ["name": UsageTrail.companion.snake(s: "StartRecording")])
        let model = AppModel.shared
        await model.start()
        if !model.recorder.isRecording { model.recorder.startRecording() }
        return .result(dialog: "Recording your ski day.")
    }
}

struct GroupStatusIntent: AppIntent {
    static let title: LocalizedStringResource = "Where is my group?"
    static let description = IntentDescription("Wait for your friends here: who's coming, who stopped, how long until you're all together.")

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        Diag.log("siri", "intent", ["name": UsageTrail.companion.snake(s: "GroupStatus")])
        let model = AppModel.shared
        await model.start()
        return .result(dialog: IntentDialog(stringLiteral: model.regroup.status()))
    }
}

struct PistioShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: NavigateIntent(),
                    phrases: ["Navigate with \(.applicationName)", "Take me somewhere with \(.applicationName)",
                              "\(.applicationName) directions"],
                    shortTitle: "Navigate", systemImageName: "location.north.line")
        AppShortcut(intent: GroupStatusIntent(),
                    phrases: ["Where's my group in \(.applicationName)", "Where is everyone in \(.applicationName)",
                              "Wait for my group with \(.applicationName)"],
                    shortTitle: "Where is my group", systemImageName: "person.3")
        AppShortcut(intent: AskPistioIntent(),
                    phrases: ["Ask \(.applicationName)"],
                    shortTitle: "Ask Pistio", systemImageName: "mic")
        AppShortcut(intent: StopNavigationIntent(),
                    phrases: ["Stop \(.applicationName) navigation", "Stop navigating with \(.applicationName)"],
                    shortTitle: "Stop navigation", systemImageName: "xmark.circle")
        AppShortcut(intent: StartRecordingIntent(),
                    phrases: ["Start recording with \(.applicationName)", "Start my ski day in \(.applicationName)"],
                    shortTitle: "Start recording", systemImageName: "record.circle")
    }
}
