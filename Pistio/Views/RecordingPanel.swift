import SwiftUI
import MapKit
import Shared

/// A live number with its unit smaller beside it, in three equal columns that shrink to fit.
struct LiveStat: View {
    var value: String
    var unit: String
    var label: String
    var color: Color = .white
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .firstTextBaseline, spacing: 3) {
                Text(value).font(.display(30)).foregroundStyle(color)
                if !unit.isEmpty { Text(unit).font(.body(13, .bold)).foregroundStyle(color.opacity(0.75)) }
            }
            .lineLimit(1).minimumScaleFactor(0.6)
            Text(label.uppercased()).font(.body(11, .bold)).tracking(0.8).foregroundStyle(.white.opacity(0.6)).lineLimit(1).minimumScaleFactor(0.55)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The closed drawer: the clock and the day's three numbers on one row, their units in the labels.
private struct PeekNumbers: View {
    let start: Double?
    let stats: SkiDayStats
    let sp: Speech

    var body: some View {
        // Shares of the width, not four equal columns: the clock is the longest.
        HStack(alignment: .top, spacing: 8) {
            if let start {
                column(sp.texts.since + Format.time(start), .white) { Text(Date(timeIntervalSince1970: start), style: .timer) }
                    .layoutPriority(1)
            }
            Spacer(minLength: 0)
            if stats.runs > 0 {
                column(sp.texts.runs, .white) { Text("\(stats.runs)") }
                Spacer(minLength: 0)
                column(sp.texts.maxKmh, .brandTeal) { Text(Format.speedNumber(stats.topSpeed)) }
                Spacer(minLength: 0)
                column(Format.distanceUnit(stats.downhillDistance), .white) { Text(Format.distanceNumber(stats.downhillDistance)) }
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("peekNumbers")
    }

    private func column(_ label: String, _ color: Color, @ViewBuilder number: () -> Text) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            number().font(.display(26).monospacedDigit()).foregroundStyle(color).lineLimit(1).minimumScaleFactor(0.6)
            Text(label.uppercased()).font(.body(11, .bold)).tracking(0.5).foregroundStyle(.white.opacity(0.65)).lineLimit(1).minimumScaleFactor(0.6)
        }
    }
}

/// Recording: a red dot that breathes.
struct PulsingDot: View {
    @State private var on = false
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        Circle().fill(Color.brandSignal).frame(width: 10, height: 10)
            .background(Circle().fill(Color.brandSignal.opacity(0.4)).scaleEffect(on ? 2.2 : 1).opacity(on ? 0 : 1))
            .onAppear { if !still { withAnimation(.easeOut(duration: 1.4).repeatForever(autoreverses: false)) { on = true } } }
            .accessibilityHidden(true)
    }
}

/// Live day, as a drawer: peek (what I'm doing, the clock, three numbers), half (all the numbers, Finish),
/// full (today's runs). Drag it up or down, or tap the handle.
struct RecordingPanel: View {
    enum Stop: Int { case peek, half, full }
    @Environment(AppModel.self) private var model
    @State private var confirm = false
    /// The day started by itself a little while ago: Undo, asking first once there's a real track.
    @State private var undo = AutoStart.Undo.hidden
    @State private var confirmUndo = false
    /// Peek, half, or full: all the way up, under the status bar (the search bar and cards step aside).
    @Binding var stop: Stop
    @State private var drag: CGFloat = 0

    var body: some View {
        let recorder = model.recorder
        let sp = model.speech
        let stats = recorder.liveStats
        let label = Color.white.opacity(0.6)
        VStack(alignment: .leading, spacing: stop == .peek ? 6 : 12) {
            Capsule().fill(.white.opacity(0.4)).frame(width: 44, height: 5)
                .frame(maxWidth: .infinity).padding(.top, stop == .peek ? -4 : -8).padding(.bottom, stop == .peek ? 0 : -2)
                .contentShape(Rectangle().inset(by: -14))
                .onTapGesture { Analytics.tap("drawer_handle"); withAnimation(.snappy) { stop = stop == .peek ? .half : stop == .half ? .full : .peek } }
                .accessibilityLabel(sp.texts.showMoreOrLess)
                .accessibilityIdentifier("drawerHandle").accessibilityAddTraits(.isButton)
            // One status line: pulsing dot, "Recording · Skiing" / "· On Chairlift 56" / "· Paused"; altitude on the right.
            HStack(spacing: 8) {
                if recorder.isPaused {
                    Circle().fill(.white.opacity(0.5)).frame(width: 10, height: 10).accessibilityHidden(true)
                } else {
                    PulsingDot()
                }
                // On a lift: its icon ahead of "On Chairlift 56", white on the night panel.
                if let k = LiveStatus.shared.liftKind(activity: recorder.liveState, pause: recorder.pauseReason, map: model.map,
                                                      at: recorder.lastPoint?.coordinate) {
                    LiftIcon(kind: k, size: 20).foregroundStyle(.white)
                }
                Text(stop == .peek
                     ? LiveStatus.shared.peek(activity: recorder.liveState, pause: recorder.pauseReason, map: model.map, at: recorder.lastPoint?.coordinate, sp: sp)
                     : LiveStatus.shared.line(activity: recorder.liveState, pause: recorder.pauseReason, map: model.map, at: recorder.lastPoint?.coordinate, sp: sp))
                    .font(.body(15, .bold)).foregroundStyle(.white).fitLines(2, scale: 0.8)
                Spacer(minLength: 6)
                if let alt = LiveStatus.shared.altitude(metres: recorder.altitude.map { KotlinDouble(value: $0) } ?? recorder.lastPoint?.altitude, sp: sp) {
                    Text(alt).font(.body(15, .heavy)).foregroundStyle(Color.brandTeal).monospacedDigit()
                }
            }
            if stop == .peek {
                PeekNumbers(start: recorder.points.first?.time, stats: stats, sp: sp)
            } else if let start = recorder.points.first?.time {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Text(Date(timeIntervalSince1970: start), style: .timer).font(.display(stop == .half ? 52 : 40).monospacedDigit()).foregroundStyle(.white)
                    Text(sp.texts.since + Format.time(start)).font(.body(11, .bold)).tracking(0.8).foregroundStyle(label)
                    Spacer(minLength: 0)
                }
            }
            // Undo stands in for the hint, the last run and the queue: the closed drawer has no room for one line more.
            if undo != .hidden, stats.runs == 0 {
                undoLine
            } else if stop == .peek {
                // The numbers stand beside the clock, and what's still to come waits until it's pulled up.
            } else if stats.runs == 0 {
                HStack(spacing: 10) {
                    Image(systemName: "figure.skiing.downhill").font(.system(size: 20, weight: .bold)).foregroundStyle(Color.brandTeal)
                    Text(sp.texts.yourStatsShowUpAfter)
                        .font(.body(15, .bold)).foregroundStyle(.white.opacity(0.85))
                }
                .padding(.vertical, 6)
            } else {
                HStack(alignment: .top, spacing: 8) {
                    LiveStat(value: "\(stats.runs)", unit: "", label: sp.texts.runs)
                    LiveStat(value: Format.speedNumber(stats.topSpeed), unit: "km/h", label: sp.texts.topSpeed, color: .brandTeal)
                    LiveStat(value: Format.distanceNumber(stats.downhillDistance), unit: Format.distanceUnit(stats.downhillDistance), label: sp.texts.skiedTitle)
                }
            }
            // The run just finished.
            if undo != .hidden {
                if stats.runs > 0 { undoLine }
            } else if stop == .half, let last = DayTimeline.shared.lastRun(runs: recorder.liveRuns, skiing: recorder.liveState == .skiing, sp: sp) {
                Text(last).font(.body(14, .bold)).foregroundStyle(.white.opacity(0.85)).accessibilityIdentifier("lastRun")
            }
            if stop != .peek {
                if stats.runs > 0 {
                    HStack(alignment: .top, spacing: 8) {
                        LiveStat(value: Format.speedNumber(stats.averageSpeed), unit: "km/h", label: sp.texts.typicalSpeed)
                        LiveStat(value: Format.distanceNumber(stats.verticalDescent), unit: Format.distanceUnit(stats.verticalDescent), label: sp.texts.vertical)
                        LiveStat(value: "\(stats.liftRides)", unit: "", label: sp.texts.lifts)
                    }
                }
                if undo == .hidden, let q = model.lastQueue {
                    // Past tense, and gone 10 min after that ride: not "you're queueing" while you sit in a hut.
                    TimelineView(.periodic(from: .now, by: 30)) { tl in
                        if let line = q.drawerLine(now: tl.date.timeIntervalSince1970, sp: sp, lift: model.map?.ways[q.liftId]) {
                            HStack(spacing: 8) {
                                Circle().fill(q.color).frame(width: 9, height: 9)
                                Text(line).font(.body(14, .heavy)).foregroundStyle(.white).fitLines(2, scale: 0.85)
                                Spacer(minLength: 0)
                                Text(sp.texts.shared).font(.body(11, .bold)).tracking(0.8).foregroundStyle(Color.brandTeal)
                            }
                        }
                    }
                }
            }
            if stop == .full {
                // Runs and lift rides as they happened, newest on top; the list fills the screen and scrolls.
                Text(sp.texts.todayCaps).font(.body(12, .bold)).tracking(1.2).foregroundStyle(Color.brandTeal)
                if recorder.liveTimeline.isEmpty {
                    Text(sp.texts.yourRunsAndLiftsShow)
                        .font(.body(15)).foregroundStyle(.white.opacity(0.75))
                    Spacer(minLength: 0)
                } else {
                    ScrollView {
                        LazyVStack(spacing: 0) {
                            ForEach(recorder.liveTimeline.reversed(), id: \.id) { item in
                                if let run = item.run { LiveRunRow(run: run) }
                                else if let lift = item.lift { LiveLiftRow(ride: lift) }
                                Divider().overlay(.white.opacity(0.15))
                            }
                        }
                    }
                    .frame(maxHeight: .infinity)
                }
            }
            if stop != .peek {
                HStack(spacing: 10) {
                    // Pause saves battery (low-power location, nothing recorded); an automatic pause resumes on its own.
                    if !recorder.isDemo {
                        Button { Analytics.tap(recorder.isPaused ? "resume" : "pause"); recorder.isPaused ? recorder.resumeRecording() : recorder.pause() } label: {
                            Label(recorder.isPaused ? sp.texts.resume : sp.texts.pause,
                                  systemImage: recorder.isPaused ? "play.fill" : "pause.fill")
                                .font(.body(16, .bold)).padding(.vertical, 12).frame(maxWidth: .infinity, minHeight: 48, maxHeight: .infinity)
                                .overlay(Capsule().stroke(Color.brandTeal, lineWidth: 1))
                                .foregroundStyle(Color.brandTeal)
                        }
                        .buttonStyle(.plain)
                    }
                    Button { Analytics.tap("finish"); confirm = true } label: {
                        // Once a day, and never by accident: plain words beside Pause, not a second loud button.
                        Text(sp.texts.finishSkiDay).font(.body(16, .bold)).multilineTextAlignment(.center)
                            .frame(maxWidth: .infinity, minHeight: 48, maxHeight: .infinity).contentShape(Rectangle())
                            .foregroundStyle(.white.opacity(0.85))
                    }
                    .buttonStyle(.plain)
                }
                .fixedSize(horizontal: false, vertical: true) // both as tall as the taller one, at the largest text too
            }
        }
        .frame(maxHeight: stop == .full ? .infinity : nil, alignment: .top)
        .nightPanel(low: stop == .peek)
        .offset(y: max(drag, -24))
        .gesture(DragGesture(minimumDistance: 8)
            .onChanged { drag = $0.translation.height }
            .onEnded { v in
                let h = v.predictedEndTranslation.height
                withAnimation(.snappy) {
                    if h < -60 { stop = Stop(rawValue: min(stop.rawValue + (h < -320 ? 2 : 1), 2)) ?? .full }
                    else if h > 60 { stop = Stop(rawValue: max(stop.rawValue - (h > 320 ? 2 : 1), 0)) ?? .peek }
                    drag = 0
                }
            })
        .confirmationDialog(sp.texts.finishYourSkiDay, isPresented: $confirm, titleVisibility: .visible) {
            Button(sp.texts.finishAndSave) { Analytics.tap("finish_confirm"); model.finishByHand() }
            Button(sp.texts.keepRecording, role: .cancel) { Analytics.tap("finish_keep_recording") }
        }
        // An alert, not a bubble on the drawer: both answers are always there to read.
        .alert(sp.texts.dropThisRecording, isPresented: $confirmUndo) {
            Button(sp.texts.dropIt, role: .destructive) { Analytics.tap("undo_day_confirm"); model.presence.undoAutoStart(from: "app") }
            Button(sp.texts.keepRecording, role: .cancel) { Analytics.tap("undo_day_keep_recording") }
        } message: { Text(sp.texts.whatsRecordedSoFarIsnt) }
        .task {
            while !Task.isCancelled {
                undo = model.presence.undo
                try? await Task.sleep(for: .seconds(10))
            }
        }
    }

    /// "Started by itself   Undo": on one line, or Undo underneath when the text is too large for that.
    private var undoLine: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 12) {
                undoText.lineLimit(1).fixedSize()
                Spacer(minLength: 0)
                undoButton
            }
            VStack(alignment: .leading, spacing: 0) {
                undoText.fixedSize(horizontal: false, vertical: true)
                undoButton
            }
        }
        // The button's 48 pt reach into the drawer's own spacing.
        .padding(.vertical, -10)
    }

    private var undoText: some View {
        Text(model.speech.texts.startedByItself).font(.body(14, .bold)).foregroundStyle(.white.opacity(0.85))
            .accessibilityIdentifier("startedByItself")
    }

    private var undoButton: some View {
        Button {
            Analytics.tap("undo_day")
            undo = model.presence.undo // five minutes may have passed since the last look
            switch undo {
            case .atOnce: model.presence.undoAutoStart(from: "app")
            case .ask: confirmUndo = true
            default: break
            }
        } label: {
            Text(model.speech.texts.undo).font(.body(14, .heavy)).foregroundStyle(Color.brandTeal).fixedSize()
                .frame(minWidth: 48, minHeight: 48).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("undoAutoStart")
    }
}

/// "3  1.2 km · 340 m down · 4 min   62 km/h"
struct LiveRunRow: View {
    let run: RunSummary
    var body: some View {
        HStack(spacing: 12) {
            Text("\(run.number)").font(.display(22)).foregroundStyle(Color.track)
                .frame(width: 36, height: 36).background(Circle().fill(.white))
            VStack(alignment: .leading, spacing: 1) {
                // Counted by the pressure sensor alone: no distance or speed to show.
                Text((run.distance > 0 ? "\(Format.distance(run.distance)) · " : "") + "\(Format.distance(run.vertical)) ↓").font(.body(16, .bold)).foregroundStyle(.white)
                Text("\(Format.time(run.start)) · \(Format.duration(run.duration))").font(.body(13)).foregroundStyle(.white.opacity(0.65))
            }
            Spacer()
            Text(run.topSpeed > 0 ? Format.speed(run.topSpeed) : "–").font(.display(22)).foregroundStyle(Color.brandTeal)
        }
        .padding(.vertical, 8)
    }
}

/// A lift ride in the "Today" list, quieter than a run: its icon in a thin ring, muted text, the climb on the right.
/// "Gondola 37 Spinale  10:42 · 6 min · queue 3 min   ↑ 600 m"
struct LiveLiftRow: View {
    @Environment(AppModel.self) private var model
    let ride: LiftRide
    var body: some View {
        let sp = model.speech
        let details = [Format.time(ride.start), Format.duration(ride.duration), DayTimeline.shared.waitLabel(ride: ride, sp: sp)]
            .compactMap { $0 }.joined(separator: " · ")
        HStack(spacing: 12) {
            LiftIcon(kind: ride.kind, size: 20).foregroundStyle(.white.opacity(0.85))
                .frame(width: 36, height: 36)
                .background(Circle().fill(.white.opacity(0.08)))
                .overlay(Circle().strokeBorder(.white.opacity(0.45), lineWidth: 1.5))
            VStack(alignment: .leading, spacing: 1) {
                Text(DayTimeline.shared.title(ride: ride, sp: sp)).font(.body(15, .bold)).foregroundStyle(.white.opacity(0.8)).fitName()
                Text(details).font(.body(13)).foregroundStyle(.white.opacity(0.55)).fitLines(2)
            }
            Spacer()
            Text("↑ \(Format.distance(ride.vertical))").font(.body(15, .heavy)).foregroundStyle(.white.opacity(0.6)).monospacedDigit()
        }
        .padding(.vertical, 6)
        .accessibilityElement(children: .combine)
    }
}
