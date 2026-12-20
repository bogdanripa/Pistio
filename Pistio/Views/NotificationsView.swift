import SwiftUI
import Shared

/// More > Notifications: one switch per kind (kept on the server, which checks it before every push), and the
/// ski day's automatic start (on this iPhone). "Need help" alerts always come through.
struct NotificationsView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        @Bindable var settings = model.settings
        let sp = model.speech
        let store = model.notificationSettings
        List {
            Section {
                Toggle(isOn: $settings.autoStartDay) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(sp.t(en: "Start my ski day automatically", ro: "Pornește ziua de schi automat"))
                        Text(sp.t(en: "On your first lift, with Undo. Pauses and stops by itself.", ro: "La primul teleschi, cu Anulează. Se oprește singură pe pauză și la final."))
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                }
            } header: { Text(sp.t(en: "Ski day", ro: "Ziua de schi")) }
            Section {
                ForEach(NotificationPrefs.companion.kinds(s: sp), id: \.key) { k in
                    Toggle(isOn: Binding(get: { store.prefs.get(key: k.key) }, set: { on in
                        if k.key == "friendDays" {
                            model.settings.notifyFriendDays = on
                            UserDefaults.standard.set(true, forKey: "notifyFriendDaysSynced")
                        }
                        Task { await store.set(k.key, on) }
                    })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(k.title)
                            Text(k.detail).font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                    .disabled(!model.server.hasSession)
                }
            } header: {
                Text(sp.t(en: "Tell me about", ro: "Anunță-mă despre"))
            } footer: {
                VStack(alignment: .leading, spacing: 6) {
                    Text(sp.t(en: "Need help alerts always come through.", ro: "Alertele „Am nevoie de ajutor” vin mereu."))
                    if store.failed { Text(sp.t(en: "Couldn't save that. Try again when you're online.", ro: "Nu s-a putut salva. Încearcă din nou când ai internet.")).foregroundStyle(.red) }
                }
            }
        }
        .navigationTitle(sp.t(en: "Notifications", ro: "Notificări"))
        .task { await store.refresh() }
    }
}
