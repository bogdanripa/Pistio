import SwiftUI
import WebKit
import Shared

// Conditions at a ski area (the Ski tab's line and panel, the resort page) and Explore (any ski area, offline).
// Data: ConditionsStore, asked only when a panel or page opens (or the app comes to the front at a ski area).

/// "−6°C at 2,000 m · 12 cm new · 4 cams ›" under the resort name on the Ski tab. Tap: the Conditions panel.
struct ConditionsLine: View {
    @Environment(AppModel.self) private var model
    let info: ResortInfo
    var onTap: () -> Void

    var body: some View {
        let sp = model.speech
        let q = model.conditionsQuery(info)
        let c = model.weather.cached(q)
        Button(action: { Analytics.tap("conditions_expand", ["area": info.id]); onTap() }) {
            HStack(spacing: 5) {
                // No weather yet (offline, signed out): a thermometer, because a lone cloud reads as "cloudy".
                Image(systemName: c?.main?.code == nil ? "thermometer.medium" : WeatherIcon.name(c?.main?.code.map { Int(truncating: $0) }))
                    .weatherStyle(c?.main?.code.map { Int(truncating: $0) })
                if let t = ConditionsWords.shared.brief(c: c) { Text(t).lineLimit(1).fixedSize() }
            }
            .font(.body(16, .bold)).foregroundStyle(Color.brandInk)
            .padding(.horizontal, 10)
            .frame(minWidth: 48, minHeight: 48)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        // The whole line is said; the panel shows it.
        .accessibilityLabel(c.flatMap { ConditionsWords.shared.line(c: $0, s: sp) } ?? sp.texts.weatherAndWebcams)
        .accessibilityHint(sp.texts.opensTheConditions)
        .accessibilityIdentifier("conditionsLine")
        // Once per area opened (cached 20 minutes); never polled. By key, not area: it changes when the map opens.
        .task(id: q.key) { await model.weather.load(q) }
    }
}

enum WeatherIcon {
    static func name(_ code: Int?) -> String {
        switch ConditionsWords.shared.symbol(code: code.map { KotlinInt(value: Int32($0)) }) {
        case "sun": return "sun.max.fill"
        case "partly": return "cloud.sun.fill"
        case "fog": return "cloud.fog.fill"
        case "rain": return "cloud.rain.fill"
        case "snow": return "cloud.snow.fill"
        case "storm": return "cloud.bolt.fill"
        default: return "cloud.fill"
        }
    }
}

extension Image {
    /// Weather symbols: full colour on the dark tile; on light backgrounds grey clouds with a coloured sun, rain or snow,
    /// because multicolour draws the clouds white and they vanish (same colours as Android's iconTint).
    @ViewBuilder func weatherStyle(_ code: Int?, onDark: Bool = false) -> some View {
        if onDark {
            symbolRenderingMode(.multicolor)
        } else {
            let cloud = Color(red: 0x7A / 255, green: 0x86 / 255, blue: 0x99 / 255)
            let sun = Color(red: 1, green: 0xB3 / 255, blue: 0)
            switch ConditionsWords.shared.symbol(code: code.map { KotlinInt(value: Int32($0)) }) {
            case "sun": symbolRenderingMode(.monochrome).foregroundStyle(sun)
            case "partly", "storm": symbolRenderingMode(.palette).foregroundStyle(cloud, sun)
            case "rain", "snow": symbolRenderingMode(.palette).foregroundStyle(cloud, Color.brandLink)
            default: symbolRenderingMode(.monochrome).foregroundStyle(cloud)
            }
        }
    }
}

/// The Conditions line tapped: tiles, what skiers say, 5 days, webcams, and the way to the full resort page.
struct ConditionsPanel: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let info: ResortInfo

    var body: some View { trackedBody.tracked("ConditionsPanel") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let q = model.conditionsQuery(info)
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if let c = model.weather.cached(q) {
                        WeatherTiles(c: c)
                        ReportsBlock(c: c, info: info)
                        // The height the line above the map shows too, so it isn't mistaken for the top's.
                        if !c.forecast.isEmpty {
                            VStack(alignment: .leading, spacing: 8) {
                                Text(ConditionsWords.shared.forecastTitle(c: c, days: Int32(min(5, c.forecast.count)), s: sp))
                                    .font(.body(12, .heavy)).tracking(1.2).foregroundStyle(.secondary)
                                ForecastStrip(c: c, days: 5)
                            }
                        }
                        WebcamCarousel(c: c, info: info)
                    } else {
                        ConditionsPlaceholder(loading: model.weather.loading.contains(q.key))
                    }
                    Button {
                        Analytics.tap("all_conditions")
                        dismiss()
                        Task { try? await Task.sleep(for: .milliseconds(350)); model.resortPage = info }
                    } label: {
                        HStack {
                            Text(sp.texts.allConditionsForecastAndWebcams).font(.body(15, .bold))
                            Spacer()
                            Image(systemName: "chevron.right")
                        }
                        .padding(14).background(Color.brandPick, in: RoundedRectangle(cornerRadius: 14))
                    }
                    .foregroundStyle(Color.brandLink)
                }
                .padding()
            }
            .navigationTitle(info.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { Button(sp.texts.done) { Analytics.tap("done"); dismiss() } }
            .refreshable { Analytics.tap("pull_to_refresh"); await model.weather.load(q, force: true) }
        }
        .task(id: q.key) { await model.weather.load(q) }
    }
}

struct ConditionsPlaceholder: View {
    @Environment(AppModel.self) private var model
    let loading: Bool
    var body: some View {
        let sp = model.speech
        HStack(spacing: 10) {
            if loading { ProgressView() } else { Image(systemName: "wifi.slash").foregroundStyle(.secondary) }
            Text(loading ? sp.texts.gettingTheConditions
                 : model.server.hasSession ? sp.texts.noConditionsYetTheyLoad
                 : sp.texts.signInToSeeConditions)
                .font(.body(14)).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16).background(Color.brandTile, in: RoundedRectangle(cornerRadius: 16))
    }
}

/// TOP · 1,980 m −6° Sunny · wind 25 km/h | BASE · 1,400 m −1° Fog.
struct WeatherTiles: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var type
    let c: ResortConditions

    var body: some View {
        // Large text: one above the other, so "wind 12 km/h" keeps its words whole.
        let layout = type.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 10)) : AnyLayout(HStackLayout(spacing: 10))
        layout {
            if let t = c.top { tile(ConditionsWords.shared.topTitle(w: t, s: model.speech), t, dark: true) }
            if let b = c.base { tile(ConditionsWords.shared.baseTitle(w: b, s: model.speech), b, dark: false) }
        }
    }

    private func tile(_ title: String, _ w: WeatherNow, dark: Bool) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.body(11, .bold)).tracking(1).foregroundStyle(dark ? Color.brandTeal : Color.brandLink)
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(ConditionsWords.shared.temp(c: w.tempC)).font(.display(34))
                Image(systemName: WeatherIcon.name(w.code.map { Int(truncating: $0) })).weatherStyle(w.code.map { Int(truncating: $0) }, onDark: dark).font(.title3)
            }
            Text(ConditionsWords.shared.tileDetail(w: w, s: model.speech)).font(.body(13)).fitLines(type.isAccessibilitySize ? 4 : 2, scale: 0.7)
                .foregroundStyle(dark ? .white.opacity(0.8) : .secondary)
        }
        .foregroundStyle(dark ? .white : Color.brandInk)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(dark ? AnyShapeStyle(Brand.hero) : AnyShapeStyle(Color.brandTile), in: RoundedRectangle(cornerRadius: 16))
    }
}

/// Today's skiing hours next to yesterday's: what the 7 AM briefing opens. "WARMER AND SUNNIER", then line by line.
struct DayCompareCard: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var type
    let c: DayCompare

    var body: some View {
        let sp = model.speech, words = BriefingWords.shared
        // Large text: the difference goes under today's value, which then keeps its full size.
        let value = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 8))
        VStack(alignment: .leading, spacing: 10) {
            Text(words.title(c: c, s: sp)).font(.body(11, .bold)).tracking(1).foregroundStyle(Color.brandTeal).fitLines(2, scale: 0.7)
            if let h = words.headline(c: c, s: sp) {
                Text(h.uppercased()).font(.display(28)).fitLines(3, scale: 0.6)
            }
            HStack(alignment: .top, spacing: 12) {
                column(words.todayTitle(s: sp)).font(.body(13, .bold))
                if c.yesterday != nil { column(words.yesterdayTitle(s: sp)).font(.body(13)).foregroundStyle(.white.opacity(0.8)) }
            }
            ForEach(words.rows(c: c, s: sp), id: \.key) { r in
                Rectangle().fill(.white.opacity(0.14)).frame(height: 1)
                VStack(alignment: .leading, spacing: 2) {
                    Text(r.label).font(.body(13)).foregroundStyle(.white.opacity(0.8))
                    HStack(spacing: 12) {
                        value {
                            Text(r.today).font(.body(20, .bold)).fitLines(2, scale: 0.5)
                            if let d = r.change {
                                Text(d).font(.body(12, .bold)).foregroundStyle(Color.brandNavy).fitLines(1, scale: 0.5)
                                    .padding(.horizontal, 8).padding(.vertical, 2)
                                    .background(r.up ? Color.brandTeal : Color.brandIce, in: Capsule())
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        if c.yesterday != nil {
                            column(r.yesterday ?? "–").font(.body(17)).foregroundStyle(.white.opacity(0.8))
                        }
                    }
                }
                // One stop for VoiceOver: "Temperature, −3°C, +4°, −7°C".
                .accessibilityElement(children: .combine)
            }
            Text(words.note(c: c, s: sp)).font(.body(12)).foregroundStyle(.white.opacity(0.8)).fixedSize(horizontal: false, vertical: true)
        }
        .foregroundStyle(.white)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16).background(Brand.hero, in: RoundedRectangle(cornerRadius: 20))
        .accessibilityIdentifier("dayCompare")
    }

    private func column(_ s: String) -> some View { Text(s).fitLines(3, scale: 0.5).frame(maxWidth: .infinity, alignment: .leading) }
}

/// "Skiers say: sunny, icy." · "3 reports, last 12 min ago" · How is it?
struct ReportsBlock: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var type
    let c: ResortConditions
    let info: ResortInfo
    @State private var asking = false

    var body: some View {
        let sp = model.speech
        let large = type.isAccessibilitySize
        // Large text: the button goes under the words, which then get the full width.
        let layout = large ? AnyLayout(VStackLayout(alignment: .leading, spacing: 12)) : AnyLayout(HStackLayout(spacing: 12))
        layout {
            VStack(alignment: .leading, spacing: 2) {
                Text(ConditionsWords.shared.reportsLine(r: c.reports, now: Date().epoch, s: sp) ?? sp.texts.whatsItLikeUpThere)
                    .font(.body(15, .semibold)).foregroundStyle(Color.brandInk)
                Text(ConditionsWords.shared.reportsDetail(r: c.reports, now: Date().epoch, s: sp)).font(.body(12)).foregroundStyle(.secondary)
            }
            if !large { Spacer(minLength: 0) }
            Button(sp.texts.howIsIt) { Analytics.tap("how_is_it"); asking = true }
                .font(.body(14, .bold)).buttonStyle(.borderedProminent).tint(Color.brandBlue)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14).background(Color.brandTile, in: RoundedRectangle(cornerRadius: 16))
        .sheet(isPresented: $asking) { HowIsItSheet().presentationDetents([.medium]) }
    }
}

/// "How is it?": one tap. The server takes it only from someone recording at a ski area.
struct HowIsItSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var message: String?
    @State private var sent = false

    var body: some View { trackedBody.tracked("HowIsItSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        NavigationStack {
            VStack(alignment: .leading, spacing: 14) {
                Text(sp.texts.tellOtherSkiersWhatIts)
                    .font(.body(14)).foregroundStyle(.secondary)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: 8)], spacing: 8) {
                    ForEach(ReportKind.entries, id: \.wire) { k in
                        Button { Analytics.tap("how_is_it_send", ["kind": k.name]); send(k) } label: {
                            Text(k.label(lang: sp.lang).capitalized).font(.body(14, .semibold)).frame(maxWidth: .infinity, minHeight: 44)
                        }
                        .buttonStyle(.bordered).disabled(sent)
                    }
                }
                if let message { Text(message).font(.body(14, .semibold)).foregroundStyle(Color.brandInk) }
                Spacer()
            }
            .padding()
            .navigationTitle(sp.texts.howIsIt)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { Button(sp.texts.close) { Analytics.tap("close"); dismiss() } }
        }
    }

    private func send(_ k: ReportKind) {
        let sp = model.speech
        guard model.reportHowItIs(k) else { message = sp.texts.reportsComeFromSkiersOn; return }
        sent = true
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        message = Connectivity.shared.online ? sp.texts.thanks : sp.texts.savedOfflineWellSendIt
        Task {
            try? await Task.sleep(for: .seconds(1.2))
            dismiss()
        }
    }
}

/// The forecast at the top: a strip of [days] (the panel) …
struct ForecastStrip: View {
    @Environment(AppModel.self) private var model
    let c: ResortConditions
    let days: Int

    var body: some View {
        let sp = model.speech
        let list = Array(c.forecast.prefix(days))
        if !list.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 6) {
                    ForEach(Array(list.enumerated()), id: \.offset) { i, d in
                        VStack(spacing: 4) {
                            Text(ConditionsWords.shared.dayLabel(day: d.day, index: Int32(i), s: sp)).font(.body(12, .bold)).foregroundStyle(.secondary).fitLines(1, scale: 0.4)
                            Image(systemName: WeatherIcon.name(d.code.map { Int(truncating: $0) })).weatherStyle(d.code.map { Int(truncating: $0) })
                            Text(ConditionsWords.shared.temp(c: d.hiC)).font(.body(14, .bold)).fitLines(1, scale: 0.4)
                            Text(ConditionsWords.shared.temp(c: d.loC)).font(.body(12)).foregroundStyle(.secondary).fitLines(1, scale: 0.4)
                            Text(ConditionsWords.shared.daySnow(d: d)).font(.body(11, .bold)).foregroundStyle(Color.brandLink).fitLines(1, scale: 0.4)
                            SunHours(d: d, size: 11)
                        }
                        // Large text: every line shrinks to the tile rather than breaking, and all tiles are as tall as the tallest.
                        .padding(.horizontal, 2).padding(.vertical, 8)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                        .background(Color.brandTile, in: RoundedRectangle(cornerRadius: 12))
                    }
                }
                .fixedSize(horizontal: false, vertical: true)
                SunNote(c: c)
            }
        }
    }
}

/// A small sun and the day's hours of it: "5 h".
private struct SunHours: View {
    @Environment(AppModel.self) private var model
    let d: ForecastDay
    let size: CGFloat

    var body: some View {
        if let h = ConditionsWords.shared.daySun(d: d) {
            HStack(spacing: 3) {
                Image(systemName: "sun.max.fill").font(.system(size: size)).foregroundStyle(Color(red: 1, green: 0xB3 / 255, blue: 0)) // doesn't grow: the hours need the room
                Text(h).font(.body(size, .bold)).foregroundStyle(Color.brandInk).fitLines(1, scale: 0.4)
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(ConditionsWords.shared.daySunSpoken(d: d, s: model.speech) ?? h)
        }
    }
}

/// Which hours the sun is counted in.
private struct SunNote: View {
    @Environment(AppModel.self) private var model
    let c: ResortConditions

    var body: some View {
        if let note = ConditionsWords.shared.sunNote(c: c, s: model.speech) {
            Text(note).font(.body(12)).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// … and a list of 7 (the resort page).
struct ForecastList: View {
    @Environment(AppModel.self) private var model
    let c: ResortConditions

    var body: some View {
        let sp = model.speech
        VStack(spacing: 0) {
            ForEach(Array(c.forecast.prefix(7).enumerated()), id: \.offset) { i, d in
                // One line a day, every number in its own column. The icon says the sky; its word is for VoiceOver.
                HStack(spacing: 0) {
                    Text(ConditionsWords.shared.dayLabel(day: d.day, index: Int32(i), s: sp)).font(.body(15, .bold)).foregroundStyle(Color.brandInk).fitLines(1, scale: 0.35).frame(width: 48, alignment: .leading)
                    Image(systemName: WeatherIcon.name(d.code.map { Int(truncating: $0) })).weatherStyle(d.code.map { Int(truncating: $0) }).font(.system(size: 20))
                        .frame(width: 30)
                        .accessibilityLabel(ConditionsWords.shared.weather(code: d.code, s: sp))
                    Spacer(minLength: 4)
                    SunHours(d: d, size: 14).frame(width: 52, alignment: .leading)
                    Spacer(minLength: 4)
                    HStack(spacing: 3) {
                        if let snow = ConditionsWords.shared.daySnowOrNull(d: d) {
                            Image(systemName: "snowflake").font(.system(size: 13, weight: .bold)).accessibilityHidden(true)
                            Text(snow).font(.body(14, .bold)).fitLines(1, scale: 0.4)
                        }
                    }
                    .foregroundStyle(Color.brandLink).frame(width: 64, alignment: .leading)
                    Text(ConditionsWords.shared.temp(c: d.hiC)).font(.body(15, .bold)).foregroundStyle(Color.brandInk).fitLines(1, scale: 0.4).frame(width: 40, alignment: .trailing)
                    Text(ConditionsWords.shared.temp(c: d.loC)).font(.body(15)).foregroundStyle(.secondary).fitLines(1, scale: 0.4).frame(width: 40, alignment: .trailing)
                }
                .padding(.vertical, 6).frame(minHeight: 46)
                .accessibilityElement(children: .combine)
                if i < min(c.forecast.count, 7) - 1 { Divider() }
            }
            if ConditionsWords.shared.sunNote(c: c, s: sp) != nil {
                Divider()
                SunNote(c: c).frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 9)
            }
        }
        .padding(.horizontal, 14).background(Color.brandTile, in: RoundedRectangle(cornerRadius: 16))
    }
}

/// Webcams near the area: a picture when the feed has one, the page in the in-app browser. Long-press: report it.
struct WebcamCarousel: View {
    @Environment(AppModel.self) private var model
    let c: ResortConditions
    let info: ResortInfo
    @State private var open: IdentifiedURL?
    @State private var reporting: Webcam?
    @State private var reported = false

    var body: some View {
        let sp = model.speech
        if !c.webcams.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(c.webcams, id: \.id) { w in
                        Button { Analytics.tap("webcam_open", ["id": w.id]); if let u = w.openUrl.flatMap(URL.init(string:)) { open = IdentifiedURL(url: u) } } label: { card(w) }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("webcam_\(w.id)")
                            .contextMenu {
                                Button(sp.texts.reportAProblem, systemImage: "exclamationmark.bubble") { Analytics.tap("webcam_report"); reporting = w }
                            }
                    }
                }
            }
            .sheet(item: $open) { WebcamPage(url: $0.url) }
            .confirmationDialog(sp.texts.whatsWrongWithThisWebcam,
                                isPresented: Binding(get: { reporting != nil }, set: { if !$0 { reporting = nil } }), titleVisibility: .visible) {
                ForEach(WebcamProblem.entries, id: \.key) { p in
                    Button(p.label(s: sp)) {
                        Analytics.tap("webcam_problem", ["id": reporting?.id, "problem": p.name])
                        guard let w = reporting else { return }
                        model.actions.add(ServerApi.shared.reportWebcam(id: w.id, problem: p))
                        reported = true
                    }
                }
            }
            .alert(sp.texts.thanksWellLookAtIt, isPresented: $reported) { Button("OK") { Analytics.tap("webcam_reported_ok") } }
        }
    }

    private func card(_ w: Webcam) -> some View {
        let sp = model.speech
        return ZStack(alignment: .bottomLeading) {
            Group {
                if let s = w.imageUrl, let u = URL(string: s) {
                    AsyncImage(url: u) { img in img.resizable().scaledToFill() } placeholder: { Brand.hero }
                } else {
                    ZStack { Brand.hero; Image(systemName: "web.camera").font(.largeTitle).foregroundStyle(.white.opacity(0.6)) }
                }
            }
            .frame(width: 220, height: 132).clipped()
            LinearGradient(colors: [.clear, .black.opacity(0.65)], startPoint: .center, endPoint: .bottom)
            VStack(alignment: .leading, spacing: 2) {
                if w.pending == true {
                    Text(sp.texts.waitingForReview).font(.body(10, .heavy)).tracking(1).foregroundStyle(Color.brandTeal)
                } else {
                    Text("LIVE").font(.body(10, .heavy)).tracking(1).padding(.horizontal, 5).padding(.vertical, 1)
                        .background(Color.brandSignal, in: Capsule()).foregroundStyle(.white)
                }
                Text(w.name).font(.body(14, .bold)).foregroundStyle(.white).fitLines(2, scale: 0.6)
            }
            .padding(10)
        }
        .frame(width: 220, height: 132)
        .dynamicTypeSize(...DynamicTypeSize.accessibility1) // the card keeps its size: bigger, the name would be cut
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .accessibilityElement(children: .combine)
    }
}

struct IdentifiedURL: Identifiable { let url: URL; var id: String { url.absoluteString } }

/// A webcam's page, inside the app, without the ads that push the camera off the screen (`WebcamAds`).
/// Our own web view, not Safari's: Safari's lets nothing be hidden.
struct WebcamPage: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let url: URL
    @State private var loading = true
    @State private var failed = false
    @State private var attempt = 0

    var body: some View { trackedBody.tracked("WebcamPage") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        VStack(spacing: 0) {
            HStack(spacing: 4) {
                Button { Analytics.tap("webcam_close"); dismiss() } label: {
                    Image(systemName: "xmark").font(.body(17, .bold)).frame(width: 48, height: 48).contentShape(Rectangle())
                }
                .accessibilityLabel(sp.texts.close)
                Text(url.host() ?? "").font(.body(15, .bold)).fitLines(1, scale: 0.6)
                Spacer(minLength: 0)
                if loading { ProgressView().padding(.trailing, 14) }
            }
            .foregroundStyle(.primary)
            .padding(.horizontal, 4)
            if failed {
                VStack(spacing: 14) {
                    Image(systemName: "wifi.slash").font(.largeTitle).foregroundStyle(.secondary)
                    Text(sp.texts.checkYourInternetAndTry).font(.body(16, .bold)).multilineTextAlignment(.center)
                    Button(sp.texts.tryAgain) { Analytics.tap("webcam_try_again"); failed = false; loading = true; attempt += 1 }.font(.body(16, .bold)).frame(minHeight: 48)
                }
                .padding(24).frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                WebcamWebView(url: url, loading: $loading, failed: $failed).id(attempt).ignoresSafeArea(edges: .bottom)
            }
        }
        .background(Color.brandPaper)
    }
}

private struct WebcamWebView: UIViewRepresentable {
    let url: URL
    @Binding var loading: Bool
    @Binding var failed: Bool

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.allowsInlineMediaPlayback = true // the camera plays in its page, not full screen by itself
        config.preferences.isElementFullscreenEnabled = true
        config.userContentController.addUserScript(
            WKUserScript(source: WebcamAds.shared.script, injectionTime: .atDocumentStart, forMainFrameOnly: true))
        let v = WKWebView(frame: .zero, configuration: config)
        v.navigationDelegate = context.coordinator
        v.uiDelegate = context.coordinator
        v.allowsBackForwardNavigationGestures = true
        v.load(URLRequest(url: url))
        return v
    }

    func updateUIView(_ v: WKWebView, context: Context) {}

    static func dismantleUIView(_ v: WKWebView, coordinator: Coordinator) {
        v.navigationDelegate = nil
        v.uiDelegate = nil
        v.stopLoading()
        v.loadHTMLString("", baseURL: nil) // a camera left playing stops with the sheet
    }

    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate {
        private let page: WebcamWebView
        init(_ page: WebcamWebView) { self.page = page }

        func webView(_ v: WKWebView, didFinish navigation: WKNavigation!) { page.loading = false }
        func webView(_ v: WKWebView, didFail navigation: WKNavigation!, withError error: Error) { page.loading = false }
        func webView(_ v: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            page.loading = false
            // Another page took over (a redirect, a second tap), or a link we don't open: the page that's there stays.
            let e = error as NSError
            if e.code == NSURLErrorCancelled || e.domain == "WebKitErrorDomain" || v.backForwardList.currentItem != nil { return }
            page.failed = true
        }
        /// A link that asks for a new window opens here.
        func webView(_ v: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for action: WKNavigationAction,
                     windowFeatures: WKWindowFeatures) -> WKWebView? {
            if action.navigationType == .linkActivated { v.load(action.request) }
            return nil
        }
    }
}

/// "Suggest a webcam": a name and a link (page or picture). Shows to me at once, to others once approved.
struct SuggestWebcamSheet: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let info: ResortInfo
    @State private var name = ""
    @State private var link = ""
    @State private var message: String?
    @State private var sending = false

    var body: some View { trackedBody.tracked("SuggestWebcamSheet") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        NavigationStack {
            Form { BrandRows {
                Section {
                    TextField(sp.texts.nameEGCota2000, text: $name, prompt: Text(sp.texts.nameEGCota2000).foregroundStyle(Color.brandHint))
                    TextField("https://…", text: $link, prompt: Text("https://…").foregroundStyle(Color.brandHint)).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                } footer: {
                    Text(sp.texts.aWebcamPageOrPicture(name: info.name))
                }
                if let message { Text(message) }
            } }
            .brandList()
            .navigationTitle(sp.texts.suggestAWebcam)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(sp.texts.cancel) { Analytics.tap("suggest_webcam_cancel"); dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(sp.texts.send) { Analytics.tap("suggest_webcam_send"); send() }
                        .disabled(sending || name.trimmingCharacters(in: .whitespaces).isEmpty || !link.lowercased().hasPrefix("https://"))
                }
            }
        }
    }

    private func send() {
        let sp = model.speech
        sending = true
        let l = link.trimmingCharacters(in: .whitespaces)
        let isImage = [".jpg", ".jpeg", ".png", ".webp"].contains { l.lowercased().split(separator: "?").first?.hasSuffix($0) ?? false }
        let q = model.conditionsQuery(info)
        Task {
            defer { sending = false }
            do {
                try await model.server.suggestWebcam(name: name.trimmingCharacters(in: .whitespaces), at: q.area.center, url: l, isImage: isImage)
                await model.weather.load(q, force: true)
                dismiss()
            } catch {
                message = sp.texts.couldntSendItCheckThe
            }
        }
    }
}

/// A ski area's page: open its slope map (a read-only visit), counts, weather now, what skiers say, 7 days, webcams.
struct ResortPageView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let info: ResortInfo
    /// Set when the page is a sheet of its own: ✕ closes it. Nil on a page opened from the list in Explore: ‹ goes back.
    var close: (() -> Void)?
    @State private var suggesting = false
    /// "Every lift and slope", and every lift's hours, unfolded.
    @State private var listOpen = false
    @State private var hoursOpen = false
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View { trackedBody.tracked("ResortPageView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let q = model.conditionsQuery(info)
        let c = model.weather.cached(q)
        let here = model.lastKnownPlace
        let km = here.map { Int((SkiAreas.catalog.distance(r: info, c: $0) / 1000).rounded()) }
        let atIt = model.resorts.currentInfo?.id == info.id && !model.autoResort.away && !model.autoResort.browsing
        ScrollViewReader { scroll in ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                HeroHeader(eyebrow: atIt ? sp.texts.youreHere
                           : km.map { sp.texts.exploringKmAway(n: $0) } ?? sp.texts.exploring,
                           title: info.name, top: close == nil ? 60 : 24) {
                    if close != nil { Color.clear.frame(width: 40, height: 40) } // the ✕ on top of it
                } content: {
                    if !atIt {
                        Button { Analytics.tap("open_slope_map", ["area": info.id]); model.visit(info) } label: {
                            Label(sp.texts.openSlopeMap, systemImage: "map")
                                .font(.body(15, .bold)).padding(.horizontal, 16).padding(.vertical, 10)
                                // A pill on one line; on several (large text) a round end would run into the icon.
                                .background(Color.brandTeal, in: RoundedRectangle(cornerRadius: 20)).foregroundStyle(Color.brandNavy)
                        }
                        .padding(.top, 12)
                        .accessibilityIdentifier("openSlopeMap")
                    }
                }
                // Pulled down, the page stays dark above the header.
                .background(alignment: .top) { Color.brandNight.frame(height: 800).offset(y: -800).accessibilityHidden(true) }
                .padding(.horizontal, -16)
                stats(c, scroll)
                if let c {
                    if let d = c.compare, d.isCurrent(now: Date().epoch) { DayCompareCard(c: d) }
                    section(sp.texts.weatherNow) { WeatherTiles(c: c) }
                    ReportsBlock(c: c, info: info)
                    if !c.forecast.isEmpty { section(ConditionsWords.shared.forecastTitle(c: c, days: Int32(min(7, c.forecast.count)), s: sp)) { ForecastList(c: c) } }
                    section(sp.texts.webcams + (c.webcams.isEmpty ? "" : " · " + ConditionsWords.shared.camCount(n: Int32(c.webcams.count), s: sp))) {
                        WebcamCarousel(c: c, info: info)
                    }
                } else {
                    ConditionsPlaceholder(loading: model.weather.loading.contains(q.key))
                }
                Button { Analytics.tap("suggest_webcam"); suggesting = true } label: {
                    Label(sp.texts.suggestAWebcam, systemImage: "plus.circle").font(.body(15, .bold))
                }
                .disabled(!model.server.hasSession)
            }
            .padding(.horizontal, 16).padding(.bottom, 24)
        } }
        .background(Color.brandPaper)
        .refreshable { Analytics.tap("pull_to_refresh"); await model.weather.load(q, force: true) }
        .task(id: q.key) { await model.weather.load(q) }
        .task(id: info.id) { await model.boards.refresh(info.id, here: false, looking: true, keep: model.map?.id == info.id) }
        .sheet(isPresented: $suggesting) { SuggestWebcamSheet(info: info) }
        // No navigation bar: it was a white strip above the dark header. The button stays while the page scrolls.
        .overlay(alignment: close == nil ? .topLeading : .topTrailing) {
            Button { Analytics.tap("back"); if let close { close() } else { dismiss() } } label: {
                Image(systemName: close == nil ? "chevron.backward" : "xmark").font(.system(size: 16, weight: .bold)).foregroundStyle(.white)
                    .frame(width: 36, height: 36).background(Circle().fill(Color.brandNight.opacity(0.6)))
                    .overlay(Circle().stroke(.white.opacity(0.25)))
                    .frame(width: 48, height: 48).contentShape(Rectangle())
            }
            .buttonStyle(TilePress())
            .accessibilityLabel(close == nil ? sp.texts.back : sp.texts.close)
            .accessibilityIdentifier(close == nil ? "back" : "resortClose")
            .padding(.top, 10).padding(.horizontal, 10)
        }
        .ownHeader { if let close { close() } else { dismiss() } }
    }

    @ViewBuilder private func stats(_ c: ResortConditions?, _ scroll: ScrollViewProxy) -> some View {
        let sp = model.speech
        let now = Date().epoch
        let board = model.boards.of(info.id)
        let listed = board?.saysSomething(now: now) == true
        let map = model.resorts.loadedMap(info.id)
        let counts = AreaCounts.companion.known(map: map, board: board, now: now)
        HStack(spacing: 10) {
            if let counts {
                count(counts.slopesOpen.map { "\($0)/\(counts.slopes)" } ?? "\(counts.slopes)", counts.slopesOpen != nil ? sp.texts.slopesOpen : sp.texts.slopes,
                      lifts: false, listed: listed, scroll)
                count(counts.liftsOpen.map { "\($0)/\(counts.lifts)" } ?? "\(counts.lifts)", counts.liftsOpen != nil ? sp.texts.liftsRunning : sp.texts.liftsLower,
                      lifts: true, listed: listed, scroll)
            }
            // A count only, and only when someone is there ("0 skiers" helps nobody).
            if let c, c.skiersToday > 0 { stat("\(c.skiersToday)", c.skiersToday == 1 ? sp.texts.pistioSkierToday : sp.texts.pistioSkiersToday) }
        }
        .fixedSize(horizontal: false, vertical: true) // as tall as each other, also when one label takes two lines
        let hours = LiftHours.companion.today(areaId: info.id, map: map, now: now, board: board)
        hoursTile(hours.resortLine(sp: sp), hours.rows(now: now, sp: sp))
        if let board, listed {
            BoardList(board: board, now: now, sp: sp, open: $listOpen) { way, row in
                Analytics.tap("resort_way", ["area": info.id, "way": way, "from": "list", "status": row.status?.key])
                model.show(.way(way), in: info)
            }
        }
    }

    /// The ski area's hours; a tap unfolds every lift's.
    @ViewBuilder private func hoursTile(_ line: String, _ rows: [HoursRow]) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            // "08:00–16:00" stays on one line. At the largest text the icon and the arrow sit on a row of their own, so
            // the words get the tile's whole width ("Remontée/s ouvertes" broke beside them on an iPhone SE).
            let words = line.replacingOccurrences(of: "–", with: "\u{2060}–\u{2060}")
            let arrow = Group { if !rows.isEmpty { chevron(hoursOpen ? "chevron.up" : "chevron.down") } }
            let title = Group {
                if typeSize.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack { Image(systemName: "clock.fill").foregroundStyle(Color.brandInk); Spacer(minLength: 0); arrow }
                        Text(words).font(.body(16, .bold)).foregroundStyle(Color.brandInk).multilineTextAlignment(.leading).fitLines(nil)
                    }
                } else {
                    HStack(spacing: 8) {
                        Label(words, systemImage: "clock.fill")
                            .font(.body(16, .bold)).foregroundStyle(Color.brandInk).multilineTextAlignment(.leading).fitLines(nil)
                        Spacer(minLength: 0)
                        arrow
                    }
                }
            }
            .padding(12).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(Rectangle())
            if rows.isEmpty {
                title.accessibilityIdentifier("resortHours")
            } else {
                Button {
                    Analytics.tap("resort_hours", ["area": info.id, "open": !hoursOpen, "lifts": rows.count])
                    withAnimation(.snappy) { hoursOpen.toggle() }
                } label: { title }
                    .buttonStyle(TilePress()).accessibilityIdentifier("resortHours")
                if hoursOpen {
                    HoursList(rows: rows, sp: model.speech) { way in
                        Analytics.tap("resort_way", ["area": info.id, "way": way, "from": "hours"])
                        model.show(.way(way), in: info)
                    }
                    .padding(.horizontal, 12).padding(.bottom, 8)
                }
            }
        }
        .background(Color.brandTile, in: RoundedRectangle(cornerRadius: 14))
        .sensoryFeedback(.impact(weight: .light), trigger: hoursOpen)
        .sensoryFeedback(.impact(weight: .light), trigger: listOpen)
    }

    /// How many slopes or lifts: a tap goes to them in the list below, or without one (the resort doesn't say what's
    /// open) to the map's own list.
    private func count(_ value: String, _ label: String, lifts: Bool, listed: Bool, _ scroll: ScrollViewProxy) -> some View {
        Button {
            Analytics.tap("resort_count", ["area": info.id, "of": lifts ? "lifts" : "slopes", "listed": listed])
            guard listed else { model.show(.list(lifts: lifts), in: info); return }
            withAnimation(.snappy) { listOpen = true }
            Task {
                try? await Task.sleep(for: .milliseconds(80)) // unfolded first: there's nothing to scroll to before
                // Not the very top: the round button stands there.
                withAnimation { scroll.scrollTo(BoardList.anchor(lifts: lifts), anchor: UnitPoint(x: 0, y: 0.12)) }
            }
        } label: {
            stat(value, label).overlay(alignment: .topTrailing) { chevron(listed ? "chevron.down" : "chevron.right").padding(14) }
        }
        .buttonStyle(TilePress())
        .accessibilityIdentifier(lifts ? "liftCount" : "slopeCount")
    }

    private func chevron(_ name: String) -> some View {
        Image(systemName: name).font(.system(size: 15, weight: .bold)).foregroundStyle(Color.brandInk).accessibilityHidden(true)
    }

    private func stat(_ value: String, _ label: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value).font(.display(28)).foregroundStyle(Color.brandInk)
            Text(label).font(.body(12)).foregroundStyle(.secondary).multilineTextAlignment(.leading).lineLimit(2)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(12).background(Color.brandTile, in: RoundedRectangle(cornerRadius: 14))
    }

    private func section<C: View>(_ title: String, @ViewBuilder _ content: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.body(12, .heavy)).tracking(1.2).foregroundStyle(.secondary)
            content()
        }
    }
}

/// Explore: any ski area in the world (the bundled catalog, offline). Your ski areas, Nearby, Popular, and search.
struct ExploreView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    /// Opened from the top bar's "Search ski areas": the search field starts focused, keyboard up.
    @State private var searching = false
    /// The ski area whose page is open on top of the list.
    @State private var picked: ResortInfo?

    var body: some View { trackedBody.tracked("ExploreView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let visited = Explore.shared.visitedCounts(resortIds: model.logbook.days.map(\.resortId))
        let sections = Explore.shared.sections(catalog: SkiAreas.catalog, here: model.lastKnownPlace, visited: visited,
                                               known: model.autoResort.known, query: query, s: sp)
        NavigationStack {
            List { BrandRows {
                ForEach(sections, id: \.title) { s in
                    Section(s.title) {
                        ForEach(s.rows, id: \.area.id) { r in
                            // A search still open when the page is pushed keeps iOS's navigation bar on it, above the
                            // page's own header (a second back button, Dec 26): the search ends first (the words stay),
                            // then the page opens.
                            Button { Analytics.tap("explore_pick", ["area": r.area.id, "searching": !query.isEmpty]); open(r.area) } label: {
                                HStack(spacing: 8) {
                                    row(r)
                                    Image(systemName: "chevron.right").font(.footnote.weight(.semibold))
                                        .foregroundStyle(.tertiary).accessibilityHidden(true)
                                }
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("exploreRow_\(r.area.id)")
                        }
                    }
                }
                if sections.allSatisfy({ $0.rows.isEmpty }) {
                    Text(sp.texts.noSkiAreaByThat).foregroundStyle(.secondary)
                }
            } }
            .brandList()
            .searchable(text: $query, isPresented: $searching, prompt: sp.texts.searchAnySkiArea)
            .onAppear {
                guard model.exploreSearch else { return }
                model.exploreSearch = false
                Task { try? await Task.sleep(for: .milliseconds(400)); searching = true }
            }
            .navigationTitle(sp.texts.explore)
            .toolbar { Button(sp.texts.done) { Analytics.tap("done"); dismiss() } }
            .navigationDestination(item: $picked) { area in ResortPageView(info: area) }
        }
    }

    private func open(_ area: ResortInfo) {
        guard searching else { picked = area; return }
        searching = false
        Task { try? await Task.sleep(for: .milliseconds(350)); picked = area }
    }

    private func row(_ r: Explore.Row) -> some View {
        let c = model.weather.cached(ConditionsAsk.companion.of(info: r.area))
        // Large text: the name gets the row's whole width, and as many lines as it needs.
        let large = typeSize.isAccessibilitySize
        return HStack(spacing: 12) {
            // An overlay: a List starts the line under a row at the row's first text, which has to be the name.
            if !large {
                RoundedRectangle(cornerRadius: 10).fill(Brand.glow).frame(width: 40, height: 40)
                    .overlay { Text(String(r.area.name.prefix(1)).uppercased()).font(.display(18)).foregroundStyle(.white) }
                    .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(r.area.name).font(.body(16, .bold)).foregroundStyle(Color.brandInk).fitLines(large ? nil : 2)
                Text(r.subtitle(s: model.speech)).font(.body(13)).foregroundStyle(.secondary).fitLines(large ? nil : 2)
                if large { temperature(c) }
            }
            Spacer(minLength: 0)
            if !large { temperature(c) }
        }
        .dynamicTypeSize(...DynamicTypeSize.accessibility3) // larger, a long name ("Mayrhofen") breaks inside the word
    }

    @ViewBuilder private func temperature(_ c: ResortConditions?) -> some View {
        if let t = c?.main?.tempC { Text(ConditionsWords.shared.temp(c: t)).font(.body(15, .bold)).foregroundStyle(Color.brandInk) }
    }
}

/// "FRESH SNOW NEAR YOU · Sinaia · 12 cm overnight" on the away card, from the last fresh-snow push (two days).
struct FreshSnowRow: View {
    @Environment(AppModel.self) private var model
    let snow: FreshSnow

    var body: some View {
        let sp = model.speech
        Button {
            Analytics.tap("fresh_snow_near_you")
            let c = Coordinate(latitude: snow.lat, longitude: snow.lon)
            if let a = SkiAreas.catalog.near(c: c, radius: 15_000).first { model.resortPage = a }
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "snowflake").font(.title2).foregroundStyle(Color.brandLink)
                VStack(alignment: .leading, spacing: 2) {
                    Text(sp.texts.freshSnowNearYou).font(.body(11, .heavy)).tracking(1).foregroundStyle(Color.brandLink)
                    Text(sp.texts.cmOvernight(areaName: snow.areaName, cm: snow.cm))
                        .font(.body(15, .bold)).foregroundStyle(Color.brandInk)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right").foregroundStyle(.secondary)
            }
            .padding(12).background(Color.brandPick, in: RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(.plain)
    }
}
