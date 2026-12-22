import SwiftUI
import Shared

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var confirmDelete = false
    @State private var confirmSignOut = false

    var body: some View { trackedBody.tracked("SettingsView") }

    @ViewBuilder private var trackedBody: some View {
        @Bindable var settings = model.settings
        NavigationStack {
            Form {
                Section {
                    HStack(alignment: .bottom) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("PISTIO").font(.body(12, .bold)).tracking(1.5).foregroundStyle(Color.brandTeal)
                            Text("SETTINGS").font(.display(34)).foregroundStyle(.white)
                        }
                        Spacer()
                        Button { dismiss() } label: {
                            Text("Done").font(.body(15, .bold)).foregroundStyle(Color.brandNavy)
                                .padding(.horizontal, 16).padding(.vertical, 8).background(Capsule().fill(.white))
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.vertical, 18).padding(.horizontal, 20)
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Brand.hero)
                }
                Section("You") {
                    MyPhotoRow()
                    TextField("Display name", text: $settings.displayName)
                    Picker("Ability", selection: Binding(get: { settings.ability }, set: { settings.setLevel($0) })) {
                        ForEach(AppSettings.Ability.allCases) { Text($0.label).tag($0) }
                    }
                }
                Section {
                    RoutePrefsRows()
                } header: {
                    Text("Slopes on my routes")
                } footer: {
                    Text("Avoid: only if there's no other way. Rather not: only when it saves a lot of time.")
                }
                Section {
                    let lines = model.pace.summary(sp: model.speech)
                    if lines.isEmpty {
                        Text("Pistio learns how fast you ski each colour, walk, and wait at lifts from the days you record, so times fit you. Record a day to start.")
                            .font(.subheadline).foregroundStyle(.secondary)
                    } else {
                        ForEach(lines, id: \.self) { Text($0) }
                        Button("Reset my pace", role: .destructive) { model.resetPace() }
                    }
                } header: {
                    Text("Your pace")
                } footer: {
                    Text("Learned from your recorded days; recent days count most.")
                }
                Section {
                    // The ski area follows where you are; nothing to pick.
                    LabeledContent("Here", value: model.resorts.currentInfo?.name ?? "Not at a ski area")
                    if let info = model.resorts.currentInfo {
                        Button("Refresh map data") { Task { await model.resorts.select(info, forceRefresh: true) } }
                    }
                    Stepper("Lifts close at \(settings.liftsCloseHour):00", value: $settings.liftsCloseHour, in: 12...22)
                } header: {
                    Text("Ski area")
                } footer: {
                    Text("Opens by itself where you are; areas you've visited work offline.")
                }
                Section {
                    NavigationLink { ManageFriendsView() } label: {
                        LabeledContent(model.speech.t(en: "Manage friends", ro: "Gestionează prietenii"), value: "\(model.social.graph.friends.count)")
                    }
                    Toggle(FriendDayStart.shared.settingTitle(lang: model.speech.lang), isOn: $settings.notifyFriendDays)
                        .onChange(of: settings.notifyFriendDays) { _, _ in Task { await model.syncFriendDaysSetting() } }
                } header: {
                    Text(model.speech.t(en: "Friends", ro: "Prieteni"))
                }
                Section {
                    Toggle("Share my live location with friends", isOn: $settings.shareLiveLocation)
                    Toggle("Share my lift waits", isOn: $settings.contributeTraces)
                } header: {
                    Text("Privacy")
                } footer: {
                    Text("While you ski, friends at the same ski area as you see where you are. Lift waits help everyone avoid the queues and never show your name.")
                }
                Section {
                    Toggle("Spoken guidance", isOn: $settings.voiceGuidance)
                    Picker("Language · Limba", selection: $settings.language) {
                        Text("Phone default").tag("system")
                        Text("English").tag("en")
                        Text("Română").tag("ro")
                    }
                } header: {
                    Text("Voice")
                } footer: {
                    Text("Quiet until a junction or lift is coming up. Try “take me to slope 32”.")
                }
                if let a = model.account.account {
                    if !model.isGuest && !a.id.hasPrefix("review:") {
                        FounderCard().id(a.id)
                    }
                    Section {
                        LabeledContent("Signed in as", value: a.email ?? a.name ?? "You")
                        Button(role: .destructive) { confirmSignOut = true } label: {
                            HStack(spacing: 8) {
                                if model.account.signingOut { ProgressView() }
                                Text("Sign out")
                            }
                        }
                        .disabled(model.account.deleting || model.account.signingOut)
                        .confirmationDialog(SignOut.shared.title(sp: model.speech), isPresented: $confirmSignOut, titleVisibility: .visible) {
                            Button(SignOut.shared.here(sp: model.speech), role: .destructive) {
                                model.navigator.stop()
                                model.account.signOut()
                                dismiss()
                            }
                            // Store reviewers share one account.
                            if !a.id.hasPrefix("review:") && !model.isGuest {
                                Button(SignOut.shared.everywhere(sp: model.speech), role: .destructive) {
                                    Task {
                                        guard await model.account.signOutEverywhere() else { return }
                                        model.navigator.stop()
                                        dismiss()
                                    }
                                }
                            }
                            Button(model.speech.t(en: "Cancel", ro: "Anulează"), role: .cancel) {}
                        } message: {
                            Text(SignOut.shared.message(sp: model.speech))
                        }
                        Button(role: .destructive) { confirmDelete = true } label: {
                            if model.account.deleting {
                                HStack(spacing: 8) {
                                    ProgressView()
                                    Text(AccountDeletion.shared.deleting(sp: model.speech))
                                }
                            } else {
                                Text("Delete account")
                            }
                        }
                        .disabled(model.account.deleting || model.account.signingOut)
                    } header: {
                        Text("Account")
                    } footer: {
                        Text("Deleting erases everything Pistio keeps on this iPhone.")
                    }
                }
                Section {
                    LabeledContent("Version", value: (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")
                                   + " (" + (Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "") + ")")
                    Link("Privacy policy", destination: AppModel.privacyURL)
                    PoweredByLaMonitori(dark: false).frame(maxWidth: .infinity).padding(.vertical, 6)
                } header: {
                    Text("About")
                } footer: {
                    Text(model.map?.attribution ?? "Map data © OpenStreetMap contributors (ODbL)")
                }
            }
            .toolbar(.hidden, for: .navigationBar)
            .alert("Delete your account?", isPresented: $confirmDelete) {
                Button("Delete", role: .destructive) {
                    Task { await model.deleteAccount() }
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("This signs you out of Google and erases everything Pistio keeps on this iPhone: your logbook and ski days, "
                     + "friends, crew, unsent reports and settings. It can't be undone. Data you shared with others is handled "
                     + "as described in the privacy policy; email support@pistioapp.com to have it removed.")
            }
            .alert(SignOut.shared.failedTitle(sp: model.speech),
                   isPresented: Binding(get: { model.account.signOutProblem != nil },
                                        set: { if !$0 { model.account.signOutProblem = nil } }),
                   presenting: model.account.signOutProblem) { _ in
                Button("OK", role: .cancel) {}
            } message: { status in
                Text(SignOut.shared.failedMessage(status: Int32(status), sp: model.speech))
            }
            .alert(AccountDeletion.shared.title(sp: model.speech),
                   isPresented: Binding(get: { model.account.deletionProblem != nil },
                                        set: { if !$0 { model.account.deletionProblem = nil } }),
                   presenting: model.account.deletionProblem) { problem in
                if AccountDeletion.shared.canRetry(r: problem) {
                    Button(AccountDeletion.shared.retry(sp: model.speech)) { Task { await model.deleteAccount() } }
                    Button(model.speech.t(en: "Cancel", ro: "Anulează"), role: .cancel) {}
                } else {
                    Button("OK", role: .cancel) {}
                }
            } message: { problem in
                Text(AccountDeletion.shared.message(r: problem, sp: model.speech))
            }
        }
    }
}

/// Shown after "Delete account" until Pistio is opened again.
struct AccountDeletedView: View {
    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: "checkmark.circle").font(.system(size: 56)).foregroundStyle(.secondary)
            Text("Your account is deleted").font(.title2.bold())
            Text("Pistio signed you out, removed its access to your Google account and erased its data on this iPhone. "
                 + "Next time you open Pistio it starts fresh. To delete anything you shared with friends or the map, "
                 + "email support@pistioapp.com from your Google address.")
                .multilineTextAlignment(.center).foregroundStyle(.secondary)
            Link("Email support@pistioapp.com", destination: URL(string: "mailto:support@pistioapp.com?subject=Delete%20my%20Pistio%20data")!)
            Link("Privacy policy", destination: AppModel.privacyURL)
        }
        .padding(32)
    }
}

private struct FounderCard: View {
    @Environment(AppModel.self) private var model
    @State private var item: PistioServer.Badge?
    @State private var attempt = 0
    @State private var failed = false
    @State private var sharing = false
    @State private var shareError = false
    @State private var message: String?

    private func t(_ en: String, _ ro: String) -> String { model.speech.t(en: en, ro: ro) }

    var body: some View {
        Section(t("My badges", "Insignele mele")) {
            if let b = item {
                let title = b.title + (b.badge.map { " #\($0)" } ?? "")
                Label(title, systemImage: "figure.skiing.downhill").font(.headline).foregroundStyle(Color.brandTeal)
                if let date = b.earnedOn {
                    Text(t("Free for life", "Gratuit pe viață") + " · " + date)
                } else {
                    LabeledContent(t("Recorded ski days", "Zile de schi înregistrate"), value: "\(b.days) / \(b.requiredDays)")
                    LabeledContent(t("New skiers invited", "Schiori noi invitați"), value: "\(b.activated) / \(b.requiredFriends)")
                    Text(t("Each must record one ski day. Only synced recordings count. No imports.",
                           "Fiecare trebuie să schieze o zi. Contează doar înregistrările sincronizate, fără importuri.")).font(.footnote)
                    Text(t("A day counts with at least 3 runs and 300 m of descent.",
                           "O zi contează de la 3 coborâri și 300 m diferență de nivel.")).font(.footnote)
                    Text(t("\(b.remaining) places left · Free for life", "\(b.remaining) locuri rămase · Gratuit pe viață"))
                }
                if b.badge != nil || b.remaining > 0 {
                    Button(b.badge == nil ? t("Invite friends", "Invită prieteni") : t("Share badge & invite", "Trimite insigna și invitația")) {
                        sharing = true
                        Task { await share(b, title: title) }
                    }.disabled(sharing)
                }
                if shareError { Text(t("Couldn't create the link. Try again.", "Link indisponibil. Încearcă din nou.")) }
            } else if failed {
                Button(t("Retry loading badges", "Reîncearcă încărcarea")) { attempt += 1 }
            } else { ProgressView() }
        }
        .task(id: attempt) {
            let start = Date()
            failed = false
            do { item = try await model.server.founderBadge() }
            catch { if Task.isCancelled { return }; failed = true }
            Diag.log("badges", "loaded", ["ok": !failed, "attempt": attempt, "earned": item?.badge != nil,
                                          "ms": Int(Date().timeIntervalSince(start) * 1000)])
        }
        .sheet(isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
            if let message { ShareSheet(items: [message]).presentationDetents([.medium, .large]) }
        }
    }

    private func share(_ b: PistioServer.Badge, title: String) async {
        defer { sharing = false }
        let r = model.social.createInvite(meId: model.userId, meName: model.settings.displayName, group: nil, resortId: model.map?.id)
        shareError = false
        do {
            try await model.server.prepareBadgeShare(r.invite)
            let prefix = b.earnedOn.map { "Pistio · \(title) · \($0)\n" } ?? ""
            message = prefix + t("Ski with me on Pistio! Open this link again after installing.",
                                 "Hai la schi cu Pistio! Redeschide linkul după instalare.") + "\n" + r.link
        } catch { shareError = true }
        Diag.log("badges", "share_sheet", ["ok": !shareError, "earned": b.badge != nil])
    }
}
