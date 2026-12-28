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
            List { BrandRows {
                Section { HeroHeader(eyebrow: "Pistio", title: sp.texts.settingsCommunity) }
                    .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
                Section {
                    Toggle(sp.texts.remindMeToStartAnd,
                           isOn: $settings.skiDayReminders)
                        .onChange(of: settings.skiDayReminders) { _, on in
                            if on { model.presence.enable() } else { model.presence.refresh() }
                        }
                    if settings.skiDayReminders && !model.presence.hasAlwaysPermission {
                        Button(sp.texts.allowLocationAlways) { Analytics.tap("allow_location_always"); model.presence.enable() }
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
                    Button { Analytics.tap("improve_the_map"); showContribute = true } label: {
                        row(sp.texts.improveTheMap, "map")
                    }
                    Button { Analytics.tap("report_problem"); showProblem = true } label: {
                        row(sp.texts.reportAProblem, "flag")
                    }
                    Button { Analytics.tap("settings"); showSettings = true } label: {
                        row(sp.texts.settings, "gearshape")
                    }
                }
                // Who made the map: here and on the website, not on the map itself (Bogdan's decision, 28 Dec 2026).
                if let licence = URL(string: OsmImporter.shared.MAP_LICENCE) {
                    Section {
                        Link(OsmImporter.shared.MAP_CREDIT, destination: licence).font(.footnote)
                            .accessibilityIdentifier("mapCredits")
                    }
                }
            } }
            .brandList()
            .toolbar(.hidden, for: .navigationBar)
        }
        .sheet(isPresented: $showContribute) { ContributeView() }
        .sheet(isPresented: $showSettings) { SettingsView() }
        .sheet(isPresented: $showProblem) { ReportProblemSheet() }
    }

    /// Looks like the `NavigationLink` above it: all four rows lead somewhere, so all four read the same.
    private func row(_ title: String, _ symbol: String) -> some View {
        HStack {
            Label { Text(title).foregroundStyle(Color.primary) } icon: { Image(systemName: symbol) }
            Spacer()
            Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(.tertiary).accessibilityHidden(true)
        }
        .contentShape(Rectangle())
    }
}
