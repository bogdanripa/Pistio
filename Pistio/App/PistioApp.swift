import SwiftUI

@main
struct PistioApp: App {
    @State private var model = AppModel.shared
    @Environment(\.scenePhase) private var scenePhase
    /// The in-app splash ("powered by La Monitori") on a cold start only.
    @State private var splash = true

    var body: some Scene {
        WindowGroup {
            Group {
                if model.account.deleted {
                    AccountDeletedView()
                } else if model.account.account == nil {
                    SignInView()
                } else if !model.settings.askedLevel {
                    LevelView()
                } else {
                    RootView()
                }
            }
            .overlay {
                if splash {
                    SplashView().transition(.opacity)
                        .task {
                            // `-splashSeconds 6` (launch argument) holds it longer, for screenshots.
                            let hold = UserDefaults.standard.double(forKey: "splashSeconds")
                            try? await Task.sleep(for: .seconds(hold > 0 ? hold : 1.2))
                            withAnimation(.easeOut(duration: 0.35)) { splash = false }
                        }
                }
            }
            .environment(model)
            .task { await model.start() }
            .onChange(of: model.account.account?.id) { _, _ in
                // Use the Google first name until the skier picks their own.
                if let a = model.account.account, model.settings.displayName == "Me" {
                    model.settings.displayName = a.firstName
                }
                // Signed in: the map's GPS starts (there was none on the sign-in screen).
                if model.account.account != nil, scenePhase == .active { model.recorder.appBecameActive() }
                Task {
                    await model.connectServer()
                    model.openPendingInvite()
                }
            }
            .onChange(of: scenePhase) { _, phase in
                model.friends.foreground = phase == .active
                if phase == .active { model.recorder.appBecameActive(); Task { await model.connectServer() } }
                if phase == .background { model.recorder.appLeftForeground() }
                if phase != .inactive { model.friendNudgeIfReady?.refresh() }
            }
            .onOpenURL { url in
                // Google sign-in redirect first, then invite links; anything else is a shared track file.
                if model.account.handle(url) || model.openInvite(url) { return }
                model.importer.enqueue(urls: [url])
            }
            .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
                // Universal link https://pistio-coolify.bogdanripa.com/i/… (needs apple-app-site-association on the domain).
                if let url = activity.webpageURL { _ = model.openInvite(url) }
            }
        }
    }
}

struct RootView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        @Bindable var model = model
        let sp = model.speech
        TabView(selection: $model.selectedTab) {
            SkiView()
                .tabItem { Label(sp.t(en: "Ski", ro: "Schi"), systemImage: "figure.skiing.downhill") }
                .tag(AppModel.Tab.ski)
            FriendsView()
                .tabItem { Label(sp.t(en: "Friends", ro: "Prieteni"), systemImage: "person.2") }
                .tag(AppModel.Tab.friends)
            LogbookView()
                .tabItem { Label(sp.t(en: "Logbook", ro: "Jurnal"), systemImage: "book.closed") }
                .tag(AppModel.Tab.logbook)
            MoreView()
                .tabItem { Label(sp.t(en: "More", ro: "Mai mult"), systemImage: "ellipsis.circle") }
                .tag(AppModel.Tab.more)
        }
        .modifier(InviteWelcomeModifier())
        .sheet(isPresented: Binding(get: { model.friendNudge.afterDay }, set: { model.friendNudge.afterDay = $0 })) {
            AfterDayFriendsSheet().presentationDetents([.large])
        }
    }
}
