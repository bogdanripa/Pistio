import SwiftUI
import Shared

/// The five tabs as icons, without words (Bogdan, 28 Dec 2026: more room for the map, "i find the icons quite telling").
/// Our own: iOS's bar stays 83 pt high with or without words. This one takes 68 on a phone with a home indicator and 48 on
/// one without. VoiceOver still says each tab's name, and holding an icon with large text on shows it big.
struct TabStrip: View {
    @Environment(AppModel.self) private var model
    /// The strip the phone keeps for its home indicator, 0 on an iPhone SE.
    let homeIndicator: CGFloat

    private static let height: CGFloat = 48
    /// How far the icons reach into the home indicator's strip; the line itself is drawn lower.
    private static let reach: CGFloat = 14

    var body: some View {
        let t = model.speech.texts
        HStack(spacing: 0) {
            item(.ski, 0, t.ski, "figure.skiing.downhill")
            item(.friends, 1, t.friends, "person.2", new: model.waiting)
            item(.logbook, 2, t.logbook, "book.closed")
            item(.events, 3, t.eventsTab, "calendar", new: model.events.newOnes)
            item(.more, 4, t.moreTab, "ellipsis.circle")
        }
        .padding(.horizontal, 8)
        .frame(height: Self.height)
        .accessibilityElement(children: .contain)
        .accessibilityAddTraits(.isTabBar)
        .accessibilityIdentifier("tabs")
        .padding(.bottom, homeIndicator > Self.reach ? -Self.reach : 0)
        .background(Color.brandCard, ignoresSafeAreaEdges: .bottom)
        .sensoryFeedback(.selection, trigger: model.selectedTab)
    }

    private func item(_ tab: AppModel.Tab, _ place: Int, _ name: String, _ icon: String, new: Int = 0) -> some View {
        let on = model.selectedTab == tab
        return Button {
            Analytics.tap("tab", ["tab": "\(tab)"])
            if on { Self.backToFirstPage() } else { model.selectedTab = tab }
        } label: {
            Image(systemName: icon).font(.system(size: 21, weight: .semibold))
                .foregroundStyle(on ? Color.brandInk : Color.brandInk.opacity(0.65))
                .frame(width: 56, height: 34)
                .background(on ? Color.brandSoft : .clear, in: Capsule())
                .overlay(alignment: .topTrailing) {
                    if new > 0 { RedBadge(count: new, size: 18).dynamicTypeSize(.large).offset(x: 2, y: -5) }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .contentShape(Rectangle())
        }
        .buttonStyle(TilePress())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(name)
        .accessibilityValue(new > 0 ? (tab == .friends ? GroupChat.shared.unread(n: Int32(new), sp: model.speech) : "\(new)") : "")
        .accessibilityAddTraits(on ? [.isButton, .isSelected] : .isButton)
        .accessibilityIdentifier("tab.\(place)")
        .accessibilityShowsLargeContentViewer { Label(name, systemImage: icon) }
    }

    /// The open tab tapped again: back to its first page, as iOS's own bar does.
    private static func backToFirstPage() {
        func close(_ c: UIViewController) {
            if let pages = c as? UINavigationController, pages.viewControllers.count > 1, pages.viewIfLoaded?.window != nil {
                pages.popToRootViewController(animated: true)
            }
            c.children.forEach(close)
        }
        UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow?.rootViewController }.forEach(close)
    }
}

/// A page inside a tab that has the whole screen (a chat, an event): no tab strip while it's open.
private struct WholeScreen: ViewModifier {
    @Environment(AppModel.self) private var model
    let tab: AppModel.Tab
    func body(content: Content) -> some View {
        content
            .onAppear { model.wholeScreenPages[tab, default: 0] += 1 }
            .onDisappear { model.wholeScreenPages[tab] = max(0, (model.wholeScreenPages[tab] ?? 0) - 1) }
    }
}

extension View {
    func wholeScreen(in tab: AppModel.Tab) -> some View { modifier(WholeScreen(tab: tab)) }
}
