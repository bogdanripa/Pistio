import MapKit
import Shared
import SwiftUI

/// What a preview draws on the map: where it goes, where it would start, the way between them.
struct PreviewOverlay: MapContent {
    let p: PreviewDrawing
    let ways: [String: MapWay]
    let focus: Int?

    var body: some MapContent {
        // The slope or lift the question is about.
        if p.step == .ask, let id = p.wayId, let way = ways[id] {
            MapPolyline(coordinates: way.geometry.map(\.cl))
                .stroke(Color.brandTeal.opacity(0.6), style: StrokeStyle(lineWidth: 14, lineCap: .round, lineJoin: .round))
        }
        if let route = p.route { RouteOverlay(route: route, ways: ways, focus: focus) }
        Annotation("", coordinate: p.destination.cl, anchor: .bottom) { RoutePin(start: false).accessibilityHidden(true) }
        // Where it would really start, when the spot under the pin isn't on a slope.
        if let snap = p.snap {
            Annotation("", coordinate: snap.cl, anchor: .center) {
                Circle().fill(Color.brandTeal).frame(width: 12, height: 12).padding(3)
                    .background(Circle().fill(.white)).padding(2).background(Circle().fill(Color.brandNavy)).accessibilityHidden(true)
            }
        }
        if let start = p.start {
            Annotation("", coordinate: start.cl, anchor: .bottom) { RoutePin(start: true).accessibilityHidden(true) }
        }
    }
}

/// The ends of a previewed route: teal with a dot where it starts, navy with a flag where it goes. The tail's tip is the spot.
struct RoutePin: View {
    let start: Bool
    static let size = CGSize(width: 40, height: 52)

    var body: some View {
        ZStack(alignment: .top) {
            Triangle().fill(.white).frame(width: 18, height: 18).frame(maxHeight: .infinity, alignment: .bottom)
            Circle().fill(start ? Color.brandTeal : Color.brandNavy).padding(3).background(Circle().fill(.white)).frame(width: 40, height: 40)
                .overlay {
                    if start { Circle().fill(Color.brandNavy).frame(width: 12, height: 12) }
                    else { Image(systemName: "flag.fill").font(.system(size: 15, weight: .bold)).foregroundStyle(.white) }
                }
        }
        .frame(width: Self.size.width, height: Self.size.height)
        .compositingGroup()
        .shadow(color: .black.opacity(0.35), radius: 3, y: 1.5)
    }

    private struct Triangle: Shape {
        func path(in r: CGRect) -> Path {
            Path { p in
                p.move(to: CGPoint(x: r.minX, y: r.minY))
                p.addLine(to: CGPoint(x: r.maxX, y: r.minY))
                p.addLine(to: CGPoint(x: r.midX, y: r.maxY))
                p.closeSubpath()
            }
        }
    }
}

/// The preview over the Ski map, and what makes it start again or end. Its own modifier: SkiView's chain is as long as
/// the compiler can take.
struct PreviewLayer: ViewModifier {
    @Environment(AppModel.self) private var model
    @Binding var camera: MapCameraPosition
    @Binding var poi: PointOfInterest?
    @Binding var focus: Int?

    func body(content: Content) -> some View {
        content
            .overlay {
                if let p = model.previews.state {
                    PreviewScreen(p: p, camera: $camera, poi: $poi, focus: $focus).transition(.opacity)
                }
            }
            .onChange(of: model.fromAfar, initial: true) { _, afar in model.previews.preview.atResort(here: !afar) }
            .onChange(of: model.settings.routePrefs) { _, _ in model.previews.preview.refresh() }
            .onChange(of: Connectivity.shared.online) { _, _ in model.previews.preview.refresh() }
    }
}

/// Previewing a route from afar (issue 227): the question, the start under a pin that stays still while the map moves,
/// the route. One panel at the bottom; nothing here starts guidance.
private struct PreviewScreen: View {
    @Environment(AppModel.self) private var model
    @Environment(\.accessibilityReduceMotion) private var still
    @Environment(\.dynamicTypeSize) private var typeSize
    let p: PreviewState
    @Binding var camera: MapCameraPosition
    @Binding var poi: PointOfInterest?
    @Binding var focus: Int?
    /// Frames on the screen (`.global`).
    @State private var whole = CGRect.zero
    @State private var panel = CGRect.zero
    @State private var hint = CGRect.zero
    @State private var pin: CGPoint?
    @State private var steps = false
    @State private var detent = PresentationDetent.medium
    @State private var arrows = false
    @State private var confirmed = 0
    /// The view the question was asked over: Cancel goes back to it.
    @State private var before: MapCamera?

    private var preview: RoutePreview { model.previews.preview }
    private var sp: Speech { model.speech }

    var body: some View { trackedBody.tracked("PreviewScreen") }

    private var trackedBody: some View {
        ZStack(alignment: .bottom) {
            Color.clear.allowsHitTesting(false).onFrame { whole = $0 }
            if let pin, p.step == .pick { startPin(pin).allowsHitTesting(false) }
            VStack(spacing: 0) {
                if p.step == .pick { hintBubble }
                // The panel's words scroll before it covers the last strip of map.
                Spacer(minLength: p.step == .pick ? 0 : 72)
                if p.step == .pick { mapButtons }
                // Chosen for the panel as a whole: a stack shares its room out between its parts, and words that can shrink
                // got less than they needed with half the map still free above them.
                ViewThatFits(in: .vertical) {
                    step(scroll: false)
                    step(scroll: true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .nightPanel()
                .onFrame { panel = $0 }
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier("previewPanel")
                .layoutPriority(1)
            }
            // As the map's other cards: bigger than this they would cover the whole map. The steps follow every size.
            .dynamicTypeSize(...(whole.height < 640 ? DynamicTypeSize.xxxLarge : .accessibility1))
        }
        .sensoryFeedback(.success, trigger: confirmed)
        .onAppear { if p.step == .ask { before = model.previews.camera.seen } }
        .onDisappear { model.previews.camera.pin = nil; focus = nil }
        .task(id: p.step) { await place() }
        .task(id: framed) { await frameRoute() }
        .onChange(of: focus) { _, leg in look(at: leg) }
        .sheet(isPresented: $steps, onDismiss: { focus = nil }) { stepsSheet }
    }

    // MARK: the camera

    private func go(_ to: MapCameraPosition?) {
        guard let to else { return }
        withAnimation(still ? nil : .easeInOut(duration: 0.5)) { camera = to }
    }

    /// Once the panel of this step has its place, and the card it was asked from has gone.
    private func place() async {
        if p.step != .pick { pin = nil; model.previews.camera.pin = nil }
        if p.step == .show { return }
        steps = false
        try? await Task.sleep(for: .milliseconds(p.step == .ask ? 600 : 250))
        guard !Task.isCancelled else { return }
        let map = model.previews.camera
        if p.step == .ask {
            // The destination under the panel, or off the screen: into view.
            let clear = CGRect(x: whole.minX, y: whole.minY + 56, width: whole.width, height: max(panel.minY - whole.minY - 56, 1))
            if let at = map.point(p.destination), clear.contains(at) { return }
            go(map.put(p.destination, at: CGPoint(x: clear.midX, y: clear.minY + clear.height * 0.6), widest: 12))
        } else {
            let at = CGPoint(x: whole.midX, y: (hint.maxY + panel.minY) / 2 + RoutePin.size.height / 2)
            pin = at
            go(map.aim(p.pickAt, at: at))
        }
    }

    /// Changes when there's something else to show whole.
    private var framed: String {
        guard p.step == .show else { return "" }
        let r = p.route
        return "\(p.start?.at.latitude ?? 0) \(p.start?.at.longitude ?? 0) \(r?.geometry.count ?? 0) \(r?.distance ?? 0) \(steps) \(Int(panel.minY / 40))"
    }

    private func frameRoute() async {
        guard p.step == .show, !steps else { return }
        try? await Task.sleep(for: .milliseconds(250))
        guard !Task.isCancelled else { return }
        go(model.previews.camera.frame(p.frame, in: CGRect(x: whole.minX, y: whole.minY, width: whole.width, height: max(panel.minY - whole.minY, 80))))
    }

    /// A tapped step above the sheet; tapped again, the whole way.
    private func look(at leg: Int?) {
        guard steps, let route = p.route else { return }
        var points = p.frame
        if let leg {
            let legs = Itinerary.shared.legs(route: route, ways: model.map?.ways ?? [:], sp: sp)
            if leg < legs.count { points = Array(route.geometry[Int(legs[leg].startIndex)...min(Int(legs[leg].endIndex), route.geometry.count - 1)]) }
        }
        go(model.previews.camera.frame(points, in: CGRect(x: whole.minX, y: whole.minY, width: whole.width, height: whole.height * 0.5)))
    }

    private func cancel() {
        if let before { go(.camera(before)) }
        let (way, place) = (p.wayId, p.poiId)
        preview.cancel()
        // Back to the card they came from, over the same map.
        if let way, let w = model.map?.ways[way] {
            model.previews.holdCamera = true
            model.selectedWay = w
        } else if let place { poi = model.map?.pointsOfInterest.first { $0.id == place } }
    }

    // MARK: over the map

    private var hintBubble: some View {
        Text(p.hint(sp: sp)).font(.body(16, .semibold)).foregroundStyle(.white).fitLines(nil)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 18).padding(.vertical, 14)
            .background(Color.brandNavy.opacity(0.94), in: RoundedRectangle(cornerRadius: 20))
            .padding(.horizontal, 12).padding(.top, 8)
            .onFrame { hint = $0 }
            .accessibilityIdentifier("previewHint")
            .onChange(of: p.spot) { _, spot in if spot == .tooFar { AccessibilityNotification.Announcement(p.hint(sp: sp)).post() } }
    }

    /// Its tip stays on one point of the screen, and lifts off a little while the map moves under it.
    private func startPin(_ at: CGPoint) -> some View {
        GeometryReader { g in
            let o = g.frame(in: .global).origin
            Circle().fill(Color.brandNavy.opacity(0.55)).frame(width: 8, height: 8).position(x: at.x - o.x, y: at.y - o.y)
            RoutePin(start: true)
                .position(x: at.x - o.x, y: at.y - o.y - RoutePin.size.height / 2)
                .offset(y: p.spot == .moving && !still ? -10 : 0)
                .animation(.spring(response: 0.25, dampingFraction: 0.6), value: p.spot == .moving)
        }
        .accessibilityHidden(true)
    }

    /// Zoom, and the map moved by buttons for those who can't drag it: the arrows open around their button.
    private var mapButtons: some View {
        HStack(alignment: .bottom) {
            VStack(spacing: 0) {
                if arrows { mapButton("chevron.up", sp.texts.previewMoveUp, "previewUp") { go(model.previews.camera.pan(0, -48)) } }
                HStack(spacing: 0) {
                    if arrows { mapButton("chevron.left", sp.texts.previewMoveLeft, "previewLeft") { go(model.previews.camera.pan(-48, 0)) } }
                    mapButton("arrow.up.and.down.and.arrow.left.and.right", sp.texts.previewMoveArrows, "previewArrows", on: arrows) { withAnimation(.snappy) { arrows.toggle() } }
                    if arrows { mapButton("chevron.right", sp.texts.previewMoveRight, "previewRight") { go(model.previews.camera.pan(48, 0)) } }
                }
                if arrows { mapButton("chevron.down", sp.texts.previewMoveDown, "previewDown") { go(model.previews.camera.pan(0, 48)) } }
            }
            Spacer(minLength: 0)
            VStack(spacing: 8) {
                mapButton("plus", sp.texts.previewZoomIn, "previewZoomIn") { go(model.previews.camera.zoom(2)) }
                mapButton("minus", sp.texts.previewZoomOut, "previewZoomOut") { go(model.previews.camera.zoom(0.5)) }
            }
        }
        .padding(.horizontal, 12).padding(.vertical, 10)
    }

    private func mapButton(_ icon: String, _ says: String, _ id: String, on: Bool = false, tap: @escaping () -> Void) -> some View {
        Button { Analytics.previewTap(id); tap() } label: {
            Image(systemName: icon).font(.system(size: 18, weight: .bold)).foregroundStyle(on ? Color.brandNavy : .white)
                .frame(width: 48, height: 48).background(on ? Color.brandTeal : Color.brandNavy.opacity(0.88), in: Circle())
        }
        .buttonStyle(TilePress())
        .accessibilityLabel(says).accessibilityIdentifier(id)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    // MARK: the panel

    @ViewBuilder private func step(scroll: Bool) -> some View {
        switch p.step {
        case .ask: ask(scroll: scroll)
        case .pick: pick(scroll: scroll)
        default: show(scroll: scroll)
        }
    }

    private func ask(scroll: Bool) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 8) {
                Words(scroll: scroll) {
                    Text(p.title(sp: sp)).font(.body(21, .bold)).foregroundStyle(.white).fitLines(nil).fixedSize(horizontal: false, vertical: true)
                        .accessibilityAddTraits(.isHeader).accessibilityIdentifier("previewAsk")
                    Text(p.intro(sp: sp)).font(.body(15)).foregroundStyle(.white.opacity(0.8)).fitLines(nil).fixedSize(horizontal: false, vertical: true)
                }
                close { cancel() }
            }.layoutPriority(-1)
            ignoreClosed
            primary(sp.texts.previewChooseStart, "previewChoose") { preview.choose() }
        }
    }

    private func pick(scroll: Bool) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 8) {
                Words(scroll: scroll) {
                    end(sp.texts.previewStart, p.startLine(sp: sp), .brandTeal, "previewStart")
                    // With the arrows open on a short phone there's only room for the start; the flag is on the map.
                    if !(arrows && whole.height < 640 && typeSize >= .xxLarge) { end(sp.texts.previewDestination, sentence(p.destinationName(sp: sp)), .white, "previewDestination") }
                }
                close { cancel() }
            }.layoutPriority(-1)
            primary(sp.texts.previewGetDirections, "previewDirections", enabled: p.spot == .ready) { confirmed += 1; preview.confirm() }
        }
    }

    /// "START / Near Chalet Kaya".
    private func end(_ label: String, _ name: String, _ color: Color, _ id: String) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(label.uppercased()).font(.body(11, .bold)).tracking(1.2).foregroundStyle(color.opacity(0.85))
            Text(name).font(.body(17, .bold)).foregroundStyle(.white).fitLines(nil).fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine).accessibilityIdentifier(id)
    }

    private func show(scroll: Bool) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            // The way out stays in its corner while the words under it scroll.
            HStack(alignment: .top, spacing: 8) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(sp.texts.previewLabel.uppercased()).font(.body(12, .bold)).tracking(1.5).foregroundStyle(Color.brandTeal).accessibilityIdentifier("previewLabel")
                    if let route = p.route {
                        Text(RouteAdvice.shared.about(seconds: route.duration)).font(.display(30)).foregroundStyle(.white).fitLines(1, scale: 0.6).accessibilityIdentifier("previewTime")
                    } else { destination }
                }
                Spacer(minLength: 0)
                close { preview.done() }
            }
            Words(scroll: scroll) { routeWords }.layoutPriority(-1) // the buttons first, then the words get all that's left
            // Never scrolled away: it's what they compare with. No way there with closures counted: the big button turns it back on.
            if p.problem != .closedNow { ignoreClosed }
            routeButtons
        }
    }

    @ViewBuilder private var routeWords: some View {
        if let route = p.route {
            line(RouteAdvice.shared.detailLine(route: route, sp: sp), .white, .bold)
            if let t = p.closedWarning(sp: sp) { line("⚠ " + t, Self.amber).accessibilityIdentifier("previewClosedWarning") }
        }
        if p.route != nil { destination }
        line(p.fromLine(sp: sp), .white.opacity(0.8)).accessibilityIdentifier("previewFrom")
        if let route = p.route {
            if let t = RouteAdvice.shared.avoidedLine(route: route, sp: sp) { line("⚠ " + t, Self.amber) }
            if let t = RouteAdvice.shared.closedLine(route: route, sp: sp) { line("⚠ " + t, Self.amber) }
        } else if p.working {
            HStack(spacing: 10) { ProgressView().tint(Color.brandTeal); line(sp.texts.previewWorking, .white) }.padding(.vertical, 6)
        }
        if let t = p.problemLine(sp: sp) { line(t, Self.amber, .bold).padding(.vertical, 4).accessibilityIdentifier("previewProblem") }
        if let t = p.liveNote(sp: sp) { line(t, .white.opacity(0.7)).accessibilityIdentifier("previewLiveNote") }
        if p.arrived { line(sp.texts.previewYoureHere, .brandTeal, .bold) }
    }

    /// Under the time; beside the X while there is none.
    private var destination: some View {
        Text(sentence(p.destinationName(sp: sp))).font(.body(17, .bold)).foregroundStyle(.white).fitLines(nil).fixedSize(horizontal: false, vertical: true)
    }

    private func close(_ tap: @escaping () -> Void) -> some View {
        Button { Analytics.previewTap("preview_close"); tap() } label: {
            Image(systemName: "xmark").font(.system(size: 16, weight: .bold)).foregroundStyle(.white)
                .frame(width: 36, height: 36).background(.white.opacity(0.14), in: Circle())
                .frame(width: 48, height: 48).contentShape(Rectangle())
        }
        .buttonStyle(TilePress())
        .accessibilityLabel(sp.texts.close).accessibilityIdentifier("previewClose")
        .padding(.top, -10).padding(.trailing, -10)
    }

    /// The next thing they'd want: the real way, now that they're here; the way out of a problem; the steps.
    /// Another start is offered only where this one leads nowhere.
    @ViewBuilder private var routeButtons: some View {
        let another = p.problem == .samePlace || p.problem == .noWay
        if p.arrived { primary(sp.texts.previewNavigateNow, "previewNavigate") { model.navigateFromPreview() } }
        if p.problem == .closedNow {
            primary(sp.texts.previewUseClosed, "previewUseClosed") { preview.useClosed() }
        } else if another {
            primary(sp.texts.previewChangeStart, "previewChange") { preview.changeStart() }
        } else if p.problem != nil {
            primary(sp.texts.tryAgain, "previewRetry") { preview.retry() }
        } else if p.arrived {
            second(sp.texts.previewShowSteps, "previewShowSteps") { steps = true }.disabled(p.route == nil)
        } else {
            primary(sp.texts.previewShowSteps, "previewShowSteps", enabled: p.route != nil) { steps = true }
        }
        if p.routes.count > 1 {
            second(sp.texts.previewOtherWay, "previewOtherWay") { preview.choose(way: (p.chosen + 1) % Int32(p.routes.count)) }
        }
    }

    private static let amber = Color(red: 1, green: 196 / 255, blue: 107 / 255)

    private func line(_ text: String, _ color: Color, _ weight: Font.Weight = .medium) -> some View {
        Text(text).font(.body(15, weight)).foregroundStyle(color).fitLines(nil).fixedSize(horizontal: false, vertical: true)
    }

    private var ignoreClosed: some View {
        Toggle(isOn: Binding(get: { p.ignoreClosed }, set: { preview.ignoreClosed(on: $0) })) {
            Text(sp.texts.previewIgnoreClosed).font(.body(15, .semibold)).foregroundStyle(.white).fitLines(nil).fixedSize(horizontal: false, vertical: true)
        }
        .tint(Color.brandTeal).frame(minHeight: 52).padding(.trailing, 2)
        .accessibilityIdentifier("previewIgnoreClosed")
    }

    private func primary(_ label: String, _ id: String, enabled: Bool = true, tap: @escaping () -> Void) -> some View {
        Button { Analytics.previewTap(id); tap() } label: {
            Text(label).font(.body(18, .bold)).foregroundStyle(enabled ? Color.brandNavy : .white.opacity(0.6)).multilineTextAlignment(.center)
                .padding(.horizontal, 16).padding(.vertical, 8).frame(maxWidth: .infinity, minHeight: 56)
                .background(enabled ? Color.brandTeal : .white.opacity(0.16), in: Capsule())
        }
        .buttonStyle(TilePress()).disabled(!enabled).accessibilityIdentifier(id)
    }

    private func second(_ label: String, _ id: String, tap: @escaping () -> Void) -> some View {
        Button { Analytics.previewTap(id); tap() } label: {
            Text(label).font(.body(16, .bold)).foregroundStyle(.white).padding(.horizontal, 18).frame(maxWidth: .infinity, minHeight: 48)
                .overlay(Capsule().stroke(.white.opacity(0.6), lineWidth: 1.5)).contentShape(Capsule())
        }
        .buttonStyle(TilePress()).accessibilityIdentifier(id)
    }

    // MARK: the steps

    private var stepsSheet: some View {
        NavigationStack {
            List { BrandRows {
                if let route = p.route {
                    Section {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(sp.texts.previewLabel.uppercased()).font(.body(12, .bold)).tracking(1.5).foregroundStyle(Color.brandLink)
                            Text(sentence(p.destinationName(sp: sp))).font(.body(20, .bold)).foregroundStyle(Color.brandInk).fixedSize(horizontal: false, vertical: true)
                            Text(p.fromLine(sp: sp)).font(.subheadline).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                        }
                        if let t = p.closedWarning(sp: sp) {
                            Label(t, systemImage: "exclamationmark.triangle.fill").font(.subheadline).foregroundStyle(.orange)
                        }
                    }
                    // They've just read this: the room is for the steps, which follow every size.
                    .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                    Section { RouteStepsView(route: route, focus: $focus, closedNow: { p.isClosed(leg: $0) }) }
                }
            } }
            .brandList()
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { Analytics.previewTap("preview_steps_close"); steps = false } label: { Image(systemName: "xmark").fontWeight(.bold) }
                        .accessibilityLabel(sp.texts.close).accessibilityIdentifier("previewStepsClose")
                }
            }
        }
        .presentationDetents([.medium, .large], selection: $detent)
        .presentationBackgroundInteraction(.enabled(upThrough: .medium))
        // Reading on keeps the map above the steps: only the handle makes the sheet taller.
        .presentationContentInteraction(.scrolls)
        // Half open it's glass, and the grey line on top can't be read over the dark card.
        .presentationBackground(Color.brandPage)
        .accessibilityIdentifier("previewSteps")
        // Half the screen has no room for a step under the heading at the largest sizes.
        .onAppear { detent = typeSize.isAccessibilitySize ? .large : .medium }
    }
}

/// The words of a step: whole, or in what's left of the panel's room, where they scroll and the buttons under them stay.
private struct Words<Content: View>: View {
    let scroll: Bool
    @ViewBuilder let content: Content
    private static var fade: CGFloat { 28 }

    var body: some View {
        if scroll {
            ScrollView { words.padding(.bottom, Self.fade) }
                .accessibilityIdentifier("previewWordsScroll")
                .frame(minHeight: 64)
                // More below: the last line fades out instead of being cut.
                .mask {
                    VStack(spacing: 0) {
                        Color.black
                        LinearGradient(colors: [.black, .clear], startPoint: .top, endPoint: .bottom).frame(height: Self.fade)
                    }
                }
        } else {
            words
        }
    }

    private var words: some View {
        VStack(alignment: .leading, spacing: 4) { content }.frame(maxWidth: .infinity, alignment: .leading)
    }
}

private extension View {
    /// Tells where this is on the screen, now and whenever that changes.
    func onFrame(_ tell: @escaping (CGRect) -> Void) -> some View {
        background(GeometryReader { g in Color.clear.onChange(of: g.frame(in: .global), initial: true) { _, f in tell(f) } })
    }
}
