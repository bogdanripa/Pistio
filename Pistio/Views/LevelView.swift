import SwiftUI
import Shared

/// Green / blue / red / black: Fine, Rather not, Avoid. Used in onboarding and Settings.
struct RoutePrefsRows: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        @Bindable var settings = model.settings
        let p = settings.routePrefs
        row(SettingsWords.shared.green(sp: model.speech), Color(red: 0.18, green: 0.49, blue: 0.2), p.green) { settings.routePrefs = p.doCopy(green: $0, blue: p.blue, red: p.red, black: p.black) }
        row(SettingsWords.shared.blue(sp: model.speech), .blue, p.blue) { settings.routePrefs = p.doCopy(green: p.green, blue: $0, red: p.red, black: p.black) }
        row(SettingsWords.shared.red(sp: model.speech), .red, p.red) { settings.routePrefs = p.doCopy(green: p.green, blue: p.blue, red: $0, black: p.black) }
        row(SettingsWords.shared.black(sp: model.speech), .black, p.black) { settings.routePrefs = p.doCopy(green: p.green, blue: p.blue, red: p.red, black: $0) }
    }

    private func row(_ title: String, _ colour: Color, _ value: SlopeChoice, _ set: @escaping (SlopeChoice) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            // Not a Label: at the largest text its second line goes under the dot.
            HStack(spacing: 12) {
                Circle().fill(colour).overlay(Circle().strokeBorder(Color.badgeEdge, lineWidth: 1)).frame(width: 14, height: 14)
                Text(title).foregroundStyle(Color.brandInk).fixedSize(horizontal: false, vertical: true)
            }
            Picker(title, selection: Binding(get: { value }, set: set)) {
                ForEach(SlopeChoice.entries, id: \.self) { c in Text(c.label(s: model.speech)).tag(c) }
            }
            .pickerStyle(.segmented)
            .controlSize(.large) // gloves
            .labelsHidden()
        }
        .padding(.vertical, 2)
    }
}

/// Skis or snowboard, as two big tiles: side by side, one under the other at large text.
struct SportTiles: View {
    @Environment(\.dynamicTypeSize) private var size
    let chosen: Sport?
    var tall = false
    let pick: (Sport) -> Void

    var body: some View {
        let layout = size.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 12)) : AnyLayout(HStackLayout(spacing: 12))
        layout { ForEach(Sport.entries, id: \.self) { tile($0) } }
    }

    private func tile(_ s: Sport) -> some View {
        // usage: logged by the caller
        Button { pick(s) } label: {
            HStack(spacing: 8) {
                Image(systemName: s == .ski ? "figure.skiing.downhill" : "figure.snowboarding").font(.title2).accessibilityHidden(true)
                Text(s.label(texts: texts)).font(.headline).lineLimit(1).minimumScaleFactor(0.6)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility3)
                if chosen == s { Image(systemName: "checkmark.circle.fill").font(.title3).accessibilityHidden(true) }
            }
            .foregroundStyle(Color.brandInk)
            .padding(12)
            .frame(maxWidth: .infinity, minHeight: tall ? 96 : 64)
            .background(chosen == s ? Color.brandPick : Color.brandTile, in: RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(TilePress())
        .accessibilityAddTraits(chosen == s ? .isSelected : [])
        .accessibilityIdentifier(s == .ski ? "sportSki" : "sportSnowboard")
    }
}

/// Once, for whoever had Pistio before the question: one tap and it's gone.
struct SportView: View {
    @Environment(AppModel.self) private var model

    var body: some View { trackedBody.tracked("SportView") }

    @ViewBuilder private var trackedBody: some View {
        let settings = model.settings
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text(texts.sportQuestion).font(.title.bold()).foregroundStyle(Color.brandInk)
                Text(texts.sportWhy).foregroundStyle(Color(uiColor: .secondaryLabel))
                SportTiles(chosen: nil, tall: true) { Analytics.tap("sport", ["sport": $0.name.lowercased()]); settings.setSport($0); settings.askedSport = true }
                Button { Analytics.tap("sport_skip"); settings.askedSport = true } label: {
                    Text(texts.skip).frame(maxWidth: .infinity, minHeight: 48).contentShape(Rectangle())
                }
                .foregroundStyle(Color(uiColor: .secondaryLabel))
            }
            .padding(24)
        }
        .background(Color.brandPaper.ignoresSafeArea())
    }
}

/// First run, after sign-in: "How do you ski?", so Pistio never sends a beginner down a black.
struct LevelView: View {
    @Environment(AppModel.self) private var model
    @State private var name = ""
    /// "Where do you live?", filled in when something says; kept only with Done.
    @State private var country: String?
    @State private var choosing = false
    /// Green, blue, red, black one by one: the level sets them, few people change them here.
    @State private var colours = false

    var body: some View { trackedBody.tracked("LevelView") }

    @ViewBuilder private var trackedBody: some View {
        let settings = model.settings
        ScrollViewReader { page in ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text(texts.howDoYouSki).font(.title.bold()).foregroundStyle(Color.brandInk)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility2) // bigger, these two fill an iPhone SE and no level is in sight
                Text(texts.pistioPicksRoutesYoullEnjoy)
                    .foregroundStyle(Color(uiColor: .secondaryLabel))
                    .dynamicTypeSize(...DynamicTypeSize.accessibility2)
                SportTiles(chosen: settings.sport) { Analytics.tap("sport", ["sport": $0.name.lowercased()]); settings.setSport($0) }
                ForEach(AppSettings.Ability.allCases) { a in
                    Button { Analytics.tap("level", ["level": a.rawValue]); settings.setLevel(a) } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(a.label).font(.headline)
                                    .dynamicTypeSize(...DynamicTypeSize.accessibility3) // bigger, an iPhone SE splits "Interme-diate"
                                Text(blurb(a)).font(.subheadline).foregroundStyle(Color(uiColor: .secondaryLabel))
                            }
                            Spacer()
                            if settings.ability == a { Image(systemName: "checkmark.circle.fill").font(.title2) }
                        }
                        .foregroundStyle(Color.brandInk)
                        .padding(16)
                        .background(settings.ability == a ? Color.brandPick : Color.brandTile,
                                    in: RoundedRectangle(cornerRadius: 16))
                    }
                    .buttonStyle(.plain)
                }
                NameField(name: $name).padding(.top, 6).id("name")
                VStack(alignment: .leading, spacing: 6) {
                    Text(texts.whereDoYouLive).font(.headline).foregroundStyle(Color.brandInk)
                    Button { Analytics.tap("where_do_you_live"); choosing = true } label: {
                        HStack {
                            Text(country.map { model.events.countryName($0) } ?? texts.chooseCountry).foregroundStyle(Color.brandInk)
                                .multilineTextAlignment(.leading).fitLines(nil)
                            Spacer()
                            Image(systemName: "chevron.right").font(.body(14, .bold)).foregroundStyle(.secondary).accessibilityHidden(true)
                        }
                        .padding(14).frame(minHeight: 50)
                        .background(Color.brandTile, in: RoundedRectangle(cornerRadius: 14))
                    }
                    .buttonStyle(TilePress())
                    .accessibilityIdentifier("whereDoYouLive")
                    Text(texts.doYouLiveInWhy).font(.footnote).foregroundStyle(Color(uiColor: .secondaryLabel))
                }
                .padding(.top, 6)
                Button { Analytics.tap("slope_colours", ["open": !colours]); withAnimation(.easeOut(duration: 0.2)) { colours.toggle() } } label: {
                    HStack {
                        Text(texts.slopesOnMyRoutesTitle).font(.headline).foregroundStyle(Color.brandInk)
                            .multilineTextAlignment(.leading).fitLines(nil)
                        Spacer()
                        Image(systemName: colours ? "chevron.up" : "chevron.down").font(.body(14, .bold)).foregroundStyle(.secondary).accessibilityHidden(true)
                    }
                    .frame(minHeight: 48).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityHint(texts.showMoreOrLess)
                .accessibilityIdentifier("slopeColours")
                if colours { RoutePrefsRows() }
                Button(texts.skip) { Analytics.tap("onboarding_skip"); model.confirmName(name); settings.askedSport = true; settings.askedLevel = true }
                    .frame(maxWidth: .infinity)
                    .foregroundStyle(Color(uiColor: .secondaryLabel))
                    .disabled(model.checkingName)
            }
            .padding(24)
        }
        // Always in sight: at the end of the page, people picked a level over and over and never found the way on.
        .safeAreaInset(edge: .bottom, spacing: 0) { doneBar(page) } }
        .background(Color.brandPaper)
        .sheet(isPresented: $choosing) { CountryPicker(chosen: country, canClear: false) { country = $0 } }
        .task { let likely = await model.events.likelyHome(); if country == nil { country = model.events.book.home ?? likely } }
    }

    private func doneBar(_ page: ScrollViewProxy) -> some View {
        Button {
            Analytics.tap("onboarding_done", ["country": country != nil, "sport": model.settings.sport?.name.lowercased() ?? "none"])
            // Something typed that isn't a name (an email, one letter): the field says why, and may be off the screen.
            if !name.isEmpty, DisplayName.shared.problem(raw: name) != nil { withAnimation { page.scrollTo("name", anchor: .center) }; return }
            model.confirmName(name)
            if let country { model.events.live(in: country, from: "onboarding") }
            model.settings.askedSport = true
            model.settings.askedLevel = true
        } label: {
            Text(texts.done).font(.headline).dynamicTypeSize(...DynamicTypeSize.accessibility3).frame(maxWidth: .infinity, minHeight: 50)
        }
        .buttonStyle(.borderedProminent)
        .tint(Color.brandBlue)
        .disabled(model.checkingName)
        .accessibilityIdentifier("onboardingDone")
        .padding(.horizontal, 24).padding(.vertical, 12)
        .background(alignment: .top) { Color.brandPaper.ignoresSafeArea().overlay(alignment: .top) { Divider() } }
    }

    private func blurb(_ a: AppSettings.Ability) -> String {
        switch a {
        case .beginner: return texts.blueSlopesNoBlacksReds
        case .intermediate: return texts.bluesAndRedsBlacksOnly
        case .advanced: return texts.anyColourTheQuickestWay
        }
    }
}

/// "Your name": what friends see, prefilled from sign-in ("Bogdan R."), cleaned on the way out.
struct NameField: View {
    @Environment(AppModel.self) private var model
    @Binding var name: String

    var body: some View {
        let sp = model.speech
        VStack(alignment: .leading, spacing: 6) {
            Text(sp.texts.yourName).font(.headline).foregroundStyle(Color.brandInk)
            TextField(sp.texts.firstName, text: $name, prompt: Text(sp.texts.firstName).foregroundStyle(Color.brandHint))
                .textContentType(.name).textInputAutocapitalization(.words).autocorrectionDisabled()
                .padding(14).background(Color.brandTile, in: RoundedRectangle(cornerRadius: 14))
            Text(problemText(sp) ?? sp.texts.friendsSeeThisNameSentence)
                .font(.footnote).foregroundStyle(problemText(sp) == nil ? Color(uiColor: .secondaryLabel) : Color.brandSignal)
        }
        .onAppear { if name.isEmpty { name = model.serverName ?? model.suggestedName } }
        // The name the account already has arrived after this screen opened.
        .onChange(of: model.serverName) { _, known in
            if let known, name.isEmpty || name == model.suggestedName { name = known }
        }
    }

    private func problemText(_ sp: Speech) -> String? {
        guard !name.isEmpty else { return nil }
        switch DisplayName.shared.problem(raw: name) {
        case .tooShort: return sp.texts.atLeast2LettersSentence
        case .notAName: return sp.texts.justYourNamePleaseNo
        default: return nil
        }
    }
}

/// Once, for people who signed up before the name step existed.
struct NameConfirmView: View {
    @Environment(AppModel.self) private var model
    @State private var name = ""

    var body: some View { trackedBody.tracked("NameConfirmView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        VStack(alignment: .leading, spacing: 18) {
            Text(sp.texts.itIsThisYourName).font(.title.bold()).foregroundStyle(Color.brandInk)
            NameField(name: $name)
            Button { Analytics.tap("confirm_name_done"); model.confirmName(name) } label: {
                Text(sp.texts.done).font(.headline).frame(maxWidth: .infinity, minHeight: 50)
            }
            .buttonStyle(.borderedProminent).tint(Color.brandBlue)
            .disabled(DisplayName.shared.problem(raw: name) != nil || model.checkingName)
            Spacer()
        }
        .padding(24)
        .background(Color.brandPaper.ignoresSafeArea())
        .onAppear { if name.isEmpty { name = model.settings.displayName == "Me" ? model.suggestedName : model.settings.displayName } }
    }
}
