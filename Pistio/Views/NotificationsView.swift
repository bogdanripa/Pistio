import SwiftUI
import Shared

/// More > Notifications: one switch per kind (kept on the server, which checks it before every push), and the
/// ski day's automatic start (on this iPhone). "Need help" alerts always come through.
struct NotificationsView: View {
    @Environment(AppModel.self) private var model

    var body: some View { trackedBody.tracked("NotificationsView") }

    @ViewBuilder private var trackedBody: some View {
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
                ForEach(NotifyType.entries, id: \.key) { k in
                    Toggle(isOn: Binding(get: { store.prefs.isOn(t: k) }, set: { on in
                        if k == .friendDays {
                            model.settings.notifyFriendDays = on
                            UserDefaults.standard.set(true, forKey: "notifyFriendDaysSynced")
                        }
                        if on { model.askForNotificationsIfNeeded() }
                        Task { await store.set(k, on) }
                    })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(k.title(lang: sp.lang))
                            Text(k.detail(lang: sp.lang)).font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                    .disabled(!model.server.hasSession)
                }
            } header: {
                Text(sp.t(en: "Tell me about", ro: "Anunță-mă despre"))
            } footer: {
                VStack(alignment: .leading, spacing: 6) {
                    Text(NotifyType.companion.needHelpNote(lang: sp.lang))
                    if store.failed { Text(sp.t(en: "Couldn't save that. Try again when you're online.", ro: "Nu s-a putut salva. Încearcă din nou când ai internet.")).foregroundStyle(.red) }
                }
            }
        }
        .navigationTitle(sp.t(en: "Notifications", ro: "Notificări"))
        .task { await store.refresh() }
    }
}
