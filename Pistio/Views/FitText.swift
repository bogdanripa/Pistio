import SwiftUI

extension View {
    /// A name or line that must be read whole: up to [lines] lines (nil: as many as it needs), shrinking to [scale]
    /// before it would be cut. Use it instead of `.lineLimit(1)` on names (resorts, slopes, lifts, people).
    ///
    /// Debug builds launched with `-truncationProbe YES` (LongNamesUITests) also check it: a hidden copy lays the
    /// same text out with no line limit (at width ÷ scale, which is how much smaller the font may get), and if that
    /// copy is taller than what is shown, the text was cut. The cut text then carries the accessibility value
    /// "TRUNCATED", which the UI test looks for on every screen.
    func fitLines(_ lines: Int?, scale: CGFloat = 1) -> some View {
        modifier(FitLines(lines: lines, scale: scale))
    }

    /// The name of a slope, a lift or a hut in a list that scrolls: two lines, and as many as it needs at the
    /// accessibility text sizes ("Albastră 14 Penken Tappenalm" takes three on an iPhone SE).
    func fitName(scale: CGFloat = 1) -> some View {
        modifier(FitName(scale: scale))
    }
}

private struct FitName: ViewModifier {
    @Environment(\.dynamicTypeSize) private var textSize
    let scale: CGFloat

    func body(content: Content) -> some View {
        content.fitLines(textSize.isAccessibilitySize ? nil : 2, scale: textSize.isAccessibilitySize ? 1 : scale)
    }
}

private struct FitLines: ViewModifier {
    let lines: Int?
    let scale: CGFloat

    @ViewBuilder func body(content: Content) -> some View {
        #if DEBUG
        if TruncationProbe.on {
            content.lineLimit(lines).minimumScaleFactor(scale).modifier(Probe(original: content, scale: scale))
        } else {
            content.lineLimit(lines).minimumScaleFactor(scale)
        }
        #else
        content.lineLimit(lines).minimumScaleFactor(scale)
        #endif
    }
}

#if DEBUG
enum TruncationProbe {
    static let on = UserDefaults.standard.bool(forKey: "truncationProbe")
}

/// Measures [original] laid out in full against the shown size; marks the shown text "TRUNCATED" when it is cut.
private struct Probe<Original: View>: ViewModifier {
    let original: Original
    let scale: CGFloat
    @State private var cut = false

    func body(content: Content) -> some View {
        content
            .background {
                GeometryReader { shown in
                    original.lineLimit(nil).minimumScaleFactor(1)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(width: max(shown.size.width / max(scale, 0.1), 1), alignment: .topLeading)
                        .background {
                            GeometryReader { full in
                                let isCut = shown.size.width > 0 && full.size.height * scale > shown.size.height + 2
                                Color.clear
                                    .onAppear { cut = isCut }
                                    .onChange(of: isCut) { _, v in cut = v }
                            }
                        }
                        .hidden()
                }
                .accessibilityHidden(true)
            }
            .accessibilityValue(cut ? "TRUNCATED" : "")
    }
}
#endif
