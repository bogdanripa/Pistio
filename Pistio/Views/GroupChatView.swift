import SwiftUI
import Shared

/// How many messages I haven't seen: white on red, up to "99+".
struct RedBadge: View {
    @Environment(AppModel.self) private var model
    let count: Int
    var size: CGFloat = 22

    var body: some View {
        Text(GroupChat.shared.badge(n: Int32(count))).font(.body(13, .heavy)).foregroundStyle(.white).lineLimit(1).fixedSize()
            .padding(.horizontal, 6).frame(minWidth: size, minHeight: size)
            .background(CardColor.badge, in: Capsule())
            .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            .accessibilityLabel(GroupChat.shared.unread(n: Int32(count), sp: model.speech))
            .accessibilityIdentifier("unread")
    }
}

/// White rounded card that holds rows, with a thin line of shade under it.
struct RowCard<Content: View>: View {
    @ViewBuilder var content: Content

    var body: some View {
        VStack(spacing: 0) { content }
            .frame(maxWidth: .infinity)
            .background(CardColor.tile)
            .clipShape(RoundedRectangle(cornerRadius: 20))
            .compositingGroup() // the shadow of the shape only, not of the words on it
            .shadow(color: CardColor.line, radius: 0, x: 0, y: 2)
    }
}

/// Dark header with a rounded bottom: back (with my other unread messages on it), the group's name, a teal line.
struct ChatHeader<Trailing: View, Below: View>: View {
    @Environment(AppModel.self) private var model
    let name: String
    var line: String?
    var elsewhere = 0
    let back: () -> Void
    @ViewBuilder var trailing: Trailing
    @ViewBuilder var below: Below

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 0) {
                Button(action: { Analytics.tap("group_chat_back"); back() }) {
                    HStack(spacing: 6) {
                        Image(systemName: "chevron.backward").font(.system(size: 21, weight: .bold)).foregroundStyle(.white)
                        if elsewhere > 0 { RedBadge(count: elsewhere) }
                    }
                    .padding(.horizontal, 14).frame(minWidth: 48, minHeight: 48).contentShape(Rectangle())
                }
                .buttonStyle(TilePress())
                .accessibilityLabel(model.speech.texts.back)
                .accessibilityValue(elsewhere > 0 ? GroupChat.shared.unread(n: Int32(elsewhere), sp: model.speech) : "")
                .accessibilityIdentifier("back")
                VStack(alignment: .leading, spacing: 1) {
                    // Long names start smaller, and big text grows this only a little: the messages need the room.
                    Text(name.uppercased()).font(.display(name.count > 20 ? 22 : 28)).foregroundStyle(.white)
                        .fitLines(4, scale: 0.6).fixedSize(horizontal: false, vertical: true)
                        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
                        .accessibilityAddTraits(.isHeader)
                    if let line {
                        Text(line).font(.body(13, .heavy)).foregroundStyle(Color.brandTeal).fitLines(nil).accessibilityIdentifier("hereNow")
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.trailing, 10)
                trailing
            }
            below
        }
        .padding(.leading, 4).padding(.trailing, 12).padding(.top, 8).padding(.bottom, 14)
        .background { UnevenRoundedRectangle(bottomLeadingRadius: 28, bottomTrailingRadius: 28).fill(CardColor.hero).ignoresSafeArea(edges: .top) }
    }
}

/// Swipe from the left edge to go back (iOS turns its own off when the navigation bar is hidden).
private struct EdgeSwipeBack: ViewModifier {
    let back: () -> Void
    func body(content: Content) -> some View {
        content.simultaneousGesture(DragGesture(minimumDistance: 20).onEnded { g in
            if g.startLocation.x < 24, g.translation.width > 80, abs(g.translation.width) > abs(g.translation.height) { back() }
        })
    }
}

extension View {
    /// Pistio draws its own header: no navigation bar, and no tab bar either. The system's back button is hidden too:
    /// a page opened from Explore's search results kept iOS's bar and its round back button above our own (Dec 26).
    func ownHeader(back: @escaping () -> Void) -> some View {
        toolbar(.hidden, for: .navigationBar).toolbar(.hidden, for: .tabBar).navigationBarBackButtonHidden(true)
            .modifier(EdgeSwipeBack(back: back))
    }
}

/// A group's chat (approved mockup, Dec 22): who's here on top, what everyone wrote, one-tap messages as tiles and
/// "Write your own". The people button opens the members page.
struct GroupChatView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize
    let groupId: String
    /// Where "3 new" goes, for as long as the chat is open.
    @State private var fresh: FreshMessages?
    @State private var writing = false
    /// Large text: the answers past the two likeliest are open.
    @State private var moreReplies = false
    @State private var repliesHeight: CGFloat = 0
    @State private var askRules = false
    @State private var members = false
    /// A tap on someone opens their card (friend or not: "Add friend" is there too).
    @State private var card: FriendID?

    private var key: String { ChatKey.shared.group(id: groupId) }

    var body: some View {
        Group {
            if let g = model.social.activeGroups.first(where: { $0.id == groupId }) {
                // "12 min ago" keeps moving while the chat is open.
                TimelineView(.periodic(from: .now, by: 30)) { _ in
                    GeometryReader { room in chat(g, height: room.size.height) }
                }
                .modifier(ChatOnScreen(chat: key, covered: card != nil) {
                    if fresh == nil { fresh = model.messages.fresh(key) }
                })
            } else {
                VStack(alignment: .leading, spacing: 0) {
                    ChatHeader(name: "", back: { dismiss() }, trailing: { EmptyView() }, below: { EmptyView() })
                    Text(model.speech.texts.youreNoLongerInThis)
                        .font(.body(16, .semibold)).foregroundStyle(CardColor.ink).padding(20)
                    Spacer()
                }
            }
        }
        .background(CardColor.page.ignoresSafeArea())
        .ownHeader { dismiss() }
        .wholeScreen(in: .friends)
        .navigationDestination(isPresented: $members) { GroupMembersView(groupId: groupId) { dismiss() } }
        .sheet(item: $card) { FriendSheet(friendId: $0.id) }
        .messageRules($askRules) { writing = true }
        .tracked("GroupChatView")
    }

    @ViewBuilder private func chat(_ g: SkiGroup, height: CGFloat) -> some View {
        let sp = model.speech
        let now = Date()
        // Little room (big text, the smallest phones, the keyboard): people scroll away with the messages, and the
        // tiles are one row that scrolls sideways, so there's always a conversation to read.
        let tight = textSize >= .xxxLarge || height < 540
        let group = model.social.named(g, meName: model.settings.displayName)
        let mode = model.social.skiGroup
        let people = model.groupPeople(group, now: now)
        let thread = model.messages.groupThread(groupId)
        let known = group.members + model.social.graph.friends.map { GroupMember(id: $0.id, name: $0.name, picture: $0.picture) }
        let lines = GroupChat.shared.lines(messages: thread, meId: model.userId, newFrom: fresh?.first, fresh: Int32(fresh?.count ?? 0),
                                           people: known, sp: sp)
        let elsewhere = model.messages.unread.filter { $0.key != key }.values.reduce(0, +)
        let top = VStack(spacing: 12) {
            PeopleStrip(people: people) { card = FriendID(id: $0) }
            if mode?.id != g.id { showOnMap(g, sp) }
        }

        VStack(spacing: 0) {
            ChatHeader(name: g.name, line: GroupChat.shared.hereLine(people: people, group: group, mode: mode, iAmHere: model.onLocation, sp: sp),
                       elsewhere: elsewhere, back: { dismiss() }, trailing: {
                Button {
                    Analytics.tap("group_members")
                    // The keyboard goes first: it came back by itself with the page, over the box.
                    UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
                    members = true
                } label: {
                    Image(systemName: "person.3.fill").font(.system(size: 18, weight: .bold)).foregroundStyle(.white)
                        .frame(width: 48, height: 48).background(CardColor.sent, in: RoundedRectangle(cornerRadius: 16))
                }
                .buttonStyle(TilePress())
                .accessibilityLabel(GroupChat.shared.membersButton(sp: sp))
                .accessibilityIdentifier("groupMembers")
            }, below: { if !tight { top.padding(.top, 12).padding(.leading, 8) } })

            ScrollViewReader { scroll in
                ScrollView {
                    VStack(spacing: 0) {
                        if tight { top.padding(12).background(CardColor.hero, in: RoundedRectangle(cornerRadius: 20)).padding([.horizontal, .top], 12) }
                        GroupLines(lines: lines, open: { card = FriendID(id: $0) }) { m, pin in
                            model.selectedTab = .ski
                            // A meet-up that's on: I'm coming, and my phone guides me there.
                            if let meet = model.meetUps.fromChat(m) { model.meetUps.go(meet) }
                            else { model.navigator.navigate(to: pin, name: m.place ?? g.name, overview: true) }
                        }
                        Color.clear.frame(height: 1).id("end").accessibilityHidden(true)
                    }
                }
                .defaultScrollAnchor(.bottom)
                .scrollDismissesKeyboard(.interactively)
                .onChange(of: thread.last?.id) { withAnimation(.easeOut(duration: 0.2)) { scroll.scrollTo("end", anchor: .bottom) } }
                .onChange(of: tight) { scroll.scrollTo("end", anchor: .bottom) }
                .onChange(of: writing) { scroll.scrollTo("end", anchor: .bottom) }
            }
            .frame(maxHeight: .infinity)

            VStack(alignment: .leading, spacing: 10) {
                if thread.isEmpty { FriendCardHeading(text: QuickMessages.shared.sectionTitle(sp: sp)).padding(.horizontal, 16) }
                else { RoundedRectangle(cornerRadius: 1).fill(CardColor.line).frame(height: 2).padding(.horizontal, 16).accessibilityHidden(true) }
                if writing {
                    WriteBox(placeholder: GroupChat.shared.placeholder(sp: sp)) { text in
                        guard model.messages.sendText(text, toGroup: groupId) else { return }
                        writing = false
                    }
                    .padding(.horizontal, 16)
                } else {
                    sending(thread, now: now, tight: tight, height: height, sp: sp)
                }
            }
            .padding(.bottom, 12)
        }
    }

    private func showOnMap(_ g: SkiGroup, _ sp: Speech) -> some View {
        Button { Analytics.tap("group_on_map"); model.social.choose(groupId: g.id) } label: {
            HStack(spacing: 8) {
                Image(systemName: "figure.skiing.downhill").font(.system(size: 19, weight: .bold)).foregroundStyle(Color.brandTeal).accessibilityHidden(true)
                Text(GroupChat.shared.showOnMap(sp: sp)).font(.body(15, .heavy)).foregroundStyle(.white).fitLines(nil)
            }
            .padding(.horizontal, 14).padding(.vertical, 8)
            .frame(maxWidth: .infinity, minHeight: 48)
            .background(CardColor.sent, in: RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(TilePress())
        .accessibilityIdentifier("showGroup")
    }

    /// The one-tap messages and "Write your own".
    @ViewBuilder private func sending(_ thread: [QuickMessage], now: Date, tight: Bool, height: CGFloat, sp: Speech) -> some View {
        let rec = model.recorder
        let me = QuickMeNow(position: rec.lastPoint?.coordinate, activity: rec.isRecording ? rec.liveState : nil, stillForS: nil, route: nil,
                            navigatingToFriend: false, etaToFriendS: nil, heading: model.headingTo)
        let list = QuickMessages.shared.suggestGroup(map: model.map, me: me, thread: thread, meId: model.userId, now: now.epoch, sp: sp)
        // Big text would cut the words of a sideways row: then the two likeliest answers, whole, and the others behind "More replies".
        let big = textSize.isAccessibilitySize
        let likeliest = Int(GroupChat.shared.LIKELIEST)
        let shown = big && !moreReplies ? Array(list.prefix(likeliest)) : Array(list)
        let tile = { (i: Int) in
            let s = shown[i]
            return Button { Analytics.tap("group_quick_message", ["code": s.code.name]); moreReplies = false; model.messages.send(s, toGroup: groupId) } label: { TileLabel(symbol: s.code.symbol, label: s.label, reply: s.isReply) }
                .buttonStyle(TilePress())
                .accessibilityHint(sp.texts.sendsItToTheGroup)
                .accessibilityIdentifier("quickSuggestion")
        }
        let tiles = ForEach(shown.indices, id: \.self) { tile($0) }
        let write = Button {
            Analytics.tap("write_your_own")
            if model.settings.messageRulesAgreed { writing = true } else { askRules = true }
        } label: { TileLabel(symbol: "pencil", label: FriendCard.shared.writeYourOwn(sp: sp), reply: false) }
            .buttonStyle(TilePress())
            .accessibilityIdentifier("writeYourOwn")
        if big {
            let stack = VStack(spacing: 10) {
                tiles
                if list.count > likeliest {
                    Button { Analytics.tap("more_replies", ["open": !moreReplies]); moreReplies.toggle() } label: {
                        TileLabel(symbol: moreReplies ? "chevron.up" : "chevron.down",
                                  label: moreReplies ? GroupChat.shared.fewerReplies(sp: sp) : GroupChat.shared.moreReplies(sp: sp), reply: false)
                    }
                    .buttonStyle(TilePress())
                    .accessibilityIdentifier("moreReplies")
                }
                write
            }
            .padding(.horizontal, 16).padding(.bottom, 2)
            // As tall as its tiles, up to half the screen; past that it scrolls.
            ScrollView { stack.onGeometryChange(for: CGFloat.self) { $0.size.height } action: { repliesHeight = $0 } }
                .scrollBounceBehavior(.basedOnSize)
                .frame(height: min(max(repliesHeight, 1), height * 0.5))
        } else if tight {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) { Group { tiles; write }.frame(width: 175) }
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 16).padding(.bottom, 2)
            }
        } else {
            VStack(spacing: 10) {
                TileRows(labels: shown.map(\.label)) { tile($0) }
                write.fixedSize(horizontal: false, vertical: true) // as tall as its words, not all the room left
            }
            .padding(.horizontal, 16)
        }
    }
}

/// The others, those here first. Up to four fill the width; more scroll sideways, the next one peeking in.
private struct PeopleStrip: View {
    @Environment(\.dynamicTypeSize) private var textSize
    let people: [GroupPerson]
    let open: (String) -> Void
    @State private var width: CGFloat = 0

    /// How much smaller a name's font must be for its longest word to fit [width] ("Constanti/n" otherwise). It may
    /// break after a hyphen.
    private func wholeWords(_ text: String, size: CGFloat, width: CGFloat) -> CGFloat {
        let scaled = UIFontMetrics(forTextStyle: .body).scaledValue(for: size)
        guard width > 1, let font = UIFont(name: "Manrope-ExtraBold", size: scaled) else { return 1 }
        let longest = text.split(whereSeparator: { $0 == " " || $0 == "-" }).map { (String($0) + "-" as NSString).size(withAttributes: [.font: font]).width }.max() ?? 0
        return longest > width ? max(0.5, width / longest * 0.98) : 1
    }

    var body: some View {
        let fit = textSize >= .xxxLarge ? 2 : 4
        let scrolls = people.count > fit
        let w = scrolls ? width / (CGFloat(fit) + 0.4) : width / CGFloat(max(people.count, fit - 1))
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .top, spacing: 0) {
                ForEach(people, id: \.member.id) { p in
                    Button { Analytics.tap("group_person"); open(p.member.id) } label: {
                        VStack(spacing: 0) {
                            Avatar(name: p.member.name, picture: p.member.picture, size: 48, ring: p.here ? .brandTeal : CardColor.batteryEmpty)
                            let first = FriendsSkiing.shared.firstName(name: p.member.name)
                            Text(first).font(.body(13 * wholeWords(first, size: 13, width: w - 6), .heavy)).foregroundStyle(.white)
                                .multilineTextAlignment(.center).fitLines(2, scale: 0.6).padding(.top, 5)
                            if let place = p.place {
                                Text(place).font(.body(12, .semibold)).foregroundStyle(CardColor.onHero)
                                    .multilineTextAlignment(.center).fitLines(3, scale: 0.7)
                            }
                        }
                        .padding(.horizontal, 3).padding(.top, 2)
                        .frame(width: max(w, 1))
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(TilePress())
                    .accessibilityElement(children: .combine)
                    .accessibilityIdentifier("groupPerson")
                }
            }
            .fixedSize(horizontal: false, vertical: true)
        }
        .scrollDisabled(!scrolls)
        .frame(maxWidth: .infinity)
        .background { GeometryReader { g in Color.clear.onAppear { width = g.size.width }.onChange(of: g.size.width) { _, v in width = v } } }
    }
}

/// The conversation: someone's name once above their messages in a row, their photo once beside the last of them.
private struct GroupLines: View {
    @Environment(AppModel.self) private var model
    let lines: [GroupLine]
    let open: (String) -> Void
    let go: (QuickMessage, Coordinate) -> Void
    @State private var all = false

    var body: some View {
        // Everything new is always there, however much it is.
        let new = lines.firstIndex { $0.freshAbove != nil }.map { lines.count - $0 } ?? 0
        let shown = max(Int(GroupChat.shared.SHOWN), new)
        let list = all ? lines : Array(lines.suffix(shown))
        VStack(spacing: 0) {
            if lines.isEmpty {
                Text(GroupChat.shared.empty(sp: model.speech)).font(.body(15, .semibold)).foregroundStyle(CardColor.muted).fitLines(nil)
                    .frame(maxWidth: .infinity).padding(.vertical, 24)
            }
            if !all, lines.count > shown {
                Button { Analytics.tap("earlier_messages"); all = true } label: {
                    Text(FriendCard.shared.earlier(sp: model.speech)).font(.body(13, .bold)).foregroundStyle(Color.brandLink)
                        .padding(.horizontal, 16).frame(minHeight: 48).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
            ForEach(Array(list.enumerated()), id: \.element.message.id) { i, l in
                if let n = l.freshAbove { NewLine(text: GroupChat.shared.freshLine(n: n.int32Value, sp: model.speech)) }
                VStack(alignment: .leading, spacing: 3) {
                    if l.showName { Text(l.name).font(.body(13, .heavy)).foregroundStyle(CardColor.muted).fitLines(nil).padding(.leading, 42) }
                    if l.mine {
                        MessageBubble(message: l.message, mine: true, go: go)
                    } else {
                        HStack(alignment: .bottom, spacing: 0) {
                            // The target is bigger than the photo looks.
                            if l.showPhoto {
                                Button { Analytics.tap("message_photo"); open(l.message.fromId) } label: {
                                    Avatar(name: l.person.name, picture: l.person.picture, size: 32)
                                        .frame(width: 40, height: 44, alignment: .bottomLeading).contentShape(Rectangle())
                                }
                                .buttonStyle(TilePress())
                                .accessibilityLabel(l.name)
                                .accessibilityIdentifier("messagePhoto")
                            } else {
                                Color.clear.frame(width: 40, height: 1)
                            }
                            MessageBubble(message: l.message, mine: false, go: go)
                        }
                    }
                }
                .padding(.top, i == 0 || l.freshAbove != nil ? 0 : l.showName ? 14 : l.mine ? 6 : 3)
            }
        }
        .padding(.horizontal, 16).padding(.vertical, 14)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("conversation")
    }
}

/// "3 new", above the first message I hadn't seen.
private struct NewLine: View {
    let text: String
    var body: some View {
        HStack(spacing: 10) {
            RoundedRectangle(cornerRadius: 1).fill(CardColor.fresh).frame(height: 2)
            Text(text).font(.body(13, .heavy)).foregroundStyle(CardColor.fresh).fixedSize()
            RoundedRectangle(cornerRadius: 1).fill(CardColor.fresh).frame(height: 2)
        }
        .padding(.top, 14).padding(.bottom, 8)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("newLine")
    }
}

extension AppModel {
    /// Everyone else in the group and where they are, as far as I may know.
    func groupPeople(_ group: SkiGroup, now: Date) -> [GroupPerson] {
        let live = friends.friends.map { f in
            GroupChat.shared.seen(id: f.id, way: f.currentWay, activity: f.activity, updatedAt: f.updatedAt.epoch, stale: f.isStale(now: now),
                                  paused: f.sharingPaused, now: now.epoch, sp: speech)
        }
        return GroupChat.shared.people(group: group, live: live, graph: social.graph, mode: social.skiGroup, iAmHere: onLocation,
                                       meId: userId, sp: speech)
    }
}

extension SocialStore {
    /// The group with everyone's name: the server's list, or (not synced yet) my friends in it.
    func named(_ g: SkiGroup, meName: String) -> SkiGroup {
        guard g.members.isEmpty else { return g }
        return g.withMembers(list: g.memberIds.map { id in person(id) ?? GroupMember(id: id, name: id == g.ownerId ? meName : "…", picture: nil) })
    }
}
