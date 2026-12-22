import SwiftUI
import Shared

/// "Waiting for the group": who's here, who's coming and when, and anyone who needs checking on.
struct GroupCard: View {
    @Environment(AppModel.self) private var model
    let summary: RegroupSummary

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Image(systemName: "person.3.fill").foregroundStyle(Color.brandBlue)
                VStack(alignment: .leading) {
                    Text(headline).font(.headline)
                    Text(sp.texts.waitingAt + summary.meetingName).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                Button { model.regroup.stop() } label: { Image(systemName: "xmark.circle.fill").font(.title2) }
                    .buttonStyle(.plain).foregroundStyle(.secondary)
                    .accessibilityLabel(sp.texts.stopWaiting)
            }
            ForEach(sorted, id: \.id) { m in
                HStack {
                    Circle().fill(color(m)).frame(width: 10, height: 10)
                    Text(m.name).fontWeight(.medium).frame(width: 80, alignment: .leading)
                    Text(detail(m)).font(.subheadline).foregroundStyle(m.concern ? .red : .primary).lineLimit(1)
                    Spacer(minLength: 0)
                }
            }
            if let alt = summary.alternative {
                Button {
                    model.regroup.stop()
                    if let mine = alt.routes["me"] { model.navigator.follow(mine, title: alt.meetingName) }
                } label: {
                    Text(sp.texts.meetAtInsteadEveryoneIn(meetingName: alt.meetingName, minutes: mins(alt.latestArrival)))
                        .font(.subheadline).frame(maxWidth: .infinity)
                }
                .buttonStyle(.bordered)
            }
        }
        .padding(12)
        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 16))
    }

    private var sp: Speech { model.speech }

    private func mins(_ s: Double?) -> String { sp.minutes(seconds: s.map { KotlinDouble(value: $0) }) }

    private var headline: String {
        if summary.everyoneHere { return sp.texts.everyonesHereTitle }
        if let t = summary.allTogetherIn {
            return sp.texts.allTogetherIn + (summary.togetherIsMinimum ? "≥ " : "~") + mins(t.doubleValue)
        }
        let here = summary.members.filter { $0.status == .here }.count
        return sp.texts.ofHere(members: here, count: summary.members.count)
    }

    private var sorted: [MemberStatus] {
        summary.members.sorted { order($0) < order($1) }
    }

    private func order(_ m: MemberStatus) -> Int {
        if m.concern { return 0 }
        switch m.status {
        case .offCourse: return 1
        case .coming: return 2
        case .paused: return 3
        case .here: return 4
        default: return 0
        }
    }

    /// One line per friend, Life360-style: status, place, and how fresh the position is.
    private func detail(_ m: MemberStatus) -> String {
        let where_ = m.whereShort.map { " · \($0)" } ?? ""
        let battery = m.battery.map { $0.intValue <= 20 ? " · 🔋\($0.intValue)%" : "" } ?? ""
        switch m.status {
        case .here: return sp.texts.hereTitle
        case .coming: return sp.texts.awayWithMinutes(minutes: mins(m.eta?.doubleValue)) + where_
        case .offCourse: return sp.texts.tookAnotherWay + mins(m.eta?.doubleValue) + where_
        case .stopped: return sp.texts.stoppedPart + mins(m.idleFor) + where_
        case .lastSeen: return sp.texts.lastSeenAgo(minutes: mins(m.idleFor)) + where_ + battery
        case .paused: return sp.texts.locationPaused
        default: return sp.texts.cantGetHereTitle + where_
        }
    }

    private func color(_ m: MemberStatus) -> Color {
        if m.concern { return .red }
        switch m.status {
        case .here: return .green
        case .coming: return .brandTeal
        case .lastSeen, .paused: return .gray
        default: return .orange
        }
    }
}
