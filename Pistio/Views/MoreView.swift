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
                Section { HeroHeader(eyebrow: "Pistio", title: sp.t(en: "Settings & community", ro: "Setări și comunitate")) }
                    .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
                Section {
                    Toggle(sp.t(en: "Remind me to start and finish recording", ro: "Amintește-mi să pornesc și să opresc înregistrarea"),
                           isOn: $settings.skiDayReminders)
                        .onChange(of: settings.skiDayReminders) { _, on in
                            if on { model.presence.enable() } else { model.presence.refresh() }
                        }
                    if settings.skiDayReminders && !model.presence.hasAlwaysPermission {
                        Button(sp.t(en: "Allow location \"Always\"", ro: "Permite locația „Întotdeauna”")) { model.presence.enable() }
                    }
                } header: {
                    Text(sp.t(en: "Ski day reminders", ro: "Mementouri pentru ziua de schi"))
                } footer: {
                    Text(sp.t(en: "At home Pistio only notices big moves, which costs almost no battery. Near a ski area it checks more often, "
                                + "and while you ski it records continuously. Your location stays on this phone.",
                              ro: "Acasă, Pistio observă doar deplasările mari, aproape fără consum de baterie. Lângă o zonă de schi verifică mai des, "
                                + "iar cât schiezi înregistrează continuu. Locația rămâne pe telefon.")
                         + " " + sp.t(en: "Automatic start (More > Notifications): at a ski area in the morning, Pistio starts recording on your first lift or run, tells you, and stops when you leave the ski area.",
                                     ro: "Pornire automată (Mai mult > Notificări): dimineața, într-o zonă de schi, Pistio pornește înregistrarea la primul teleschi sau prima coborâre, îți spune, și se oprește când pleci din zona de schi."))
                }
                Section {
                    NavigationLink { NotificationsView() } label: {
                        Label(sp.t(en: "Notifications", ro: "Notificări"), systemImage: "bell.badge")
                    }
                    Button { showContribute = true } label: {
                        Label(sp.t(en: "Improve the map", ro: "Îmbunătățește harta"), systemImage: "map")
                    }
                    Button { showProblem = true } label: {
                        Label(sp.t(en: "Report a problem", ro: "Raportează o problemă"), systemImage: "flag")
                    }
                    Button { showSettings = true } label: {
                        Label(sp.t(en: "Settings", ro: "Setări"), systemImage: "gearshape")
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
