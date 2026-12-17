import SwiftUI
import Shared

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        @Bindable var settings = model.settings
        NavigationStack {
            Form {
                Section("You") {
                    TextField("Display name", text: $settings.displayName)
                    Picker("Ability", selection: $settings.ability) {
                        ForEach(AppSettings.Ability.allCases) { Text($0.label).tag($0) }
                    }
                }
                Section {
                    ForEach(model.resorts.downloaded + model.resorts.presets.filter { p in
                        !model.resorts.downloaded.contains(p)
                    }) { r in
                        Button {
                            Task { await model.resorts.select(r) }
                        } label: {
                            HStack {
                                Text(r.name)
                                Spacer()
                                if model.resorts.currentInfo == r { Image(systemName: "checkmark") }
                            }
                        }
                    }
                    if let info = model.resorts.currentInfo {
                        Button("Refresh map data") { Task { await model.resorts.select(info, forceRefresh: true) } }
                    }
                    Stepper("Lifts close at \(settings.liftsCloseHour):00", value: $settings.liftsCloseHour, in: 12...22)
                } header: {
                    Text("Ski area")
                } footer: {
                    Text("Downloaded areas work offline. \(model.map?.attribution ?? "Map data © OpenStreetMap contributors (ODbL)")")
                }
                Section {
                    Toggle("Share my live location with friends", isOn: $settings.shareLiveLocation)
                    Toggle("Help improve the map with my tracks", isOn: $settings.contributeTraces)
                } header: {
                    Text("Privacy")
                } footer: {
                    Text("Live location is shared only with the groups you choose, only while this is on.")
                }
                Section {
                    Toggle("Spoken guidance", isOn: $settings.voiceGuidance)
                    Picker("Language · Limba", selection: $settings.language) {
                        Text("Phone default").tag("system")
                        Text("English").tag("en")
                        Text("Română").tag("ro")
                    }
                } header: {
                    Text("Voice")
                } footer: {
                    Text("Pistio stays quiet until a junction or lift is coming up. Tap the mic, press your headset button while guiding, "
                         + "or say “Hey Siri, navigate with Pistio”. Try “take me to slope 32”, “repeat”, “how long”, “mute”.")
                }
                if let a = model.account.account {
                    Section("Account") {
                        LabeledContent("Google", value: a.email ?? a.name ?? "Signed in")
                        Button("Sign out", role: .destructive) {
                            model.navigator.stop()
                            model.account.signOut()
                            dismiss()
                        }
                    }
                }
                Section("Pilot") {
                    Toggle("Moderator mode", isOn: $settings.moderatorMode)
                }
            }
            .navigationTitle("Settings")
            .toolbar { Button("Done") { dismiss() } }
        }
    }
}
