import SwiftUI
import Shared

/// Blue / red / black: Fine, Rather not, Avoid. Used in onboarding and Settings.
struct RoutePrefsRows: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        @Bindable var settings = model.settings
        let p = settings.routePrefs
        row("Blue slopes", .blue, p.blue) { settings.routePrefs = p.doCopy(blue: $0, red: p.red, black: p.black) }
        row("Red slopes", .red, p.red) { settings.routePrefs = p.doCopy(blue: p.blue, red: $0, black: p.black) }
        row("Black slopes", .black, p.black) { settings.routePrefs = p.doCopy(blue: p.blue, red: p.red, black: $0) }
    }

    private func row(_ title: String, _ colour: Color, _ value: SlopeChoice, _ set: @escaping (SlopeChoice) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Label { Text(title).foregroundStyle(Color.brandNavy) } icon: { Circle().fill(colour).frame(width: 14, height: 14) }
            Picker(title, selection: Binding(get: { value }, set: set)) {
                ForEach(SlopeChoice.entries, id: \.self) { c in Text(model.speech.t(en: c.en, ro: c.ro)).tag(c) }
            }
            .pickerStyle(.segmented)
            .labelsHidden()
        }
        .padding(.vertical, 2)
    }
}

/// First run, after sign-in: "How do you ski?" so Pistio never sends a beginner down a black.
struct LevelView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let settings = model.settings
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text("How do you ski?").font(.title.bold()).foregroundStyle(Color.brandNavy)
                Text("Pistio picks routes you'll enjoy. You can change this any time in Settings.")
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
                        .foregroundStyle(Color.brandNavy)
                        .padding(16)
                        .background(settings.ability == a ? Color.brandBlue.opacity(0.12) : Color(uiColor: .secondarySystemBackground),
                                    in: RoundedRectangle(cornerRadius: 16))
                    }
                    .buttonStyle(.plain)
                }
                Text("Slopes on my routes").font(.headline).foregroundStyle(Color.brandNavy).padding(.top, 6)
                RoutePrefsRows()
                Button { settings.askedLevel = true } label: {
                    Text("Done").font(.headline).frame(maxWidth: .infinity, minHeight: 50)
                }
                .buttonStyle(.borderedProminent)
                .tint(Color.brandBlue)
                .padding(.top, 8)
                Button("Skip") { settings.askedLevel = true }
                    .frame(maxWidth: .infinity)
                    .foregroundStyle(Color(uiColor: .secondaryLabel))
            }
            .padding(24)
        }
        .background(Color(uiColor: .systemBackground))
    }

    private func blurb(_ a: AppSettings.Ability) -> String {
        switch a {
        case .beginner: return "Blue slopes. No blacks, reds only if there's no other way."
        case .intermediate: return "Blues and reds. Blacks only when they save a lot of time."
        case .advanced: return "Any colour. The quickest way."
        }
    }
}
