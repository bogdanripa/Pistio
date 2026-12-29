import SwiftUI
import MapKit
import Shared

/// Smart Meet Up: pick friends, pick (or get a recommended) meeting point, and everyone gets
/// their own ordered slopes/lifts and ETA. Plans refresh live; the agreed meeting point never
/// moves silently — the group is told and a new point is only proposed.
struct MeetUpView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    /// The group it was opened from (nil: Friends): already picked when it opens.
    var crew: [String]? = nil
    @State private var selected: Set<String> = []
    @State private var picked = false
    @State private var destination: String = Self.recommend
    @State private var options: [MeetUpPlan] = []
    @State private var plan: MeetUpPlan?
    @State private var alerts: [String] = []
    @State private var expanded: String?
    @State private var stretch = LineNet.stretch(zoom: 13)

    static let recommend = "__recommend__"
    static let meID = "me"

    var body: some View { trackedBody.tracked("MeetUpView") }

    @ViewBuilder private var trackedBody: some View {
        NavigationStack {
            List { BrandRows {
                if model.map == nil {
                    ContentUnavailableView(texts.noSkiAreaLoaded, systemImage: "mountain.2",
                                           description: Text(texts.opensWhenYoureAtA))
                } else if let plan {
                    activePlan(plan)
                } else {
                    setup
                }
            } }
            .brandList()
            .font(.body(16))
            .navigationTitle(texts.meetUp)
            .toolbar { Button(texts.done) { Analytics.tap("meet_up_done"); dismiss() } }
            .task(id: plan?.meetingNode) { await liveUpdates() }
            // Whoever is out here with me is picked already; tap someone to leave them out.
            .onChange(of: model.friends.friends.isEmpty, initial: true) { _, none in
                guard !none, !picked else { return }
                picked = true
                for f in model.friends.friends where !f.sharingPaused && !f.isStale() && (crew?.contains(f.id) ?? true) { selected.insert(f.id) }
            }
        }
    }

    // MARK: Setup

    @ViewBuilder private var setup: some View {
        Section(texts.whosMeeting) {
            HStack {
                Label("\(model.settings.displayName) " + texts.you2, systemImage: "person.fill")
                Spacer()
                Text(model.settings.ability.label).foregroundStyle(.secondary)
            }
            // Sharing turned off: no place to route from.
            ForEach(model.friends.friends.filter { !$0.sharingPaused }) { f in
                Button { Analytics.tap("meet_up_friend", ["on": !selected.contains(f.id)]); toggle(f.id) } label: {
                    HStack {
                        Image(systemName: selected.contains(f.id) ? "checkmark.circle.fill" : "circle")
                            .font(.system(size: 22)).foregroundStyle(selected.contains(f.id) ? Color.brandLink : .secondary)
                        VStack(alignment: .leading) {
                            Text(f.name)
                            Text(friendStatus(f)).font(.body(13)).foregroundStyle(f.isStale() ? .orange : .secondary)
                        }
                        Spacer()
                        Text(f.ability.label).foregroundStyle(.secondary)
                    }
                }
                .buttonStyle(.plain)
            }
            if model.friends.isDemo {
                Text(texts.demoFriendsLiveSharingNeeds).font(.body(13)).foregroundStyle(.secondary)
            }
        }
        Section(texts.whereLabel) {
            Picker(texts.meetingPoint, selection: $destination) {
                Text(texts.recommendTheBestSpot).tag(Self.recommend)
                ForEach(model.map?.pointsOfInterest ?? []) { poi in
                    Text(model.speech.poiName(poi: poi, map: model.map)).tag(poi.id)
                }
            }
            .pickerStyle(.navigationLink)
        }
        Section {
            Button { Analytics.tap("meet_up_plan"); makePlan() } label: {
                Text(texts.planMeetUp).font(.body(17, .bold)).frame(maxWidth: .infinity, minHeight: 40)
            }
            .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).tint(.brandBlue)
            .disabled(selected.isEmpty || model.recorder.lastPoint == nil)
            .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
        } footer: {
            if model.recorder.lastPoint == nil { Text(texts.waitingForYourGpsPosition) }
        }
        if !options.isEmpty {
            Section(texts.suggestedMeetingPoints) {
                ForEach(options, id: \.meetingNode) { o in
                    Button { Analytics.tap("meet_up_option"); adopt(o) } label: {
                        VStack(alignment: .leading) {
                            Text(o.meetingName).font(.body(16, .bold))
                            Text(texts.everyoneThereIn + " \(Format.duration(o.latestArrival))")
                                .font(.body(13)).foregroundStyle(.secondary)
                        }
                    }
                }
            }
        }
    }

    // MARK: Active plan

    @ViewBuilder private func activePlan(_ plan: MeetUpPlan) -> some View {
        Section {
            VStack(alignment: .leading, spacing: 4) {
                Text(plan.meetingName).font(.body(20, .bold))
                Text(texts.everyoneThereBy + " \(Format.time(Date().addingTimeInterval(plan.latestArrival)))")
                    .foregroundStyle(.secondary)
            }
            AwayMap {
            GeometryReader { geo in
            Map(initialPosition: .automatic) {
                if let map = model.map {
                    if let layers = MapLayerCache.shared.layers(for: map) { ResortOverlay(layers: layers, zoom: 13, stretch: stretch) }
                    Marker(plan.meetingName, systemImage: "flag.checkered", coordinate: map.nodes[Int(plan.meetingNode)].cl)
                }
                ForEach(Array(plan.routes.keys.sorted()), id: \.self) { id in
                    MapPolyline(coordinates: plan.routes[id]!.geometry.map(\.cl))
                        .stroke(color(for: id), lineWidth: 5)
                }
            }
            .environment(\.colorScheme, .light) // the map is light in dark mode too
            .onMapCameraChange(frequency: .onEnd) { ctx in
                stretch = LineNet.stretch(zoom: MapZoom.of(ctx.region, width: geo.size.width))
            }
            }
            }
            .frame(height: 260)
            .listRowInsets(EdgeInsets())
        }
        ForEach(alerts, id: \.self) { a in
            Label(a, systemImage: "bell.badge").foregroundStyle(.orange)
        }
        Section(texts.routes) {
            ForEach(participants, id: \.id) { p in
                if let route = plan.routes[p.id] {
                    DisclosureGroup(isExpanded: Binding(get: { expanded == p.id },
                                                        set: { expanded = $0 ? p.id : nil })) {
                        RouteStepsView(route: route)
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            HStack {
                                Circle().fill(color(for: p.id)).frame(width: 10, height: 10)
                                Text(p.displayName).font(.body(16, .bold))
                                Spacer()
                                Text("ETA \(Format.time(Date().addingTimeInterval(route.duration)))").monospacedDigit()
                            }
                            Text(route.summary.isEmpty ? texts.alreadyThere : route.summary)
                                .font(.body(13)).foregroundStyle(.secondary)
                        }
                    }
                }
            }
            ForEach(plan.unreachable, id: \.self) { id in
                Label(texts.cantReachThisPointWith(nameOf: name(id)),
                      systemImage: "exclamationmark.triangle").foregroundStyle(.red)
            }
        }
        Section {
            if let mine = plan.routes[Self.meID] {
                Button(texts.takeMeThere) {
                    Analytics.tap("meet_up_go")
                    model.navigator.follow(mine, title: plan.meetingName)
                    model.selectedTab = .ski
                }
            }
            Button(texts.suggestADifferentMeetingPoint) { Analytics.tap("meet_up_other_place"); proposeNewPoint() }
            Button(texts.endMeetUp, role: .destructive) { Analytics.tap("meet_up_end"); self.plan = nil; alerts = [] }
        }
    }

    // MARK: Logic

    private var participants: [Participant] {
        var list: [Participant] = []
        if let me = model.recorder.lastPoint {
            list.append(Participant(id: Self.meID, displayName: model.settings.displayName,
                                    position: me.coordinate, profile: model.settings.profile, updatedAt: me.time))
        }
        list += model.friends.friends.filter { !$0.sharingPaused && selected.contains($0.id) }.map(\.participant)
        return list
    }

    private var planner: MeetUpPlanner? {
        guard let router = model.router else { return nil }
        router.speech = model.speech
        return MeetUpPlanner(router: router, conditions: model.conditions)
    }

    private func makePlan() {
        guard let planner else { return }
        alerts = []
        if destination == Self.recommend {
            options = PistioCore.shared.recommend(planner: planner, group: participants)
            if options.isEmpty { alerts = [texts.noMeetingPointIsReachable] }
        } else if let poi = model.map?.pointsOfInterest.first(where: { $0.id == destination }) {
            adopt(planner.plan(group: participants, node: poi.nodeId, name: model.speech.poiName(poi: poi, map: model.map)))
        }
    }

    private func adopt(_ p: MeetUpPlan) {
        plan = p
        options = []
    }

    private func proposeNewPoint() {
        guard let planner, let current = plan else { return }
        let better = PistioCore.shared.recommend(planner: planner, group: participants)
            .first { $0.meetingNode != current.meetingNode }
        if let better, better.latestArrival + 120 < current.latestArrival {
            options = [better]
            plan = nil
            alerts = []
        } else {
            alerts.insert(texts.itIsStillTheQuickestPlace(meetingName: current.meetingName), at: 0)
        }
    }

    /// Re-plans to the *same* meeting point as people move, flags material ETA changes and
    /// stale positions. Never moves the meeting point on its own.
    private func liveUpdates() async {
        while !Task.isCancelled, plan != nil {
            try? await Task.sleep(for: .seconds(15))
            guard let old = plan, let planner else { continue }
            model.friends.refresh(around: model.map)
            let new = planner.plan(group: participants, node: old.meetingNode, name: old.meetingName)
            var notes: [String] = []
            for (id, route) in new.routes {
                if let before = old.routes[id]?.duration,
                   RouteProgress.companion.isMaterialChange(old: before, new: route.duration) {
                    let delta = Int(((route.duration - before) / 60).rounded())
                    notes.append("\(name(id)): ETA \(delta > 0 ? "+" : "")\(delta) min")
                }
            }
            for id in new.unreachable where old.routes[id] != nil {
                notes.append(texts.canNoLongerReachConsider(nameOf: name(id), meetingName: old.meetingName))
            }
            for p in planner.staleParticipants(group: participants) {
                notes.append(texts.sLocationIsOutOf(n: p.displayName))
            }
            plan = new
            alerts = notes
        }
    }

    private func toggle(_ id: String) {
        if selected.contains(id) { selected.remove(id) } else { selected.insert(id) }
    }

    private func name(_ id: String) -> String {
        id == Self.meID ? texts.you : model.friends.friends.first { $0.id == id }?.name ?? id
    }

    private func friendStatus(_ f: Friend) -> String {
        let place = f.currentWay.map { " · " + FriendCard.shared.wayWords(way: $0, sp: model.speech) } ?? ""
        let age = f.isStale() ? texts.lastSeenAt + " \(Format.time(f.updatedAt))" : f.activity.label
        return age + place
    }

    private func color(for id: String) -> Color {
        let palette: [Color] = [.brandTeal, .purple, .orange, .pink, .indigo, .mint]
        let ids = participants.map(\.id)
        return palette[(ids.firstIndex(of: id) ?? 0) % palette.count]
    }
}
