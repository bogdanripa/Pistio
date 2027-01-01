import SwiftUI
import UserNotifications
import Shared

/// Only for the APNs device token (SwiftUI has no hook for it).
final class PushDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        // Must be registered before launch finishes.
        PresenceMonitor.registerRefresh()
        DayBackupStore.registerTask()
        CrashReports.shared.start()
        #if DEBUG
        TourSwitches.listen()
        #endif
        return true
    }

    func applicationWillTerminate(_ application: UIApplication) {
        AppModel.shared.liveActivity.appWillTerminate()
        AppModel.shared.recorder.appWillTerminate(speech: AppModel.shared.speech)
    }

    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
        Task { @MainActor in AppModel.shared.pushTokenReceived(deviceToken) }
    }

    /// A push that runs the app in the background (content-available). A message: into its thread, and its sender hears that
    /// it's here (the second checkmark; when iOS doesn't run us, that happens at the next open). kind=snow: "35 cm of fresh snow at Sinaia", shown only when this phone was
    /// last seen within radiusKm of the area (the server never knows where we are).
    func application(_ application: UIApplication, didReceiveRemoteNotification userInfo: [AnyHashable: Any]) async -> UIBackgroundFetchResult {
        let kind = userInfo["kind"] as? String
        if kind == "friend_message" || kind == "group_message" { return await AppModel.shared.messageArrived(userInfo) ? .newData : .noData }
        guard kind == "snow" else { return .noData }
        let (last, lastAt) = await MainActor.run { (AppModel.shared.lastKnownPlace, AppModel.shared.lastKnownPlaceAt) }
        await FreshSnow.received(userInfo, last: last, lastAt: lastAt)
        return .newData
    }

    func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: Error) {
        // No push entitlement in the build (or the simulator without one): requests still show in-app.
        Task { @MainActor in Diag.log("push", "no_token", ["error": String(describing: error).prefix(200).description], level: "warn") }
    }
}

@main
struct PistioApp: App {
    @UIApplicationDelegateAdaptor(PushDelegate.self) private var pushDelegate
    @State private var model = AppModel.shared
    @Environment(\.scenePhase) private var scenePhase
    /// The in-app splash ("powered by La Monitori") on a cold start only.
    @State private var splash = true
    /// The splash still wants its dark window: let go just before it fades, or the first screen shows dark for a moment.
    @State private var night = true
    /// It wasn't on screen (or never was yet): coming back from a system question or the app switcher is the same visit.
    @State private var left = true
    var body: some Scene {
        WindowGroup {
            Group {
                if model.account.deleted {
                    AccountDeletedView()
                } else if model.account.account == nil {
                    SignInView()
                } else if !model.settings.askedLevel {
                    LevelView()
                } else if !model.settings.nameConfirmed, !model.recorder.isRecording {
                    // Signed up before build 29: confirm the name friends see, once (never mid-day).
                    NameConfirmView()
                } else if !model.settings.askedSport, !model.recorder.isRecording {
                    // Had Pistio before it asked: once (never mid-day).
                    SportView()
                } else {
                    RootView()
                }
            }
            .background { NightWindow(on: night || (model.account.account == nil && !model.account.deleted)).accessibilityHidden(true) }
            .overlay {
                if splash {
                    SplashView().transition(.opacity)
                        .task {
                            // `-splashSeconds 6` (launch argument) holds it longer, for screenshots.
                            let hold = UserDefaults.standard.double(forKey: "splashSeconds")
                            try? await Task.sleep(for: .seconds(hold > 0 ? hold : 1.2))
                            night = false
                            try? await Task.sleep(for: .milliseconds(60))
                            withAnimation(.easeOut(duration: 0.35)) { splash = false }
                        }
                }
            }
            .environment(model)
            .task { await model.start() }
            .onChange(of: model.settings.askedLevel && model.settings.nameConfirmed && model.settings.askedSport) { _, answered in
                guard answered else { return }
                ignoreLeftoverTap()
            }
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
            .onChange(of: model.settings.language) { _, _ in model.router?.speech = model.speech }
            .onChange(of: model.settings.autoStartDay) { _, on in model.presence.logAccess(); if on { model.presence.checkHere() } }
            .onChange(of: model.notificationSettings.prefs.arrival) { _, _ in model.presence.logAccess() }
            .onChange(of: model.notificationSettings.prefs.briefing) { _, _ in model.stays.refresh() }
            .onChange(of: scenePhase) { _, phase in
                model.friends.foreground = phase == .active
                if phase == .active { if left { left = false; Analytics.foreground() }; model.presence.logAccess(); model.recorder.appBecameActive(); model.cameToFront(); model.presence.checkHere() }
                if phase == .background { left = true; Analytics.background(); model.recorder.appLeftForeground(); model.logBackgroundState(); DayBackupStore.schedule() }
                if phase != .inactive { model.friendNudgeIfReady?.refresh() }
                // Bump to add a friend: only while the app is on screen.
                if phase != .inactive { BumpToFriend.shared.scene(active: phase == .active) }
            }
            .onOpenURL { url in
                // Google sign-in redirect first, then invite links; anything else is a shared track file.
                if model.account.handle(url) { return }
                let kind = model.openInvite(url) ? "invite" : model.openEvent(url) ? "event" : model.openResort(url) ? "resort" : url.isFileURL ? "file" : "other"
                // What kind of link it was, never the link: an invite or a sign-in may be in it.
                Diag.log("ui", "link_opened", ["kind": kind, "signed_in": model.account.account != nil,
                                               "scheme": url.scheme.map { $0.hasPrefix("com.googleusercontent") ? "google" : $0 } ?? ""])
                if kind == "file" { model.importer.enqueue(urls: [url]) }
            }
            .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
                // Universal link https://pistioapp.com/i/… (or the old pistio-coolify.bogdanripa.com host) (needs apple-app-site-association on the domain).
                if let url = activity.webpageURL {
                    let kind = model.openInvite(url) ? "invite" : model.openEvent(url) ? "event" : model.openResort(url) ? "resort" : "other"
                    Diag.log("ui", "link_opened", ["kind": kind, "signed_in": model.account.account != nil])
                }
            }
        }
    }
}

/// The first questions closed just now: a double tap on their last button must not press what appears under it, the tab bar
/// where Done was. The window itself stops listening: the tab bar took the tap through a clear view laid over it.
@MainActor private func ignoreLeftoverTap() {
    let windows = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows).filter(\.isUserInteractionEnabled)
    windows.forEach { $0.isUserInteractionEnabled = false }
    Task {
        // Counted from when the tabs are drawn: on a slow phone that takes longer than the wait.
        try? await Task.sleep(for: .milliseconds(50))
        try? await Task.sleep(for: .seconds(0.5))
        windows.forEach { $0.isUserInteractionEnabled = true }
    }
}

struct ResortPageItem: Identifiable { let info: ResortInfo; var id: String { info.id } }

struct RootView: View {
    @Environment(AppModel.self) private var model
    @State private var homeIndicator: CGFloat = 0

    var body: some View {
        @Bindable var model = model
        Group {
            if TabStrip.used {
                VStack(spacing: 0) {
                    tabs
                    if model.wholeScreenPages[model.selectedTab, default: 0] == 0 { TabStrip(homeIndicator: homeIndicator) }
                }
                // The keyboard covers the strip instead of pushing it up; each tab makes its own room for it.
                .ignoresSafeArea(.keyboard, edges: .bottom)
                .onGeometryChange(for: CGFloat.self) { $0.safeAreaInsets.bottom } action: { homeIndicator = $0 }
            } else {
                tabs
            }
        }
        .onChange(of: model.waiting, initial: true) { _, n in UNUserNotificationCenter.current().setBadgeCount(n) }
        // A newer build: a banner at the top, over any tab.
        .overlay(alignment: .top) { UpdateBanner().animation(.spring, value: model.update.available) }
        .modifier(InviteWelcomeModifier())
        // Explore (from the away card) and a resort page (from a panel, a snow or season notification).
        .sheet(isPresented: $model.showExplore) { ExploreView() }
        .sheet(item: Binding(get: { model.showExplore ? nil : model.resortPage.map(ResortPageItem.init) },
                             set: { model.resortPage = $0?.info })) { item in
            ResortPageView(info: item.info) { model.resortPage = nil }
        }
        .modifier(FriendRequestPromptModifier())
        .background { NewSlopesNote() }
        .background { StaffAccessNote() }
        .sheet(isPresented: Binding(get: { model.friendNudge.afterDay }, set: { model.friendNudge.afterDay = $0 })) {
            AfterDayFriendsSheet().presentationDetents([.large])
        }
    }

    private var tabs: some View {
        let t = model.speech.texts
        return TabView(selection: Binding(get: { model.selectedTab }, set: { Analytics.tap("tab", ["tab": "\($0)"]); model.selectedTab = $0 })) {
            // Down to our own strip from the first moment: iOS's bar still takes its room as the app starts.
            SkiView().ignoresSafeArea(.container, edges: TabStrip.used ? .bottom : [])
                .tabBarLook()
                .tabItem { Label(t.ski, systemImage: "figure.skiing.downhill") }
                .tag(AppModel.Tab.ski)
            FriendsView()
                .tabBarLook()
                .tabItem { Label(t.friends, systemImage: "person.2") }
                .badge(model.waiting)
                .tag(AppModel.Tab.friends)
            LogbookView()
                .tabBarLook()
                .tabItem { Label(t.logbook, systemImage: "book.closed") }
                .tag(AppModel.Tab.logbook)
            EventsView()
                .tabBarLook()
                .tabItem { Label(t.eventsTab, systemImage: "calendar") }
                .badge(model.events.newOnes)
                .tag(AppModel.Tab.events)
            MoreView()
                .tabBarLook()
                .tabItem { Label(t.moreTab, systemImage: "ellipsis.circle") }
                .tag(AppModel.Tab.more)
        }
    }
}

/// iOS's own tab bar, unless `TabStrip` is the tab bar. It follows the phone's look: left alone, its glass takes the
/// light look over the light map and keeps it on the dark tabs too, where the picked one was dark blue on Night.
private struct TabBarLook: ViewModifier {
    @Environment(\.colorScheme) private var scheme
    func body(content: Content) -> some View {
        if TabStrip.used { content.toolbar(.hidden, for: .tabBar) }
        else { content.toolbarColorScheme(scheme == .dark ? .dark : nil, for: .tabBar) }
    }
}

private extension View {
    func tabBarLook() -> some View { modifier(TabBarLook()) }
}
