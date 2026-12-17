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
                // Use the Google first name until the skier picks their own.
                if let a = model.account.account, model.settings.displayName == "Me" {
                    model.settings.displayName = a.firstName
                }
            }
            .onOpenURL { url in
                // Google sign-in redirect first; anything else is a shared track file.
                if !model.account.handle(url) { model.importer.enqueue(urls: [url]) }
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
            LogbookView()
                .tabItem { Label("Logbook", systemImage: "book.closed") }
                .tag(AppModel.Tab.logbook)
            ContributeView()
                .tabItem { Label("Contribute", systemImage: "hand.raised") }
                .tag(AppModel.Tab.contribute)
        }
    }
}
