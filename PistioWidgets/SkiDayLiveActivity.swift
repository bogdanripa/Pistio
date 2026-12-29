import ActivityKit
import AppIntents
import SwiftUI
import WidgetKit

@main
struct PistioWidgets: WidgetBundle {
    var body: some Widget { SkiDayLiveActivity() }
}

private let brandBlue = Color(red: 0 / 255, green: 69 / 255, blue: 251 / 255)
private let brandTeal = Color(red: 0 / 255, green: 216 / 255, blue: 204 / 255)

/// Recording on the Lock Screen (like Ski Tracks: altitude, duration, distance and STOP),
/// plus where you are and, while guiding, the next instruction. Same in the Dynamic Island.
struct SkiDayLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: SkiDayAttributes.self) { context in
            LockScreenView(attributes: context.attributes, state: shown(context))
                .activityBackgroundTint(Color.black.opacity(0.55))
                .activitySystemActionForegroundColor(.white)
        } dynamicIsland: { context in
            let a = context.attributes, s = shown(context)
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Label { Text(s.activityLabel) } icon: { ActivityIcon(state: s, size: 16) }
                        .font(.caption.weight(.semibold)).foregroundStyle(statusColor(s))
                }
                DynamicIslandExpandedRegion(.trailing) {
                    if !s.isEnded {
                        Text(timerInterval: a.startedAt...Date.distantFuture, countsDown: false)
                            .font(.caption.monospacedDigit().weight(.semibold)).multilineTextAlignment(.trailing).frame(maxWidth: 70)
                    }
                }
                DynamicIslandExpandedRegion(.center) {
                    if let place = s.place { Text(place).font(.headline).lineLimit(1) }
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(spacing: 6) {
                        if let g = s.guidance {
                            Label(g, systemImage: "arrow.turn.up.right").font(.subheadline.weight(.semibold)).lineLimit(2)
                        }
                        HStack {
                            Stat(value: s.altitude.map { "\($0)" } ?? "–", label: a.labels.altitude + " (m)")
                            Stat(value: String(format: "%.1f", s.distanceKm), label: a.labels.distance + " (km)")
                            Stat(value: "\(s.runs)", label: a.labels.runs)
                            Button(intent: StopSkiDayIntent()) {
                                Image(systemName: "stop.fill").padding(10).background(Circle().fill(.red))
                            }.buttonStyle(.plain).foregroundStyle(.white)
                        }
                    }
                }
            } compactLeading: {
                ActivityIcon(state: s, size: 18).foregroundStyle(statusColor(s))
            } compactTrailing: {
                Text(String(format: "%.1f km", s.distanceKm)).font(.caption2.monospacedDigit())
            } minimal: {
                ActivityIcon(state: s, size: 18).foregroundStyle(statusColor(s))
            }
        }
    }
}

private extension SkiDayAttributes.ContentState {
    var isEnded: Bool { activity == Self.ended }
}

/// What to show: the app's last word, unless it was closed or hasn't been heard from for a while. Then the day isn't
/// recording, and saying it is would cost the skier their runs.
private func shown(_ context: ActivityViewContext<SkiDayAttributes>) -> SkiDayAttributes.ContentState {
    var s = context.state
    guard context.isStale, !s.isEnded else { return s }
    s.activity = SkiDayAttributes.ContentState.ended
    s.activityLabel = context.attributes.labels.notRecording ?? "Pistio"
    s.liftKind = nil
    s.guidance = nil
    return s
}

private func statusColor(_ s: SkiDayAttributes.ContentState) -> Color { s.isEnded ? .orange : brandTeal }

private func symbol(_ activity: String) -> String {
    switch activity {
    case "skiing": return "figure.skiing.downhill"
    case "paused": return "pause.circle.fill"
    case SkiDayAttributes.ContentState.ended: return "exclamationmark.triangle.fill"
    default: return "snowflake"
    }
}

/// What I'm doing, as an icon. On a lift it's that lift's own icon (a gondola, a chair, a cable car, a drag), from the
/// template assets in LiftIconAssets: the same outlines as the map (shared LiftIcons). A lift we can't place, or a
/// kind this build doesn't know, shows the generic lift. Otherwise an SF Symbol.
private struct ActivityIcon: View {
    let state: SkiDayAttributes.ContentState
    /// The lift glyph's box, in points (SF Symbols size with the font).
    var size: CGFloat

    private static let liftKinds: Set<String> = ["gondola", "chair", "cable_car", "drag", "generic"]

    var body: some View {
        if state.activity == "lift" {
            let kind = state.liftKind.flatMap { Self.liftKinds.contains($0) ? $0 : nil } ?? "generic"
            Image("lift_" + kind).renderingMode(.template).resizable().scaledToFit()
                .frame(width: size, height: size)
                .accessibilityLabel(state.activityLabel)
        } else {
            Image(systemName: symbol(state.activity))
        }
    }
}

private struct LockScreenView: View {
    let attributes: SkiDayAttributes
    let state: SkiDayAttributes.ContentState

    var body: some View {
        VStack(spacing: 12) {
            HStack(spacing: 10) {
                ActivityIcon(state: state, size: 26).font(.title2).foregroundStyle(statusColor(state)).frame(width: 30)
                Rectangle().fill(.white.opacity(0.3)).frame(width: 1, height: 26)
                VStack(alignment: .leading, spacing: 0) {
                    Text(attributes.dayTitle).font(.headline)
                    if state.isEnded {
                        Text(state.activityLabel).font(.caption.weight(.semibold)).foregroundStyle(statusColor(state)).lineLimit(2)
                    } else {
                        Text([state.activityLabel, state.place ?? attributes.resortName].compactMap { $0 }.joined(separator: " · "))
                            .font(.caption).foregroundStyle(.white.opacity(0.75)).lineLimit(1)
                    }
                }
                Spacer()
                Button(intent: StopSkiDayIntent()) {
                    Label(attributes.labels.finish, systemImage: "circle.fill")
                        .font(.headline).padding(.horizontal, 14).padding(.vertical, 8)
                        .background(Capsule().fill(.red))
                }
                .buttonStyle(.plain)
            }
            if let g = state.guidance {
                Label(g, systemImage: "arrow.turn.up.right")
                    .font(.subheadline.weight(.semibold)).lineLimit(2)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(8).background(RoundedRectangle(cornerRadius: 10).fill(brandBlue.opacity(0.6)))
            }
            HStack(spacing: 0) {
                Stat(value: state.altitude.map { "\($0)" } ?? "–", label: attributes.labels.altitude + " (m)")
                Divider().overlay(.white.opacity(0.3))
                VStack(spacing: 2) {
                    Group {
                        // No clock while nothing records.
                        if state.isEnded { Text("–") } else { Text(timerInterval: attributes.startedAt...Date.distantFuture, countsDown: false) }
                    }
                    .font(.title.weight(.bold).monospacedDigit()).multilineTextAlignment(.center)
                    Text(attributes.labels.duration).font(.caption).foregroundStyle(.white.opacity(0.75))
                }
                .frame(maxWidth: .infinity)
                Divider().overlay(.white.opacity(0.3))
                Stat(value: String(format: "%.1f", state.distanceKm), label: attributes.labels.distance + " (km)")
            }
            .frame(height: 56)
        }
        .foregroundStyle(.white)
        .padding(16)
    }
}

private struct Stat: View {
    let value: String
    let label: String
    var body: some View {
        VStack(spacing: 2) {
            Text(value).font(.title.weight(.bold).monospacedDigit()).minimumScaleFactor(0.6).lineLimit(1)
            Text(label).font(.caption).foregroundStyle(.white.opacity(0.75)).lineLimit(1)
        }
        .frame(maxWidth: .infinity)
    }
}
