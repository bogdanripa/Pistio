import SwiftUI
import Shared

/// A friend set a meeting point: who, where, and one big button for my own way there.
struct MeetUpOfferCard: View {
    @Environment(AppModel.self) private var model
    let meetUp: MeetUp

    var body: some View {
        let sp = model.speech
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 10) {
                Avatar(name: meetUp.owner.name, picture: meetUp.owner.picture, size: 40, ring: .brandTeal, ringWidth: 2)
                VStack(alignment: .leading, spacing: 1) {
                    Text(MeetUps.shared.offerLine(m: meetUp, sp: sp)).font(.body(14)).foregroundStyle(.white).fitLines(2)
                    Text(model.meetUps.place(meetUp)).font(.body(17, .bold)).foregroundStyle(Color.brandTeal).fitLines(2)
                }
                Spacer(minLength: 0)
            }
            HStack(spacing: 4) {
                Button { Analytics.tap("meet_up_join"); model.meetUps.go(meetUp) } label: {
                    Label(sp.texts.takeMeThere, systemImage: "location.north.fill").font(.body(16, .heavy))
                        .fitLines(1).frame(maxWidth: .infinity, minHeight: 34)
                }
                .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).tint(.white).foregroundStyle(Color.brandNavy)
                Button { Analytics.tap("meet_up_decline"); model.meetUps.cantMakeIt(meetUp) } label: {
                    Text(sp.texts.cantMakeIt).font(.body(14, .bold)).fitLines(1).padding(.horizontal, 8).frame(minHeight: 44).contentShape(Rectangle())
                }
                .buttonStyle(.plain).foregroundStyle(.white)
            }
        }
        .padding(12)
        .background(Brand.hero, in: RoundedRectangle(cornerRadius: 16))
        .accessibilityElement(children: .contain).accessibilityIdentifier("meetUpOffer")
    }
}

/// The meet-up I'm in: who's there, on the way, or can't make it. Under my route there (`goingThere`); on its own when
/// I'm not being guided, with the button that starts it. Leaving or ending it is in the menu.
struct MeetUpRow: View {
    @Environment(AppModel.self) private var model
    let goingThere: Bool
    @State private var ending = false

    var body: some View {
        let v = model.meetUps.view
        let sp = model.speech
        if let m = v.active {
            let live = m.isLive(now: Date().epoch)
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    Image(systemName: "person.3.fill").font(.caption).foregroundStyle(Color.brandLink)
                    VStack(alignment: .leading, spacing: 1) {
                        if !goingThere { Text(model.meetUps.place(m)).font(.subheadline.bold()).foregroundStyle(Color.brandInk).fitLines(1) }
                        Text(MeetUps.shared.summary(v: v, sp: sp)).font(.caption.weight(goingThere && live ? .bold : .regular))
                            .foregroundStyle(goingThere && live ? Color.brandInk : Color.secondary).fitLines(2)
                    }
                    Spacer(minLength: 0)
                    if live {
                        Menu {
                            if m.mine { Button(sp.texts.endMeetUp, role: .destructive) { Analytics.tap("meet_up_end"); ending = true } }
                            else { Button(sp.texts.cantMakeIt, role: .destructive) { Analytics.tap("meet_up_leave"); model.meetUps.cantMakeIt(m) } }
                        } label: {
                            Image(systemName: "ellipsis").foregroundStyle(.secondary).frame(width: 44, height: 32).contentShape(Rectangle())
                        }
                        .accessibilityLabel(sp.texts.meetUp).accessibilityIdentifier("meetUpMenu")
                    }
                }
                if live, !goingThere, m.status == MeetUps.shared.GOING {
                    Button { Analytics.tap("meet_up_go"); model.meetUps.go(m) } label: {
                        Label(sp.texts.takeMeThere, systemImage: "location.north.fill").font(.headline).frame(maxWidth: .infinity, minHeight: 34)
                    }
                    .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).tint(.brandBlue)
                }
            }
            .endMeetUpQuestion($ending, m)
        }
    }
}

extension View {
    /// Called off for everyone: asked first.
    func endMeetUpQuestion(_ asking: Binding<Bool>, _ m: MeetUp?) -> some View { modifier(EndMeetUpQuestion(asking: asking, meetUp: m)) }
}

private struct EndMeetUpQuestion: ViewModifier {
    @Environment(AppModel.self) private var model
    @Binding var asking: Bool
    let meetUp: MeetUp?

    func body(content: Content) -> some View {
        content.alert(texts.endMeetUpForEveryone, isPresented: $asking) {
            Button(texts.endMeetUp, role: .destructive) { Analytics.tap("meet_up_end_yes"); if let meetUp { model.meetUps.end(meetUp) } }
            Button(texts.cancel, role: .cancel) { Analytics.tap("meet_up_end_no") }
        }
    }
}
