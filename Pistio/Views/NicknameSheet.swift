import SwiftUI
import Shared

/// What you (or your group) call this lift or slope: add a name, change one or remove it. Opened from its card only.
struct NicknameSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let way: MapWay
    @State private var phrase = ""
    @State private var groupId: String?
    @State private var chosen = false
    /// The name being changed; nil: a new one.
    @State private var editing: Alias?

    var body: some View { trackedBody.tracked("NicknameSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let groups = model.social.activeGroups
        NavigationStack {
            Form { BrandRows {
                // The question is a heading, not the bar's title: there a slope's name never fits.
                Section {
                    TextField(sp.texts.n1TheYellowBubble, text: $phrase, prompt: Text(sp.texts.n1TheYellowBubble).foregroundStyle(Color.brandHint)).accessibilityIdentifier("nickname")
                    Picker(sp.texts.whoUsesThisName, selection: $groupId) {
                        Text(sp.texts.justMeTitle).tag(String?.none)
                        ForEach(groups, id: \.id) { g in Text(g.name).tag(Optional(g.id)) }
                    }
                } header: {
                    Text(sp.texts.whatDoYouCall(shortName: sp.shortName(way: way)))
                        .font(.body(17, .heavy)).foregroundStyle(CardColor.ink).textCase(nil).fitLines(nil)
                }
                let existing = sp.aliases?.forWay(wayId: way.id) ?? []
                if !existing.isEmpty {
                    Section(sp.texts.alreadyCalled) {
                        ForEach(existing, id: \.id) { a in row(a, sp) }
                    }
                }
                Section {} footer: { Text(sp.texts.sayTakeMeToN1And) }
            } }
            .brandList()
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                if !chosen { groupId = groups.max { $0.createdAt < $1.createdAt }?.id; chosen = true }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(sp.texts.cancel) { Analytics.tap("nickname_cancel"); dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(sp.texts.save) { Analytics.tap("nickname_save"); save(); dismiss() }
                        .disabled(phrase.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationBackground(Color.brandPage)
    }

    /// A name it already has. Mine: a tap puts it in the field above to change it, the x removes it.
    private func row(_ a: Alias, _ sp: Speech) -> some View {
        let mine = a.ownerId == model.userId
        return HStack(spacing: 8) {
            Button {
                Analytics.tap("nickname_edit")
                editing = a
                phrase = a.phrase
                groupId = a.groupId
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text("“\(a.phrase)”").font(.body(16, .bold)).foregroundStyle(editing?.id == a.id ? Color.brandLink : CardColor.ink)
                    Text(whose(a, sp)).font(.caption).foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(Rectangle())
            }
            .buttonStyle(.plain).disabled(!mine)
            if mine {
                Button {
                    Analytics.tap("nickname_remove")
                    model.social.removeAlias(a.id)
                    if editing?.id == a.id { editing = nil; phrase = "" }
                } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                        .frame(width: 48, height: 48).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(sp.texts.remove)
                .accessibilityIdentifier("removeNickname")
            }
        }
    }

    private func whose(_ a: Alias, _ sp: Speech) -> String {
        let who = a.scope == .personal ? sp.texts.justMe
            : model.social.graph.groups.first { $0.id == a.groupId }?.name ?? sp.texts.group
        return [who, a.ownerId == model.userId ? nil : a.ownerName].compactMap { $0 }.joined(separator: " · ")
    }

    private func save() {
        guard let map = model.map else { return }
        if let editing { model.social.removeAlias(editing.id) }
        model.social.addAlias(resortId: map.id, wayId: way.id, phrase: phrase,
                              scope: groupId == nil ? .personal : .group, groupId: groupId,
                              meId: model.userId, meName: model.settings.displayName)
    }
}
