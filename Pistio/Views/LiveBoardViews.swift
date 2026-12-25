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
    @State private var open = false
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Button { Analytics.tap("board_list"); withAnimation(.snappy) { open.toggle() } } label: {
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
            .buttonStyle(.plain)
            .accessibilityIdentifier("boardList")
            if open {
                VStack(alignment: .leading, spacing: 0) {
                    list(sp.texts.lifts, board.rows(lifts: true, now: now, sp: sp))
                    list(sp.texts.slopes, board.rows(lifts: false, now: now, sp: sp))
                }
                .padding(.horizontal, 12).padding(.bottom, 14)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(uiColor: .secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14))
    }

    @ViewBuilder private func list(_ title: String, _ rows: [BoardRow]) -> some View {
        if !rows.isEmpty {
            Text(title.uppercased()).font(.body(12, .heavy)).tracking(1.2).foregroundStyle(.secondary)
                .padding(.top, 10).padding(.bottom, 4).accessibilityAddTraits(.isHeader)
            ForEach(rows, id: \.id) { r in
                HStack(spacing: 10) {
                    Circle().fill(dot(r.status)).frame(width: 10, height: 10)
                    let name = Text(r.name).font(.body(15, .semibold)).foregroundStyle(Color.brandInk).fitLines(nil)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    let words = Text(r.words).font(.body(14, .semibold)).foregroundStyle(.secondary)
                    // At large text the word goes under the name: side by side, both would break inside words.
                    if typeSize.isAccessibilitySize {
                        VStack(alignment: .leading, spacing: 1) { name; words.fitLines(nil) }
                    } else {
                        name
                        words.multilineTextAlignment(.trailing).fitLines(nil)
                    }
                }
                .padding(.vertical, 7)
                .accessibilityElement(children: .combine)
            }
        }
    }
}
