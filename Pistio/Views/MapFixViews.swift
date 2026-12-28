import SwiftUI
import Shared

/// A row that swipes left to a red "Not here": a short swipe shows the button, a long one does it. VoiceOver offers it
/// as an action. For rows in a scroll view; a `List` has its own swipe actions.
struct SwipeAway<Content: View>: View {
    let label: String
    let away: () -> Void
    let tap: () -> Void
    @ViewBuilder let content: () -> Content
    @State private var open = false
    @State private var drag: CGFloat = 0
    @State private var done = 0
    @ScaledMetric(relativeTo: .body) private var button: CGFloat = 112

    var body: some View {
        let reach = min(button, 180)
        let x = min(0, (open ? -reach : 0) + drag)
        content()
            .contentShape(Rectangle())
            .onTapGesture { if open { withAnimation(.snappy) { open = false } } else { Analytics.tap("spot_row"); tap() } }
            .offset(x: x)
            .background(alignment: .trailing) {
                if x < 0 {
                    ZStack(alignment: .trailing) {
                        Color.brandSignal
                        Button(action: { Analytics.tap("not_here", ["swiped": true]); go() }) {
                            Text(label).font(.body(15, .heavy)).foregroundStyle(Color.brandNight).multilineTextAlignment(.center)
                                .minimumScaleFactor(0.7).padding(.horizontal, 8)
                                .frame(width: reach).frame(maxHeight: .infinity).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("notHere")
                    }
                }
            }
            .clipped()
            .background(SidewaysPan(moved: { drag = $0 }, ended: { moved, width in
                let end = (open ? -reach : 0) + moved
                if end < -width * 0.6 { Analytics.tap("not_here", ["swiped": true, "whole": true]); go() } else { withAnimation(.snappy) { drag = 0; open = end < -reach / 2 } }
            }))
            .sensoryFeedback(.success, trigger: done)
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { tap() }
            .accessibilityAction(named: Text(label)) { Analytics.tap("not_here", ["swiped": false]); away() }
    }

    private func go() {
        done += 1
        withAnimation(.snappy) { drag = 0; open = false; away() }
    }
}

/// Sideways swipes that start on the view it's behind. It listens on the page's own scroll view and only begins when the
/// finger goes clearly sideways: a SwiftUI drag gesture on the row kept the page from scrolling from there.
private struct SidewaysPan: UIViewRepresentable {
    /// How far the finger is from where it began.
    let moved: (CGFloat) -> Void
    /// That when it's lifted, and how wide the row is.
    let ended: (CGFloat, CGFloat) -> Void

    func makeUIView(context: Context) -> Anchor { Anchor() }

    func updateUIView(_ view: Anchor, context: Context) {
        view.moved = moved
        view.ended = ended
    }

    final class Anchor: UIView, UIGestureRecognizerDelegate {
        var moved: (CGFloat) -> Void = { _ in }
        var ended: (CGFloat, CGFloat) -> Void = { _, _ in }
        private lazy var pan: UIPanGestureRecognizer = {
            let p = UIPanGestureRecognizer(target: self, action: #selector(panned))
            p.maximumNumberOfTouches = 1
            p.delegate = self
            return p
        }()

        override init(frame: CGRect) {
            super.init(frame: frame)
            isUserInteractionEnabled = false
        }

        required init?(coder: NSCoder) { fatalError("not from a nib") }

        override func didMoveToWindow() {
            super.didMoveToWindow()
            pan.view?.removeGestureRecognizer(pan)
            guard window != nil else { return }
            var page = superview
            while let p = page, !(p is UIScrollView) { page = p.superview }
            page?.addGestureRecognizer(pan)
        }

        override func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool {
            guard g === pan else { return super.gestureRecognizerShouldBegin(g) }
            let v = pan.velocity(in: self), t = pan.translation(in: self), at = pan.location(in: self)
            return abs(v.x) > abs(v.y) * 1.5 && bounds.contains(CGPoint(x: at.x - t.x, y: at.y - t.y))
        }

        @objc private func panned() {
            switch pan.state {
            case .began, .changed: moved(pan.translation(in: self).x)
            case .ended: ended(pan.translation(in: self).x, bounds.width)
            case .cancelled, .failed: ended(0, bounds.width)
            default: break
            }
        }
    }
}

/// What the map has at the end of a slope or lift, one line each: tap opens it, a swipe says it isn't there.
/// Under them, "Something missing?".
struct SpotRows: View {
    let rows: [SpotRow]
    let sp: Speech
    let pick: (MapWay) -> Void
    let away: (MapWay) -> Void
    let undo: (Contribution) -> Void
    let missing: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if !rows.isEmpty {
                VStack(spacing: 0) {
                    ForEach(Array(rows.enumerated()), id: \.element.key) { i, r in
                        if i > 0 { Divider().padding(.leading, 14) }
                        if let said = r.said {
                            line(r, undo: said)
                        } else if let w = r.ways.first {
                            SwipeAway(label: sp.texts.notHere, away: { away(w) }, tap: { pick(w) }) { line(r, undo: nil) }
                                .accessibilityIdentifier("spotRow")
                        }
                    }
                }
                .background(Color.brandCard)
                .clipShape(RoundedRectangle(cornerRadius: 18))
            }
            if rows.contains(where: { $0.said == nil }) { FixHint(text: sp.texts.notHereHint).padding(.horizontal, 4) }
            MissingLink(text: sp.texts.somethingMissing, action: { Analytics.tap("something_missing"); missing() }).padding(.horizontal, 4)
        }
    }

    private func line(_ r: SpotRow, undo said: Contribution?) -> some View {
        let gone = said != nil && r.missing == nil
        var back: (() -> Void)?
        if let said { back = { undo(said) } }
        return UndoRow(sp: sp, undo: back) {
            HStack(spacing: 10) {
                if let w = r.ways.first ?? r.missing?.way(id: "") { MiniBadge(way: w).opacity(gone ? 0.45 : 1) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(r.title).font(.body(15, .bold)).foregroundStyle(gone ? Color.secondary : Color.brandInk)
                        .fitName().multilineTextAlignment(.leading)
                    Text(r.detail).font(.body(13)).foregroundStyle(.secondary).fitLines(nil)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .padding(.horizontal, 14).padding(.vertical, 8)
        .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
        .background(Color.brandCard)
    }
}

private extension SpotRow {
    var key: String { (said?.id ?? "") + (ways.first?.id ?? "") }
}

/// A row with Undo beside it; under it at the accessibility text sizes, where a long name needs the whole width.
struct UndoRow<Content: View>: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    let sp: Speech
    let undo: (() -> Void)?
    @ViewBuilder let content: () -> Content

    var body: some View {
        let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 8))
        layout {
            content()
            if let undo {
                Button { Analytics.tap("fix_undo"); withAnimation(.snappy) { undo() } } label: {
                    Text(sp.texts.undo).font(.body(14, .heavy)).foregroundStyle(Color.brandLink)
                        .padding(.horizontal, 4).frame(minWidth: 48, minHeight: 48).contentShape(Rectangle())
                }
                .buttonStyle(.borderless) // its own tap in a list row
                .accessibilityIdentifier("fixUndo")
            }
        }
    }
}

struct FixHint: View {
    let text: String
    var body: some View { Text(text).font(.body(13)).foregroundStyle(.secondary).fitLines(nil) }
}

struct MissingLink: View {
    let text: String
    let action: () -> Void
    var body: some View {
        // usage: logged by the caller
        Button(action: action) {
            Label(text, systemImage: "plus").font(.body(14, .bold)).foregroundStyle(Color.brandLink)
                .multilineTextAlignment(.leading).frame(minHeight: 48).contentShape(Rectangle())
        }
        .buttonStyle(.borderless)
        .accessibilityIdentifier("somethingMissing")
    }
}

/// "What do you see?": a slope with its colour, or a lift with its kind, and what the sign says. `place` is where it starts,
/// as a sentence; nil when they aren't there, and then it's asked in words.
struct MissingSheet: View {
    @Environment(\.dismiss) private var dismiss
    let sp: Speech
    let place: String?
    let send: (MissingWay) -> Void
    @State private var lift = false
    @State private var colour: PisteDifficulty?
    @State private var kind: LiftType?
    @State private var label = ""
    @State private var note = ""

    var body: some View { trackedBody.tracked("MissingSheet") }

    private var ready: Bool {
        (lift ? kind != nil : colour != nil) && (place != nil || !note.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
    }

    private var trackedBody: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(sp.texts.somethingMissing.uppercased()).font(.body(12, .heavy)).tracking(1.5).foregroundStyle(Color.brandLink).fitLines(nil)
                        Text(sp.texts.whatDoYouSee.uppercased()).font(.display(30)).foregroundStyle(Color.brandInk)
                            .fitLines(nil).accessibilityAddTraits(.isHeader)
                        if let place { Text(place).font(.body(15, .semibold)).foregroundStyle(.secondary).fitLines(nil) }
                    }
                    ChipFlow(spacing: 10) {
                        pick(sp.texts.aSlopeChoice, on: !lift, .brandBlue, id: "missingSlope") { lift = false }
                        pick(sp.texts.aLiftChoice, on: lift, .brandBlue, id: "missingLift") { lift = true }
                    }
                    ChipFlow(spacing: 10) {
                        if lift {
                            ForEach([LiftType.chairLift, .gondola, .dragLift, .cableCar, .magicCarpet], id: \.self) { t in
                                pick(first(sp.liftKind(t: t)), on: kind == t, .brandBlue, id: "missingKind.\(t.name)") { kind = t }
                            }
                        } else {
                            ForEach([PisteDifficulty.novice, .easy, .intermediate, .advanced], id: \.self) { d in
                                pick(first(sp.colour(d: d)), on: colour == d, Color(argb: PisteMapStyle.shared.pisteColor(d: d)), dot: true,
                                     id: "missingColour.\(d.name)") { colour = d }
                            }
                        }
                    }
                    field(sp.texts.missingName, $label, limit: 60, lines: 1...3, name: true).accessibilityIdentifier("missingLabel")
                    if place == nil { field(sp.texts.missingWhere, $note, limit: 300, lines: 2...5).accessibilityIdentifier("missingNote") }
                    FixHint(text: place == nil ? sp.texts.missingFar : lift ? sp.texts.missingDrawsLift : sp.texts.missingDraws)
                    Button {
                        Analytics.tap("missing_send")
                        send(MissingWay(lift: lift, difficulty: lift ? nil : colour, liftType: lift ? kind : nil,
                                        label: label.trimmingCharacters(in: .whitespacesAndNewlines),
                                        note: note.trimmingCharacters(in: .whitespacesAndNewlines), placed: place != nil, line: []))
                        dismiss()
                    } label: {
                        Text(sp.texts.addToMap).font(.body(17, .heavy)).frame(maxWidth: .infinity, minHeight: 44)
                    }
                    .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).tint(.brandBlue).disabled(!ready)
                    .accessibilityIdentifier("missingSend")
                }
                .padding(.horizontal, 20).padding(.bottom, 24)
            }
            .scrollDismissesKeyboard(.interactively)
            .background(Color.brandPage)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(sp.texts.cancel) { Analytics.tap("missing_cancel"); dismiss() } } }
            .navigationBarTitleDisplayMode(.inline)
        }
    }

    private func first(_ s: String) -> String { s.prefix(1).uppercased() + s.dropFirst() }

    private func field(_ prompt: String, _ text: Binding<String>, limit: Int, lines: ClosedRange<Int>, name: Bool = false) -> some View {
        FixField(prompt: prompt, text: text, limit: limit, lines: lines, name: name)
    }

    private func pick(_ text: String, on: Bool, _ color: Color, dot: Bool = false, id: String, action: @escaping () -> Void) -> some View {
        FixPick(control: id, text: text, on: on, color: color, dot: dot, action: action).accessibilityIdentifier(id)
    }
}

/// A text box whose long hint wraps.
struct FixField: View {
    let prompt: String
    @Binding var text: String
    let limit: Int
    let lines: ClosedRange<Int>
    /// A name: Return puts the keyboard away, which covers the button on a small phone.
    var name = false
    @FocusState private var typing: Bool

    var body: some View {
        ZStack(alignment: .topLeading) {
            // The field's own placeholder is cut to one line: this one wraps, and the box grows with it.
            if text.isEmpty {
                Text(prompt).font(.body(16)).foregroundStyle(Color.brandHint).fitLines(nil)
                    .allowsHitTesting(false).accessibilityHidden(true)
            }
            TextField("", text: Binding(get: { text }, set: {
                if name, $0.contains(where: \.isNewline) { typing = false }
                text = String((name ? $0.filter { !$0.isNewline } : $0).prefix(limit))
            }), axis: .vertical)
                .lineLimit(lines).font(.body(16)).accessibilityLabel(prompt)
                .focused($typing).submitLabel(name ? .done : .return)
        }
            .padding(14).frame(minHeight: 52)
            .background(Color.brandCard, in: RoundedRectangle(cornerRadius: 16))
    }
}

/// One choice as a chunky pill: its colour fills it once picked.
struct FixPick: View {
    let control: String
    let text: String
    let on: Bool
    let color: Color
    var dot = false
    var symbol: String?
    var height: CGFloat = 52
    let action: () -> Void

    var body: some View {
        Button { Analytics.tap(control, ["on": !on]); withAnimation(.snappy) { action() } } label: {
            HStack(spacing: 8) {
                if on { Image(systemName: "checkmark.circle.fill") } else if let symbol { Image(systemName: symbol).foregroundStyle(Color.brandLink) } else if dot {
                    Circle().fill(color).overlay(Circle().stroke(Color.brandInk.opacity(0.3), lineWidth: 1)).frame(width: 18, height: 18)
                }
                Text(text).fitLines(nil)
            }
            .font(.body(15, .bold)).foregroundStyle(on ? Color.white : Color.brandInk)
            .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: height)
            .background(RoundedRectangle(cornerRadius: 16).fill(on ? color : Color.brandCard))
            .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(Color.brandInk.opacity(on ? 0.35 : 0.18), lineWidth: 1.5))
            .contentShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(TilePress())
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

/// "You skied off our map": said once, before the first such stretch is sent. Never on a ski day.
struct NewSlopesNote: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let sp = model.speech
        Color.clear
            .alert(NewSlopes.shared.title(sp: sp), isPresented: Binding(get: { model.newSlopes.waiting != nil && !model.recorder.isRecording }, set: { _ in })) {
                Button("OK") { Analytics.tap("new_slopes_ok"); model.newSlopes.answer(send: true) }.keyboardShortcut(.defaultAction)
                Button(NewSlopes.shared.dontSend(sp: sp), role: .cancel) { Analytics.tap("new_slopes_dont_send"); model.newSlopes.answer(send: false) }
            } message: {
                Text(NewSlopes.shared.text(sp: sp))
            }
    }
}

/// What Pistio's team can see: said once to whoever had an account before the privacy page said it. Never on a ski day.
struct StaffAccessNote: View {
    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL

    private var due: Bool {
        guard !model.recorder.isRecording, model.newSlopes.waiting == nil else { return false }
        return model.demoStaffAccess || (!model.settings.staffAccessTold && !model.isGuest)
    }

    var body: some View {
        let sp = model.speech
        Color.clear
            .alert(sp.texts.staffAccessTitle, isPresented: Binding(get: { due }, set: { _ in })) {
                Button("OK") { Analytics.tap("staff_access_ok"); told() }.keyboardShortcut(.defaultAction)
                Button(sp.texts.privacyPolicy) { Analytics.tap("staff_access_privacy"); told(); openURL(AppModel.staffAccessURL) }
            } message: {
                Text(sp.texts.staffAccessText)
            }
    }

    private func told() {
        model.demoStaffAccess = false
        model.settings.staffAccessTold = true
    }
}
