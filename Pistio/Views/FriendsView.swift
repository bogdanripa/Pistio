import SwiftUI
import Shared

/// Friends, Life360-style but for a ski day: invite with a link (friends the moment they open it),
/// trip groups that can end tonight, everyone's last update, and the names your group uses for lifts.
struct FriendsView: View {
    @Environment(AppModel.self) private var model
    @State private var newGroup = false
    @State private var naming: MapWay?
    @State private var picking = false
    @State private var removing: Shared.Friend?
    @State private var friendSheet: FriendID?

    private var sp: Speech { model.speech }

    @State private var meetUp = false
    @State private var showAll = false

    private var crew: SkiGroup? { Crew.shared.of(graph: model.social.graph, now: Date().epoch) }

    /// Friends at this ski area right now who aren't in the crew yet: "Ana and George are at Campiglio too".
    private var suggestion: TripSuggestion? {
        guard let map = model.map else { return nil }
        let here = model.friends.friends.filter { !$0.sharingPaused && !$0.isStale() && (map.boundingBox?.contains(c: $0.position) ?? false) }.map(\.id)
        return Crew.shared.suggestion(graph: model.social.graph, hereIds: here, resortName: map.name, now: Date().epoch, speech: sp)
    }

    var body: some View {
        NavigationStack {
            List {
                Section { CrewHero(crew: crew) }
                    .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)

                FriendRequestsSection()

                if let s = suggestion {
                    Section {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(s.title).font(.body(17, .bold)).foregroundStyle(Color.brandInk)
                            Text(s.text).font(.body(13)).foregroundStyle(.secondary)
                            Button(crew == nil ? sp.t(en: "Start a crew", ro: "Faceți gașcă") : sp.t(en: "Add to the crew", ro: "Adaugă în gașcă")) {
                                model.social.startTrip(name: s.groupName, meId: model.userId, friendIds: s.friendIds)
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
                    ForEach(model.social.activeGroups, id: \.id) { g in GroupRow(group: g) }
                    Button(sp.t(en: "New group", ro: "Grup nou")) { newGroup = true }
                } header: {
                    Text(sp.t(en: "Trip groups", ro: "Grupuri de tură"))
                } footer: {
                    Text(sp.t(en: "A group for today's crew: invite everyone at once, share your names for lifts, regroup together.",
                              ro: "Un grup pentru gașca de azi: îi inviți pe toți odată, aveți aceleași nume pentru instalații și vă regrupați ușor."))
                }

                Section {
                    if model.social.graph.friends.isEmpty {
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
                                .swipeActions { Button(sp.t(en: "Remove", ro: "Șterge"), role: .destructive) { removing = f } }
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
            .sheet(item: $friendSheet) { f in FriendSheet(friendId: f.id).presentationDetents([.medium]) }
            .sheet(isPresented: $newGroup) { NewGroupSheet() }
            .sheet(isPresented: $picking) { GroupWayPicker { picking = false; naming = $0 } }
            .sheet(item: Binding(get: { naming.map(IdentifiedWay.init) }, set: { naming = $0?.way })) { NicknameSheet(way: $0.way) }
            .confirmationDialog(sp.t(en: "Remove \(removing?.name ?? "")?", ro: "Ștergi pe \(removing?.name ?? "")?"),
                                isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }),
                                titleVisibility: .visible) {
                Button(sp.t(en: "Remove", ro: "Șterge"), role: .destructive) {
                    if let f = removing { model.social.removeFriend(f.id) }
                    removing = nil
                }
            } message: {
                Text(sp.t(en: "You'll stop seeing each other on the map. You can invite them again anytime.",
                          ro: "Nu vă mai vedeți pe hartă. Vă puteți invita din nou oricând."))
            }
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
    let crew: SkiGroup?

    var body: some View {
        let sp = model.speech
        let now = Date()
        let members = (crew?.memberIds ?? []).compactMap { id in model.social.graph.friends.first { $0.id == id } }
        HeroHeader(eyebrow: crew?.name ?? sp.t(en: "Friends", ro: "Prieteni"),
                   title: crew != nil ? sp.t(en: "Your crew", ro: "Gașca ta") : sp.t(en: "Ski together", ro: "Schiați împreună")) {
            VStack(alignment: .leading, spacing: 12) {
                if crew != nil {
                    HStack(spacing: 14) {
                        ForEach(members.prefix(6), id: \.id) { f in
                            let l = model.friends.friends.first { $0.id == f.id }
                            let on = l.map { !$0.sharingPaused && !$0.isStale(now: now) } ?? false
                            VStack(spacing: 2) {
                                Avatar(name: f.name, picture: f.picture, size: 50, ring: on ? .brandTeal : .white.opacity(0.3))
                                Text(f.name.components(separatedBy: " ").first ?? f.name).font(.body(12, .bold)).foregroundStyle(.white)
                                Text(on ? (l?.currentWay ?? "live") : l == nil ? sp.t(en: "not sharing", ro: "nu partajează") : sp.t(en: "paused", ro: "pauză"))
                                    .font(.body(11, .bold)).foregroundStyle(on ? Color.brandTeal : .white.opacity(0.55)).lineLimit(1).frame(maxWidth: 72)
                            }
                        }
                    }
                    Text(sp.t(en: "The map, regroup and “nearby” alerts follow your crew, not all \(model.social.graph.friends.count) friends.",
                              ro: "Harta, regruparea și alertele „prin apropiere” urmăresc gașca, nu toți cei \(model.social.graph.friends.count) prieteni."))
                        .font(.body(13)).foregroundStyle(.white.opacity(0.75))
                } else {
                    Text(sp.t(en: "Send a link on WhatsApp, Messenger or SMS. You're friends the moment they open it: no requests to accept.",
                              ro: "Trimite un link pe WhatsApp, Messenger sau SMS. Sunteți prieteni din clipa în care îl deschid, fără cereri de acceptat."))
                        .font(.body(15)).foregroundStyle(.white.opacity(0.85))
                }
                InviteButton(group: crew, prominent: true)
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
            id == model.userId ? sp.t(en: "you", ro: "tu") : model.social.graph.friends.first { $0.id == id }?.name
        }
        HStack {
            VStack(alignment: .leading) {
                Text(group.name).fontWeight(.medium)
                Text([sp.names(list: names),
                      group.expiresAt.map { sp.t(en: "until ", ro: "până la ") + Format.time(Date(timeIntervalSince1970: $0.doubleValue)) }]
                    .compactMap { $0 }.joined(separator: " · "))
                    .font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            InviteButton(group: group)
            // Visible, not only a swipe: nobody finds swipe actions.
            Menu {
                Button(sp.t(en: "Leave \(group.name)", ro: "Ieși din \(group.name)"), systemImage: "rectangle.portrait.and.arrow.right", role: .destructive) {
                    model.social.leaveGroup(group.id)
                }
            } label: {
                Image(systemName: "ellipsis.circle").font(.title3).foregroundStyle(.secondary).padding(.leading, 4)
            }
        }
        .swipeActions { Button(sp.t(en: "Leave", ro: "Ieși"), role: .destructive) { model.social.leaveGroup(group.id) } }
    }
}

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
            Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(.tertiary)
        }
    }

    private func status(_ sp: Speech, _ now: Date) -> String {
        let since = Date(timeIntervalSince1970: friend.since)
        guard let l = live else { return sp.t(en: "Friends since \(Format.day(since))", ro: "Prieteni din \(Format.day(since))") }
        let ago = sp.minutes(seconds: KotlinDouble(value: now.timeIntervalSince(l.updatedAt)))
        if l.sharingPaused { return sp.t(en: "Location paused", ro: "Locație pe pauză") }
        if l.isStale(now: now) { return sp.t(en: "Last seen \(ago) ago", ro: "Ultima dată acum \(ago)") }
        return [l.currentWay, sp.t(en: "updated \(ago) ago", ro: "actualizat acum \(ago)"), l.battery.map { "🔋\($0)%" }]
            .compactMap { $0 }.joined(separator: " · ")
    }
}

private struct NewGroupSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var today = true

    var body: some View {
        let sp = model.speech
        NavigationStack {
            Form {
                TextField(sp.t(en: "Name, e.g. Poiana Saturday", ro: "Nume, de ex. Poiana sâmbătă"), text: $name)
                Toggle(sp.t(en: "Just for today (ends at midnight)", ro: "Doar azi (se termină la miezul nopții)"), isOn: $today)
            }
            .navigationTitle(sp.t(en: "New group", ro: "Grup nou"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(sp.t(en: "Cancel", ro: "Anulează")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(sp.t(en: "Create", ro: "Creează")) {
                        model.social.newGroup(name: name.trimmingCharacters(in: .whitespaces), meId: model.userId, endOfToday: today)
                        dismiss()
                    }
                    .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
        .presentationDetents([.medium])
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

    var body: some View {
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
        content.alert(w.map { $0.joined ? sp.t(en: "You're skiing with \($0.invite.fromName)", ro: "Schiezi cu \($0.invite.fromName)")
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
                Text(w.text + (ask ? "\n\n" + sp.t(en: "Share your location so \(w.invite.fromName) can find you on the mountain?",
                                                   ro: "Îți partajezi locația ca \(w.invite.fromName) să te găsească pe munte?") : ""))
            }
        }
    }
}
