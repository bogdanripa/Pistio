import SwiftUI
import Shared

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var confirmDelete = false
    @State private var confirmSignOut = false
    /// The invitation (or badge) being shared.
    @State private var invitation: String?

    var body: some View { trackedBody.tracked("SettingsView") }

    @ViewBuilder private var trackedBody: some View {
        @Bindable var settings = model.settings
        let sp = model.speech
        NavigationStack {
            Form { BrandRows {
                Section {
                    HStack(alignment: .bottom, spacing: 12) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("PISTIO").font(.body(12, .bold)).tracking(1.5).foregroundStyle(Color.brandTeal)
                                .lineLimit(1).fixedSize() // never "PISTI/O"
                            // One line, shrunk to fit beside Done: at the largest text "OPTIONEN"/"USTAWIENIA" broke mid-word.
                            Text(SettingsWords.shared.title(sp: sp).uppercased()).font(.display(34)).foregroundStyle(.white)
                                .lineLimit(1).minimumScaleFactor(0.4)
                        }
                        Spacer()
                        Button { Analytics.tap("settings_done"); dismiss() } label: {
                            Text(SettingsWords.shared.done(sp: sp)).font(.body(15, .bold)).foregroundStyle(Color.brandNavy)
                                .lineLimit(1).fixedSize() // never "Ferti/g"
                                .padding(.horizontal, 18).frame(minHeight: 48).background(Capsule().fill(.white))
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.vertical, 18).padding(.horizontal, 20)
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Brand.hero)
                }
                Section(SettingsWords.shared.you(sp: sp)) {
                    MyPhotoRow()
                    TextField(SettingsWords.shared.displayName(sp: sp), text: $settings.displayName)
                    Picker(SettingsWords.shared.ability(sp: sp), selection: Binding(get: { settings.ability }, set: { settings.setLevel($0) })) {
                        ForEach(AppSettings.Ability.allCases) { Text(SettingsWords.shared.level(key: $0.rawValue, sp: sp)).tag($0) }
                    }
                    .dynamicTypeSize(...DynamicTypeSize.accessibility3) // the menu keeps one line: bigger, it read "Inter…ediate"
                    HomeCountryRow()
                }
                Section {
                    RoutePrefsRows()
                } header: {
                    Text(SettingsWords.shared.slopes(sp: sp))
                } footer: {
                    Text(SettingsWords.shared.slopesHelp(sp: sp))
                }
                Section {
                    let lines = model.pace.summary(sp: model.speech, base: settings.profile, ref: model.paceReference)
                    if lines.isEmpty {
                        Text(SettingsWords.shared.paceEmpty(sp: sp))
                            .font(.subheadline).foregroundStyle(.secondary)
                    } else {
                        ForEach(lines, id: \.self) { Text($0) }
                        Button(SettingsWords.shared.paceReset(sp: sp), role: .destructive) { Analytics.tap("pace_reset"); model.resetPace() }
                    }
                    Toggle(SettingsWords.shared.paceCount(sp: sp), isOn: $settings.sharePace)
                        .onChange(of: settings.sharePace) { _, _ in Task { await model.syncPace() } }
                } header: {
                    Text(SettingsWords.shared.pace(sp: sp))
                } footer: {
                    Text(SettingsWords.shared.paceHelp(ref: model.paceReference, sp: sp) + "\n\n" + SettingsWords.shared.paceCountHelp(sp: sp))
                }
                Section {
                    // The ski area follows where you are; nothing to pick.
                    LabeledContent(SettingsWords.shared.here(sp: sp), value: model.resorts.currentInfo?.name ?? SettingsWords.shared.notAtArea(sp: sp))
                    if let info = model.resorts.currentInfo {
                        Button(SettingsWords.shared.refreshMap(sp: sp)) { Analytics.tap("refresh_map"); Task { await model.resorts.select(info, forceRefresh: true) } }
                    }
                } header: {
                    Text(SettingsWords.shared.area(sp: sp))
                } footer: {
                    Text(SettingsWords.shared.areaHelp(sp: sp))
                }
                Section {
                    Toggle(FriendDayStart.shared.settingTitle(lang: model.speech.lang), isOn: $settings.notifyFriendDays)
                        .onChange(of: settings.notifyFriendDays) { _, _ in Task { await model.syncFriendDaysSetting() } }
                } header: {
                    Text(model.speech.texts.friends)
                }
                Section {
                    Toggle(SettingsWords.shared.shareLocation(sp: sp), isOn: $settings.shareLiveLocation)
                    Toggle(SettingsWords.shared.shareWaits(sp: sp), isOn: $settings.contributeTraces)
                    Toggle(SettingsWords.shared.doNewSlopes(sp: sp), isOn: Binding(get: { settings.shareNewSlopes }, set: { model.newSlopes.turn($0) }))
                } header: {
                    Text(SettingsWords.shared.privacy(sp: sp))
                } footer: {
                    Text(SettingsWords.shared.privacyHelp(sp: sp))
                }
                Section {
                    Toggle(SettingsWords.shared.guidance(sp: sp), isOn: $settings.voiceGuidance)
                        .dynamicTypeSize(...DynamicTypeSize.accessibility3) // bigger, an iPhone SE splits "Wskazów-ki"
                    Picker(SettingsWords.shared.language(sp: sp), selection: $settings.language) {
                        Text(SettingsWords.shared.phoneDefault(sp: sp)).tag("system")
                        ForEach(Lang.entries, id: \.tag) { Text($0.label).tag($0.tag) }
                    }
                    BetterVoiceRow()
                } header: {
                    Text(SettingsWords.shared.voice(sp: sp))
                } footer: {
                    Text(SettingsWords.shared.voiceHelp(sp: sp))
                }
                // Nobody changes this often: down here, not with the level (Bogdan, 1 Jan 2027).
                Section(texts.sportQuestion) {
                    Picker(texts.sportQuestion, selection: Binding(get: { settings.sport }, set: { if let to = $0 { settings.setSport(to) } })) {
                        ForEach(Sport.entries, id: \.self) { Text($0.label(texts: sp.texts)).tag(Optional($0)) }
                    }
                    .pickerStyle(.segmented)
                    .controlSize(.large) // gloves
                    .labelsHidden()
                }
                if let a = model.account.account {
                    if PistioServer.demoBadge || (!model.isGuest && !a.id.hasPrefix("review:")) {
                        FounderCard { invitation = $0 }.id(a.id)
                    }
                    Section {
                        LabeledContent(SettingsWords.shared.signedInAs(sp: sp), value: a.email ?? a.name ?? SettingsWords.shared.you(sp: sp))
                        Button(role: .destructive) { Analytics.tap("sign_out"); confirmSignOut = true } label: {
                            HStack(spacing: 8) {
                                if model.account.signingOut { ProgressView() }
                                Text(SettingsWords.shared.signOut(sp: sp))
                            }
                        }
                        .disabled(model.account.deleting || model.account.signingOut)
                        .confirmationDialog(SignOut.shared.title(sp: model.speech), isPresented: $confirmSignOut, titleVisibility: .visible) {
                            Button(SignOut.shared.here(sp: model.speech), role: .destructive) {
                                Analytics.tap("sign_out_here")
                                model.navigator.stop()
                                model.account.signOut()
                                dismiss()
                            }
                            // Store reviewers share one account.
                            if !a.id.hasPrefix("review:") && !model.isGuest {
                                Button(SignOut.shared.everywhere(sp: model.speech), role: .destructive) {
                                    Analytics.tap("sign_out_everywhere")
                                    Task {
                                        guard await model.account.signOutEverywhere() else { return }
                                        model.navigator.stop()
                                        dismiss()
                                    }
                                }
                            }
                            Button(model.speech.texts.cancel, role: .cancel) { Analytics.tap("sign_out_cancel") }
                        } message: {
                            Text(SignOut.shared.message(sp: model.speech))
                        }
                        Button(role: .destructive) { Analytics.tap("delete_account"); confirmDelete = true } label: {
                            if model.account.deleting {
                                HStack(spacing: 8) {
                                    ProgressView()
                                    Text(AccountDeletion.shared.deleting(sp: model.speech))
                                }
                            } else {
                                Text(SettingsWords.shared.deleteAccount(sp: sp))
                            }
                        }
                        .disabled(model.account.deleting || model.account.signingOut)
                    } header: {
                        Text(SettingsWords.shared.account(sp: sp))
                    } footer: {
                        Text(SettingsWords.shared.deleteHelp(sp: sp))
                    }
                }
                Section {
                    LabeledContent(SettingsWords.shared.version(sp: sp), value: (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")
                                   + " (" + (Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "") + ")")
                    Link(SettingsWords.shared.privacyPolicy(sp: sp), destination: AppModel.privacyURL)
                    PoweredByLaMonitori(dark: false).frame(maxWidth: .infinity).padding(.vertical, 6)
                } header: {
                    Text(SettingsWords.shared.about(sp: sp))
                } footer: {
                    Text(model.map?.attribution ?? "Map data © OpenStreetMap contributors (ODbL)")
                }
            } }
            .brandList()
            .toolbar(.hidden, for: .navigationBar)
            // On the form, not on the badge's section: a section hands its modifiers to every row, and each row then
            // opened a share sheet of its own and closed the one before.
            .sheet(isPresented: Binding(get: { invitation != nil }, set: { if !$0 { invitation = nil } })) {
                if let invitation { ShareSheet(items: [invitation], what: "badge").presentationDetents([.medium, .large]) }
            }
            .alert(SettingsWords.shared.deleteTitle(sp: sp), isPresented: $confirmDelete) {
                Button(SettingsWords.shared.delete(sp: sp), role: .destructive) {
                    Analytics.tap("delete_account_confirm")
                    Task { await model.deleteAccount() }
                }
                Button(SettingsWords.shared.cancel(sp: sp), role: .cancel) { Analytics.tap("delete_account_cancel") }
            } message: {
                Text(SettingsWords.shared.deleteText(sp: sp))
            }
            .alert(SignOut.shared.failedTitle(sp: model.speech),
                   isPresented: Binding(get: { model.account.signOutProblem != nil },
                                        set: { if !$0 { model.account.signOutProblem = nil } }),
                   presenting: model.account.signOutProblem) { _ in
                Button("OK", role: .cancel) { Analytics.tap("sign_out_failed_ok") }
            } message: { status in
                Text(SignOut.shared.failedMessage(status: Int32(status), sp: model.speech))
            }
            .alert(AccountDeletion.shared.title(sp: model.speech),
                   isPresented: Binding(get: { model.account.deletionProblem != nil },
                                        set: { if !$0 { model.account.deletionProblem = nil } }),
                   presenting: model.account.deletionProblem) { problem in
                if AccountDeletion.shared.canRetry(r: problem) {
                    Button(AccountDeletion.shared.retry(sp: model.speech)) { Analytics.tap("delete_account_retry"); Task { await model.deleteAccount() } }
                    Button(model.speech.texts.cancel, role: .cancel) { Analytics.tap("delete_account_not_now") }
                } else {
                    Button("OK", role: .cancel) { Analytics.tap("delete_account_failed_ok") }
                }
            } message: { problem in
                Text(AccountDeletion.shared.message(r: problem, sp: model.speech))
            }
        }
    }
}

/// Shown after "Delete account" until Pistio is opened again.
struct AccountDeletedView: View {
    @Environment(AppModel.self) private var model

    var body: some View { trackedBody.tracked("AccountDeletedView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        VStack(spacing: 16) {
            Image(systemName: "checkmark.circle").font(.system(size: 56)).foregroundStyle(.secondary)
            Text(SettingsWords.shared.deletedTitle(sp: sp)).font(.title2.bold())
            Text(SettingsWords.shared.deletedText(sp: sp))
                .multilineTextAlignment(.center).foregroundStyle(.secondary)
            Link(SettingsWords.shared.emailSupport(sp: sp), destination: URL(string: "mailto:support@pistioapp.com?subject=Delete%20my%20Pistio%20data")!)
            Link(SettingsWords.shared.privacyPolicy(sp: sp), destination: AppModel.privacyURL)
        }
        .padding(32).frame(maxWidth: .infinity, maxHeight: .infinity).background(Color.brandPaper.ignoresSafeArea())
    }
}

private struct FounderCard: View {
    @Environment(AppModel.self) private var model
    @State private var item: FounderBadge?
    @State private var attempt = 0
    @State private var failed = false
    @State private var sharing = false
    @State private var shareError = false
    /// The message to send, for the share sheet of the screen this card is on.
    let onShare: (String) -> Void

    var body: some View {
        let sp = model.speech
        Section {
            if let b = item {
                let title = b.title + (b.badge.map { " #\($0)" } ?? "")
                Label(title, systemImage: "figure.skiing.downhill").font(.headline).foregroundStyle(Color.brandTeal)
                if let date = b.earnedOn {
                    Text(SettingsWords.shared.badgeEarned(on: date, sp: sp))
                } else {
                    LabeledContent(SettingsWords.shared.badgeDays(sp: sp), value: "\(b.days) / \(b.requiredDays)")
                    LabeledContent(SettingsWords.shared.badgeFriends(sp: sp), value: "\(b.activated) / \(b.requiredFriends)")
                    Text(SettingsWords.shared.badgeRule(sp: sp)).font(.footnote)
                    Text(SettingsWords.shared.badgeOffer(open: b.remaining > 0, sp: sp))
                }
                // Showing the badge off and inviting someone are two things: a button each.
                if b.badge != nil {
                    Button(SettingsWords.shared.shareBadge(sp: sp)) { Analytics.tap("share_badge"); sharing = true; Task { await share(b, badge: title) } }.disabled(sharing)
                }
                if b.badge != nil || b.remaining > 0 {
                    Button(SettingsWords.shared.inviteFriends(sp: sp)) { Analytics.tap("invite_friends"); sharing = true; Task { await share(b, badge: nil) } }.disabled(sharing)
                }
                if shareError { Text(texts.couldntCreateTheLinkTry) }
            } else if failed {
                Button(texts.retryLoadingBadges) { Analytics.tap("retry_loading_badges"); attempt += 1 }
            } else { ProgressView() }
        } header: {
            // On the title, the one view that is always there: on the section it ran once for every row.
            Text(SettingsWords.shared.badges(sp: sp)).task(id: attempt) { await load() }
        }
    }

    private func load() async {
        let start = Date()
        failed = false
        do { item = try await model.server.founderBadge() }
        catch { if Task.isCancelled { return }; failed = true }
        Diag.log("badges", "loaded", ["ok": !failed, "attempt": attempt, "earned": item?.badge != nil,
                                      "ms": Int(Date().timeIntervalSince(start) * 1000)])
    }

    private func share(_ b: FounderBadge, badge: String?) async {
        defer { sharing = false }
        let r = model.social.createInvite(meId: model.userId, meName: model.settings.displayName, group: nil, resortId: model.map?.id)
        shareError = false
        do {
            try await model.server.prepareBadgeShare(r.invite)
            let prefix = badge.map { "Pistio · \($0)" + (b.earnedOn.map { " · \($0)" } ?? "") + "\n" } ?? ""
            onShare(prefix + texts.skiWithMeOnPistioOpen + "\n" + r.link)
        } catch { shareError = true }
        Diag.log("badges", "share_sheet", ["ok": !shareError, "earned": b.badge != nil, "badge": badge != nil])
    }
}

/// Closed until asked for. Pistio's own voice once it's here; before that, where iOS keeps its better voices (no app may
/// open that page or download one).
private struct BetterVoiceRow: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var open = false

    var body: some View {
        let sp = model.speech
        let own = OwnVoice.shared.ready
        DisclosureGroup(isExpanded: $open) {
            VStack(alignment: .leading, spacing: 8) {
                let text = own ? SettingsWords.shared.ownVoiceAbout(sp: sp) : SettingsWords.shared.betterVoiceIphone(sp: sp)
                ForEach(text.components(separatedBy: "\n"), id: \.self) { line in
                    // "1. Open…": the number stands in front of the whole step.
                    if line.first?.isNumber == true, let dot = line.firstIndex(of: " ") {
                        HStack(alignment: .firstTextBaseline, spacing: 6) {
                            Text(line[..<dot]).monospacedDigit()
                            Text(line[line.index(after: dot)...])
                        }
                        .accessibilityElement(children: .combine)
                    } else {
                        Text(line)
                    }
                }
            }
            .font(.subheadline).foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
            Button { Analytics.tap("hear_voice"); model.navigator.playVoiceSample() } label: {
                // Not a Label: at the largest text its second line starts under the icon.
                HStack(spacing: 12) {
                    // At the large sizes the words need its room: an iPhone SE split "Posłuch-aj".
                    if !typeSize.isAccessibilitySize { Image(systemName: "speaker.wave.2.fill").accessibilityHidden(true) }
                    Text(SettingsWords.shared.hearVoice(sp: sp))
                }
                .frame(minHeight: 44)
            }
            if own {
                Link(destination: URL(string: SettingsWords.shared.VOICE_TERMS)!) {
                    HStack {
                        Text(SettingsWords.shared.ownVoiceTerms(sp: sp))
                        Spacer()
                        Image(systemName: "arrow.up.right").accessibilityHidden(true)
                    }
                    .frame(minHeight: 44)
                }
            }
        } label: {
            Text(own ? SettingsWords.shared.ownVoice(sp: sp) : SettingsWords.shared.betterVoice(sp: sp))
        }
    }
}
