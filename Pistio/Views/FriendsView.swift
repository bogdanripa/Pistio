import SwiftUI
import Shared

/// Friends (approved mockup, Dec 22): add a friend or meet up, groups with their last message (a tap opens the chat),
/// friends with an unseen message or where they are, and the names your group uses for lifts.
struct FriendsView: View {
    @Environment(AppModel.self) private var model
    @State private var newGroup = false
    @State private var naming: MapWay?
    @State private var picking = false
    @State private var friendSheet: FriendID?

    private var sp: Speech { model.speech }

    @State private var meetUp = false

    private var crew: SkiGroup? { model.social.skiGroup }
    @State private var openGroup: GroupRef?

    /// Friends at this ski area right now who aren't in the crew yet: "Ana and George are at Campiglio too".
    private var suggestion: TripSuggestion? {
        guard let map = model.map else { return nil }
        let here = model.friends.friends.filter { !$0.sharingPaused && !$0.isStale() && (map.boundingBox?.contains(c: $0.position) ?? false) }.map(\.id)
        return Crew.shared.suggestion(graph: model.social.graph, mode: model.social.mode, hereIds: here, resortName: map.name, now: Date().epoch, speech: sp)
    }

    var body: some View { trackedBody.tracked("FriendsView") }

    @ViewBuilder private var trackedBody: some View {
        NavigationStack {
            List {
                Section { FriendsHero { meetUp = true } }
                    .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)

                // No friends yet: the friendly empty state comes first, with the three ways to add someone.
                if model.friendNudge.shows(.friends) {
                    Section { FriendsEmptyState() }
                }

                FriendRequestsSection()

                if let s = suggestion {
                    Section {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(s.title).font(.body(17, .bold)).foregroundStyle(Color.brandInk)
                            Text(s.text).font(.body(13)).foregroundStyle(.secondary)
                            Button(crew == nil ? sp.t(en: "Start a crew", ro: "Faceți gașcă") : sp.t(en: "Add to the crew", ro: "Adaugă în gașcă")) {
                                if let crew { model.social.addMembers(crew, friendIds: s.friendIds, lang: sp.lang) }
                                else { model.social.createGroup(name: s.groupName, friendIds: s.friendIds, meId: model.userId,
                                                                meName: model.settings.displayName, activate: true) }
                            }
                            .buttonStyle(.borderedProminent)
                        }
                        .padding(.vertical, 4)
                    }
                    .listRowBackground(Color.brandIce)
                }

                Section {
                    let groups = model.social.activeGroups.sorted { $0.name < $1.name }
                    if groups.isEmpty {
                        Text(sp.t(en: "Your crew for the trip, or every year: pick friends, share the group's link, and on the slopes see only them.",
                                  ro: "Gașca de tură sau de fiecare an: alegi prieteni, trimiți linkul grupului și pe pârtie îi vezi doar pe ei."))
                            .font(.body(14)).foregroundStyle(CardColor.muted)
                    }
                    ForEach(groups, id: \.id) { g in
                        Button { openGroup = GroupRef(id: g.id) } label: { GroupRow(group: g) }.buttonStyle(.plain).accessibilityIdentifier("groupRow")
                    }
                    .listRowInsets(EdgeInsets()).listRowBackground(CardColor.tile)
                } header: {
                    HStack {
                        FriendCardHeading(text: sp.t(en: "Groups", ro: "Grupuri"))
                        Spacer()
                        Button { newGroup = true } label: {
                            Text(sp.t(en: "New group", ro: "Grup nou")).font(.body(15, .bold)).foregroundStyle(Color.brandLink)
                                .frame(minHeight: 48).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                    .textCase(nil)
                }

                Section {
                    if model.social.graph.friends.isEmpty, !model.friendNudge.shows(.friends) {
                        let demo = model.friends.friends.map(\.name).joined(separator: ", ")
                        Text(sp.t(en: "No friends yet. Send an invite: they're your friend as soon as they open it.",
                                  ro: "Încă nu ai prieteni aici. Trimite o invitație: devin prietenii tăi imediat ce o deschid.")
                             + (demo.isEmpty ? "" : sp.t(en: " Until then, the skiers on the map (\(demo)) are demo friends so you can try regrouping.",
                                                        ro: " Până atunci, schiorii de pe hartă (\(demo)) sunt prieteni demo, ca să poți încerca regruparea.")))
                            .font(.callout).foregroundStyle(.secondary)
                    }
                    ForEach(friendsInOrder, id: \.id) { f in
                        Button { friendSheet = FriendID(id: f.id) } label: {
                            FriendRow(friend: f, live: model.friends.friends.first { $0.id == f.id })
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("friendRow")
                    }
                    .listRowInsets(EdgeInsets()).listRowBackground(CardColor.tile)
                } header: {
                    if !model.social.graph.friends.isEmpty || !model.friendNudge.shows(.friends) {
                        FriendCardHeading(text: sp.t(en: "Friends", ro: "Prieteni")).textCase(nil)
                    }
                }

                Section {
                    ForEach(myAliases, id: \.id) { a in
                        HStack {
                            VStack(alignment: .leading) {
                                Text("“\(a.phrase)”").fontWeight(.medium)
                                Text(aliasDetail(a)).font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            if a.ownerId == model.userId {
                                Button { model.social.removeAlias(a.id) } label: {
                                    Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                                }
                                .buttonStyle(.borderless)
                                .accessibilityLabel(sp.t(en: "Remove", ro: "Șterge"))
                            }
                        }
                        .swipeActions {
                            if a.ownerId == model.userId {
                                Button(sp.t(en: "Remove", ro: "Șterge"), role: .destructive) { model.social.removeAlias(a.id) }
                            }
                        }
                    }
                    if model.map != nil { Button(sp.t(en: "Add a name", ro: "Adaugă un nume")) { picking = true } }
                } header: {
                    Text(sp.t(en: "Our names for lifts and slopes", ro: "Cum le spunem noi"))
                } footer: {
                    Text(sp.t(en: "Say “take me to N1” and hear “Take N1, the Fortini chairlift”. Teach a name by voice: “call this lift N1”, or “N1 is the Fortini chair for the group”.",
                              ro: "Spune „du-mă la N1” și auzi „Luați N1, telescaunul Fortini”. Învață un nume vocal: „numește telescaunul ăsta N1” sau „N1 înseamnă telescaunul Fortini pentru grup”."))
                }

                Section {
                    @Bindable var settings = model.settings
                    Toggle(sp.t(en: "Share my live location", ro: "Partajează locația mea"), isOn: $settings.shareLiveLocation)
                } footer: {
                    Text(sp.t(en: "While you ski, friends at the same ski area as you see where you are. Off anytime: they'll see “location paused”.",
                              ro: "Cât schiezi, prietenii din aceeași zonă de schi văd unde ești. Oprește oricând: vor vedea „locație pe pauză”."))
                }
            }
            .scrollContentBackground(.hidden).background(CardColor.page)
            .refreshable { await model.refreshFriends() }
            .onAppear { if !model.social.requests.isEmpty { model.askForNotificationsIfNeeded() } }
            .toolbar(.hidden, for: .navigationBar)
            .sheet(isPresented: $meetUp) { MeetUpView() }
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
            .sheet(isPresented: $picking) { GroupWayPicker { picking = false; naming = $0 } }
            .sheet(item: Binding(get: { naming.map(IdentifiedWay.init) }, set: { naming = $0?.way })) { NicknameSheet(way: $0.way) }
        }
    }

    /// Who wrote to me first, then by name.
    private var friendsInOrder: [Shared.Friend] {
        let unread = model.messages.unread
        func waits(_ f: Shared.Friend) -> Bool { unread[ChatKey.shared.person(id: f.id)] != nil }
        return model.social.graph.friends.sorted { waits($0) != waits($1) ? waits($0) : $0.name < $1.name }
    }

    private var myAliases: [Alias] {
        guard let map = model.map else { return [] }
        return (sp.aliases?.aliases ?? []).filter { $0.resortId == map.id }.sorted { $0.phrase.lowercased() < $1.phrase.lowercased() }
    }

    private func aliasDetail(_ a: Alias) -> String {
        let way = model.map?.ways[a.wayId].map { sp.shortName(way: $0) }
        let who = a.scope == .personal ? sp.t(en: "just me", ro: "doar eu")
            : model.social.graph.groups.first { $0.id == a.groupId }?.name ?? sp.t(en: "group", ro: "grup")
        let by = a.ownerId == model.userId ? nil : a.ownerName
        return [way, who, by].compactMap { $0 }.joined(separator: " · ")
    }
}

private struct IdentifiedWay: Identifiable {
    let way: MapWay
    var id: String { way.id }
}

/// Night-sky header: add a friend, or pick where to meet.
private struct FriendsHero: View {
    @Environment(AppModel.self) private var model
    let meetUp: () -> Void

    var body: some View {
        let sp = model.speech
        HeroHeader(eyebrow: nil, title: sp.t(en: "Ski together", ro: "Schiați împreună")) {
            // Side by side, or one under the other when the words don't fit.
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 10) { buttons(sp) }
                VStack(alignment: .leading, spacing: 10) { buttons(sp) }
            }
            .controlSize(.large)
            .padding(.top, 14)
        }
    }

    @ViewBuilder private func buttons(_ sp: Speech) -> some View {
        InviteButton(group: nil, prominent: true)
        Button(action: meetUp) { Label(GroupChat.shared.meetUp(sp: sp), systemImage: "mappin.and.ellipse").fontWeight(.bold) }
            .buttonStyle(.borderedProminent).tint(CardColor.sent).foregroundStyle(.white)
            .accessibilityIdentifier("meetUp")
    }
}

/// Makes a fresh invite and opens the share sheet with a ready-to-send message.
struct InviteButton: View {
    @Environment(AppModel.self) private var model
    let group: SkiGroup?
    var prominent = false
    @State private var message: String?
    @State private var askNearby = false
    @State private var shaking = false
    @State private var finding = false

    var body: some View {
        let sp = model.speech
        Button {
            // Adding a friend: shake phones if they're right here, otherwise (and always) a link.
            if group == nil { askNearby = true } else { shareLink() }
        } label: {
            Label(prominent ? sp.t(en: "Add a friend", ro: "Adaugă un prieten") : sp.t(en: "Invite", ro: "Invită"),
                  systemImage: prominent ? "person.crop.circle.badge.plus" : "square.and.arrow.up")
                .fontWeight(prominent ? .bold : .regular)
        }
        .buttonStyle(.borderedProminent)
        .tint(prominent ? .brandTeal : .brandBlue)
        .foregroundStyle(prominent ? Color.brandNavy : .white)
        .confirmationDialog(sp.t(en: "Is your friend next to you?", ro: "Prietenul tău e lângă tine?"),
                            isPresented: $askNearby, titleVisibility: .visible) {
            Button(sp.t(en: "Yes, shake phones together", ro: "Da, scuturăm telefoanele")) { shaking = true }
            Button(sp.t(en: "No, find them on Pistio", ro: "Nu, îl caut pe Pistio")) { finding = true }
            Button(sp.t(en: "No, send a link", ro: "Nu, trimit un link")) { shareLink() }
            Button(sp.t(en: "Cancel", ro: "Anulează"), role: .cancel) {}
        }
        .sheet(isPresented: $finding) {
            FindFriendSheet { DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { shareLink() } }
        }
        .fullScreenCover(isPresented: $shaking) {
            ShakeView { DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { shareLink() } }
        }
        .sheet(isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
            if let message { ShareSheet(items: [message]).presentationDetents([.medium, .large]) }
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
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }
    func updateUIViewController(_ vc: UIActivityViewController, context: Context) {}
}

/// Name, a line under it (bold while it's a message I haven't seen) and the red number.
private struct ChatRow<Picture: View, Title: View>: View {
    let detail: String?
    let unread: Int
    @ViewBuilder var picture: Picture
    @ViewBuilder var title: Title

    var body: some View {
        HStack(spacing: 12) {
            picture
            VStack(alignment: .leading, spacing: 2) {
                title
                // A long message ends in "…": the whole one is a tap away.
                if let detail {
                    Text(detail).font(.body(14, unread > 0 ? .heavy : .semibold)).foregroundStyle(unread > 0 ? CardColor.ink : CardColor.muted).lineLimit(2)
                }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            if unread > 0 { RedBadge(count: unread, size: 26) }
        }
        .padding(.leading, 12).padding(.trailing, 14).padding(.vertical, 10)
        .frame(minHeight: 72)
        .contentShape(Rectangle())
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
        ChatRow(detail: detail, unread: model.messages.unread[ChatKey.shared.group(id: group.id)] ?? 0) {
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
        ChatRow(detail: said.map { GroupChat.shared.preview(m: $0, meId: model.userId, name: friend.name, sp: sp) } ?? status(sp, now), unread: unread) {
            Avatar(name: friend.name, picture: friend.picture, size: 48, ring: on ? .brandTeal : CardColor.batteryEmpty)
                .accessibilityHidden(true)
        } title: {
            Text(friend.name).font(.body(16, .heavy)).foregroundStyle(CardColor.ink).fitLines(nil)
        }
    }

    private func status(_ sp: Speech, _ now: Date) -> String {
        guard let l = live else {
            let since = Format.day(friend.since)
            return sp.t(en: "Friends since \(since)", ro: "Prieteni din \(since)")
        }
        if l.sharingPaused { return FriendCard.shared.paused(sp: sp) }
        if l.isStale(now: now) { return FriendCard.shared.kicker(updatedAt: l.updatedAt.epoch, now: now.epoch, stale: true, sp: sp) }
        return FriendCard.shared.placeWords(way: l.currentWay, activity: l.activity, sp: sp) + " · "
            + FriendLive.shared.ago(seconds: now.timeIntervalSince(l.updatedAt), sp: sp)
    }
}

private struct GroupWayPicker: View {
    @Environment(AppModel.self) private var model
    @State private var query = ""
    var onPick: (MapWay) -> Void

    var body: some View {
        let sp = model.speech
        NavigationStack {
            List((model.map?.catalog ?? []).filter { query.isEmpty || "\($0.displayName) \(sp.shortName(way: $0))".localizedCaseInsensitiveContains(query) },
                 id: \.id) { w in
                Button { onPick(w) } label: { SlopeRow(way: w) }.buttonStyle(.plain)
            }
            .searchable(text: $query, prompt: sp.t(en: "Name, number or colour", ro: "Nume, număr sau culoare"))
            .navigationTitle(sp.t(en: "Which lift or slope?", ro: "Ce instalație sau pârtie?"))
        }
    }
}

/// Add what you (or your group) call this lift or slope.
struct NicknameSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let way: MapWay
    @State private var phrase = ""
    @State private var groupId: String?
    @State private var chosen = false

    var body: some View { trackedBody.tracked("NicknameSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let groups = model.social.activeGroups
        NavigationStack {
            Form {
                TextField(sp.t(en: "N1, the yellow bubble…", ro: "N1, bula galbenă…"), text: $phrase)
                Picker(sp.t(en: "Who uses this name?", ro: "Cine folosește numele?"), selection: $groupId) {
                    Text(sp.t(en: "Just me", ro: "Doar eu")).tag(String?.none)
                    ForEach(groups, id: \.id) { g in Text(g.name).tag(Optional(g.id)) }
                }
                let existing = sp.aliases?.forWay(wayId: way.id) ?? []
                if !existing.isEmpty {
                    Section(sp.t(en: "Already called", ro: "I se mai spune")) {
                        ForEach(existing, id: \.id) { Text("“\($0.phrase)”") }
                    }
                }
            }
            .navigationTitle(sp.t(en: "What do you call \(sp.shortName(way: way))?", ro: "Cum îi spuneți la \(sp.shortName(way: way))?"))
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                if !chosen { groupId = groups.max { $0.createdAt < $1.createdAt }?.id; chosen = true }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(sp.t(en: "Cancel", ro: "Anulează")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(sp.t(en: "Save", ro: "Salvează")) {
                        if let map = model.map {
                            model.social.addAlias(resortId: map.id, wayId: way.id, phrase: phrase,
                                                  scope: groupId == nil ? .personal : .group, groupId: groupId,
                                                  meId: model.userId, meName: model.settings.displayName)
                        }
                        dismiss()
                    }
                    .disabled(phrase.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
        .presentationDetents([.medium])
    }
}

/// Shown once after opening someone's invite link.
struct InviteWelcomeModifier: ViewModifier {
    @Environment(AppModel.self) private var model

    func body(content: Content) -> some View {
        let sp = model.speech
        let w = model.social.welcome
        let ask = (w?.joined ?? false) && !model.settings.shareLiveLocation
        content.alert(w.map { $0.joined ? ($0.invite.link ? ($0.invite.groupName ?? "") : sp.t(en: "You're skiing with \($0.invite.fromName)", ro: "Schiezi cu \($0.invite.fromName)"))
                                        : sp.t(en: "Invite", ro: "Invitație") } ?? "",
                      isPresented: Binding(get: { model.social.welcome != nil }, set: { if !$0 { model.social.welcome = nil } })) {
            if ask {
                Button(sp.t(en: "Share my location", ro: "Partajează locația")) { model.settings.shareLiveLocation = true }
                Button(sp.t(en: "Not now", ro: "Nu acum"), role: .cancel) {}
            } else {
                Button("OK", role: .cancel) {}
            }
        } message: {
            if let w {
                let who = w.invite.link ? sp.t(en: "the group", ro: "grupul") : w.invite.fromName
                Text(w.text + (ask ? "\n\n" + sp.t(en: "Share your location so \(who) can find you on the mountain?",
                                                   ro: "Îți partajezi locația ca \(who) să te găsească pe munte?") : ""))
            }
        }
    }
}
