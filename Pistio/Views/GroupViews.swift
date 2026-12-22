import SwiftUI
import Shared

/// A group's members page, behind the people button of its chat: "Ski with this group", meet up, add friends, share the
/// group's link, who's in it (friends or not), and for the creator: remove people, rename, a new link or none.
struct GroupMembersView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize
    let groupId: String
    /// I left the group: its chat closes too.
    let left: () -> Void
    @State private var adding = false
    @State private var meeting = false
    @State private var shareText: String?
    @State private var renaming = false
    @State private var newName = ""
    @State private var confirmLeave = false
    @State private var removing: GroupMember?
    /// Requests on their way to the server.
    @State private var requested: Set<String> = []
    @State private var card: FriendID?

    var body: some View {
        Group {
            if let g = model.social.graph.groups.first(where: { $0.id == groupId }) { page(g) }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(CardColor.page.ignoresSafeArea())
        .ownHeader { dismiss() }
        .tracked("GroupMembersView")
    }

    private func page(_ g: SkiGroup) -> some View {
        let sp = model.speech
        let owner = g.isOwner(meId: model.userId)
        let onMap = model.social.skiGroup?.id == g.id
        let group = model.social.named(g, meName: model.settings.displayName)
        let others = model.groupPeople(group, now: Date())
        return VStack(spacing: 0) {
            ChatHeader(name: g.name, back: { dismiss() }, trailing: { EmptyView() }, below: { EmptyView() })
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    RowCard {
                        Toggle(isOn: Binding(get: { onMap }, set: { model.social.choose(groupId: $0 ? g.id : nil) })) {
                            Text(GroupChat.shared.skiWithGroup(sp: sp)).font(.body(16, .heavy)).foregroundStyle(CardColor.ink).fitLines(nil)
                        }
                        .tint(.brandTeal)
                        .padding(.horizontal, 16).padding(.vertical, 8).frame(minHeight: 64)
                        .accessibilityIdentifier("skiWithGroup")
                    }
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: textSize.isAccessibilitySize ? 1 : 2), spacing: 10) {
                        tile("mappin.and.ellipse", GroupChat.shared.meetUp(sp: sp)) { meeting = true }
                        tile("map", FriendCard.shared.showOnMap(sp: sp)) { model.social.choose(groupId: g.id); model.selectedTab = .ski }
                        tile("person.badge.plus", GroupChat.shared.addFriends(sp: sp)) { adding = true }
                        tile("square.and.arrow.up", GroupChat.shared.shareLink(sp: sp)) {
                            Task { shareText = await model.social.groupLinkMessage(g, lang: sp.lang) }
                        }
                    }
                    FriendCardHeading(text: GroupChat.shared.members(n: Int32(g.memberIds.count), sp: sp)).padding(.top, 4)
                    RowCard {
                        if let me = group.members.first(where: { $0.id == model.userId }) {
                            memberRow(me, detail: owner ? GroupChat.shared.madeIt(sp: sp) : nil, here: model.onLocation, owner: owner, me: true)
                        }
                        ForEach(others, id: \.member.id) { p in
                            line
                            memberRow(p.member, detail: p.place ?? (p.member.id == g.ownerId ? GroupChat.shared.madeIt(sp: sp) : nil), here: p.here,
                                      owner: owner, me: false)
                        }
                    }
                    if owner {
                        RowCard {
                            plain(sp.t(en: "Rename", ro: "Redenumește"), CardColor.ink) { newName = g.name; renaming = true }
                            line
                            plain(sp.t(en: "New link (the old one stops working)", ro: "Link nou (cel vechi nu mai merge)"), CardColor.ink) {
                                Task { shareText = await model.social.groupLinkMessage(g, reset: true, lang: sp.lang) }
                            }
                            if g.hasLink {
                                line
                                plain(sp.t(en: "Turn off the link", ro: "Oprește linkul"), CardColor.fresh) { model.social.turnOffLink(g, lang: sp.lang) }
                            }
                        }
                    }
                    Button { confirmLeave = true } label: {
                        Text(GroupChat.shared.leave(sp: sp)).font(.body(15, .heavy)).foregroundStyle(CardColor.fresh)
                            .padding(.horizontal, 16).frame(minHeight: 48).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .frame(maxWidth: .infinity)
                    .confirmationDialog(sp.t(en: "Leave \(g.name)?", ro: "Ieși din \(g.name)?"), isPresented: $confirmLeave, titleVisibility: .visible) {
                        Button(sp.t(en: "Leave", ro: "Ieși"), role: .destructive) { left(); model.social.leaveGroup(g.id) }
                    }
                }
                .padding(16)
            }
        }
        .sheet(item: $card) { FriendSheet(friendId: $0.id) }
        .sheet(isPresented: $meeting) { MeetUpView(crew: g.memberIds) }
        .sheet(isPresented: $adding) {
            FriendPickerSheet(title: sp.t(en: "Add to \(g.name)", ro: "Adaugă în \(g.name)"), action: sp.t(en: "Add", ro: "Adaugă"),
                              exclude: Set(g.memberIds)) { ids in model.social.addMembers(g, friendIds: ids, lang: sp.lang) }
        }
        .sheet(isPresented: Binding(get: { shareText != nil }, set: { if !$0 { shareText = nil } })) {
            if let shareText { ShareSheet(items: [shareText]).presentationDetents([.medium, .large]) }
        }
        .alert(sp.t(en: "Rename the group", ro: "Redenumește grupul"), isPresented: $renaming) {
            TextField(sp.t(en: "Name", ro: "Nume"), text: $newName)
            Button(sp.t(en: "Save", ro: "Salvează")) {
                let n = newName.trimmingCharacters(in: .whitespaces)
                if !n.isEmpty { model.social.rename(g, to: n, lang: sp.lang) }
            }
            Button(sp.t(en: "Cancel", ro: "Anulează"), role: .cancel) {}
        }
        .alert(removing.map { sp.t(en: "Remove \($0.name) from the group?", ro: "Scoți pe \($0.name) din grup?") } ?? "",
               isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }), presenting: removing) { m in
            Button(sp.t(en: "Remove", ro: "Scoate"), role: .destructive) { model.social.removeMember(g, userId: m.id, lang: sp.lang) }
            Button(sp.t(en: "Cancel", ro: "Anulează"), role: .cancel) {}
        }
        .alert(model.social.groupNote ?? "", isPresented: Binding(get: { model.social.groupNote != nil },
                                                                 set: { if !$0 { model.social.groupNote = nil } })) {
            Button("OK", role: .cancel) {}
        }
    }

    private var line: some View { Rectangle().fill(CardColor.line).frame(height: 1).accessibilityHidden(true) }

    private func tile(_ symbol: String, _ label: String, tap: @escaping () -> Void) -> some View {
        Button(action: tap) { TileLabel(symbol: symbol, label: label, reply: false) }.buttonStyle(TilePress())
    }

    private func plain(_ text: String, _ color: Color, tap: @escaping () -> Void) -> some View {
        Button(action: tap) {
            Text(text).font(.body(15, .bold)).foregroundStyle(color).multilineTextAlignment(.leading).fitLines(nil)
                .padding(.horizontal, 16).padding(.vertical, 10)
                .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func memberRow(_ m: GroupMember, detail: String?, here: Bool, owner: Bool, me: Bool) -> some View {
        let sp = model.speech
        // "Add friend" goes under a long name instead of squeezing it.
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6)) : AnyLayout(HStackLayout(spacing: 8))
        return HStack(spacing: 0) {
            layout {
                Button { card = FriendID(id: m.id) } label: {
                    HStack(spacing: 12) {
                        Avatar(name: m.name, picture: m.picture ?? model.social.person(m.id)?.picture, size: 44, ring: here ? .brandTeal : CardColor.batteryEmpty)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(me ? GroupChat.shared.you(sp: sp) : m.name).font(.body(16, .heavy)).foregroundStyle(CardColor.ink).fitLines(nil)
                            if let detail { Text(detail).font(.body(14, .semibold)).foregroundStyle(CardColor.muted).fitLines(nil) }
                        }
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .allowsHitTesting(!me)
                .accessibilityIdentifier("groupMember")
                if !me { bond(m, sp) }
            }
            if owner, !me {
                Button { removing = m } label: {
                    Image(systemName: "xmark").font(.system(size: 14, weight: .bold)).foregroundStyle(CardColor.muted)
                        .frame(width: 48, height: 48).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(sp.t(en: "Remove \(m.name)", ro: "Scoate pe \(m.name)"))
            }
        }
        .padding(.leading, 12).padding(.trailing, owner && !me ? 4 : 12).padding(.vertical, 8)
        .frame(minHeight: 64)
    }

    /// "Add friend", then "Request sent" (or "Accept" when they asked first); nothing for friends.
    @ViewBuilder private func bond(_ m: GroupMember, _ sp: Speech) -> some View {
        let b = FriendCard.shared.bond(id: m.id, graph: model.social.graph, requests: model.social.requests)
        if b == .asked || (b != .friends && requested.contains(m.id)) {
            Text(FriendCard.shared.requestSent(sp: sp)).font(.body(14, .bold)).foregroundStyle(CardColor.muted).fitLines(2)
        } else if b != .friends {
            Button {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                if let asked = model.social.requests.incoming.first(where: { $0.from?.id == m.id }) {
                    model.social.answer(asked, accept: true, lang: sp.lang)
                    return
                }
                requested.insert(m.id)
                Task {
                    let r = await model.social.sendRequest(toId: m.id, email: nil, typed: "", lang: sp.lang)
                    if !r.ok { requested.remove(m.id); model.social.groupNote = r.text }
                }
            } label: {
                Text(b == .theyAsked ? sp.t(en: "Accept", ro: "Acceptă") : FriendCard.shared.addFriend(sp: sp))
                    .font(.body(14, .heavy)).foregroundStyle(Color.brandNavy).fitLines(2)
                    .padding(.horizontal, 14).padding(.vertical, 8).frame(minHeight: 48)
                    .background(Color.brandIce, in: Capsule())
            }
            .buttonStyle(TilePress())
            .accessibilityIdentifier("memberAdd")
        }
    }
}

/// Pick friends (several at once).
struct FriendPickerSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let title: String
    let action: String
    var exclude: Set<String> = []
    var onPick: ([String]) -> Void
    @State private var picked: Set<String> = []
    @State private var query = ""

    var body: some View { trackedBody.tracked("FriendPickerSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let friends = model.social.graph.friends.filter { !exclude.contains($0.id) }
            .filter { query.isEmpty || $0.name.localizedCaseInsensitiveContains(query) }
            .sorted { $0.name < $1.name }
        NavigationStack {
            List {
                if friends.isEmpty {
                    Text(sp.t(en: "No friends to add. Share the group link instead.", ro: "Nu ai prieteni de adăugat. Trimite linkul grupului."))
                        .foregroundStyle(.secondary)
                }
                ForEach(friends, id: \.id) { f in
                    Button { if picked.contains(f.id) { picked.remove(f.id) } else { picked.insert(f.id) } } label: {
                        HStack(spacing: 12) {
                            Avatar(name: f.name, picture: f.picture, size: 34)
                            Text(f.name).foregroundStyle(Color.brandInk)
                            Spacer()
                            Image(systemName: picked.contains(f.id) ? "checkmark.circle.fill" : "circle")
                                .foregroundStyle(picked.contains(f.id) ? Color.brandTeal : .secondary).font(.title3)
                        }
                    }
                }
            }
            .searchable(text: $query, prompt: sp.t(en: "Search friends", ro: "Caută prieteni"))
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(sp.t(en: "Cancel", ro: "Anulează")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(picked.isEmpty ? action : "\(action) (\(picked.count))") { onPick(Array(picked)); dismiss() }
                        .disabled(picked.isEmpty)
                }
            }
        }
    }
}

/// A new lasting group: a name and friends from my list (more can join later by link).
struct NewGroupSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var picked: Set<String> = []
    var onCreated: (String) -> Void = { _ in }

    var body: some View { trackedBody.tracked("NewGroupSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let friends = model.social.graph.friends.sorted { $0.name < $1.name }
        NavigationStack {
            Form {
                TextField(sp.t(en: "Name, e.g. Madonna crew", ro: "Nume, de ex. Gașca de la Sinaia"), text: $name)
                Section {
                    if friends.isEmpty {
                        Text(sp.t(en: "No friends yet: create the group and share its link.", ro: "Încă nu ai prieteni: fă grupul și trimite linkul lui."))
                            .foregroundStyle(.secondary)
                    }
                    ForEach(friends, id: \.id) { f in
                        Button { if picked.contains(f.id) { picked.remove(f.id) } else { picked.insert(f.id) } } label: {
                            HStack(spacing: 12) {
                                Avatar(name: f.name, picture: f.picture, size: 32)
                                Text(f.name).foregroundStyle(Color.brandInk)
                                Spacer()
                                Image(systemName: picked.contains(f.id) ? "checkmark.circle.fill" : "circle")
                                    .foregroundStyle(picked.contains(f.id) ? Color.brandTeal : .secondary).font(.title3)
                            }
                        }
                    }
                } header: {
                    Text(sp.t(en: "Friends in it", ro: "Prieteni în grup") + (picked.isEmpty ? "" : " · \(picked.count)"))
                } footer: {
                    Text(sp.t(en: "Groups last: keep one for the yearly trip. Anyone in it can add friends or share its link.",
                              ro: "Grupurile rămân: păstrează unul pentru tura de fiecare an. Oricine din grup poate adăuga prieteni sau trimite linkul."))
                }
            }
            .navigationTitle(sp.t(en: "New group", ro: "Grup nou"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(sp.t(en: "Cancel", ro: "Anulează")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(sp.t(en: "Create", ro: "Creează")) {
                        let id = model.social.createGroup(name: name.trimmingCharacters(in: .whitespaces), friendIds: Array(picked),
                                                          meId: model.userId, meName: model.settings.displayName)
                        dismiss()
                        onCreated(id)
                    }
                    .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
    }
}

/// On the Ski screen: "Friends nearby" or one group. Only when I'm in a group.
struct SkiModeChip: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let sp = model.speech
        let groups = model.social.activeGroups.sorted { $0.name < $1.name }
        let current = model.social.skiGroup
        if !groups.isEmpty {
            Menu {
                Button { model.social.choose(groupId: nil) } label: {
                    Label(sp.t(en: "Friends nearby", ro: "Prietenii din jur"), systemImage: current == nil ? "checkmark" : "person.2")
                }
                ForEach(groups, id: \.id) { g in
                    Button { model.social.choose(groupId: g.id) } label: {
                        Label(g.name, systemImage: current?.id == g.id ? "checkmark" : "person.3")
                    }
                }
            } label: {
                Label(current?.name ?? sp.t(en: "Friends nearby", ro: "Prietenii din jur"),
                      systemImage: current == nil ? "person.2.fill" : "person.3.fill")
                    .fontWeight(current == nil ? .regular : .bold)
            }
            .tint(current == nil ? nil : Color.brandBlue)
            .accessibilityLabel(sp.t(en: "Who to show on the map", ro: "Pe cine arată harta"))
        }
    }
}
