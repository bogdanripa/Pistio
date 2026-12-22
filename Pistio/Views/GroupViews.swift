import SwiftUI
import Shared

/// A group's page: who's in it (friends or not), "Ski with this group", add friends, share the
/// group's link, and for the creator: remove people, rename, a new link or none.
struct GroupDetailView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let groupId: String
    @State private var adding = false
    @State private var shareText: String?
    @State private var renaming = false
    @State private var newName = ""
    @State private var confirmLeave = false
    @State private var requested: Set<String> = []
    /// A tap on someone opens their card (friend or not: "Add friend" is there too).
    @State private var card: FriendID?

    private var group: SkiGroup? { model.social.graph.groups.first { $0.id == groupId } }

    var body: some View { trackedBody.tracked("GroupDetailView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        if let g = group {
            let owner = g.isOwner(meId: model.userId)
            let skiing = model.social.skiGroup?.id == g.id
            List {
                Section {
                    Toggle(isOn: Binding(get: { skiing }, set: { model.social.choose(groupId: $0 ? g.id : nil) })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(sp.t(en: "Ski with this group", ro: "Schiez cu grupul ăsta")).fontWeight(.semibold)
                            Text(sp.t(en: "The map shows only them, even if you have more friends around.",
                                      ro: "Harta îi arată doar pe ei, chiar dacă mai ai prieteni prin zonă."))
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    .tint(.brandTeal)
                } footer: {
                    Text(sp.t(en: "Stays on while you ski; after 3 days without skiing you're back to friends nearby.",
                              ro: "Rămâne pornit cât schiezi; după 3 zile fără schi revii la prietenii din jur."))
                }

                Section {
                    ForEach(members(g), id: \.id) { m in memberRow(m, g, owner: owner) }
                    Button { adding = true } label: {
                        Label(sp.t(en: "Add friends", ro: "Adaugă prieteni"), systemImage: "person.badge.plus")
                    }
                    Button { Task { shareText = await model.social.groupLinkMessage(g, lang: sp.lang) } } label: {
                        Label(sp.t(en: "Share group link", ro: "Trimite linkul grupului"), systemImage: "link")
                    }
                } header: {
                    Text(sp.t(en: "Members", ro: "Membri") + " · \(g.memberIds.count)")
                } footer: {
                    Text(sp.t(en: "Anyone with the link can join (post it in your WhatsApp group). Members see each other at the same ski area, friends or not.",
                              ro: "Oricine are linkul poate intra (pune-l pe grupul de WhatsApp). Membrii se văd la aceeași stațiune, prieteni sau nu."))
                }

                if owner {
                    Section(sp.t(en: "You made this group", ro: "Tu ai făcut grupul")) {
                        Button(sp.t(en: "Rename", ro: "Redenumește")) { newName = g.name; renaming = true }
                        Button(sp.t(en: "New link (the old one stops working)", ro: "Link nou (cel vechi nu mai merge)")) {
                            Task { shareText = await model.social.groupLinkMessage(g, reset: true, lang: sp.lang) }
                        }
                        if g.hasLink {
                            Button(sp.t(en: "Turn off the link", ro: "Oprește linkul"), role: .destructive) { model.social.turnOffLink(g, lang: sp.lang) }
                        }
                    }
                }

                Section {
                    Button(sp.t(en: "Leave \(g.name)", ro: "Ieși din \(g.name)"), role: .destructive) { confirmLeave = true }
                }
            }
            .navigationTitle(g.name)
            .navigationBarTitleDisplayMode(.inline)
            .sheet(item: $card) { FriendSheet(friendId: $0.id) }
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
            .confirmationDialog(sp.t(en: "Leave \(g.name)?", ro: "Ieși din \(g.name)?"), isPresented: $confirmLeave, titleVisibility: .visible) {
                Button(sp.t(en: "Leave", ro: "Ieși"), role: .destructive) { model.social.leaveGroup(g.id); dismiss() }
            }
            .alert(model.social.groupNote ?? "", isPresented: Binding(get: { model.social.groupNote != nil },
                                                                     set: { if !$0 { model.social.groupNote = nil } })) {
                Button("OK", role: .cancel) {}
            }
        } else {
            Text(sp.t(en: "You're no longer in this group.", ro: "Nu mai ești în grupul ăsta.")).foregroundStyle(.secondary)
        }
    }

    /// The server's member list (with names of non-friends); for a group not synced yet, my friends in it.
    private func members(_ g: SkiGroup) -> [GroupMember] {
        if !g.members.isEmpty { return g.members }
        return g.memberIds.map { id in
            GroupMember(id: id, name: id == model.userId ? model.settings.displayName
                        : model.social.graph.friends.first { $0.id == id }?.name ?? "…", picture: nil)
        }
    }

    @ViewBuilder private func memberRow(_ m: GroupMember, _ g: SkiGroup, owner: Bool) -> some View {
        let sp = model.speech
        let me = m.id == model.userId
        let friend = model.social.graph.isFriend(id: m.id)
        let pending = requested.contains(m.id) || model.social.requests.outgoing.contains { $0.to?.id == m.id }
        HStack(spacing: 12) {
            Button { card = FriendID(id: m.id) } label: {
                HStack(spacing: 12) {
                    Avatar(name: m.name, picture: m.picture ?? model.social.graph.friends.first { $0.id == m.id }?.picture, size: 36)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(me ? sp.t(en: "\(m.name) (you)", ro: "\(m.name) (tu)") : m.name).fontWeight(.medium)
                        if m.id == g.ownerId { Text(sp.t(en: "Made the group", ro: "A făcut grupul")).font(.caption).foregroundStyle(.secondary) }
                    }
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .allowsHitTesting(!me)
            .accessibilityIdentifier("groupMember")
            if !me && !friend {
                if pending {
                    Text(FriendCard.shared.requestSent(sp: sp)).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                } else {
                    Button(FriendCard.shared.addFriend(sp: sp)) {
                        requested.insert(m.id)
                        Task {
                            let r = await model.social.sendRequest(toId: m.id, email: nil, typed: "", lang: sp.lang)
                            if !r.ok { requested.remove(m.id); model.social.groupNote = r.text }
                        }
                    }
                    .buttonStyle(.bordered).controlSize(.small).tint(.brandBlue)
                }
            }
        }
        .swipeActions {
            if owner && !me {
                Button(sp.t(en: "Remove", ro: "Scoate"), role: .destructive) { model.social.removeMember(g, userId: m.id, lang: sp.lang) }
            }
        }
        .contextMenu {
            if owner && !me {
                Button(sp.t(en: "Remove from the group", ro: "Scoate din grup"), systemImage: "person.badge.minus", role: .destructive) {
                    model.social.removeMember(g, userId: m.id, lang: sp.lang)
                }
            }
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
