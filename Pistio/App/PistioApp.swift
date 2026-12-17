import SwiftUI

@main
struct PistioApp: App {
    @State private var model = AppModel.shared

    var body: some Scene {
        WindowGroup {
            Group {
                if model.account.account == nil {
                    SignInView()
                } else {
                    RootView()
                }
            }
            .environment(model)
            .task { await model.start() }
            .onChange(of: model.account.account?.id) { _, _ in
                model.openPendingInvite()
                // Use the Google first name until the skier picks their own.
                if let a = model.account.account, model.settings.displayName == "Me" {
                    model.settings.displayName = a.firstName
                }
            }
            .onOpenURL { url in
                // Google sign-in redirect first, then invite links; anything else is a shared track file.
                if model.account.handle(url) || model.openInvite(url) { return }
                model.importer.enqueue(urls: [url])
            }
            .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
                // Universal link https://pistio.app/i/… (needs apple-app-site-association on the domain).
                if let url = activity.webpageURL { _ = model.openInvite(url) }
            }
        }
    }
}

struct RootView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        @Bindable var model = model
        TabView(selection: $model.selectedTab) {
            TodayView()
                .tabItem { Label("Today", systemImage: "map") }
                .tag(AppModel.Tab.today)
            MeetUpView()
                .tabItem { Label("Meet Up", systemImage: "person.3") }
                .tag(AppModel.Tab.meetUp)
            FriendsView()
                .tabItem { Label(model.speech.t(en: "Friends", ro: "Prieteni"), systemImage: "person.crop.circle.badge.plus") }
                .tag(AppModel.Tab.friends)
            LogbookView()
                .tabItem { Label("Logbook", systemImage: "book.closed") }
                .tag(AppModel.Tab.logbook)
            ContributeView()
                .tabItem { Label("Contribute", systemImage: "hand.raised") }
                .tag(AppModel.Tab.contribute)
        }
        .modifier(InviteWelcomeModifier())
    }
}
