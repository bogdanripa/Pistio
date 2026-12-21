import SwiftUI
import MapKit
import Shared

/// On the search bar: this ski area works with no signal ("Available offline"), or there is no signal right now and
/// what still works ("Offline · map on phone · 2 to sync").
struct OfflineBadge: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if let map = model.map {
            let online = Connectivity.shared.online
            let state = OfflineState.companion.of(online: online, areaSaved: model.resorts.isSaved(map.id))
            let ok = state == .availableOffline || state == .offlineReady
            Label(state.label(sp: model.speech, pending: Int32(model.uploads.pending)),
                  systemImage: online ? (ok ? "checkmark.icloud.fill" : "icloud.and.arrow.down") : "wifi.slash")
                .font(.caption2.weight(.bold))
                .fitLines(2, scale: 0.85)
                .foregroundStyle(online ? Color.brandTeal : (ok ? Color.brandInk : .orange))
                .padding(.horizontal, 8).padding(.vertical, 4)
                .background(.regularMaterial, in: Capsule())
                .overlay(Capsule().stroke(online ? Color.brandTeal.opacity(0.5) : Color.orange.opacity(0.6), lineWidth: 1))
                .accessibilityIdentifier("offlineBadge")
        }
    }
}

/// In a friend's sheet: where they're heading and when they should get there, as their phone last said.
struct FriendHeadingRow: View {
    @Environment(AppModel.self) private var model
    let heading: HeadingTo
    let updatedAt: Date

    var body: some View {
        let sp = model.speech
        TimelineView(.periodic(from: .now, by: 30)) { ctx in
            HStack(spacing: 12) {
                Image(systemName: "flag.checkered").font(.system(size: 18, weight: .bold)).foregroundStyle(Color.brandBlue)
                    .frame(width: 36, height: 36).background(Circle().fill(Color.brandBlue.opacity(0.12)))
                VStack(alignment: .leading, spacing: 2) {
                    Text(FriendLive.shared.headingTitle(h: heading, sp: sp)).font(.body(16, .bold)).foregroundStyle(Color.brandInk).lineLimit(2)
                    Text([FriendLive.shared.etaText(h: heading, now: ctx.date.epoch, sp: sp),
                          sp.t(en: "said \(FriendLive.shared.ago(seconds: ctx.date.timeIntervalSince(updatedAt), sp: sp))",
                               ro: "spus \(FriendLive.shared.ago(seconds: ctx.date.timeIntervalSince(updatedAt), sp: sp))")]
                        .compactMap { $0 }.joined(separator: " · "))
                        .font(.body(13, .semibold)).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
            }
            .padding(12)
            .background(RoundedRectangle(cornerRadius: 20, style: .continuous).fill(Color(.secondarySystemGroupedBackground)))
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("friendHeading")
        }
    }
}

/// On the map, for the friend whose sheet is open: their way to where they're heading (worked out on this phone,
/// so it shows with no signal too) and a flag at the end.
struct FriendHeadingOverlay: MapContent {
    let route: [Coordinate]
    let destination: Coordinate

    var body: some MapContent {
        if route.count > 1 {
            MapPolyline(coordinates: route.map(\.cl))
                .stroke(Color.brandBlue.opacity(0.75), style: StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round, dash: [8, 7]))
        }
        Annotation("", coordinate: destination.cl, anchor: .bottomLeading) {
            Image(systemName: "flag.checkered.circle.fill").font(.system(size: 26)).foregroundStyle(.white, Color.brandBlue)
                .shadow(radius: 2)
        }
    }
}

extension AppModel {
    /// A friend's way from where they are to where they're heading, on this ski area's map (nil when either end is off it).
    func headingRoute(for f: Friend) -> Route? {
        guard let h = f.heading, let map, let router,
              map.boundingBox?.contains(c: f.position) == true,
              let node = map.nearestNode(to: h.coordinate) else { return nil }
        return router.directions(from: f.position, riding: f.activity == .lift ? map.nearestWay(to: f.position, maxDistance: 30).flatMap { $0.isLift ? $0 : nil } : nil,
                                 toNode: node.int32Value, profile: routingProfile, conditions: conditions)
    }
}

/// A friend's battery as it really is: the cell fills to their %, green / amber / red by level,
/// a bolt when the phone is plugged in, and grey with its age when the reading is old.
struct BatteryGlyph: View {
    @Environment(AppModel.self) private var model
    let percent: Int
    var charging: Bool? = nil
    let updatedAt: Date
    var size: CGFloat = 15
    var showsLabel = true

    var body: some View {
        TimelineView(.periodic(from: .now, by: 60)) { ctx in
            let now = ctx.date.epoch, at = updatedAt.epoch
            let tone = BatteryGauge.shared.tone(percent: Int32(percent), updatedAt: at, now: now)
            let color = Self.color(tone)
            let w = size * 1.9, h = size
            HStack(spacing: 5) {
                HStack(spacing: 1) {
                    ZStack(alignment: .leading) {
                        RoundedRectangle(cornerRadius: h * 0.28, style: .continuous)
                            .stroke(color.opacity(0.9), lineWidth: max(1.2, h * 0.1))
                        RoundedRectangle(cornerRadius: h * 0.16, style: .continuous)
                            .fill(color)
                            .frame(width: max(h * 0.12, (w - h * 0.36) * BatteryGauge.shared.level(percent: Int32(percent))))
                            .padding(h * 0.18)
                        if charging == true {
                            Image(systemName: "bolt.fill")
                                .font(.system(size: h * 0.72, weight: .black))
                                .foregroundStyle(.white)
                                .shadow(color: .black.opacity(0.45), radius: 0.5)
                                .frame(width: w, height: h)
                        }
                    }
                    .frame(width: w, height: h)
                    RoundedRectangle(cornerRadius: 1).fill(color.opacity(0.9)).frame(width: h * 0.14, height: h * 0.42)
                }
                if showsLabel {
                    Text(BatteryGauge.shared.label(percent: Int32(percent), updatedAt: at, now: now, sp: model.speech))
                        .font(.body(size * 1.05, .bold)).monospacedDigit()
                        .foregroundStyle(tone == .stale ? Color.secondary : Color.primary)
                        .lineLimit(1).minimumScaleFactor(0.7)
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("Battery \(percent)%" + (charging == true ? ", charging" : ""))
        }
    }

    static func color(_ tone: BatteryGauge.Tone) -> Color {
        switch tone {
        case .good: return Color(red: 0.16, green: 0.70, blue: 0.36)
        case .low: return Color(red: 0.96, green: 0.62, blue: 0.07)
        case .critical: return Color(red: 0.88, green: 0.18, blue: 0.16)
        default: return Color.gray
        }
    }
}

/// "Show on map" on a friend's sheet: off when there's no position to show; says how old an old one is.
struct ShowOnMapButton: View {
    @Environment(AppModel.self) private var model
    let enabled: Bool
    let stale: Bool
    let ago: String
    let action: () -> Void

    var body: some View {
        let sp = model.speech
        Button(action: action) {
            HStack(spacing: 8) {
                Image(systemName: "map.fill")
                Text(sp.t(en: "Show on map", ro: "Arată pe hartă")).font(.body(15, .bold))
                if enabled && stale {
                    Text("· " + sp.t(en: "last seen \(ago) ago", ro: "văzut acum \(ago)")).font(.body(13, .semibold)).opacity(0.7)
                }
            }
            .frame(maxWidth: .infinity).padding(.vertical, 4)
        }
        .buttonStyle(.bordered).tint(.brandBlue).buttonBorderShape(.capsule)
        .disabled(!enabled)
        .accessibilityIdentifier("showOnMap")
    }
}
