import SwiftUI
import Shared

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var confirmDelete = false

    var body: some View {
        @Bindable var settings = model.settings
        NavigationStack {
            Form {
                Section("You") {
                    MyPhotoRow()
                    TextField("Display name", text: $settings.displayName)
                    Picker("Ability", selection: Binding(get: { settings.ability }, set: { settings.setLevel($0) })) {
                        ForEach(AppSettings.Ability.allCases) { Text($0.label).tag($0) }
                    }
                }
                Section {
                    RoutePrefsRows()
                } header: {
                    Text("Slopes on my routes")
                } footer: {
                    Text("\"Avoid\" keeps a colour off your routes unless there's no other way (then Pistio warns you). \"Rather not\" takes it only when it saves a lot of time.")
                }
                Section {
                    // The ski area follows where you are; nothing to pick.
                    LabeledContent("Here", value: model.resorts.currentInfo?.name ?? "Not at a ski area")
                    if let info = model.resorts.currentInfo {
                        Button("Refresh map data") { Task { await model.resorts.select(info, forceRefresh: true) } }
                    }
                    Stepper("Lifts close at \(settings.liftsCloseHour):00", value: $settings.liftsCloseHour, in: 12...22)
                } header: {
                    Text("Ski area")
                } footer: {
                    Text("Pistio opens the ski area you're in by itself. Areas you've been to work offline. \(model.map?.attribution ?? "Map data © OpenStreetMap contributors (ODbL)")")
                }
                Section {
                    Toggle("Share my live location with friends", isOn: $settings.shareLiveLocation)
                    Toggle("Help improve the map with my tracks", isOn: $settings.contributeTraces)
                } header: {
                    Text("Privacy")
                } footer: {
                    Text("Both are on by default. Your live location goes only to your Pistio friends (or just your crew on a trip), and only while you're recording a ski day. Map tracks are anonymous: runs and lifts without your name. Turn either off here any time.")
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
                    Section {
                        LabeledContent("Google", value: a.email ?? a.name ?? "Signed in")
                        Button("Sign out", role: .destructive) {
                            model.navigator.stop()
                            model.account.signOut()
                            dismiss()
                        }
                        Button("Delete account", role: .destructive) { confirmDelete = true }
                    } header: {
                        Text("Account")
                    } footer: {
                        Text("Deleting your account signs you out and erases everything Pistio keeps on this iPhone.")
                    }
                }
                Section("Pilot") {
                    Toggle("Moderator mode", isOn: $settings.moderatorMode)
                }
            }
            .navigationTitle("Settings")
            .alert("Delete your account?", isPresented: $confirmDelete) {
                Button("Delete", role: .destructive) {
                    Task { await model.deleteAccount() }
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("This signs you out of Google and erases everything Pistio keeps on this iPhone: your logbook and ski days, "
                     + "friends, crew, unsent reports and settings. It can't be undone. Data you shared with others is handled "
                     + "as described in the privacy policy; email pistio@bogdanripa.com to have it removed.")
            }
            .toolbar { Button("Done") { dismiss() } }
        }
    }
}

/// Shown after "Delete account" until Pistio is opened again.
struct AccountDeletedView: View {
    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: "checkmark.circle").font(.system(size: 56)).foregroundStyle(.secondary)
            Text("Your account is deleted").font(.title2.bold())
            Text("Pistio signed you out, removed its access to your Google account and erased its data on this iPhone. "
                 + "Next time you open Pistio it starts fresh. To delete anything you shared with friends or the map, "
                 + "email pistio@bogdanripa.com from your Google address.")
                .multilineTextAlignment(.center).foregroundStyle(.secondary)
            Link("Email pistio@bogdanripa.com", destination: URL(string: "mailto:pistio@bogdanripa.com?subject=Delete%20my%20Pistio%20data")!)
            Link("Privacy policy", destination: AppModel.privacyURL)
        }
        .padding(32)
    }
}
