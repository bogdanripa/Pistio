import SwiftUI
import Shared

// What a resort says is open (Shared `LiveBoard`), on a slope's or lift's card and on the resort page. Always with whose
// word it is.

private func dot(_ s: BoardStatus?) -> Color {
    switch s?.key {
    case "open": .brandTeal
    case "closed": .brandSignal
    case "hold", "scheduled": Color(red: 242 / 255, green: 169 / 255, blue: 0)
    default: Color(red: 180 / 255, green: 188 / 255, blue: 203 / 255)
    }
}

/// "Open", and under it "The resort · updated 12 min ago". The colour stands next to the word, never instead of it.
struct BoardLine: View {
    let card: BoardCard

    var body: some View {
        HStack(alignment: .top, spacing: 11) {
            Circle().fill(dot(card.status)).frame(width: 14, height: 14).padding(.leading, 3).padding(.top, 5)
            VStack(alignment: .leading, spacing: 1) {
                Text(card.title).font(.body(17, .heavy)).foregroundStyle(Color.brandInk).fitLines(nil)
                Text(card.source).font(.body(13)).foregroundStyle(.secondary).fitLines(nil)
            }
            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("boardLine")
    }
}

/// On the resort page: whose word the counts above are, and every lift and slope one tap away.
struct BoardList: View {
    let board: LiveBoard
    let now: Double
    let sp: Speech
    @Binding var open: Bool
    /// A line tapped: its piece on our map.
    var pick: (_ way: String, _ row: BoardRow) -> Void
    @Environment(\.openURL) private var openURL

    /// Where the page scrolls to when one of the counts is tapped.
    static func anchor(lifts: Bool) -> String { lifts ? "boardLifts" : "boardSlopes" }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Button { Analytics.tap("board_list", ["area": board.area, "open": !open]); withAnimation(.snappy) { open.toggle() } } label: {
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(sp.texts.boardEveryLiftAndSlope).font(.body(16, .bold)).foregroundStyle(Color.brandInk).fitLines(nil)
                        Text(board.source(now: now, sp: sp)).font(.body(13)).foregroundStyle(.secondary).fitLines(nil)
                    }
                    .multilineTextAlignment(.leading)
                    Spacer(minLength: 0)
                    Image(systemName: open ? "chevron.up" : "chevron.down").font(.system(size: 15, weight: .bold)).foregroundStyle(Color.brandInk)
                        .accessibilityHidden(true)
                }
                .padding(12).frame(minHeight: 56).contentShape(Rectangle())
            }
            .buttonStyle(TilePress())
            .accessibilityIdentifier("boardList")
            // Seen without unfolding the list: whoever keeps the list gets their visitors.
            if let page = board.page.flatMap({ URL(string: $0) }), let name = board.pageName {
                Button { Analytics.tap("board_source", ["area": board.area]); openURL(page) } label: {
                    HStack(spacing: 5) {
                        Text(name).font(.body(14, .bold)).multilineTextAlignment(.leading).fitLines(nil)
                        Image(systemName: "arrow.up.right").font(.system(size: 11, weight: .bold)).accessibilityHidden(true)
                    }
                    .foregroundStyle(Color.brandLink)
                    .padding(.horizontal, 12).frame(minHeight: 44).contentShape(Rectangle())
                }
                .buttonStyle(TilePress())
                .accessibilityRemoveTraits(.isButton).accessibilityAddTraits(.isLink)
                .accessibilityIdentifier("boardSource")
            }
            if open {
                VStack(alignment: .leading, spacing: 0) {
                    list(sp.texts.lifts, lifts: true)
                    list(sp.texts.slopes, lifts: false)
                }
                .padding(.horizontal, 12).padding(.bottom, 14)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.brandTile, in: RoundedRectangle(cornerRadius: 14))
    }

    @ViewBuilder private func list(_ title: String, lifts: Bool) -> some View {
        let rows = board.rows(lifts: lifts, now: now, sp: sp)
        if !rows.isEmpty {
            VStack(alignment: .leading, spacing: 0) {
                Text(title.uppercased()).font(.body(12, .heavy)).tracking(1.2).foregroundStyle(.secondary)
                    .padding(.top, 10).padding(.bottom, 4).accessibilityAddTraits(.isHeader).id(Self.anchor(lifts: lifts))
                ForEach(rows, id: \.id) { r in
                    WayLine(name: r.name, words: r.words, dot: dot(r.status), sp: sp, go: r.way.map { w in { pick(w, r) } })
                }
            }
        }
    }
}

/// Every lift's hours, under the resort's own on its page. A tap opens the lift on the map.
struct HoursList: View {
    let rows: [HoursRow]
    let sp: Speech
    var pick: (_ way: String) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(rows, id: \.id) { r in
                WayLine(name: r.name, words: r.words, dot: nil, sp: sp, go: r.way.map { w in { pick(w) } })
            }
        }
    }
}

/// A slope or lift by name and what's said about it. With [go], it's a button with a chevron; without (it isn't on our
/// map), plain text.
private struct WayLine: View {
    let name: String
    let words: String
    let dot: Color?
    let sp: Speech
    let go: (() -> Void)?
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if let go {
            Button { UIImpactFeedbackGenerator(style: .light).impactOccurred(); go() } label: { line } // usage: resort_way, by the resort page
                .buttonStyle(TilePress())
                .accessibilityHint(sp.texts.showOnMap)
                .accessibilityIdentifier("wayLine")
        } else {
            line.accessibilityElement(children: .combine)
        }
    }

    private var line: some View {
        HStack(spacing: 10) {
            if let dot { Circle().fill(dot).frame(width: 10, height: 10) }
            let name = Text(self.name).font(.body(15, .semibold)).foregroundStyle(Color.brandInk).fitLines(nil)
                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
            let words = Text(self.words).font(.body(14, .semibold)).foregroundStyle(.secondary)
            // At large text the word goes under the name: side by side, both would break inside words.
            if typeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 1) { name; words.multilineTextAlignment(.leading).fitLines(nil) }
            } else {
                name
                words.multilineTextAlignment(.trailing).fitLines(nil)
            }
            // Kept clear on a line that opens nothing, so the words stay in one column.
            Image(systemName: "chevron.right").font(.system(size: 12, weight: .bold)).foregroundStyle(.secondary)
                .opacity(go == nil ? 0 : 1).accessibilityHidden(true)
        }
        .dynamicTypeSize(...DynamicTypeSize.accessibility3) // bigger, an iPhone SE splits "Neurautabfah-rt"
        .padding(.vertical, 6).frame(minHeight: 48).contentShape(Rectangle())
    }
}
