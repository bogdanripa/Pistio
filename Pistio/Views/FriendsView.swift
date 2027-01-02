import SwiftUI
import Shared

/// Friends (approved mockup, Dec 22): add a friend or meet up, groups with their last message (a tap opens the chat),
/// friends with an unseen message or where they are, and the names your group uses for lifts.
struct FriendsView: View {
    @Environment(AppModel.self) private var model
    @State private var newGroup = false
    @State private var friendSheet: FriendID?

    private var sp: Speech { model.speech }

    @State private var meetUp = false
    @State private var shaking = false

    private var crew: SkiGroup? { model.social.skiGroup }
    @State private var openGroup: GroupRef?

    /// Friends at this ski area right now who aren't in the crew yet: "Ana and George are at Campiglio too".
    private var suggestion: TripSuggestion? {
        guard let map = model.map else { return nil }
        let here = model.friends.friends.filter { !$0.sharingPaused && !$0.isStale() && (map.boundingBox?.contains(c: $0.position) ?? false) }.map(\.id)
        return Crew.shared.suggestion(graph: model.social.graph, mode: model.social.mode, hereIds: here, resortName: map.name, now: Date().epoch, speech: sp)
    }

    /// Someone can write to me or ask to be friends (the demo friends in screenshots can't).
    private var reachable: Bool {
        !model.social.requests.isEmpty || model.social.graph.friends.contains { !$0.id.hasPrefix("demo-") }
            || model.social.activeGroups.contains { !$0.id.hasPrefix("demo-") }
    }

    var body: some View { trackedBody.tracked("FriendsView") }

    @ViewBuilder private var trackedBody: some View {
        NavigationStack {
            List { BrandRows {
                Section { FriendsHero(shaking: $shaking) { meetUp = true } }
                    .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)

                // No friends yet: the friendly empty state comes first, with the three ways to add someone.
                if model.friendNudge.shows(.friends) {
                    Section { FriendsEmptyState(shaking: $shaking) }
                }

                FriendRequestsSection()

                if let s = suggestion {
                    Section {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(s.title).font(.body(17, .bold)).foregroundStyle(Color.brandInk)
                            Text(s.text).font(.body(13)).foregroundStyle(.secondary)
                            Button(crew == nil ? sp.texts.startACrew : sp.texts.addToTheCrew) {
                                Analytics.tap("start_crew")
                                if let crew { model.social.addMembers(crew, friendIds: s.friendIds) }
                                else { model.social.createGroup(name: s.groupName, friendIds: s.friendIds, meId: model.userId,
                                                                meName: model.settings.displayName, activate: true) }
                            }
                            .buttonStyle(.borderedProminent).tint(.brandBlue)
                        }
                        .padding(.vertical, 4)
                    }
                    .listRowBackground(Color.brandSoft)
                }

                Section {
                    let groups = model.social.activeGroups.sorted { $0.name < $1.name }
                    if groups.isEmpty {
                        Text(sp.texts.yourCrewForTheTrip)
                            .font(.body(14)).foregroundStyle(CardColor.muted)
                    }
                    ForEach(groups, id: \.id) { g in
                        Button { Analytics.tap("group_row"); openGroup = GroupRef(id: g.id) } label: { GroupRow(group: g) }.buttonStyle(.plain).accessibilityIdentifier("groupRow")
                    }
                    .listRowInsets(EdgeInsets()).listRowBackground(CardColor.tile)
                } header: {
                    // Side by side when both fit on one line, else the button goes under the heading: at the largest
                    // text it used to break mid-word ("Nouvea/u groupe").
                    let newGroupButton = Button { Analytics.tap("new_group"); newGroup = true } label: {
                        Text(sp.texts.aNewGroup).font(.body(15, .bold)).foregroundStyle(Color.brandLink)
                            .multilineTextAlignment(.leading).frame(minHeight: 48).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    ViewThatFits(in: .horizontal) {
                        HStack { FriendCardHeading(text: sp.texts.groups).fixedSize(); Spacer(); newGroupButton.fixedSize() }
                        VStack(alignment: .leading, spacing: 0) { FriendCardHeading(text: sp.texts.groups); newGroupButton.fixedSize(horizontal: false, vertical: true) } // wraps at a space, never "Nouveau gro…"
                    }
                    .textCase(nil)
                }

                Section {
                    if model.social.graph.friends.isEmpty, !model.friendNudge.shows(.friends) {
                        let demo = model.friends.friends.map(\.name).joined(separator: ", ")
                        Text(sp.texts.noFriendsYetSendAn
                             + (demo.isEmpty ? "" : sp.texts.untilThenTheSkiersOn(live: demo)))
                            .font(.callout).foregroundStyle(.secondary)
                    }
                    ForEach(friendsInOrder, id: \.id) { f in
                        Button { Analytics.tap("friend_row"); friendSheet = FriendID(id: f.id) } label: {
                            FriendRow(friend: f, live: model.friends.friends.first { $0.id == f.id })
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("friendRow")
                    }
                    .listRowInsets(EdgeInsets()).listRowBackground(CardColor.tile)
                } header: {
                    if !model.social.graph.friends.isEmpty || !model.friendNudge.shows(.friends) {
                        FriendCardHeading(text: sp.texts.friends).textCase(nil)
                    }
                }

                BlockedSection()

                Section {
                    @Bindable var settings = model.settings
                    Toggle(sp.texts.shareMyLiveLocation, isOn: $settings.shareLiveLocation)
                } footer: {
                    Text(sp.texts.whileYouSkiFriendsAtTheSameSki)
                }
            } }
            .scrollContentBackground(.hidden).background(CardColor.page)
            .refreshable { Analytics.tap("pull_to_refresh"); await model.refreshFriends() }
            // Messages and requests arrive as notifications: asked for once there's someone they can come from.
            .onAppear { if reachable { model.askForNotificationsIfNeeded() } }
            .onChange(of: reachable) { _, now in if now, model.selectedTab == .friends { model.askForNotificationsIfNeeded() } }
            .toolbar(.hidden, for: .navigationBar)
            .sheet(isPresented: $meetUp) { MeetUpView() }
            .shakeScreen($shaking)
            .sheet(item: $friendSheet) { f in FriendSheet(friendId: f.id) }
            .sheet(isPresented: $newGroup) { NewGroupSheet { id in openGroup = GroupRef(id: id) } }
            .navigationDestination(item: $openGroup) { GroupChatView(groupId: $0.id).id($0.id) }
            // A tapped group message.
            .onChange(of: model.openGroupChat, initial: true) { _, id in
                guard let id else { return }
                friendSheet = nil
                openGroup = GroupRef(id: id)
                model.openGroupChat = nil
            }
            #if DEBUG || PISTIO_REPLAY
            .task { if UserDefaults.standard.bool(forKey: "demoGroup"), UserDefaults.standard.bool(forKey: "openGroup") { openGroup = GroupRef(id: "demo-group") } }
            #endif
        }
    }

    /// Who wrote to me first, then by name.
    private var friendsInOrder: [Shared.Friend] {
        let unread = model.messages.unread
        func waits(_ f: Shared.Friend) -> Bool { unread[ChatKey.shared.person(id: f.id)] != nil }
        return model.social.graph.friends.sorted { waits($0) != waits($1) ? waits($0) : $0.name < $1.name }
    }

}

/// Icon and words of a header button. The List's own label keeps a column for the icon and wraps words that would fit.
private struct HeroLabel: LabelStyle {
    /// One under the other: as wide as the card, so the buttons match.
    let wide: Bool

    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 8) {
            configuration.icon
            if wide { configuration.title.multilineTextAlignment(.leading) } else { configuration.title.lineLimit(1) }
        }
        .font(.body(16, .bold))
        .frame(maxWidth: wide ? .infinity : nil)
    }
}

/// A header button is 48 pt high: these are used sitting down. The system's own sizes add padding we don't control (64 pt in build 44).
private struct HeroButton: ButtonStyle {
    let fill: Color
    let ink: Color

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .foregroundStyle(ink)
            .padding(.horizontal, 16).padding(.vertical, 8)
            .frame(minHeight: 48)
            .background(fill, in: Capsule()).contentShape(Capsule())
            .opacity(configuration.isPressed ? 0.7 : 1)
    }
}

/// Night-sky header: add a friend, or pick where to meet.
private struct FriendsHero: View {
    @Environment(AppModel.self) private var model
    @Binding var shaking: Bool
    let meetUp: () -> Void

    var body: some View {
        let sp = model.speech
        HeroHeader(eyebrow: nil, title: sp.texts.skiTogether) {
            // Side by side, or one under the other when the words don't fit.
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 10) { buttons(sp) }.labelStyle(HeroLabel(wide: false)).fixedSize()
                VStack(spacing: 10) { buttons(sp) }.labelStyle(HeroLabel(wide: true))
            }
            .dynamicTypeSize(...DynamicTypeSize.accessibility1) // past that two buttons fill the whole screen
            .padding(.top, 14)
        }
    }

    @ViewBuilder private func buttons(_ sp: Speech) -> some View {
        InviteButton(group: nil, shaking: $shaking)
        Button(action: { Analytics.tap("meet_up"); meetUp() }) { Label(GroupChat.shared.meetUp(sp: sp), systemImage: "mappin.and.ellipse") }
            .buttonStyle(HeroButton(fill: CardColor.sent, ink: .white))
            .accessibilityIdentifier("meetUp")
    }
}

/// Makes a fresh invite and opens the share sheet with a ready-to-send message.
struct InviteButton: View {
    @Environment(AppModel.self) private var model
    let group: SkiGroup?
    /// Opens the page's shake screen (shakeScreen).
    @Binding var shaking: Bool
    @State private var message: String?
    @State private var askNearby = false
    @State private var finding = false

    var body: some View {
        let sp = model.speech
        Button {
            Analytics.tap("add_friend")
            // Adding a friend: shake phones if they're right here, otherwise (and always) a link.
            if group == nil { askNearby = true } else { shareLink() }
        } label: {
            Label(sp.texts.addAFriend, systemImage: "person.crop.circle.badge.plus")
        }
        .buttonStyle(HeroButton(fill: .brandTeal, ink: .brandNavy))
        .confirmationDialog(sp.texts.itIsYourFriendNextTo,
                            isPresented: $askNearby, titleVisibility: .visible) {
            Button(sp.texts.yesShakePhonesTogether) { Analytics.tap("add_friend_shake"); shaking = true }
            Button(sp.texts.noFindThemOnPistio) { Analytics.tap("add_friend_find"); finding = true }
            Button(sp.texts.noSendALink) { Analytics.tap("add_friend_link"); shareLink() }
            Button(sp.texts.cancel, role: .cancel) { Analytics.tap("add_friend_cancel") }
        }
        .sheet(isPresented: $finding) {
            FindFriendSheet { DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { shareLink() } }
        }
        .sheet(isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
            if let message { ShareSheet(items: [message], what: group == nil ? "invite" : "group").presentationDetents([.medium, .large]) }
        }
    }

    private func shareLink() {
        let r = model.social.createInvite(meId: model.userId, meName: model.settings.displayName, group: group,
                                          resortId: model.map?.id)
        message = Invites.shared.message(invite: r.invite, link: r.link, lang: model.speech.lang)
    }
}

struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]
    /// What is shared, for the log: "invite", "group", "event", "badge" or "day".
    let what: String
    func makeUIViewController(context: Context) -> UIActivityViewController {
        let c = UIActivityViewController(activityItems: items, applicationActivities: nil)
        c.completionWithItemsHandler = { to, done, _, _ in
            // Shared with WhatsApp, Messages...: that app's id, never the person.
            Diag.log("share_sheet", done ? what : "cancelled", ["what": what, "to": to?.rawValue ?? ""])
        }
        return c
    }
    func updateUIViewController(_ vc: UIActivityViewController, context: Context) {}
}

/// Name, a line under it (bold while it's a message I haven't seen) and the red number.
private struct ChatRow<Picture: View, Title: View>: View {
    let detail: String?
    let pictureWidth: CGFloat
    let unread: Int
    @ViewBuilder var picture: Picture
    @ViewBuilder var title: Title
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        HStack(spacing: 12) {
            picture
            VStack(alignment: .leading, spacing: 2) {
                title
                // A long message ends in "…": the whole one is a tap away. At the largest text two lines held only
                // a few words ("Amis depuis le 23 nov. 20…"), so they get four.
                if let detail {
                    Text(detail).font(.body(14, unread > 0 ? .heavy : .semibold)).foregroundStyle(unread > 0 ? CardColor.ink : CardColor.muted)
                        .lineLimit(typeSize.isAccessibilitySize ? 4 : 2)
                }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            if unread > 0 { RedBadge(count: unread, size: 26) }
        }
        .padding(.leading, 12).padding(.trailing, 14).padding(.vertical, 10)
        .frame(minHeight: 72)
        .contentShape(Rectangle())
        // The line between rows starts under the names, the same in every row.
        .alignmentGuide(.listRowSeparatorLeading) { _ in 12 + pictureWidth + 12 }
    }
}

/// A group: two of its people, its name, the last message and how many I haven't seen.
private struct GroupRow: View {
    @Environment(AppModel.self) private var model
    let group: SkiGroup

    var body: some View {
        let sp = model.speech
        let others = model.social.named(group, meName: model.settings.displayName).members.filter { $0.id != model.userId }
        let last = model.messages.groupThread(group.id).last
        let detail = last.map { m in
            GroupChat.shared.preview(m: m, meId: model.userId, name: (others.first { $0.id == m.fromId } ?? model.social.person(m.fromId))?.name, sp: sp)
        } ?? GroupChat.shared.members(n: Int32(group.memberIds.count), sp: sp)
        ChatRow(detail: detail, pictureWidth: 56, unread: model.messages.unread[ChatKey.shared.group(id: group.id)] ?? 0) {
            ZStack {
                if let a = others.first { Avatar(name: a.name, picture: a.picture, size: 32).frame(width: 56, height: 50, alignment: .topLeading) }
                if others.count > 1 {
                    Avatar(name: others[1].name, picture: others[1].picture, size: 30)
                        .padding(2).background(CardColor.tile, in: Circle()).frame(width: 56, height: 50, alignment: .bottomTrailing)
                }
            }
            .frame(width: 56, height: 50)
            .accessibilityHidden(true)
        } title: {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) { name(1); chip(sp) }
                VStack(alignment: .leading, spacing: 2) { name(nil); chip(sp) }
            }
        }
    }

    private func name(_ lines: Int?) -> some View {
        Text(group.name).font(.body(16, .heavy)).foregroundStyle(CardColor.ink).fitLines(lines)
    }

    @ViewBuilder private func chip(_ sp: Speech) -> some View {
        if model.social.skiGroup?.id == group.id {
            Text(GroupChat.shared.onTheMap(sp: sp)).font(.body(12, .heavy)).foregroundStyle(Color.brandNavy)
                .padding(.horizontal, 8).padding(.vertical, 2).background(Color.brandIce, in: Capsule())
        }
    }
}

struct GroupRef: Identifiable, Hashable { let id: String }

/// A friend: photo with a teal ring while live, then their unseen message or where they are.
private struct FriendRow: View {
    @Environment(AppModel.self) private var model
    let friend: Shared.Friend
    let live: Friend?

    var body: some View {
        let sp = model.speech
        let now = Date()
        let on = live.map { !$0.sharingPaused && !$0.isStale(now: now) } ?? false
        let unread = model.messages.unread[ChatKey.shared.person(id: friend.id)] ?? 0
        let said = unread > 0 ? model.messages.thread(with: friend.id).last { $0.fromId == friend.id } : nil
        ChatRow(detail: said.map { GroupChat.shared.preview(m: $0, meId: model.userId, name: friend.name, sp: sp) } ?? status(sp, now), pictureWidth: 48, unread: unread) {
            Avatar(name: friend.name, picture: friend.picture, size: 48, ring: on ? .brandTeal : CardColor.batteryEmpty)
                .accessibilityHidden(true)
        } title: {
            Text(friend.name).font(.body(16, .heavy)).foregroundStyle(CardColor.ink).fitLines(nil)
        }
    }

    private func status(_ sp: Speech, _ now: Date) -> String {
        guard let l = live else {
            let since = Format.day(friend.since)
            return sp.texts.friendsSince(day: since)
        }
        if l.sharingPaused { return FriendCard.shared.paused(sp: sp) }
        if l.isStale(now: now) {
            return FriendCard.shared.kicker(updatedAt: l.updatedAt.epoch, seenAt: l.seenAt.map { KotlinDouble(value: $0.epoch) }, now: now.epoch, stale: true, sp: sp)
        }
        return FriendCard.shared.placeWords(way: l.currentWay, activity: l.activity, sp: sp) + " · "
            + FriendLive.shared.ago(seconds: now.timeIntervalSince(l.updatedAt), sp: sp)
    }
}

/// Shown once after opening someone's invite link.
struct InviteWelcomeModifier: ViewModifier {
    @Environment(AppModel.self) private var model

    func body(content: Content) -> some View {
        let sp = model.speech
        let w = model.social.welcome
        let ask = (w?.joined ?? false) && !model.settings.shareLiveLocation
        content.alert(w.map { $0.joined ? ($0.invite.link ? ($0.invite.groupName ?? "") : sp.texts.youreSkiingWith(fromName: $0.invite.fromName))
                                        : sp.texts.inviteTitle } ?? "",
                      isPresented: Binding(get: { model.social.welcome != nil }, set: { if !$0 { model.social.welcome = nil } })) {
            if ask {
                Button(sp.texts.shareMyLocation) { Analytics.tap("invite_share_location"); model.settings.shareLiveLocation = true }
                Button(sp.texts.notNow, role: .cancel) { Analytics.tap("invite_not_now") }
            } else {
                Button("OK", role: .cancel) { Analytics.tap("invite_ok") }
            }
        } message: {
            if let w {
                let who = w.invite.link ? sp.texts.theGroup : w.invite.fromName
                Text(w.text + (ask ? "\n\n" + sp.texts.shareYourLocationSoCan(who: who) : ""))
            }
        }
    }
}
