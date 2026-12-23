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
                        Text(sp.texts.startMySkiDayAutomatically)
                        Text(sp.texts.onYourFirstLiftWith)
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                }
            } header: { Text(sp.texts.skiDay) }
            Section {
                ForEach(NotifyType.entries.filter { $0.under.map { store.prefs.isOn(t: $0) } ?? true }, id: \.key) { k in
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
                    .padding(.leading, k.under == nil ? 0 : 20)
                    .disabled(!model.server.hasSession)
                }
            } header: {
                Text(sp.texts.tellMeAbout)
            } footer: {
                VStack(alignment: .leading, spacing: 6) {
                    Text(NotifyType.companion.needHelpNote(lang: sp.lang))
                    if store.failed { Text(sp.texts.couldntSaveThatTryAgain).foregroundStyle(.red) }
                }
            }
        }
        .navigationTitle(sp.texts.notifications)
        .task { await store.refresh() }
    }
}
