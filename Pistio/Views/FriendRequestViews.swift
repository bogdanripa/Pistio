import SwiftUI
import Shared

/// "Bogdan wants to be your friend" → Accept / Decline, whenever Pistio comes to the front with a request
/// waiting (not only from the notification). Not while skiing: on a recording day it waits for a stop.
struct FriendRequestPromptModifier: ViewModifier {
    @Environment(AppModel.self) private var model

    func body(content: Content) -> some View {
        content
            .background { RequestAlertHost() }
            .overlay(alignment: .top) { AcceptedBannerHost() }
    }
}

/// Holds the alerts on their own (empty) view, so they don't compete with the invite-welcome alert.
private struct RequestAlertHost: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let lang = model.speech.lang
        let ask = model.friendRequestToAsk
        let name = ask?.from?.name ?? ""
        Color.clear
            .alert(FriendRequestPrompt.shared.title(name: name, lang: lang),
                   isPresented: Binding(get: { ask != nil },
                                        set: { up in
                                            // Dismissed without an answer ("Later"): asked again next time Pistio comes to the front.
                                            if !up, let r = ask, model.social.requests.incoming.contains(where: { $0.id == r.id }) {
                                                model.social.putOff.insert(r.id)
                                            }
                                        })) {
                Button(FriendRequestPrompt.shared.accept(lang: lang)) { if let r = ask { model.social.answer(r, accept: true, lang: lang) } }
                Button(FriendRequestPrompt.shared.decline(lang: lang), role: .destructive) { if let r = ask { model.social.answer(r, accept: false, lang: lang) } }
                Button(FriendRequestPrompt.shared.later(lang: lang), role: .cancel) {}
            } message: {
                Text(FriendRequestPrompt.shared.message(name: name, lang: lang))
            }
            .background {
                Color.clear.alert(model.social.requestNote ?? "",
                                  isPresented: Binding(get: { model.social.requestNote != nil && ask == nil },
                                                       set: { if !$0 { model.social.requestNote = nil } })) {
                    Button("OK", role: .cancel) {}
                }
            }
    }
}

/// "Sergiu accepted your friend request": a banner, held while mid-run, shown once.
private struct AcceptedBannerHost: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if let r = model.acceptedToShow, model.social.requestNote == nil {
            AcceptedBanner(request: r).padding(.horizontal, 12).padding(.top, 6)
        } else if model.social.requestNote == nil, case let days = model.friendDaysToShow, !days.isEmpty {
            FriendDayBanner(starts: days).padding(.horizontal, 12).padding(.top, 6)
        }
    }
}

/// "Sergiu accepted your friend request" across the top; tap to open Friends, ✕ to dismiss. Gone after 8 s.
private struct AcceptedBanner: View {
    @Environment(AppModel.self) private var model
    let request: FriendRequest

    var body: some View {
        let lang = model.speech.lang
        let name = request.to?.name ?? ""
        HStack(spacing: 12) {
            Avatar(name: name, picture: request.to?.picture, size: 40, ring: .brandTeal, ringWidth: 2)
            VStack(alignment: .leading, spacing: 2) {
                Text(FriendRequestPrompt.shared.acceptedTitle(name: name, lang: lang)).font(.body(15, .bold)).foregroundStyle(.white)
                Text(FriendRequestPrompt.shared.acceptedMessage(lang: lang)).font(.body(12)).foregroundStyle(.white.opacity(0.8)).lineLimit(2)
            }
            Spacer(minLength: 0)
            Button { model.social.acceptedSeen(request) } label: { Image(systemName: "xmark").foregroundStyle(.white.opacity(0.8)) }
                .accessibilityLabel("OK")
        }
        .padding(12)
        .background(Color.brandNavy, in: RoundedRectangle(cornerRadius: 16))
        .shadow(radius: 8, y: 3)
        .onTapGesture { model.selectedTab = .friends; model.social.acceptedSeen(request) }
        .task(id: request.id) {
            #if DEBUG
            if UserDefaults.standard.bool(forKey: "fakeFriendRequests") { return }
            #endif
            try? await Task.sleep(for: .seconds(8))
            model.social.acceptedSeen(request)
        }
    }
}

/// "Filip and Daniel are skiing at Madonna di Campiglio" (when no push reached me); tap for the map. Gone after 8 s.
private struct FriendDayBanner: View {
    @Environment(AppModel.self) private var model
    let starts: [FriendSkiing]

    var body: some View {
        let lang = model.speech.lang
        HStack(spacing: 12) {
            ZStack {
                ForEach(Array(starts.prefix(2).enumerated()), id: \.offset) { i, f in
                    Avatar(name: f.name, picture: nil, size: 34, ring: .brandTeal, ringWidth: 2).offset(x: CGFloat(i) * 12)
                }
            }
            .frame(width: starts.count > 1 ? 50 : 38, alignment: .leading)
            VStack(alignment: .leading, spacing: 2) {
                Text(FriendDayStart.shared.title(starts: starts, lang: lang)).font(.body(15, .bold)).foregroundStyle(.white).lineLimit(2)
                Text(FriendDayStart.shared.message(lang: lang)).font(.body(12)).foregroundStyle(.white.opacity(0.8))
            }
            Spacer(minLength: 0)
            Button { model.social.friendDaysSeen(starts) } label: { Image(systemName: "xmark").foregroundStyle(.white.opacity(0.8)) }
                .accessibilityLabel("OK")
        }
        .padding(12)
        .background(Color.brandNavy, in: RoundedRectangle(cornerRadius: 16))
        .shadow(radius: 8, y: 3)
        .onTapGesture { model.selectedTab = .ski; model.social.friendDaysSeen(starts) }
        .task(id: starts.map(\.id).joined()) {
            #if DEBUG
            if UserDefaults.standard.bool(forKey: "fakeFriendRequests") { return }
            #endif
            try? await Task.sleep(for: .seconds(8))
            model.social.friendDaysSeen(starts)
        }
    }
}

/// Friends tab: requests I got (Accept / Decline) and the ones I sent ("Waiting for Sergiu" · Cancel).
struct FriendRequestsSection: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let sp = model.speech
        let lang = sp.lang
        let reqs = model.social.requests
        if reqs.incoming.count + reqs.outgoing.count > 0 {
            Section {
                ForEach(reqs.incoming, id: \.id) { r in
                    let name = r.from?.name ?? ""
                    HStack(spacing: 12) {
                        Avatar(name: name, picture: r.from?.picture, size: 38)
                        Text(FriendRequestPrompt.shared.title(name: name, lang: lang)).fontWeight(.medium).lineLimit(2)
                        Spacer()
                        Button(FriendRequestPrompt.shared.accept(lang: lang)) { model.social.answer(r, accept: true, lang: lang) }
                            .buttonStyle(.borderedProminent).tint(.brandTeal).foregroundStyle(Color.brandNavy)
                        Button { model.social.answer(r, accept: false, lang: lang) } label: { Image(systemName: "xmark") }
                            .buttonStyle(.bordered)
                            .accessibilityLabel(FriendRequestPrompt.shared.decline(lang: lang))
                    }
                }
                ForEach(reqs.outgoing, id: \.id) { r in
                    let name = r.to?.name ?? ""
                    HStack(spacing: 12) {
                        Avatar(name: name, picture: r.to?.picture, size: 38, ring: .gray, ringWidth: 2)
                        VStack(alignment: .leading) {
                            Text(name).fontWeight(.medium)
                            Text(FriendRequestPrompt.shared.waiting(name: name, lang: lang)).font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer()
                        Button(FriendRequestPrompt.shared.cancel(lang: lang)) { model.social.cancel(r) }
                            .buttonStyle(.borderless).font(.callout)
                    }
                }
            } header: {
                Text(FriendRequestPrompt.shared.sectionTitle(lang: lang))
            }
        }
    }
}

/// Find someone on Pistio: people you skied near lately (by name), or an exact sign-in email.
/// No directory of everyone; anyone else gets an invite link.
struct FindFriendSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    /// "Send an invite link instead".
    var onInviteLink: () -> Void
    @State private var query = ""
    @State private var people: [NearbyPerson] = []
    @State private var loading = true
    @State private var sending: String?
    @State private var note: String?
    @State private var sentTo: Set<String> = []

    var body: some View { trackedBody.tracked("FindFriendSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let email = FriendRequestPrompt.shared.looksLikeEmail(s: query)
        NavigationStack {
            List {
                if let note {
                    Section { Text(note).font(.callout) }.listRowBackground(Color.brandIce)
                }
                if email {
                    Section {
                        Button {
                            send(toId: nil, email: query.trimmingCharacters(in: .whitespaces))
                        } label: {
                            Label(sp.t(en: "Send a friend request to \(query.trimmingCharacters(in: .whitespaces))",
                                       ro: "Trimite o cerere de prietenie la \(query.trimmingCharacters(in: .whitespaces))"),
                                  systemImage: "envelope")
                        }
                        .disabled(sending != nil)
                    } footer: {
                        Text(sp.t(en: "Only an exact match with the email they signed in with. If it isn't on Pistio, send them a link.",
                                  ro: "Doar dacă adresa e exact cea cu care s-a conectat. Dacă nu e pe Pistio, trimite-i un link."))
                    }
                }
                Section {
                    if loading && people.isEmpty {
                        ProgressView().frame(maxWidth: .infinity)
                    } else if people.isEmpty {
                        Text(sp.t(en: "No one yet. People show up here after you've skied at the same ski area on the same day.",
                                  ro: "Încă nimeni. Apar aici oamenii care au schiat în aceeași zi în aceeași zonă ca tine."))
                            .font(.callout).foregroundStyle(.secondary)
                    }
                    ForEach(people, id: \.id) { p in
                        HStack(spacing: 12) {
                            Avatar(name: p.name, picture: p.picture, size: 38)
                            Text(p.name).fontWeight(.medium)
                            Spacer()
                            if p.requested || sentTo.contains(p.id) {
                                Text(FriendCard.shared.requestSent(sp: sp)).font(.caption).foregroundStyle(.secondary)
                            } else {
                                Button(sp.t(en: "Add", ro: "Adaugă")) { send(toId: p.id, email: nil, name: p.name) }
                                    .buttonStyle(.borderedProminent).tint(.brandTeal).foregroundStyle(Color.brandNavy)
                                    .disabled(sending != nil)
                            }
                        }
                    }
                } header: {
                    Text(sp.t(en: "People you skied near", ro: "Oameni lângă care ai schiat"))
                } footer: {
                    Text(sp.t(en: "From the last two weeks, by ski area and day. They see your request next time they open Pistio and choose whether to accept.",
                              ro: "Din ultimele două săptămâni, după zona de schi și zi. Văd cererea ta când deschid Pistio și aleg dacă o acceptă."))
                }
                Section {
                    Button { dismiss(); onInviteLink() } label: {
                        Label(sp.t(en: "Send an invite link instead", ro: "Trimite un link de invitație"), systemImage: "square.and.arrow.up")
                    }
                }
            }
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always),
                        prompt: sp.t(en: "Name or email", ro: "Nume sau email"))
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .navigationTitle(sp.t(en: "Find a friend", ro: "Găsește un prieten"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(sp.t(en: "Close", ro: "Închide")) { dismiss() } } }
            .task(id: email ? "" : query) {
                // A short pause while typing, then ask the server (it filters by name).
                if !query.isEmpty { try? await Task.sleep(for: .milliseconds(300)) }
                guard !Task.isCancelled else { return }
                loading = true
                people = (try? await model.server.nearbyPeople(query: email ? "" : query.trimmingCharacters(in: .whitespaces))) ?? []
                loading = false
            }
        }
    }

    private func send(toId: String?, email: String?, name: String? = nil) {
        sending = toId ?? email
        model.askForNotificationsIfNeeded()
        Task {
            let r = await model.social.sendRequest(toId: toId, email: email, typed: name ?? email ?? "", lang: model.speech.lang)
            if r.ok, let toId { sentTo.insert(toId) }
            note = r.text
            sending = nil
        }
    }
}

/// Settings → Friends → Manage friends: the only place to remove a friend (with a confirm), and to take back requests I sent.
struct ManageFriendsView: View {
    @Environment(AppModel.self) private var model
    @State private var removing: Shared.Friend?
    @State private var unblockFailed = false

    var body: some View { trackedBody.tracked("ManageFriendsView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let lang = sp.lang
        let friends = model.social.graph.friends.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        let outgoing = model.social.requests.outgoing
        List {
            if !outgoing.isEmpty {
                Section(FriendRequestPrompt.shared.sectionTitle(lang: lang)) {
                    ForEach(outgoing, id: \.id) { r in
                        let name = r.to?.name ?? ""
                        HStack(spacing: 12) {
                            Avatar(name: name, picture: r.to?.picture, size: 34, ring: .gray, ringWidth: 2)
                            VStack(alignment: .leading) {
                                Text(name)
                                Text(FriendRequestPrompt.shared.waiting(name: name, lang: lang)).font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Button(FriendRequestPrompt.shared.cancel(lang: lang)) { model.social.cancel(r) }.buttonStyle(.borderless)
                        }
                    }
                }
            }
            Section {
                if friends.isEmpty {
                    Text(sp.t(en: "No friends yet.", ro: "Încă nu ai prieteni.")).foregroundStyle(.secondary)
                }
                ForEach(friends, id: \.id) { f in
                    HStack(spacing: 12) {
                        Avatar(name: f.name, picture: f.picture, size: 34)
                        Text(f.name)
                        Spacer()
                        Button(sp.t(en: "Remove", ro: "Șterge"), role: .destructive) { removing = f }.buttonStyle(.borderless)
                    }
                }
            } header: {
                Text(sp.t(en: "Friends", ro: "Prieteni") + " · \(friends.count)")
            } footer: {
                Text(sp.t(en: "Removing someone stops you seeing each other on the map. You can add each other again anytime.",
                          ro: "Dacă ștergi pe cineva, nu vă mai vedeți pe hartă. Vă puteți adăuga din nou oricând."))
            }
            let blocked = model.social.blocked
            if !blocked.isEmpty {
                Section {
                    ForEach(blocked, id: \.id) { p in
                        HStack(spacing: 12) {
                            Avatar(name: p.name, picture: p.picture, size: 34, ring: .gray, ringWidth: 2)
                            Text(p.name)
                            Spacer()
                            Button(FriendCard.shared.unblock(sp: sp)) { Task { unblockFailed = !(await model.social.unblock(p)) } }.buttonStyle(.borderless)
                        }
                    }
                } header: {
                    Text(FriendCard.shared.blockedTitle(sp: sp) + " · \(blocked.count)")
                } footer: {
                    Text(unblockFailed ? FriendCard.shared.offline(sp: sp) : FriendCard.shared.unblockNote(sp: sp))
                }
            }
        }
        .navigationTitle(sp.t(en: "Manage friends", ro: "Gestionează prietenii"))
        .confirmationDialog(sp.t(en: "Remove \(removing?.name ?? "")?", ro: "Ștergi pe \(removing?.name ?? "")?"),
                            isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }),
                            titleVisibility: .visible) {
            Button(sp.t(en: "Remove", ro: "Șterge"), role: .destructive) {
                if let f = removing { model.social.removeFriend(f.id) }
                removing = nil
            }
        } message: {
            Text(sp.t(en: "You'll stop seeing each other on the map. You can add each other again anytime.",
                      ro: "Nu vă mai vedeți pe hartă. Vă puteți adăuga din nou oricând."))
        }
    }
}
