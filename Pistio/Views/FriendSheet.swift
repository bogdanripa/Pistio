import SwiftUI
import CoreLocation
import Shared

/// Wraps a friend id for `.sheet(item:)`.
struct FriendID: Identifiable, Hashable { let id: String }

/// Tapping a friend (on the map, in Friends or in a group) opens their card (approved mockup, Dec 22): dark header
/// with who, how far, where and battery ("Add friend" when we aren't friends yet); the conversation; one-tap messages
/// as tiles and "Write your own"; GET TOGETHER; and a quiet "Remove friend" and "Report or block".
struct FriendSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize
    let friendId: String
    @State private var detent = PresentationDetent.large
    @State private var writing = false
    @State private var askRules = false
    @State private var reporting = false
    @State private var removing = false
    /// What reporting or blocking came to ("Reported…", "Couldn't reach Pistio…").
    @State private var notice: String?
    @State private var bondNote: String?

    var body: some View {
        // Ages ("1 min ago", the ETA) keep moving while the card is open.
        TimelineView(.periodic(from: .now, by: 30)) { _ in card }
            .background(CardColor.page)
            .presentationDetents([.medium, .large], selection: $detent)
            // The card's header draws the grabber.
            .presentationDragIndicator(.hidden)
            .presentationBackground(CardColor.page)
            .modifier(ChatOnScreen(chat: ChatKey.shared.person(id: friendId)))
            .onChange(of: writing) { _, now in if now { detent = .large } }
            // An event in the conversation was opened: it's on its tab, under this card.
            .onChange(of: model.selectedTab) { _, tab in if tab == .events { dismiss() } }
            .tracked("FriendSheet")
    }

    private var card: some View {
        let sp = model.speech
        let now = Date()
        let saved = model.social.graph.friends.first { $0.id == friendId }
        // Not a friend: someone from one of my groups.
        let member = model.social.person(friendId)
        let live = model.friends.friends.first { $0.id == friendId }
        let name = live?.name ?? saved?.name ?? member?.name ?? ""
        let picture = saved?.picture ?? member?.picture
        let seen = live.flatMap { $0.sharingPaused ? nil : $0 }
        let fresh = seen.map { !$0.isStale(now: now) } ?? false
        let route = seen.flatMap { routeTo($0) }
        let thread = model.messages.thread(with: friendId)
        let suggestions = quickSuggestions(live, canSee: seen != nil, fresh: fresh, name: name, route: route, thread: thread, now: now)
        let bond: Bond = friendId.hasPrefix("demo-") || name.isEmpty ? .friends
            : FriendCard.shared.bond(id: friendId, graph: model.social.graph, requests: model.social.requests)

        return ScrollView {
            VStack(spacing: 0) {
                FriendCardHeader(name: name, picture: picture, kicker: kicker(live, now: now), fresh: fresh, seen: seen,
                                 distance: seen.flatMap { distance(to: $0) }, now: now, bond: bond, bondNote: bondNote) { addFriend(name: name, bond: bond) }
                VStack(alignment: .leading, spacing: 20) {
                    if !thread.isEmpty {
                        FriendConversation(messages: thread, meId: model.userId) { m, pin in
                            model.selectedTab = .ski
                            dismiss()
                            model.navigator.navigate(to: pin, name: m.place ?? name, overview: true)
                        }
                        RoundedRectangle(cornerRadius: 1).fill(CardColor.line).frame(height: 2).accessibilityHidden(true)
                    }
                    VStack(alignment: .leading, spacing: 10) {
                        if thread.isEmpty { FriendCardHeading(text: QuickMessages.shared.sectionTitle(sp: sp)) }
                        tiles(suggestions, name: name, sp: sp)
                        if writing {
                            WriteBox(placeholder: FriendCard.shared.placeholder(name: name, sp: sp)) { text in
                                guard model.messages.sendText(text, to: friendId) else { return }
                                writing = false
                            }
                        } else {
                            Button {
                                Analytics.tap("write_your_own")
                                if model.settings.messageRulesAgreed { writing = true } else { askRules = true }
                            } label: { TileLabel(symbol: "pencil", label: FriendCard.shared.writeYourOwn(sp: sp), reply: false) }
                                .buttonStyle(TilePress())
                                .accessibilityIdentifier("writeYourOwn")
                        }
                    }
                    if let seen { getTogether(seen, name: name, route: route, sp: sp) }
                    // Side by side, or one under the other when the words don't fit.
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 0) { quiet(friend: saved, sp) }.fixedSize()
                        VStack(spacing: 0) { quiet(friend: saved, sp) }
                    }
                    .frame(maxWidth: .infinity)
                    .confirmationDialog(sp.texts.removeQuestion(name: name), isPresented: $removing, titleVisibility: .visible) {
                        Button(sp.texts.removeFriend, role: .destructive) {
                            Analytics.tap("remove_friend_confirm")
                            model.social.removeFriend(friendId)
                            dismiss()
                        }
                        Button(FriendCard.shared.cancel(sp: sp), role: .cancel) { Analytics.tap("remove_friend_cancel") }
                    } message: {
                        Text(sp.texts.youllStopSeeingEachOther)
                    }
                }
                .padding(.horizontal, 20).padding(.top, 20).padding(.bottom, 12)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .messageRules($askRules) { writing = true }
        .confirmationDialog(FriendCard.shared.reportOrBlock(sp: sp), isPresented: $reporting, titleVisibility: .visible) {
            if model.messages.canReport(friendId) {
                Button(FriendCard.shared.report(sp: sp)) {
                    Analytics.tap("report_messages")
                    model.social.reportMessages(friendId)
                    notice = FriendCard.shared.reported(sp: sp)
                }
            }
            Button(FriendCard.shared.block(name: name, sp: sp), role: .destructive) {
                Analytics.tap("block_person")
                model.social.block(RequestPerson(id: friendId, name: name, picture: picture))
                model.messages.forget(friendId)
                dismiss()
            }
            Button(FriendCard.shared.cancel(sp: sp), role: .cancel) { Analytics.tap("report_or_block_cancel") }
        } message: {
            Text(model.messages.canReport(friendId)
                 ? FriendCard.shared.reportText(sp: sp) + "\n" + FriendCard.shared.blockText(sp: sp) : FriendCard.shared.blockText(sp: sp))
        }
        .alert(notice ?? "", isPresented: Binding(get: { notice != nil }, set: { if !$0 { notice = nil } })) {
            Button("OK", role: .cancel) { Analytics.tap("friend_notice_ok") }
        }
    }

    /// The card's last words: remove them (a friend only), report or block.
    @ViewBuilder private func quiet(friend: Shared.Friend?, _ sp: Speech) -> some View {
        if friend != nil { quietButton(sp.texts.removeFriend, id: "removeFriend") { removing = true } }
        quietButton(FriendCard.shared.reportOrBlock(sp: sp), id: "reportOrBlock") { reporting = true }
    }

    private func quietButton(_ title: String, id: String, action: @escaping () -> Void) -> some View {
        Button { Analytics.tap(id); action() } label: {
            Text(title).font(.body(13, .bold)).foregroundStyle(CardColor.muted)
                .padding(.horizontal, 16).frame(minHeight: 48).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(id)
    }

    // MARK: messages

    /// Pairs side by side; one under the other at the accessibility text sizes, so no word gets squeezed.
    private var columns: [GridItem] {
        Array(repeating: GridItem(.flexible(), spacing: 10), count: textSize.isAccessibilitySize ? 1 : 2)
    }

    private func tiles(_ list: [QuickSuggestion], name: String, sp: Speech) -> some View {
        TileRows(labels: list.map(\.label)) { i in
            let s = list[i]
            Button { Analytics.tap("friend_quick_message", ["code": s.code.name]); model.messages.send(s, to: friendId) } label: { TileLabel(symbol: s.code.symbol, label: s.label, reply: s.isReply) }
                .buttonStyle(TilePress())
                .accessibilityHint(sp.texts.sendsItTo(name: name))
                .accessibilityIdentifier("quickSuggestion")
        }
    }

    // MARK: get together

    private func getTogether(_ f: Friend, name: String, route: Route?, sp: Speech) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            FriendCardHeading(text: FriendCard.shared.getTogether(sp: sp))
            LazyVGrid(columns: columns, spacing: 10) {
                // Directions only when I'm at the ski area (not exploring it from afar, not at home).
                if model.onLocation {
                    Button {
                        Analytics.tap("friend_take_me")
                        model.selectedTab = .ski
                        dismiss()
                        model.navigator.navigate(to: f.position, name: name, overview: true)
                    } label: {
                        WayLabel(symbol: "arrow.triangle.turn.up.right.diamond.fill", label: FriendCard.shared.takeMeThere(sp: sp),
                                 detail: route.map { FriendCard.shared.wayLine(route: $0, sp: sp) }, primary: true)
                    }
                    .buttonStyle(TilePress())
                    .accessibilityIdentifier("takeMeThere")
                }
                Button {
                    Analytics.tap("friend_show_on_map")
                    model.selectedTab = .ski
                    dismiss()
                    // After the sheet has gone, so the map is the one in front.
                    Task { try? await Task.sleep(for: .milliseconds(350)); model.showFriendOnMap = friendId }
                } label: { WayLabel(symbol: "map", label: FriendCard.shared.showOnMap(sp: sp), detail: nil, primary: false) }
                    .buttonStyle(TilePress())
                    .accessibilityIdentifier("showOnMap")
            }
        }
    }

    // MARK: add friend

    private func addFriend(name: String, bond: Bond) {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        if bond == .theyAsked, let r = model.social.requests.incoming.first(where: { $0.from?.id == friendId }) {
            model.social.answer(r, accept: true, lang: model.speech.lang)
            return
        }
        Task {
            let r = await model.social.sendRequest(toId: friendId, email: nil, typed: name, lang: model.speech.lang)
            bondNote = r.ok ? nil : r.text
        }
    }

    // MARK: what the card says

    private func kicker(_ live: Friend?, now: Date) -> String {
        let sp = model.speech
        guard let live else { return FriendCard.shared.nothingLive(id: friendId, graph: model.social.graph, now: now.epoch, sp: sp) }
        if live.sharingPaused { return FriendCard.shared.paused(sp: sp) }
        return FriendCard.shared.kicker(updatedAt: live.updatedAt.epoch, seenAt: live.seenAt.map { KotlinDouble(value: $0.epoch) }, now: now.epoch, stale: live.isStale(now: now), sp: sp)
    }

    /// The 3–4 messages worth one tap right now (Shared `QuickMessages`): from what they and I are doing.
    private func quickSuggestions(_ live: Friend?, canSee: Bool, fresh: Bool, name: String, route: Route?,
                                  thread: [QuickMessage], now: Date) -> [QuickSuggestion] {
        let rec = model.recorder, nav = model.navigator
        let mine = rec.lastPoint?.coordinate
        let toFriend = nav.isNavigating && nav.title == name
        let me = QuickMeNow(
            position: mine,
            activity: rec.isRecording ? rec.liveState : nil,
            stillForS: rec.isRecording ? QuickMessages.shared.stillFor(recent: Array(rec.points.suffix(150)), now: now.epoch) : nil,
            route: nav.isNavigating && !toFriend ? nav.route : nil,
            navigatingToFriend: toFriend,
            etaToFriendS: toFriend ? KotlinDouble(value: nav.remainingSeconds) : route.map { KotlinDouble(value: $0.duration) },
            heading: model.headingTo)
        let friend = QuickFriendNow(
            position: canSee ? live?.position : nil,
            activity: canSee ? live?.activity : nil,
            fresh: fresh,
            stillForS: (canSee ? live?.stillSince : nil).map { KotlinDouble(value: now.timeIntervalSince($0)) },
            heading: canSee ? live?.heading : nil)
        return QuickMessages.shared.suggest(map: model.map, me: me, friend: friend, thread: thread, meId: model.userId,
                                            now: now.epoch, sp: model.speech)
    }

    /// The way to them, for "≈ 6 min · 1.2 km · 1 lift" on the button.
    private func routeTo(_ f: Friend) -> Route? {
        guard let map = model.map, let router = model.router, let me = model.recorder.lastPoint?.coordinate,
              map.boundingBox?.contains(c: me) == true, let node = map.nearestNode(to: f.position) else { return nil }
        return router.directions(from: me, riding: model.navigator.ridingLift(at: me), toNode: node.int32Value, profile: model.routingProfile, conditions: model.conditions)
    }

    private func distance(to f: Friend) -> Double? {
        guard let me = model.recorder.lastPoint?.coordinate ?? CLLocationManager().location.map({ Coordinate(latitude: $0.coordinate.latitude, longitude: $0.coordinate.longitude) })
        else { return nil }
        return CLLocation(latitude: me.latitude, longitude: me.longitude)
            .distance(from: CLLocation(latitude: f.position.latitude, longitude: f.position.longitude))
    }
}

/// Before the first typed message on this phone (the App Store asks for it): what's not OK, and the Terms.
private struct MessageRules: ViewModifier {
    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL
    @Binding var shown: Bool
    let agreed: () -> Void

    func body(content: Content) -> some View {
        let sp = model.speech
        content.alert(FriendCard.shared.rulesTitle(sp: sp), isPresented: $shown) {
            Button(FriendCard.shared.rulesAgree(sp: sp)) {
                Analytics.tap("message_rules_agree")
                model.settings.messageRulesAgreed = true
                agreed()
            }
            Button(FriendCard.shared.rulesRead(sp: sp)) { Analytics.tap("message_rules_read"); openURL(AppModel.termsURL) }
            Button(FriendCard.shared.cancel(sp: sp), role: .cancel) { Analytics.tap("message_rules_cancel") }
        } message: { Text(FriendCard.shared.rulesText(sp: sp)) }
    }
}

extension View {
    func messageRules(_ shown: Binding<Bool>, agreed: @escaping () -> Void) -> some View { modifier(MessageRules(shown: shown, agreed: agreed)) }
}

extension QuickCode {
    /// On its tile.
    var symbol: String {
        switch self {
        case .youOk, .imOk: return "face.smiling"
        case .lunch, .hadLunch: return "fork.knife"
        case .apres: return "wineglass"
        case .eta, .etaMin, .notYet, .onLift: return "clock"
        case .onMyWay, .goAhead: return "arrow.right"
        case .meetAt, .here: return "mappin.and.ellipse"
        case .waitForMe, .illWait: return "hand.raised.fill"
        case .needHelp: return "exclamationmark"
        case .notNow: return "xmark"
        case .yes, .ok, .okWaiting, .seeYou: return "checkmark"
        default: return "eye"
        }
    }
}

/// While [chat] is on screen (and the app in front) its messages are read (no red number, no banner) and my checkmarks
/// there keep up. [covered]: a person's card is on top of it.
struct ChatOnScreen: ViewModifier {
    @Environment(AppModel.self) private var model
    @Environment(\.scenePhase) private var phase
    let chat: String
    var covered = false
    /// Before anything is marked as read: where "3 new" goes.
    var before: () -> Void = {}

    func body(content: Content) -> some View {
        content
            .onAppear { before(); model.visibleChat = chat; read() }
            .onDisappear { if model.visibleChat == chat { model.visibleChat = nil } }
            .onChange(of: model.messages.version) { read() }
            .onChange(of: phase) { read() }
            .onChange(of: covered) { _, now in if !now { model.visibleChat = chat; read() } }
            // My checkmarks: a new message (mine or theirs) starts the checks over; closing the chat stops them.
            .task(id: Watch(last: model.messages.last(chat), on: phase == .active && !covered)) {
                if phase == .active, !covered { await model.messages.watchReceipts(chat) }
            }
    }

    private struct Watch: Equatable { let last: String?; let on: Bool }

    /// (Still alive on another tab, but not `visibleChat` then.)
    private func read() { if !covered, phase == .active, model.visibleChat == chat { model.messages.read(chat) } }
}

/// The card's colours, light and dark (Night / Navy, not grey).
enum CardColor {
    static func rgb(_ hex: UInt32) -> UIColor {
        UIColor(red: CGFloat(hex >> 16 & 0xFF) / 255, green: CGFloat(hex >> 8 & 0xFF) / 255, blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
    }
    static func pair(_ light: UInt32, _ dark: UInt32) -> Color {
        Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? rgb(dark) : rgb(light) })
    }
    static let page = pair(0xF3F6FB, 0x020B22)
    static let tile = pair(0xFFFFFF, 0x0B1F4D)
    static let ink = pair(0x051840, 0xFFFFFF)
    static let muted = pair(0x4A5670, 0xB4C0D8)
    static let line = pair(0xD5DCE8, 0x24386B)
    static let hero = pair(0x020B22, 0x051840)
    static let iconBox = pair(0xD9F9F6, 0x1D3A80)
    static let icon = pair(0x051840, 0x00D8CC)
    static let edge = pair(0x0045FB, 0x7EA2FF)
    static let way = pair(0x0045FB, 0xFFFFFF)
    /// Signal, dark enough for small text on the light card.
    static let failed = pair(0xC22F14, 0xFF8A73)
    static let onHero = Color(uiColor: rgb(0xC5D0E6))
    static let glass = Color(uiColor: rgb(0x1A2338)).opacity(0.82)
    static let sent = Color(uiColor: rgb(0x22376B))
    /// "3 new" and its line.
    static let fresh = pair(0xC9230A, 0xFF8A73)
    /// Behind white numbers: Signal, darkened.
    static let badge = Color(uiColor: rgb(0xD3260C))
    static let batteryEmpty = Color(uiColor: rgb(0x8E9BB5))
}

struct FriendCardHeading: View {
    let text: String
    var body: some View {
        Text(text.uppercased()).font(.display(20)).tracking(0.6).foregroundStyle(CardColor.ink).accessibilityAddTraits(.isHeader)
    }
}

/// Who, how far, where, battery, where they're heading; and "Add friend" when we aren't friends yet.
private struct FriendCardHeader: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var textSize
    let name: String
    let picture: String?
    let kicker: String
    let fresh: Bool
    /// Their live position, when they share it.
    let seen: Friend?
    let distance: Double?
    let now: Date
    let bond: Bond
    let bondNote: String?
    let onAddFriend: () -> Void

    var body: some View {
        let sp = model.speech
        VStack(alignment: .leading, spacing: 16) {
            HStack(spacing: 14) {
                Avatar(name: name, picture: picture, size: 76, ring: fresh ? .brandTeal : .white.opacity(0.3), ringWidth: 4)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(kicker).font(.body(13, .heavy)).foregroundStyle(Color.brandTeal).fitLines(nil)
                        .dynamicTypeSize(...DynamicTypeSize.accessibility3) // bigger, an iPhone SE splits "udostępni-a"
                    Text(name.uppercased()).font(.display(32)).foregroundStyle(.white).fitLines(4, scale: 0.6)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityAddTraits(.isHeader)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.trailing, 52)
            }
            if let seen { stats(seen, sp: sp) }
            if let h = seen?.heading {
                HStack(spacing: 10) {
                    Image(systemName: "flag").font(.system(size: 17, weight: .bold)).foregroundStyle(Color.brandTeal)
                    Text(FriendLive.shared.headingLine(h: h, now: now.epoch, sp: sp)).font(.body(14, .semibold)).foregroundStyle(.white).fitLines(nil)
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 12).padding(.vertical, 10)
                .background(CardColor.glass, in: RoundedRectangle(cornerRadius: 14))
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("friendHeading")
            }
            if bond != .friends { addButton(sp) }
        }
        .padding(.horizontal, 20).padding(.top, 35).padding(.bottom, 20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(alignment: .topTrailing) {
            // Snowboard-graphic stripes.
            ZStack(alignment: .topTrailing) {
                Rectangle().fill(Color.brandTeal).frame(width: 160, height: 300).rotationEffect(.degrees(-28)).offset(x: 142, y: -100)
                Rectangle().fill(Color.brandBlue).frame(width: 14, height: 300).rotationEffect(.degrees(-28)).offset(x: -15, y: -55)
            }
            .accessibilityHidden(true)
        }
        .background(CardColor.hero)
        .overlay(alignment: .top) {
            Capsule().fill(.white.opacity(0.35)).frame(width: 40, height: 5).padding(.top, 12).accessibilityHidden(true)
        }
        .clipShape(UnevenRoundedRectangle(bottomLeadingRadius: 28, bottomTrailingRadius: 28))
    }

    @ViewBuilder private func stats(_ f: Friend, sp: Speech) -> some View {
        // At the accessibility text sizes the slope's name gets its own line.
        let ownLine = textSize.isAccessibilitySize
        HStack(alignment: .top, spacing: 16) {
            if let distance {
                let d = FriendCard.shared.distance(m: distance, sp: sp)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(alignment: .firstTextBaseline, spacing: 2) {
                        Text(d.value).font(.display(28))
                        Text(d.unit).font(.display(15))
                    }
                    .foregroundStyle(.white).lineLimit(1).fixedSize().frame(minHeight: 32)
                    statLabel(FriendCard.shared.away(sp: sp))
                }
                .frame(minWidth: 72, alignment: .leading)
                .accessibilityElement(children: .combine)
            }
            if ownLine { Spacer(minLength: 0) } else { place(f, sp: sp) }
            if let b = f.battery {
                VStack(alignment: .leading, spacing: 2) {
                    CardBattery(percent: b, charging: f.charging == true,
                                tone: BatteryGauge.shared.tone(percent: Int32(b), updatedAt: f.updatedAt.epoch, now: now.epoch)).frame(minHeight: 32)
                    statLabel(FriendCard.shared.batteryLabel(updatedAt: f.updatedAt.epoch, now: now.epoch, sp: sp))
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("\(FriendCard.shared.batteryName(sp: sp)) \(b)%")
            }
        }
        if ownLine { place(f, sp: sp) }
    }

    private func place(_ f: Friend, sp: Speech) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            PlaceName(name: FriendCard.shared.place(way: f.currentWay, activity: f.activity, sp: sp)).frame(minHeight: 32)
            statLabel(FriendCard.shared.placeLabel(way: f.currentWay, activity: f.activity, updatedAt: f.updatedAt.epoch,
                                                    seenAt: f.seenAt.map { KotlinDouble(value: $0.epoch) }, now: now.epoch, stale: f.isStale(now: now), sp: sp))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private func statLabel(_ s: String) -> some View {
        Text(s).font(.body(13, .semibold)).foregroundStyle(CardColor.onHero).fitLines(2, scale: 0.85)
    }

    /// "Add friend", then "Request sent" with a tick (or "Accept friend request" when they asked first).
    @ViewBuilder private func addButton(_ sp: Speech) -> some View {
        let sent = bond == .asked
        let label = sent ? FriendCard.shared.requestSent(sp: sp)
            : bond == .theyAsked ? FriendCard.shared.acceptRequest(sp: sp) : FriendCard.shared.addFriend(sp: sp)
        VStack(alignment: .leading, spacing: 6) {
            Button(action: { Analytics.tap("friend_card_add"); onAddFriend() }) {
                HStack(spacing: 10) {
                    Image(systemName: sent ? "checkmark" : "person.badge.plus").font(.system(size: 19, weight: .bold))
                    Text(label).font(.body(17, .heavy)).fitLines(2, scale: 0.8)
                }
                .foregroundStyle(sent ? Color.white : Color.brandNight)
                .padding(.horizontal, 16).padding(.vertical, 10)
                .frame(maxWidth: .infinity, minHeight: 56)
                .background(sent ? CardColor.sent : Color.brandTeal, in: RoundedRectangle(cornerRadius: 18))
            }
            .buttonStyle(TilePress())
            .allowsHitTesting(!sent)
            .accessibilityRemoveTraits(sent ? .isButton : [])
            .accessibilityIdentifier("addFriend")
            if let bondNote { Text(bondNote).font(.body(13, .semibold)).foregroundStyle(.white).fitLines(nil) }
        }
        .sensoryFeedback(.success, trigger: sent) { _, now in now }
        .animation(.spring(response: 0.35, dampingFraction: 0.75), value: sent)
    }
}

/// "RED 77" big; longer names smaller on one line, then two small lines ("RED 66 RASTKOGEL PANORAMAABFAHRT").
private struct PlaceName: View {
    let name: String
    var body: some View {
        ViewThatFits(in: .horizontal) {
            line(28); line(24); line(20)
            Text(name).font(.display(15)).fitLines(3, scale: 0.8).fixedSize(horizontal: false, vertical: true)
        }
        .foregroundStyle(.white)
    }
    private func line(_ size: CGFloat) -> some View { Text(name).font(.display(size)).lineLimit(1).fixedSize() }
}

/// The iPhone's own battery look: filled to its level, the number on it.
private struct CardBattery: View {
    let percent: Int
    let charging: Bool
    let tone: BatteryGauge.Tone
    @ScaledMetric(relativeTo: .body) private var unit: CGFloat = 1

    var body: some View {
        let k = min(unit, 1.5)
        let fill: Color = tone == .critical ? .brandSignal : tone == .stale ? CardColor.onHero : .brandTeal
        HStack(spacing: 2) {
            HStack(spacing: 0) {
                Text("\(percent)").font(.custom("Manrope-ExtraBold", fixedSize: 18 * k))
                if charging { Image(systemName: "bolt.fill").font(.system(size: 10 * k, weight: .black)) }
            }
            .foregroundStyle(Color.brandNight)
            .frame(width: 52 * k, height: 27 * k)
            .background(alignment: .leading) {
                ZStack(alignment: .leading) {
                    CardColor.batteryEmpty
                    fill.frame(width: 52 * k * BatteryGauge.shared.level(percent: Int32(percent)))
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 9 * k, style: .continuous))
            UnevenRoundedRectangle(bottomTrailingRadius: 4, topTrailingRadius: 4).fill(CardColor.batteryEmpty).frame(width: 4, height: 10)
        }
    }
}

/// The conversation: mine on the right in teal, theirs on the left; a pinned one opens the way there.
private struct FriendConversation: View {
    @Environment(AppModel.self) private var model
    let messages: [QuickMessage]
    let meId: String
    let go: (QuickMessage, Coordinate) -> Void
    @State private var all = false

    var body: some View {
        let shown = Int(FriendCard.shared.SHOWN)
        VStack(spacing: 8) {
            if !all, messages.count > shown {
                Button { Analytics.tap("earlier_messages"); all = true } label: {
                    Text(FriendCard.shared.earlier(sp: model.speech)).font(.body(13, .bold)).foregroundStyle(Color.brandLink)
                        .padding(.horizontal, 16).frame(minHeight: 48).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
            ForEach(all ? messages : Array(messages.suffix(shown)), id: \.id) { m in
                MessageBubble(message: m, mine: m.fromId == meId, go: go)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("conversation")
    }
}

/// One message. Slide it to see when it was sent.
struct MessageBubble: View {
    @Environment(AppModel.self) private var model
    let message: QuickMessage
    let mine: Bool
    let go: (QuickMessage, Coordinate) -> Void
    @State private var slide: CGFloat = 0
    @ScaledMetric(relativeTo: .body) private var room: CGFloat = 64
    /// An event someone sent: a tap opens it.
    private var event: EventInMessage? { message.text.flatMap { EventLinks.shared.inMessage(text: $0) } }
    /// A group's meet-up that's on: "Take me there" on it.
    private var canGo: Bool { model.meetUps.fromChat(message) != nil }
    private var receipt: Receipt? { mine ? message.receipt : nil }

    var body: some View {
        let sp = model.speech
        let said = QuickMessages.shared.text(m: message, sp: sp)
        let time = Format.time(message.at)
        VStack(alignment: mine ? .trailing : .leading, spacing: 3) {
            ZStack(alignment: mine ? .trailing : .leading) {
                Text(time).font(.body(13, .bold)).foregroundStyle(CardColor.muted).lineLimit(1).opacity(slide / room).accessibilityHidden(true)
                bubble(said).offset(x: mine ? -slide : slide)
            }
            .frame(maxWidth: .infinity, alignment: mine ? .trailing : .leading)
            .contentShape(Rectangle())
            .simultaneousGesture(DragGesture(minimumDistance: 12)
                .onChanged { g in
                    // Sideways only, so the card still scrolls. Mine slides left, theirs right: into the empty side.
                    guard abs(g.translation.width) > abs(g.translation.height) else { return }
                    slide = min(room, max(0, mine ? -g.translation.width : g.translation.width))
                }
                .onEnded { _ in withAnimation(.spring(response: 0.3, dampingFraction: 0.8)) { slide = 0 } })
            .accessibilityElement(children: .ignore)
            .accessibilityLabel([said, canGo ? sp.texts.takeMeThere : nil, time, receipt.map { QuickMessages.shared.receiptWord(r: $0, sp: sp) }].compactMap { $0 }.joined(separator: ", "))
            .accessibilityAddTraits(message.pin == nil && event == nil ? [] : .isButton)
            .accessibilityAction { if let pin = message.pin { go(message, pin) } else if let event { model.openEvent(slug: event.slug) } }
            .accessibilityIdentifier(canGo ? "meetUpInChat" : "message")
            if mine, let state = QuickMessages.shared.stateLine(m: message, sp: sp) {
                Text(state).font(.body(12, .semibold)).foregroundStyle(message.isFailed ? CardColor.failed : CardColor.muted).multilineTextAlignment(.trailing).fitLines(nil)
            }
        }
    }

    @ViewBuilder private func bubble(_ said: String) -> some View {
        let help = message.code == QuickCode.needHelp.wire
        let look = HStack(alignment: .bottom, spacing: 8) {
            HStack(spacing: 8) {
                if message.pin != nil { Image(systemName: "mappin.and.ellipse").font(.system(size: 17, weight: .bold)) }
                if event != nil { Image(systemName: "calendar").font(.system(size: 17, weight: .bold)) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(said).font(.body(16, .bold)).multilineTextAlignment(.leading).fitLines(nil)
                    if event != nil { Text(model.speech.texts.seeTheEvent).font(.body(14, .heavy)).underline().multilineTextAlignment(.leading).fitLines(nil) }
                    if canGo {
                        Text(model.speech.texts.takeMeThere).font(.body(16, .heavy)).foregroundStyle(.white).fitLines(nil)
                            .padding(.horizontal, 18).padding(.vertical, 9).background(mine ? Color.brandNight : Color.brandBlue, in: Capsule())
                            .padding(.top, 6).padding(.bottom, 2)
                    }
                }
            }
            if let receipt { Checkmarks(receipt: receipt, onSignal: help).padding(.bottom, 2) }
        }
        .foregroundStyle(help || mine ? Color.brandNight : CardColor.ink)
        .padding(.horizontal, 14).padding(.vertical, 10)
        .frame(minHeight: message.pin == nil && event == nil ? 0 : 48)
        .background(help ? Color.brandSignal : mine ? Color.brandTeal : CardColor.tile,
                    in: UnevenRoundedRectangle(topLeadingRadius: 18, bottomLeadingRadius: mine ? 18 : 5, bottomTrailingRadius: mine ? 5 : 18, topTrailingRadius: 18))
        .frame(maxWidth: 290, alignment: mine ? .trailing : .leading)
        if let pin = message.pin {
            Button { Analytics.tap(canGo ? "meet_up_from_chat" : "message_place"); go(message, pin) } label: { look }.buttonStyle(TilePress())
        } else if let event {
            Button { Analytics.tap("event_message"); model.openEvent(slug: event.slug) } label: { look }.buttonStyle(TilePress()).accessibilityIdentifier("eventMessage")
        } else {
            look
        }
    }
}

/// One checkmark: sent. Two: delivered. Two in blue (white on "Need help"): read. Always as wide as two, so the bubble
/// keeps its size.
private struct Checkmarks: View {
    let receipt: Receipt
    let onSignal: Bool
    @ScaledMetric(relativeTo: .body) private var unit: CGFloat = 1

    var body: some View {
        let k = min(unit, 1.5)
        let color = receipt != .read ? Color.brandNight : onSignal ? .white : .brandBlue
        ZStack {
            Tick(x: 5.3).stroke(style: StrokeStyle(lineWidth: 2 * k, lineCap: .round, lineJoin: .round))
            if receipt != .sent { Tick(x: 0).stroke(style: StrokeStyle(lineWidth: 2 * k, lineCap: .round, lineJoin: .round)).transition(.opacity) }
        }
        .foregroundStyle(color)
        .frame(width: 18 * k, height: 12 * k)
        // Faded as one, or the two would show darker where they cross.
        .compositingGroup().opacity(receipt == .read ? 1 : 0.6)
        .animation(.easeOut(duration: 0.25), value: receipt)
        .accessibilityHidden(true)
    }

    private struct Tick: Shape {
        let x: CGFloat
        func path(in r: CGRect) -> Path {
            let u = r.width / 18
            return Path { p in
                p.move(to: CGPoint(x: (1.2 + x) * u, y: 6.8 * u))
                p.addLine(to: CGPoint(x: (4.5 + x) * u, y: 10 * u))
                p.addLine(to: CGPoint(x: (11.5 + x) * u, y: 2 * u))
            }
        }
    }
}

/// One tap sends it: icon square and words. Replies to their question are teal.
/// Tiles in pairs of the same height; one with a long word gets a row of its own (`FriendCard.tileRows`), and at the
/// accessibility text sizes every one does.
struct TileRows<Tile: View>: View {
    @Environment(\.dynamicTypeSize) private var textSize
    let labels: [String]
    @ViewBuilder let tile: (Int) -> Tile

    var body: some View {
        let rows = textSize.isAccessibilitySize ? labels.indices.map { [$0] }
            : FriendCard.shared.tileRows(labels: labels).map { $0.map(\.intValue) }
        VStack(spacing: 10) {
            ForEach(rows, id: \.self) { row in
                HStack(spacing: 10) { ForEach(row, id: \.self) { tile($0) } }
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

/// Two by two, each pair as tall as its taller one (a `LazyVGrid` leaves the shorter one short).
/// One under the other at the accessibility text sizes: in half the width a long word ("AGLOMERAT") broke in the middle.
struct EvenPairs<Tile: View>: View {
    @Environment(\.dynamicTypeSize) private var textSize
    let count: Int
    @ViewBuilder let tile: (Int) -> Tile

    var body: some View {
        let across = textSize.isAccessibilitySize ? 1 : 2
        VStack(spacing: 10) {
            ForEach(Array(stride(from: 0, to: count, by: across)), id: \.self) { i in
                HStack(spacing: 10) {
                    tile(i)
                    if across == 2 { if i + 1 < count { tile(i + 1) } else { Color.clear } }
                }
                .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

struct TileLabel: View {
    let symbol: String
    let label: String
    let reply: Bool

    var body: some View {
        // A long single word gets a smaller size rather than a break in the middle.
        let long = label.split(separator: " ").contains { $0.count > 13 }
        HStack(spacing: 8) {
            Image(systemName: symbol).font(.system(size: 16, weight: .bold)).foregroundStyle(reply ? Color.brandTeal : CardColor.icon)
                .frame(width: 32, height: 32)
                .background(reply ? Color.brandNight : CardColor.iconBox, in: RoundedRectangle(cornerRadius: 10))
                .accessibilityHidden(true)
            Text(label).font(.body(long ? 13 : 15, .heavy)).foregroundStyle(reply ? Color.brandNight : CardColor.ink)
                .multilineTextAlignment(.leading).fitLines(nil).frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(10)
        .frame(maxWidth: .infinity, minHeight: 64, maxHeight: .infinity)
        .background(reply ? Color.brandTeal : CardColor.tile, in: RoundedRectangle(cornerRadius: 20))
        .compositingGroup() // the shadow of the shape only, not of the words on it
        .shadow(color: CardColor.line, radius: 0, x: 0, y: 2)
    }
}

private struct WayLabel: View {
    let symbol: String
    let label: String
    let detail: String?
    let primary: Bool

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: symbol).font(.system(size: 22, weight: .bold)).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                Text(label).font(.body(15, .heavy)).fitLines(nil)
                if let detail { Text(detail).font(.body(13, .semibold)).fitLines(nil) }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .foregroundStyle(primary ? Color.white : CardColor.way)
        .padding(12)
        .frame(maxWidth: .infinity, minHeight: 72, maxHeight: .infinity)
        .background(primary ? Color.brandBlue : CardColor.tile, in: RoundedRectangle(cornerRadius: 20))
        .overlay { RoundedRectangle(cornerRadius: 20).strokeBorder(primary ? Color.brandBlue : CardColor.edge, lineWidth: 2) }
    }
}

/// "Write your own", open: a box (up to 140 characters) and a send button.
struct WriteBox: View {
    @Environment(AppModel.self) private var model
    let placeholder: String
    let send: (String) -> Void
    @State private var draft = ""
    @FocusState private var focused: Bool
    /// The keyboard opens with the box, not again each time its page comes back.
    @State private var opened = false

    var body: some View {
        let sp = model.speech
        let ready = !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        HStack(spacing: 8) {
            TextField(placeholder, text: $draft,
                      prompt: Text(placeholder).foregroundStyle(CardColor.muted), axis: .vertical)
                .font(.body(16, .semibold)).foregroundStyle(CardColor.ink).tint(CardColor.edge)
                .lineLimit(1...5).submitLabel(.send).focused($focused)
                .onChange(of: draft) { _, now in
                    // "Send" on the keyboard types a new line in a box that grows.
                    let enter = now.hasSuffix("\n")
                    let fits = QuickMessages.shared.limit(text: enter ? String(now.dropLast()) : now)
                    if fits != now { draft = fits }
                    if enter, !fits.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { send(fits) }
                }
                .accessibilityIdentifier("messageBox")
            Button { Analytics.tap("typed_message_send"); send(draft) } label: {
                Image(systemName: "arrow.up").font(.system(size: 20, weight: .bold)).foregroundStyle(ready ? Color.white : CardColor.muted)
                    .frame(width: 48, height: 48).background(ready ? Color.brandBlue : CardColor.line, in: RoundedRectangle(cornerRadius: 16))
            }
            .buttonStyle(TilePress()).disabled(!ready)
            .accessibilityLabel(FriendCard.shared.send(sp: sp))
            .accessibilityIdentifier("sendMessage")
        }
        .padding(.leading, 16).padding([.trailing, .vertical], 8)
        .frame(minHeight: 64)
        .background(CardColor.tile, in: RoundedRectangle(cornerRadius: 20))
        .overlay { RoundedRectangle(cornerRadius: 20).strokeBorder(CardColor.edge, lineWidth: 2) }
        .onAppear { if !opened { opened = true; focused = true } }
    }
}
