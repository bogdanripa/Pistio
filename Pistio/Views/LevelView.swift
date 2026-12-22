import SwiftUI
import Shared

/// Blue / red / black: Fine, Rather not, Avoid. Used in onboarding and Settings.
struct RoutePrefsRows: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        @Bindable var settings = model.settings
        let p = settings.routePrefs
        row(SettingsWords.shared.blue(sp: model.speech), .blue, p.blue) { settings.routePrefs = p.doCopy(blue: $0, red: p.red, black: p.black) }
        row(SettingsWords.shared.red(sp: model.speech), .red, p.red) { settings.routePrefs = p.doCopy(blue: p.blue, red: $0, black: p.black) }
        row(SettingsWords.shared.black(sp: model.speech), .black, p.black) { settings.routePrefs = p.doCopy(blue: p.blue, red: p.red, black: $0) }
    }

    private func row(_ title: String, _ colour: Color, _ value: SlopeChoice, _ set: @escaping (SlopeChoice) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Label { Text(title).foregroundStyle(Color.brandInk) } icon: { Circle().fill(colour).frame(width: 14, height: 14) }
            Picker(title, selection: Binding(get: { value }, set: set)) {
                ForEach(SlopeChoice.entries, id: \.self) { c in Text(model.speech.t(en: c.en, ro: c.ro)).tag(c) }
            }
            .pickerStyle(.segmented)
            .labelsHidden()
        }
        .padding(.vertical, 2)
    }
}

/// First run, after sign-in: "How do you ski?", so Pistio never sends a beginner down a black.
struct LevelView: View {
    @Environment(AppModel.self) private var model
    @State private var name = ""

    var body: some View { trackedBody.tracked("LevelView") }

    @ViewBuilder private var trackedBody: some View {
        let settings = model.settings
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text(tr("How do you ski?", "Cum schiezi?")).font(.title.bold()).foregroundStyle(Color.brandInk)
                Text(tr("Pistio picks routes you'll enjoy. You can change this any time in Settings.", "Pistio îți alege trasee pe gustul tău. Schimbi oricând din Setări."))
                    .foregroundStyle(Color(uiColor: .secondaryLabel))
                ForEach(AppSettings.Ability.allCases) { a in
                    Button { settings.setLevel(a) } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(a.label).font(.headline)
                                Text(blurb(a)).font(.subheadline).foregroundStyle(Color(uiColor: .secondaryLabel))
                            }
                            Spacer()
                            if settings.ability == a { Image(systemName: "checkmark.circle.fill").font(.title2) }
                        }
                        .foregroundStyle(Color.brandInk)
                        .padding(16)
                        .background(settings.ability == a ? Color.brandBlue.opacity(0.12) : Color(uiColor: .secondarySystemBackground),
                                    in: RoundedRectangle(cornerRadius: 16))
                    }
                    .buttonStyle(.plain)
                }
                NameField(name: $name).padding(.top, 6)
                Text(tr("Slopes on my routes", "Pârtii pe traseele mele")).font(.headline).foregroundStyle(Color.brandInk).padding(.top, 6)
                RoutePrefsRows()
                Button { model.confirmName(name); settings.askedLevel = true } label: {
                    Text(tr("Done", "Gata")).font(.headline).frame(maxWidth: .infinity, minHeight: 50)
                }
                .buttonStyle(.borderedProminent)
                .tint(Color.brandBlue)
                .padding(.top, 8)
                Button(tr("Skip", "Sari peste")) { model.confirmName(name); settings.askedLevel = true }
                    .frame(maxWidth: .infinity)
                    .foregroundStyle(Color(uiColor: .secondaryLabel))
            }
            .padding(24)
        }
        .background(Color(uiColor: .systemBackground))
    }

    private func blurb(_ a: AppSettings.Ability) -> String {
        switch a {
        case .beginner: return tr("Blue slopes. No blacks, reds only if there's no other way.", "Pârtii albastre. Fără negre, iar roșii doar dacă nu e altă cale.")
        case .intermediate: return tr("Blues and reds. Blacks only when they save a lot of time.", "Albastre și roșii. Negre doar când scapi mult mai repede.")
        case .advanced: return tr("Any colour. The quickest way.", "Orice culoare. Drumul cel mai rapid.")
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
            Text(sp.t(en: "Your name", ro: "Numele tău")).font(.headline).foregroundStyle(Color.brandInk)
            TextField(sp.t(en: "First name", ro: "Prenume"), text: $name)
                .textContentType(.name).textInputAutocapitalization(.words).autocorrectionDisabled()
                .padding(14).background(Color(uiColor: .secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14))
            Text(problemText(sp) ?? sp.t(en: "Friends see this name.", ro: "Prietenii văd acest nume."))
                .font(.footnote).foregroundStyle(problemText(sp) == nil ? Color(uiColor: .secondaryLabel) : Color.brandSignal)
        }
        .onAppear { if name.isEmpty { name = model.suggestedName } }
    }

    private func problemText(_ sp: Speech) -> String? {
        guard !name.isEmpty else { return nil }
        switch DisplayName.shared.problem(raw: name) {
        case .tooShort: return sp.t(en: "At least 2 letters.", ro: "Cel puțin 2 litere.")
        case .notAName: return sp.t(en: "Just your name, please (no email or link).", ro: "Doar numele, te rog (fără email sau link).")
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
            Text(sp.t(en: "Is this your name?", ro: "Acesta e numele tău?")).font(.title.bold()).foregroundStyle(Color.brandInk)
            NameField(name: $name)
            Button { model.confirmName(name) } label: {
                Text(sp.t(en: "Done", ro: "Gata")).font(.headline).frame(maxWidth: .infinity, minHeight: 50)
            }
            .buttonStyle(.borderedProminent).tint(Color.brandBlue)
            .disabled(DisplayName.shared.problem(raw: name) != nil)
            Spacer()
        }
        .padding(24)
        .onAppear { if name.isEmpty { name = model.settings.displayName == "Me" ? model.suggestedName : model.settings.displayName } }
    }
}
