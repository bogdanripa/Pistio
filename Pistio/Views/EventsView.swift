import SwiftUI
import EventKit
import EventKitUI
import SafariServices
import Shared

/// The Events tab: the next one large, the others by when they are, where I'm going, and "Add a new community event".
struct EventsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL
    @State private var path: [String] = []
    @State private var picking = false

    var body: some View { trackedBody.tracked("EventsView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        let store = model.events
        let words = store.words(sp)
        let page = store.page(sp)
        NavigationStack(path: $path) {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    HeroHeader(eyebrow: sp.texts.eventsEyebrow, title: sp.texts.events) {
                        if let next = page.next { NextEvent(event: next, words: words) { path = [next.slug] }.padding(.top, 14) }
                    }
                    // A card under the clock, like the other tabs.
                    .clipShape(RoundedRectangle(cornerRadius: 28)).padding(.horizontal, 16).padding(.top, 8)
                    VStack(alignment: .leading, spacing: 20) {
                        if page.askCountry { CountryQuestion(picking: $picking) }
                        if page.old { note(sp.texts.eventsOffline, "wifi.slash") }
                        switch page.state {
                        case .loading:
                            HStack(spacing: 12) { ProgressView(); Text(sp.texts.eventsLoading).font(.body(16, .semibold)).foregroundStyle(CardColor.muted) }
                                .frame(maxWidth: .infinity).padding(.vertical, 40)
                        case .failed:
                            empty("wifi.slash", sp.texts.eventsNotLoaded)
                            BigButton(control: "events_try_again", title: sp.texts.tryAgain, busy: store.loading) { Task { await store.load(force: true) } }
                                .accessibilityIdentifier("eventsTryAgain")
                        case .nothing:
                            empty("calendar", sp.texts.eventsNone)
                        default:
                            ForEach(page.sections, id: \.title) { s in list(s.title, s.events, words) }
                        }
                        if !page.saved.isEmpty { list(sp.texts.eventsGoing, page.saved, words) }
                        if page.nearbyHint, !model.recorder.allowed {
                            VStack(alignment: .leading, spacing: 10) {
                                note(sp.texts.eventsNearby, "location")
                                BigButton(control: "find_me", title: sp.texts.findMe, busy: false) {
                                    model.recorder.askForLocation(then: { model.recorder.locateOnce() })
                                }
                            }
                        }
                        RowCard {
                            row("add_community_event", "plus", sp.texts.addCommunityEvent) { openURL(URL(string: EventLinks.shared.ADD_YOURS)!) }
                                .accessibilityIdentifier("addCommunityEvent")
                            if !page.askCountry, store.book.home == nil { // set, it's changed in Settings
                                Divider().padding(.leading, 66)
                                row("home_country", "house.fill", sp.texts.chooseCountry) { picking = true }
                                    .accessibilityIdentifier("chooseHomeCountry")
                            }
                        }
                    }
                    .padding(.horizontal, 16).padding(.bottom, 28)
                }
            }
            .background(alignment: .top) { CardColor.page.ignoresSafeArea() }
            .toolbar(.hidden, for: .navigationBar)
            .refreshable { Analytics.tap("pull_to_refresh"); await store.load(force: true) }
            .navigationDestination(for: String.self) { EventDetailView(slug: $0) }
        }
        .sheet(isPresented: $picking) { CountryPicker(chosen: store.book.home, canClear: store.book.home != nil) { store.live(in: $0, from: "events") } }
        .onAppear { model.placeEvents(); open() }
        .task { await store.load() }
        .task(id: page.next.map { [$0.id] + page.sections.flatMap(\.events).map(\.id) } ?? []) {
            // Only what's really in front of me counts as seen.
            if model.selectedTab == .events, let next = page.next { store.saw([next] + page.sections.flatMap(\.events)) }
        }
        .onChange(of: store.toOpen) { open() }
    }

    private func open() {
        guard let slug = model.events.toOpen else { return }
        model.events.toOpen = nil
        path = [slug]
    }

    private func list(_ title: String, _ events: [SkiEvent], _ words: EventWords) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            SectionLabel(text: title)
            ForEach(events, id: \.id) { e in
                Button { Analytics.tap("event_row", ["event": e.slug]); path = [e.slug] } label: { EventRow(event: e, words: words) }
                    .buttonStyle(TilePress()).accessibilityIdentifier("eventRow")
            }
        }
    }

    private func empty(_ symbol: String, _ text: String) -> some View {
        VStack(spacing: 14) {
            Image(systemName: symbol).font(.system(size: 48, weight: .bold)).foregroundStyle(Color.brandLink).accessibilityHidden(true)
            Text(text).font(.body(19, .bold)).foregroundStyle(CardColor.ink).multilineTextAlignment(.center).fitLines(nil)
        }
        .frame(maxWidth: .infinity).padding(.vertical, 28)
    }

    private func note(_ text: String, _ symbol: String) -> some View {
        Label { Text(text).fitLines(nil) } icon: { Image(systemName: symbol) }
            .font(.body(14, .semibold)).foregroundStyle(CardColor.muted)
    }

    private func row(_ control: String, _ symbol: String, _ title: String, detail: String? = nil, _ go: @escaping () -> Void) -> some View {
        Button { Analytics.tap(control); go() } label: { CardRow(symbol: symbol, title: title, detail: detail) }.buttonStyle(TilePress())
    }
}

/// An icon square, words, and a line under them.
private struct CardRow: View {
    @Environment(\.dynamicTypeSize) private var type
    let symbol: String
    let title: String
    var detail: String?

    var body: some View {
        // Large words get the whole width: beside the icon, "webcamurile" and "organizatorului" broke in the middle.
        let large = type.isAccessibilitySize
        let layout = large ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 12))
        layout {
            Image(systemName: symbol).font(.system(size: 17, weight: .bold)).foregroundStyle(CardColor.icon)
                .frame(width: 38, height: 38).background(CardColor.iconBox, in: RoundedRectangle(cornerRadius: 12)).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.body(16, .bold)).foregroundStyle(CardColor.ink).multilineTextAlignment(.leading).fitLines(nil)
                if let detail { Text(detail).font(.body(14)).foregroundStyle(CardColor.muted).multilineTextAlignment(.leading).fitLines(nil) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if !large {
                Image(systemName: "chevron.right").font(.system(size: 14, weight: .bold)).foregroundStyle(CardColor.muted).accessibilityHidden(true)
            }
        }
        .dynamicTypeSize(...DynamicTypeSize.accessibility4) // the longest word, "evenimentului", still fits an iPhone SE
        .padding(.horizontal, 14).padding(.vertical, 11).frame(minHeight: 60).contentShape(Rectangle())
    }
}

private struct BigButton: View {
    let control: String
    let title: String
    let busy: Bool
    let action: () -> Void

    var body: some View {
        Button { Analytics.tap(control); action() } label: {
            HStack(spacing: 8) {
                if busy { ProgressView().tint(.white) }
                Text(title).font(.body(17, .heavy)).foregroundStyle(.white).multilineTextAlignment(.center).fitLines(nil)
            }
            .padding(.horizontal, 16).padding(.vertical, 10)
            .frame(maxWidth: .infinity, minHeight: 56).background(Color.brandBlue, in: Capsule())
        }
        .buttonStyle(TilePress()).disabled(busy)
    }
}

/// The picture of an event, when it has one.
private struct Cover: View {
    @Environment(AppModel.self) private var model
    let event: SkiEvent
    let height: CGFloat

    var body: some View {
        if let url = event.cover.flatMap({ URL(string: $0, relativeTo: PistioServer.base) }) {
            // Nothing in its place without signal: the words are all there.
            AsyncImage(url: url) { phase in
                if let image = phase.image {
                    Color.clear.frame(height: height).overlay { image.resizable().scaledToFill() }.clipped()
                        .accessibilityLabel(event.coverAlt.of(lang: model.speech.lang))
                }
            }
        }
    }
}

/// Sold out, Cancelled, On now…
private struct EventTag: View {
    let event: SkiEvent
    let words: EventWords

    var body: some View {
        if let label = words.label(e: event) {
            let bad = event.status != "published" || event.availability == .soldOut
            Text(label).font(.body(13, .heavy)).foregroundStyle(bad ? .white : Color.brandNight).fitLines(nil)
                .padding(.horizontal, 10).padding(.vertical, 4)
                // A pill on one line. On two lines (largest text) a capsule's round ends would cut into the words.
                .background(bad ? CardColor.badge : Color.brandTeal, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
    }
}

/// The faces of up to three friends and "Ana is going" or "5 friends going"; nothing when none is.
private struct FriendsGoing: View {
    let friends: [Shared.Friend]
    let words: EventWords
    let color: Color
    var big = false
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if let text = words.friendsGoing(who: friends) {
            // Large text: the words go under the faces. Beside them an iPhone SE split "znajomyc-h".
            let row = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6)) : AnyLayout(HStackLayout(spacing: 8))
            row {
                HStack(spacing: big ? -9 : -7) {
                    ForEach(friends.prefix(3), id: \.id) { Avatar(name: $0.name, picture: $0.picture, size: big ? 36 : 26, ring: .white, ringWidth: 2) }
                }
                .accessibilityHidden(true)
                Text(text).font(.body(big ? 16 : 14, .heavy)).foregroundStyle(color).multilineTextAlignment(.leading).fitLines(nil)
            }
        }
    }
}

/// Who of my friends is going, by name.
private struct WhoIsGoing: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let friends: [Shared.Friend]

    var body: some View {
        NavigationStack {
            List(friends, id: \.id) { f in
                HStack(spacing: 14) {
                    Avatar(name: f.name, picture: f.picture, size: 40)
                    Text(f.name).font(.body(17, .bold)).fitLines(nil)
                }
                .frame(minHeight: 48)
            }
            .navigationTitle(model.speech.texts.eventFriendsGoingTitle).navigationBarTitleDisplayMode(.inline)
            .toolbar { Button(model.speech.texts.done) { Analytics.tap("done"); dismiss() } }
        }
        .presentationDetents([.medium, .large]).presentationBackground(Color(.systemGroupedBackground)) // else the page's buttons shine through the glass
    }
}

/// The next event, on the header.
private struct NextEvent: View {
    @Environment(AppModel.self) private var model
    let event: SkiEvent
    let words: EventWords
    let open: () -> Void

    var body: some View {
        Button { Analytics.tap("next_event", ["event": event.slug]); open() } label: {
            VStack(alignment: .leading, spacing: 0) {
                Cover(event: event, height: 150)
                VStack(alignment: .leading, spacing: 6) {
                    Text(words.headline(e: event).uppercased()).font(.body(13, .bold)).tracking(1.2).foregroundStyle(Color.brandTeal)
                    WholeWordsTitle(text: words.title(e: event).uppercased(), size: 30)
                    Text(words.whenLine(e: event)).font(.body(16, .heavy)).foregroundStyle(.white).fitLines(nil)
                    Text(words.place(e: event)).font(.body(15, .semibold)).foregroundStyle(CardColor.onHero).fitLines(nil)
                    if words.label(e: event) != words.headline(e: event) { EventTag(event: event, words: words).padding(.top, 4) }
                    FriendsGoing(friends: model.events.book.friendsGoing(id: event.id, all: model.social.graph.friends), words: words, color: .white).padding(.top, 4)
                }
                .multilineTextAlignment(.leading).padding(16).frame(maxWidth: .infinity, alignment: .leading)
            }
            .background(CardColor.glass, in: RoundedRectangle(cornerRadius: 20)).clipShape(RoundedRectangle(cornerRadius: 20))
        }
        .buttonStyle(TilePress())
        .accessibilityElement(children: .combine).accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("nextEvent")
    }
}

private struct EventRow: View {
    @Environment(AppModel.self) private var model
    let event: SkiEvent
    let words: EventWords

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                Text(words.whenLine(e: event)).font(.body(14, .heavy)).foregroundStyle(Color.brandLink).fitLines(nil)
                Text(words.title(e: event)).font(.body(18, .heavy)).foregroundStyle(CardColor.ink).fitLines(nil)
                Text(words.place(e: event)).font(.body(14)).foregroundStyle(CardColor.muted).fitLines(nil)
                EventTag(event: event, words: words).padding(.top, 2)
                FriendsGoing(friends: model.events.book.friendsGoing(id: event.id, all: model.social.graph.friends), words: words, color: CardColor.ink).padding(.top, 4)
            }
            .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
            if model.events.book.isGoing(id: event.id) {
                Image(systemName: "checkmark.circle.fill").font(.system(size: 18, weight: .bold)).foregroundStyle(Color.brandLink)
                    .accessibilityLabel(model.speech.texts.eventGoing)
            }
        }
        .padding(16).background(CardColor.tile, in: RoundedRectangle(cornerRadius: 20))
        .compositingGroup().shadow(color: CardColor.line, radius: 0, x: 0, y: 2)
        .accessibilityElement(children: .combine)
    }
}

/// "Do you live in Romania?" Asked once, of people who had Pistio before it was part of the first screen.
private struct CountryQuestion: View {
    @Environment(AppModel.self) private var model
    @Binding var picking: Bool
    @State private var likely: String?

    var body: some View {
        let sp = model.speech
        VStack(alignment: .leading, spacing: 12) {
            Text(likely.map { sp.texts.doYouLiveIn(country: model.events.countryName($0)) } ?? sp.texts.whereDoYouLive)
                .font(.body(19, .heavy)).foregroundStyle(CardColor.ink).fitLines(nil)
            Text(sp.texts.doYouLiveInWhy).font(.body(15)).foregroundStyle(CardColor.muted).fitLines(nil)
            if let likely { BigButton(control: "live_there_yes", title: sp.texts.yesILiveThere, busy: false) { model.events.live(in: likely, from: "question") }.accessibilityIdentifier("yesILiveThere") }
            else { BigButton(control: "home_country", title: sp.texts.chooseCountry, busy: false) { picking = true } }
            HStack(spacing: 8) {
                if likely != nil { small("live_there_another", sp.texts.anotherCountry) { picking = true } }
                small("live_there_not_now", sp.texts.notNow) { model.events.live(in: nil, from: "not_now") }
            }
        }
        .padding(18).background(CardColor.tile, in: RoundedRectangle(cornerRadius: 20))
        .compositingGroup().shadow(color: CardColor.line, radius: 0, x: 0, y: 2)
        .task { likely = await model.events.likelyHome() }
    }

    private func small(_ control: String, _ title: String, _ action: @escaping () -> Void) -> some View {
        Button { Analytics.tap(control); action() } label: {
            Text(title).font(.body(15, .bold)).foregroundStyle(Color.brandLink).multilineTextAlignment(.center).fitLines(nil)
                .frame(maxWidth: .infinity, minHeight: 48).contentShape(Rectangle())
        }
        .buttonStyle(TilePress())
    }
}

/// Every country by its name in the app's language; the search ignores accents.
struct CountryPicker: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let chosen: String?
    let canClear: Bool
    let pick: (String?) -> Void
    @State private var search = ""

    var body: some View {
        let sp = model.speech
        let all = Countries.companion.CODES.map { (code: $0, name: model.events.countryName($0)) }
            .sorted { $0.name.compare($1.name, options: [.caseInsensitive, .diacriticInsensitive]) == .orderedAscending }
        // The one chosen and the phone's own region first.
        let near = [chosen, Locale.current.region?.identifier].compactMap { $0 }
        let first = near.enumerated().filter { near.firstIndex(of: $0.element) == $0.offset }.compactMap { n in all.first { $0.code == n.element } }
        let found = search.isEmpty ? first + all.filter { !near.contains($0.code) } : all.filter { $0.name.range(of: search, options: [.caseInsensitive, .diacriticInsensitive]) != nil }
        NavigationStack {
            List {
                if canClear, search.isEmpty {
                    Button(sp.texts.clearCountry) { Analytics.tap("clear_country"); pick(nil); dismiss() }.foregroundStyle(CardColor.failed).frame(minHeight: 40)
                }
                ForEach(found, id: \.code) { c in
                    Button { Analytics.tap("country_pick"); pick(c.code); dismiss() } label: {
                        HStack {
                            Text(c.name).foregroundStyle(CardColor.ink).fitLines(nil)
                            Spacer()
                            if c.code == chosen { Image(systemName: "checkmark").fontWeight(.bold).foregroundStyle(Color.brandLink) }
                        }
                        .frame(minHeight: 40).contentShape(Rectangle())
                    }
                    .accessibilityAddTraits(c.code == chosen ? .isSelected : [])
                }
            }
            .font(.body(17))
            .searchable(text: $search, placement: .navigationBarDrawer(displayMode: .always), prompt: sp.texts.searchCountries)
            .navigationTitle(sp.texts.homeCountry).navigationBarTitleDisplayMode(.inline)
            .toolbar { Button(sp.texts.cancel) { Analytics.tap("country_cancel"); dismiss() } }
        }
        .tracked("CountryPicker")
    }
}

/// Settings > You.
struct HomeCountryRow: View {
    @Environment(AppModel.self) private var model
    @State private var picking = false

    var body: some View {
        let sp = model.speech, home = model.events.book.home
        Button { Analytics.tap("home_country"); picking = true } label: {
            LabeledContent {
                Text(home.map { model.events.countryName($0) } ?? sp.texts.homeCountryNotSet).foregroundStyle(Color.secondary)
            } label: {
                Text(sp.texts.homeCountry).foregroundStyle(Color.primary)
                Text(sp.texts.homeCountryDetail).font(.footnote).foregroundStyle(Color.secondary)
            }
        }
        .accessibilityIdentifier("homeCountry")
        .sheet(isPresented: $picking) { CountryPicker(chosen: home, canClear: home != nil) { model.events.live(in: $0, from: "settings") } }
    }
}

/// One event: when, where, what, and what to do about it. It also opens from a link, after it started or was cancelled.
struct EventDetailView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    let slug: String
    @State private var asked: SkiEvent?
    @State private var problem: Problem?
    @State private var site: URL?
    @State private var sharing = false
    @State private var calendar = false
    @State private var groups = false
    @State private var sent = false
    @State private var reported: Set<String> = []
    @State private var notReported = false
    @State private var who = false

    private enum Problem { case gone, notLoaded }

    var body: some View { trackedBody.tracked("EventDetailView") }

    @ViewBuilder private var trackedBody: some View {
        let sp = model.speech
        Group {
            if let e = asked ?? model.events.book.find(slug: slug) { page(e, sp) }
            else {
                VStack(spacing: 0) {
                    ChatHeader(name: "", back: { dismiss() }, trailing: { EmptyView() }, below: { EmptyView() })
                    Spacer()
                    if let problem {
                        VStack(spacing: 18) {
                            Text(problem == .gone ? sp.texts.eventNotFound : sp.texts.eventsNotLoaded).font(.body(19, .bold)).foregroundStyle(CardColor.ink)
                                .multilineTextAlignment(.center).fitLines(nil)
                            if problem == .notLoaded { BigButton(control: "events_try_again", title: sp.texts.tryAgain, busy: false) { Task { await load() } } }
                        }
                        .padding(24)
                    } else { ProgressView() }
                    Spacer()
                }
            }
        }
        .background(CardColor.page.ignoresSafeArea())
        .ownHeader { dismiss() }
        // What the list says is shown at once; the newest word on it (cancelled, sold out) replaces it.
        .task(id: slug) { await load() }
    }

    private func load() async {
        problem = nil
        let r = await model.events.event(slug)
        if let e = r.event { asked = e } else if asked == nil { problem = r.gone ? .gone : .notLoaded }
    }

    private func page(_ e: SkiEvent, _ sp: Speech) -> some View {
        let words = model.events.words(sp)
        let going = model.events.book.isGoing(id: e.id)
        let friends = model.events.book.friendsGoing(id: e.id, all: model.social.graph.friends)
        let over = e.phase(now: Date().epoch) == .ended
        let resort = SkiAreas.catalog.of(e: e)
        let myGroups = model.social.activeGroups.sorted { $0.name < $1.name }
        return ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                VStack(alignment: .leading, spacing: 0) {
                    HStack {
                        Button { Analytics.tap("event_back"); dismiss() } label: {
                            Image(systemName: "chevron.backward").font(.system(size: 21, weight: .bold)).foregroundStyle(.white).frame(width: 48, height: 48).contentShape(Rectangle())
                        }
                        .buttonStyle(TilePress()).accessibilityLabel(sp.texts.back).accessibilityIdentifier("back")
                        Spacer()
                    }
                    VStack(alignment: .leading, spacing: 8) {
                        EventTag(event: e, words: words)
                        WholeWordsTitle(text: words.title(e: e).uppercased(), size: 36).accessibilityAddTraits(.isHeader)
                        Text(words.whenLine(e: e)).font(.body(18, .heavy)).foregroundStyle(Color.brandTeal).fitLines(nil)
                        // The resort itself, in one tap: its weather, webcams and lifts.
                        if let resort {
                            Button { Analytics.tap("event_place"); model.resortPage = resort } label: {
                                HStack(spacing: 8) {
                                    Text(words.place(e: e)).font(.body(16, .heavy)).foregroundStyle(.white).multilineTextAlignment(.leading).fitLines(nil)
                                    Image(systemName: "chevron.right").font(.system(size: 14, weight: .bold)).foregroundStyle(Color.brandTeal).accessibilityHidden(true)
                                }
                                .frame(minHeight: 48).contentShape(Rectangle())
                            }
                            .buttonStyle(TilePress()).accessibilityHint(resort.name).accessibilityIdentifier("eventPlace")
                        } else {
                            Text(words.place(e: e)).font(.body(16, .semibold)).foregroundStyle(CardColor.onHero).fitLines(nil)
                        }
                    }
                    .padding(.horizontal, 14)
                }
                .padding(.leading, 4).padding(.trailing, 10).padding(.top, 8).padding(.bottom, 22)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background { UnevenRoundedRectangle(bottomLeadingRadius: 28, bottomTrailingRadius: 28).fill(Brand.hero).padding(.top, -600) }

                VStack(alignment: .leading, spacing: 16) {
                    if !friends.isEmpty {
                        RowCard {
                            Button { Analytics.tap("event_friends"); who = true } label: {
                                HStack(spacing: 12) {
                                    FriendsGoing(friends: friends, words: words, color: CardColor.ink, big: true).frame(maxWidth: .infinity, alignment: .leading)
                                    Image(systemName: "chevron.right").font(.system(size: 14, weight: .bold)).foregroundStyle(CardColor.muted).accessibilityHidden(true)
                                }
                                .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 56).contentShape(Rectangle())
                            }
                            .buttonStyle(TilePress()).accessibilityIdentifier("eventFriends")
                        }
                    }
                    let canGo = model.events.book.canGo(e: e, now: Date().epoch)
                    if canGo {
                        Button { Analytics.tap("event_going", ["on": !going]); model.events.toggle(e); if !going { model.askForNotificationsIfNeeded() } } label: {
                            Label(going ? sp.texts.eventGoing : sp.texts.eventImGoing, systemImage: going ? "checkmark.circle.fill" : "figure.skiing.downhill")
                                .font(.body(17, .heavy)).foregroundStyle(going ? Color.brandNight : .white)
                                .padding(.vertical, 8).frame(maxWidth: .infinity, minHeight: 56).background(going ? AnyShapeStyle(Color.brandTeal) : AnyShapeStyle(Color.brandBlue), in: Capsule())
                        }
                        .buttonStyle(TilePress()).sensoryFeedback(.success, trigger: going)
                        .accessibilityAddTraits(going ? .isSelected : []).accessibilityIdentifier("imGoing")
                    }
                    if canGo, !going {
                        Text(sp.texts.eventFriendsWillSee).font(.body(14)).foregroundStyle(CardColor.muted).multilineTextAlignment(.center).fitLines(nil).frame(maxWidth: .infinity)
                    }
                    tiles(e, over: over, groups: myGroups, sp)
                    Cover(event: e, height: 200).clipShape(RoundedRectangle(cornerRadius: 20))
                    if !words.about(e: e).isEmpty {
                        Text(words.about(e: e)).font(.body(17)).foregroundStyle(CardColor.ink).fitLines(nil).textSelection(.enabled)
                    }
                    RowCard {
                        fact(sp.texts.eventOrganizer, e.organizer)
                        if let price = words.price(e: e) { Divider().padding(.leading, 16); fact(sp.texts.eventPrice, price) }
                    }
                    if e.url != nil || e.pin != nil || resort != nil {
                        RowCard {
                            if let url = e.url.flatMap(URL.init(string:)) {
                                Button { Analytics.tap("event_website"); site = url } label: { CardRow(symbol: "safari.fill", title: sp.texts.eventWebsite, detail: sp.texts.eventWebsiteOutside) }.buttonStyle(TilePress())
                            }
                            if let pin = e.pin {
                                if e.url != nil { Divider().padding(.leading, 66) }
                                Button { Analytics.tap("open_in_maps"); maps(pin, e.venue ?? words.title(e: e)) } label: { CardRow(symbol: "mappin.and.ellipse", title: sp.texts.openInMaps, detail: words.place(e: e)) }.buttonStyle(TilePress())
                            }
                            if let resort {
                                if e.url != nil || e.pin != nil { Divider().padding(.leading, 66) }
                                Button { Analytics.tap("event_explore_resort"); model.resortPage = resort } label: { CardRow(symbol: "map.fill", title: sp.texts.exploreResortAt(name: resort.name), detail: sp.texts.slopeMapWeatherWebcams) }
                                    .buttonStyle(TilePress()).accessibilityIdentifier("eventResort")
                            }
                        }
                    }
                    // At the end of the page, newest first.
                    let messages = model.events.book.messages(id: e.id)
                    if !messages.isEmpty {
                        RowCard {
                            Text(sp.texts.eventFromOrganizer).font(.body(13, .bold)).foregroundStyle(CardColor.muted).fitLines(nil)
                                .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.top, 12)
                                .accessibilityIdentifier("eventMessages")
                            ForEach(messages, id: \.id) { m in
                                if m.id != messages[0].id { Divider().padding(.leading, 16) }
                                message(m, words.sentAt(m: m), sp)
                            }
                        }
                    }
                }
                .padding(.horizontal, 16).padding(.bottom, 28)
            }
        }
        .sheet(isPresented: Binding(get: { site != nil }, set: { if !$0 { site = nil } })) { if let site { SafariView(url: site).ignoresSafeArea() } }
        .sheet(isPresented: $sharing) { ShareSheet(items: [words.share(e: e)], what: "event").presentationDetents([.medium, .large]) }
        .sheet(isPresented: $calendar) { AddToCalendar(entry: words.calendar(e: e)) { calendar = false }.ignoresSafeArea() }
        .sheet(isPresented: $who) { WhoIsGoing(friends: friends) }
        .alert(sp.texts.couldntSendItTryAgain, isPresented: $notReported) { Button(sp.texts.done, role: .cancel) { Analytics.tap("event_not_sent_ok") } }
        .confirmationDialog(sp.texts.sendToAGroup, isPresented: $groups, titleVisibility: .visible) {
            ForEach(myGroups, id: \.id) { g in Button(g.name) { Analytics.tap("event_to_group"); send(e, g, words) } }
            Button(sp.texts.cancel, role: .cancel) { Analytics.tap("event_to_group_cancel") }
        }
    }

    /// Calendar, a ski group, share: in a row, or one under the other when the words are large.
    @ViewBuilder private func tiles(_ e: SkiEvent, over: Bool, groups list: [SkiGroup], _ sp: Speech) -> some View {
        let words = model.events.words(sp)
        let dated = !over && e.status == "published"
        let labels = (dated ? ["calendar"] : []) + (list.isEmpty ? [] : ["group"]) + ["share"]
        let text = { (k: String) in k == "calendar" ? sp.texts.addToCalendar : k == "group" ? sent ? sp.texts.sentToGroup : sp.texts.sendToAGroup : sp.texts.shareEvent }
        TileRows(labels: labels.map(text)) { i in
            let k = labels[i]
            Button {
                Analytics.tap("event_" + k)
                Diag.log("events", "action", ["what": k])
                if k == "calendar" { calendar = true } else if k == "share" { sharing = true }
                else if list.count == 1 { send(e, list[0], words) } else { groups = true }
            } label: { TileLabel(symbol: k == "calendar" ? "calendar.badge.plus" : k == "group" ? (sent ? "checkmark" : "person.3.fill") : "square.and.arrow.up", label: text(k), reply: false) }
                .buttonStyle(TilePress()).accessibilityIdentifier("event_" + k)
                .disabled(k == "group" && sent)
        }
    }

    private func send(_ e: SkiEvent, _ g: SkiGroup, _ words: EventWords) {
        if model.messages.sendText(words.message(e: e), toGroup: g.id) {
            sent = true
            // Another group can have it too, in a moment.
            Task { try? await Task.sleep(for: .seconds(3)); sent = false }
        }
    }

    private func message(_ m: EventMessage, _ at: String, _ sp: Speech) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(m.text).font(.body(16)).foregroundStyle(CardColor.ink).fitLines(nil).padding(.trailing, 16)
            HStack(spacing: 8) {
                Text(at).font(.body(13)).foregroundStyle(CardColor.muted).fitLines(nil).frame(maxWidth: .infinity, alignment: .leading)
                if reported.contains(m.id) {
                    Text(sp.texts.reportedTitle).font(.body(15, .heavy)).foregroundStyle(CardColor.muted)
                        .padding(.horizontal, 16).frame(minHeight: 48)
                } else {
                    // Hardly ever used, so it's behind the dots.
                    Menu {
                        Button { Analytics.tap("event_report_message"); report(m.id) } label: { Label(sp.texts.reportMessage, systemImage: "flag") }
                    } label: {
                        Image(systemName: "ellipsis").font(.system(size: 17, weight: .bold)).foregroundStyle(CardColor.muted)
                            .frame(width: 48, height: 48).contentShape(Rectangle())
                    }
                    .accessibilityLabel(sp.texts.moreTab).accessibilityIdentifier("message_more")
                }
            }
        }
        .padding(.leading, 16).padding(.top, 11)
    }

    private func report(_ id: String) {
        Task { if await model.events.report(message: id) { reported.insert(id) } else { notReported = true } }
    }

    private func fact(_ name: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(name).font(.body(13, .bold)).foregroundStyle(CardColor.muted)
            Text(value).font(.body(16, .bold)).foregroundStyle(CardColor.ink).fitLines(nil)
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.vertical, 11)
        .accessibilityElement(children: .combine)
    }

    private func maps(_ pin: EventPin, _ name: String) {
        var c = URLComponents(string: "https://maps.apple.com/")!
        c.queryItems = [URLQueryItem(name: "ll", value: "\(pin.lat),\(pin.lon)"), URLQueryItem(name: "q", value: name)]
        if let url = c.url { openURL(url) }
    }
}

/// iOS's own "New event" sheet, filled in. It adds only what the person confirms there, so Pistio never reads or asks for the calendar.
private struct AddToCalendar: UIViewControllerRepresentable {
    let entry: CalendarEntry
    let done: () -> Void

    func makeUIViewController(context: Context) -> EKEventEditViewController {
        let store = EKEventStore(), e = EKEvent(eventStore: store), vc = EKEventEditViewController()
        e.title = entry.title
        e.location = entry.place
        e.url = URL(string: entry.notes)
        e.isAllDay = entry.allDay
        if entry.allDay {
            // Whole days are dates, the same wherever the phone is.
            e.startDate = Self.day(entry.firstDayUtc)
            e.endDate = Self.day(entry.afterLastDayUtc - 86_400)
        } else {
            e.startDate = entry.startsAt.date
            e.endDate = entry.endsAt.date
            e.timeZone = TimeZone(identifier: entry.tz)
        }
        vc.eventStore = store
        vc.event = e
        vc.editViewDelegate = context.coordinator
        return vc
    }
    func updateUIViewController(_ vc: EKEventEditViewController, context: Context) {}
    func makeCoordinator() -> Coordinator { Coordinator(done: done) }

    private static func day(_ utc: Double) -> Date {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let d = calendar.dateComponents([.year, .month, .day], from: utc.date)
        calendar.timeZone = .current
        return calendar.date(from: d) ?? utc.date
    }

    final class Coordinator: NSObject, EKEventEditViewDelegate {
        let done: () -> Void
        init(done: @escaping () -> Void) { self.done = done }
        func eventEditViewController(_ controller: EKEventEditViewController, didCompleteWith action: EKEventEditViewAction) {
            let added = action == .saved
            Task { @MainActor in Diag.log("events", "calendar", ["added": added]) }
            done()
        }
    }
}

/// The organizer's page, inside the app.
private struct SafariView: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> SFSafariViewController { SFSafariViewController(url: url) }
    func updateUIViewController(_ vc: SFSafariViewController, context: Context) {}
}
