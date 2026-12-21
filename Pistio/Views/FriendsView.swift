import SwiftUI
import Shared

/// Friends, Life360-style but for a ski day: invite with a link (friends the moment they open it),
/// trip groups that can end tonight, everyone's last update, and the names your group uses for lifts.
struct FriendsView: View {
    @Environment(AppModel.self) private var model
    @State private var newGroup = false
    @State private var naming: MapWay?
    @State private var picking = false
    @State private var friendSheet: FriendID?

    private var sp: Speech { model.speech }

    @State private var meetUp = false
    @State private var showAll = false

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
                Section { CrewHero(crew: crew) }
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

                // Meeting up is something you do with friends, so it lives here, one tap away.
                Section {
                    Button { meetUp = true } label: {
                        Label {
                            VStack(alignment: .leading) {
                                Text(sp.t(en: "Plan where to meet", ro: "Alege unde vă întâlniți")).foregroundStyle(Color.brandLink)
                                Text(sp.t(en: "A hut or lift everyone reaches at about the same time",
                                          ro: "O cabană sau instalație la care ajungeți toți cam în același timp"))
                                    .font(.caption).foregroundStyle(Color(uiColor: .secondaryLabel))
                            }
                        } icon: { Image(systemName: "mappin.and.ellipse").foregroundStyle(Color.brandLink) }
                    }
                }

                Section {
                    ForEach(model.social.activeGroups.sorted { $0.name < $1.name }, id: \.id) { g in
                        Button { openGroup = GroupRef(id: g.id) } label: { GroupRow(group: g) }.buttonStyle(.plain)
                    }
                    Button(sp.t(en: "New group", ro: "Grup nou")) { newGroup = true }
                } header: {
                    Text(sp.t(en: "Groups", ro: "Grupuri"))
                } footer: {
                    Text(sp.t(en: "Your crew for the trip, or every year: pick friends, share the group's link, and on the slopes see only them.",
                              ro: "Gașca de tură sau de fiecare an: alegi prieteni, trimiți linkul grupului și pe pârtie îi vezi doar pe ei."))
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
                    if crew == nil || showAll {
                        ForEach(model.social.graph.friends.sorted { $0.name < $1.name }, id: \.id) { f in
                            FriendRow(friend: f, live: model.friends.friends.first { $0.id == f.id })
                                .contentShape(Rectangle())
                                .onTapGesture { friendSheet = FriendID(id: f.id) }
                        }
                    }
                } header: {
                    HStack {
                        Text(sp.t(en: "All friends", ro: "Toți prietenii") + " · \(model.social.graph.friends.count)")
                        Spacer()
                        if crew != nil, !model.social.graph.friends.isEmpty {
                            Button(showAll ? sp.t(en: "Hide", ro: "Ascunde") : sp.t(en: "Show", ro: "Arată")) { showAll.toggle() }.font(.caption)
                        }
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
            .refreshable { await model.refreshFriends() }
            .onAppear { if !model.social.requests.isEmpty { model.askForNotificationsIfNeeded() } }
            .toolbar(.hidden, for: .navigationBar)
            .sheet(isPresented: $meetUp) { MeetUpView() }
            .sheet(item: $friendSheet) { f in FriendSheet(friendId: f.id).presentationDetents([.medium, .large]) }
            .sheet(isPresented: $newGroup) { NewGroupSheet { id in openGroup = GroupRef(id: id) } }
            .navigationDestination(item: $openGroup) { GroupDetailView(groupId: $0.id) }
            #if DEBUG || PISTIO_REPLAY
            .task { if UserDefaults.standard.bool(forKey: "demoGroup"), UserDefaults.standard.bool(forKey: "openGroup") { openGroup = GroupRef(id: "demo-group") } }
            #endif
            .sheet(isPresented: $picking) { GroupWayPicker { picking = false; naming = $0 } }
            .sheet(item: Binding(get: { naming.map(IdentifiedWay.init) }, set: { naming = $0?.way })) { NicknameSheet(way: $0.way) }
        }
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

/// The big blue card: one tap to send an invite link through any messaging app.
/// Night-sky header: the crew you're skiing with this trip (not all 100 friends), and Invite.
struct CrewHero: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize
    let crew: SkiGroup?

    var body: some View {
        let sp = model.speech
        let now = Date()
        let members = (crew?.memberIds ?? []).filter { $0 != model.userId }.compactMap { id in model.social.person(id) }
        HeroHeader(eyebrow: crew?.name ?? sp.t(en: "Friends", ro: "Prieteni"),
                   title: crew != nil ? sp.t(en: "Your crew", ro: "Gașca ta") : sp.t(en: "Ski together", ro: "Schiați împreună")) {
            VStack(alignment: .leading, spacing: 12) {
                if crew != nil {
                    // Side by side under the avatars; at the accessibility text sizes one per row (72 pt columns cut
                    // "Alexandru-Co…" and "nu partaj…").
                    let rows = typeSize.isAccessibilitySize
                    let layout = rows ? AnyLayout(VStackLayout(alignment: .leading, spacing: 10)) : AnyLayout(HStackLayout(spacing: 14))
                    layout {
                        ForEach(members.prefix(6), id: \.id) { f in
                            let l = model.friends.friends.first { $0.id == f.id }
                            let on = l.map { !$0.sharingPaused && !$0.isStale(now: now) } ?? false
                            let first = f.name.components(separatedBy: " ").first ?? f.name
                            let status = on ? (l?.currentWay ?? "live") : l == nil ? sp.t(en: "not sharing", ro: "nu partajează") : sp.t(en: "paused", ro: "pauză")
                            if rows {
                                HStack(spacing: 12) {
                                    Avatar(name: f.name, picture: f.picture, size: 44, ring: on ? .brandTeal : .white.opacity(0.3))
                                    VStack(alignment: .leading, spacing: 0) {
                                        Text(first).font(.body(12, .bold)).foregroundStyle(.white).fitLines(nil)
                                        Text(status).font(.body(11, .bold)).foregroundStyle(on ? Color.brandTeal : .white.opacity(0.55)).fitLines(nil)
                                    }
                                    .fixedSize(horizontal: false, vertical: true)
                                }
                            } else {
                                VStack(spacing: 2) {
                                    Avatar(name: f.name, picture: f.picture, size: 50, ring: on ? .brandTeal : .white.opacity(0.3))
                                    Text(first).font(.body(12, .bold)).foregroundStyle(.white)
                                        .multilineTextAlignment(.center).fitLines(2, scale: 0.7).frame(maxWidth: 72)
                                    Text(status)
                                        .font(.body(11, .bold)).foregroundStyle(on ? Color.brandTeal : .white.opacity(0.55)).multilineTextAlignment(.center).fitLines(2, scale: 0.8).frame(maxWidth: 72)
                                }
                            }
                        }
                    }
                    Text(sp.t(en: "The map, regroup and “nearby” alerts follow this group, not all your friends. Switch on the Ski screen.",
                              ro: "Harta, regruparea și alertele „prin apropiere” urmăresc grupul, nu toți prietenii. Schimbi din ecranul Schi."))
                        .font(.body(13)).foregroundStyle(.white.opacity(0.75))
                } else {
                    Text(sp.t(en: "Send a link on WhatsApp, Messenger or SMS. You're friends the moment they open it: no requests to accept.",
                              ro: "Trimite un link pe WhatsApp, Messenger sau SMS. Sunteți prieteni din clipa în care îl deschid, fără cereri de acceptat."))
                        .font(.body(15)).foregroundStyle(.white.opacity(0.85))
                }
                InviteButton(group: nil, prominent: true)
            }
            .padding(.top, 14)
        }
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

private struct GroupRow: View {
    @Environment(AppModel.self) private var model
    let group: SkiGroup

    var body: some View {
        let sp = model.speech
        let names = group.memberIds.compactMap { id in
            id == model.userId ? sp.t(en: "you", ro: "tu") : model.social.person(id)?.name
        }
        let skiing = model.social.skiGroup?.id == group.id
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(group.name).fontWeight(.medium).foregroundStyle(Color.brandInk)
                    if skiing {
                        Text(sp.t(en: "On the map", ro: "Pe hartă")).font(.caption2.weight(.bold))
                            .padding(.horizontal, 6).padding(.vertical, 2)
                            .background(Color.brandTeal.opacity(0.25), in: Capsule()).foregroundStyle(Color.brandNavy)
                    }
                }
                Text([sp.names(list: Array(names.prefix(6))) + (names.count > 6 ? " +\(names.count - 6)" : ""),
                      group.expiresAt.map { sp.t(en: "until ", ro: "până la ") + Format.time(Date(timeIntervalSince1970: $0.doubleValue)) }]
                    .compactMap { $0 }.joined(separator: " · "))
                    .font(.caption).foregroundStyle(.secondary).lineLimit(2)
            }
            Spacer()
            Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(.tertiary)
        }
        .contentShape(Rectangle())
        .swipeActions { Button(sp.t(en: "Leave", ro: "Ieși"), role: .destructive) { model.social.leaveGroup(group.id) } }
    }
}

struct GroupRef: Identifiable, Hashable { let id: String }

private struct FriendRow: View {
    @Environment(AppModel.self) private var model
    let friend: Shared.Friend
    let live: Friend?

    var body: some View {
        let sp = model.speech
        let now = Date()
        let fresh = live.map { !$0.sharingPaused && !$0.isStale(now: now) } ?? false
        HStack(spacing: 12) {
            Avatar(name: friend.name, picture: friend.picture, size: 38, ring: fresh ? .brandTeal : .gray, ringWidth: 2)
            VStack(alignment: .leading) {
                Text(friend.name).fontWeight(.medium)
                Text(status(sp, now)).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            if let l = live, let b = l.battery, !l.sharingPaused {
                BatteryGlyph(percent: b, charging: l.charging, updatedAt: l.updatedAt, size: 11)
            }
            Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(.tertiary)
        }
    }

    private func status(_ sp: Speech, _ now: Date) -> String {
        let since = Date(timeIntervalSince1970: friend.since)
        guard let l = live else { return sp.t(en: "Friends since \(Format.day(since))", ro: "Prieteni din \(Format.day(since))") }
        let ago = sp.minutes(seconds: KotlinDouble(value: now.timeIntervalSince(l.updatedAt)))
        if l.sharingPaused { return sp.t(en: "Location paused", ro: "Locație pe pauză") }
        if l.isStale(now: now) { return sp.t(en: "Last seen \(ago) ago", ro: "Ultima dată acum \(ago)") }
        return [l.currentWay, sp.t(en: "updated \(ago) ago", ro: "actualizat acum \(ago)")]
            .compactMap { $0 }.joined(separator: " · ")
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
