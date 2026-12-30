import SwiftUI
import Shared

/// The five tabs as icons, without words, on short phones only (Bogdan, 30 Dec 2026: "on the iPhone SE just show the icons as
/// today, but in a pro show it as it was"): there every point goes to the map, and iOS's bar stays 83 pt high with or without
/// words. This one takes 48, 68 above a home indicator. Everywhere else it's iOS's own bar. VoiceOver still says each tab's
/// name, and holding an icon with large text on shows it big.
struct TabStrip: View {
    @Environment(AppModel.self) private var model
    /// Under 700 pt high: an iPhone SE (667), or a bigger phone zoomed to that size.
    static let used = max(UIScreen.main.bounds.height, UIScreen.main.bounds.width) < 700
    /// The tab under the finger: it lights up at once, before the finger lifts and its page is drawn.
    @State private var pressed: AppModel.Tab?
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
        let on = (pressed ?? model.selectedTab) == tab
        return Button {
            Analytics.tap("tab", ["tab": "\(tab)"])
            if model.selectedTab == tab { Self.backToFirstPage() } else { model.selectedTab = tab }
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
        .buttonStyle(TabPress { down in
            if down { pressed = tab } else if pressed == tab { pressed = nil }
        })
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

/// Says when the finger comes down and lifts.
private struct TabPress: ButtonStyle {
    let changed: (Bool) -> Void
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.onChange(of: configuration.isPressed) { _, down in changed(down) }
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
