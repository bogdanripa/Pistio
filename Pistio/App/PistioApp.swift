import SwiftUI

@main
struct PistioApp: App {
    @State private var model = AppModel()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
                .task { await model.start() }
                .onOpenURL { url in model.importer.enqueue(urls: [url]) }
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
