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
                    Text("Waiting at \(summary.meetingName)").font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                Button { model.regroup.stop() } label: { Image(systemName: "xmark.circle.fill").font(.title2) }
                    .buttonStyle(.plain).foregroundStyle(.secondary)
                    .accessibilityLabel("Stop waiting")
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
                    Text("Meet at \(alt.meetingName) instead · everyone in \(Regroup.companion.minutes(seconds: KotlinDouble(value: alt.latestArrival)))")
                        .font(.subheadline).frame(maxWidth: .infinity)
                }
                .buttonStyle(.bordered)
            }
        }
        .padding(12)
        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 16))
    }

    private var headline: String {
        if summary.everyoneHere { return "Everyone's here" }
        if let t = summary.allTogetherIn {
            return "All together in \(summary.togetherIsMinimum ? "≥ " : "~")\(Regroup.companion.minutes(seconds: t))"
        }
        let here = summary.members.filter { $0.status == .here }.count
        return "\(here) of \(summary.members.count) here"
    }

    private var sorted: [MemberStatus] {
        summary.members.sorted { order($0) < order($1) }
    }

    private func order(_ m: MemberStatus) -> Int {
        if m.concern { return 0 }
        switch m.status {
        case .offCourse: return 1
        case .coming: return 2
        case .here: return 3
        default: return 0
        }
    }

    private func detail(_ m: MemberStatus) -> String {
        let where_ = m.whereShort.map { " · \($0)" } ?? ""
        let mins = { (s: Double) in Regroup.companion.minutes(seconds: KotlinDouble(value: s)) }
        switch m.status {
        case .here: return "Here"
        case .coming: return "\(Regroup.companion.minutes(seconds: m.eta)) away\(where_)"
        case .offCourse: return "Took another way · \(Regroup.companion.minutes(seconds: m.eta))\(where_)"
        case .stopped: return "Stopped \(mins(m.idleFor))\(where_)"
        case .noSignal: return "No signal \(mins(m.idleFor))\(where_)"
        default: return "Can't get here\(where_)"
        }
    }

    private func color(_ m: MemberStatus) -> Color {
        if m.concern { return .red }
        switch m.status {
        case .here: return .green
        case .coming: return .brandTeal
        case .noSignal: return .gray
        default: return .orange
        }
    }
}
