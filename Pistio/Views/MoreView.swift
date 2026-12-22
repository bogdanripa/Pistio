import SwiftUI
import Shared

/// Everything that isn't skiing: reminders, improving the map, settings.
struct MoreView: View {
    @Environment(AppModel.self) private var model
    @State private var showContribute = false
    @State private var showSettings = false
    @State private var showProblem = false

    var body: some View { trackedBody.tracked("MoreView") }

    @ViewBuilder private var trackedBody: some View {
        @Bindable var settings = model.settings
        let sp = model.speech
        NavigationStack {
            List {
                Section { HeroHeader(eyebrow: "Pistio", title: sp.texts.settingsCommunity) }
                    .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
                Section {
                    Toggle(sp.texts.remindMeToStartAnd,
                           isOn: $settings.skiDayReminders)
                        .onChange(of: settings.skiDayReminders) { _, on in
                            if on { model.presence.enable() } else { model.presence.refresh() }
                        }
                    if settings.skiDayReminders && !model.presence.hasAlwaysPermission {
                        Button(sp.texts.allowLocationAlways) { model.presence.enable() }
                    }
                } header: {
                    Text(sp.texts.skiDayReminders)
                } footer: {
                    Text(sp.texts.atHomePistioOnlyNotices
                         + " " + sp.texts.automaticStartMoreNotificationsAt)
                }
                Section {
                    NavigationLink { NotificationsView() } label: {
                        Label(sp.texts.notifications, systemImage: "bell.badge")
                    }
                    Button { showContribute = true } label: {
                        Label(sp.texts.improveTheMap, systemImage: "map")
                    }
                    Button { showProblem = true } label: {
                        Label(sp.texts.reportAProblem, systemImage: "flag")
                    }
                    Button { showSettings = true } label: {
                        Label(sp.texts.settings, systemImage: "gearshape")
                    }
                }
            }
            .toolbar(.hidden, for: .navigationBar)
        }
        .sheet(isPresented: $showContribute) { ContributeView() }
        .sheet(isPresented: $showSettings) { SettingsView() }
        .sheet(isPresented: $showProblem) { ReportProblemSheet() }
    }
}
