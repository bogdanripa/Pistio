import Foundation
import UIKit
import SwiftUI
import CoreMotion
import MultipeerConnectivity
import NearbyInteraction
import Observation
import Shared

/// Bump to add a friend (iPhone only, NameDrop-like): two iPhones with Pistio open on any screen, held top
/// to top, become friends. The rules (when it's a bump, who says what, who makes the friendship) are in
/// the shared `Bump` (unit-tested); this class runs the radios.
///
/// 1. Discovery: MultipeerConnectivity (Bluetooth / peer-to-peer Wi-Fi, encrypted), under a random peer
///    name per launch. Nothing about who you are is broadcast.
/// 2. Distance: each connected pair swaps Nearby Interaction tokens and ranges with UWB (iPhone 11+). A
///    bump is the phones coming together from apart to touching (≤12 cm).
///    Without UWB on either phone (iPhone SE): both must be on the Add Friend screen, and both feel a jolt
///    within 1.5 s.
/// 3. Only then each phone sends who it is. Already friends: nothing happens. Otherwise "Add Anca?" (one
///    tap; automatic when both are on Add Friend), and one phone accepts a 5-minute invite the other
///    registered, through the server, like an invite link.
///
/// Battery: runs only in the foreground, not while a ski day is recording, and stops 2 minutes after the
/// last touch on the screen (a touch or the next foreground starts it again). UWB ranges only while another
/// Pistio phone is connected. No server call until a bump happens.
@MainActor
@Observable
final class BumpToFriend: NSObject {
    static let shared = BumpToFriend()

    enum Phase: Equatable { case ask, waiting, joining, friends, declined, failed }
    struct Card: Equatable {
        let peer: String
        let name: String
        let picture: String?
        var phase: Phase
    }

    /// The bump on screen (the overlay window), nil when there is none.
    private(set) var card: Card?

    // MARK: State

    @ObservationIgnored private var model: AppModel { AppModel.shared }
    @ObservationIgnored private var active = false
    @ObservationIgnored private var onAddFriend = false
    @ObservationIgnored private var lastTouch = Date()
    @ObservationIgnored private var idleTask: Task<Void, Never>?
    @ObservationIgnored private var cardTimeout: Task<Void, Never>?
    @ObservationIgnored private(set) var running = false

    private let me = MCPeerID(displayName: String(UUID().uuidString.prefix(8)))
    @ObservationIgnored private var session: MCSession?
    @ObservationIgnored private var advertiser: MCNearbyServiceAdvertiser?
    @ObservationIgnored private var browser: MCNearbyServiceBrowser?

    /// Per connected phone.
    private final class Peer {
        let id: MCPeerID
        var ni: NISession?
        var peerUwb: Bool?
        var pendingToken: NIDiscoveryToken?
        var ranging = false
        /// The nearest this phone measured it, in metres.
        var nearest: Double?
        let proximity = BumpProximity()
        var lastJolt: Double?
        var helloSent = false
        var pendingHello: BumpMessage?
        var handshake: BumpHandshake?
        init(_ id: MCPeerID) { self.id = id }
    }
    @ObservationIgnored private var peers: [MCPeerID: Peer] = [:]
    @ObservationIgnored private var myJolt: Double?
    private let motion = CMMotionManager()

    @ObservationIgnored private var overlay: UIWindow?
    @ObservationIgnored private var touchesInstalled = false

    private static let primedKey = "bumpPrimed", niAskedKey = "bumpNIAsked"
    /// Local network and Nearby Interaction are asked for the first time Add Friend opens, never at launch.
    private var primed: Bool { UserDefaults.standard.bool(forKey: Self.primedKey) }
    private var uwb: Bool { NISession.deviceCapabilities.supportsPreciseDistanceMeasurement }
    private var now: Double { Date().timeIntervalSince1970 }

    // MARK: Hooks (scene, Add Friend screen, touches)

    /// The app came to the foreground (true) or left it.
    func scene(active: Bool) {
        self.active = active
        if active { lastTouch = Date(); installTouches() }
        refresh()
        #if DEBUG
        if active && !simulated { simulated = true; simulateIfAsked() }
        #endif
    }

    /// The Add Friend (shake) screen opened or closed. The first open asks for the permissions.
    func addFriendScreen(_ open: Bool) {
        onAddFriend = open
        if open && !primed { UserDefaults.standard.set(true, forKey: Self.primedKey) }
        lastTouch = Date()
        if open { for p in peers.values { startRanging(p) } }
        updateMotion()
        refresh()
    }

    private func touched() {
        lastTouch = Date()
        if !running { refresh() }
    }

    private var shouldRun: Bool {
        guard active, primed, model.server.hasSession, !model.recorder.isRecording else { return false }
        if let id = model.account.account?.id, Bump.shared.isDemo(userId: id) { return false }
        return card != nil || Date().timeIntervalSince(lastTouch) < Bump.shared.IDLE_S
    }

    /// Starts or stops discovery to match the rules above.
    func refresh() {
        if shouldRun { start() } else { stop() }
        idleTask?.cancel()
        guard running else { return }
        // Check again when the idle time is up (and keep an eye on the recording starting meanwhile).
        idleTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(15))
            guard !Task.isCancelled else { return }
            self?.refresh()
        }
    }

    private func start() {
        guard !running else { return }
        running = true
        let s = MCSession(peer: me, securityIdentity: nil, encryptionPreference: .required)
        s.delegate = self
        session = s
        let adv = MCNearbyServiceAdvertiser(peer: me, discoveryInfo: ["v": "\(Bump.shared.VERSION)"], serviceType: Bump.shared.SERVICE)
        adv.delegate = self
        adv.startAdvertisingPeer()
        advertiser = adv
        let br = MCNearbyServiceBrowser(peer: me, serviceType: Bump.shared.SERVICE)
        br.delegate = self
        br.startBrowsingForPeers()
        browser = br
        updateMotion()
        Diag.log("friends", "bump_start", ["uwb": uwb])
    }

    private func stop() {
        guard running else { return }
        running = false
        advertiser?.stopAdvertisingPeer(); advertiser = nil
        browser?.stopBrowsingForPeers(); browser = nil
        for p in peers.values { p.ni?.invalidate(); logPeer(p) }
        peers.removeAll()
        session?.disconnect(); session = nil
        updateMotion()
        if card?.phase == .ask || card?.phase == .waiting { dismiss() }
        Diag.log("friends", "bump_stop")
    }

    /// A gesture recognizer on the app window that sees every touch and never claims one.
    private func installTouches() {
        guard !touchesInstalled,
              let window = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene })
                .flatMap(\.windows).first(where: \.isKeyWindow) else { return }
        touchesInstalled = true
        window.addGestureRecognizer(TouchSpy { [weak self] in self?.touched() })
    }

    // MARK: Peers

    private func connected(_ id: MCPeerID) {
        guard running, peers[id] == nil else { return }
        let p = Peer(id)
        peers[id] = p
        Diag.log("friends", "bump_connected", ["peers": peers.count])
        var token: String?
        if uwb {
            let ni = NISession()
            ni.delegate = self
            p.ni = ni
            token = ni.discoveryToken.flatMap { try? NSKeyedArchiver.archivedData(withRootObject: $0, requiringSecureCoding: true) }?
                .base64EncodedString()
        }
        send(Bump.shared.caps(uwb: uwb, token: token), to: id)
    }

    private func disconnected(_ id: MCPeerID) {
        guard let p = peers.removeValue(forKey: id) else { return }
        p.ni?.invalidate()
        logPeer(p)
        if card?.peer == id.displayName, card?.phase == .ask || card?.phase == .waiting { dismiss() }
    }

    /// How near a connected phone came: "they touched and nothing happened" is told from "they never met".
    private func logPeer(_ p: Peer) {
        Diag.log("friends", "bump_disconnected", ["ranged": p.ranging, "uwb": p.peerUwb, "said_hello": p.helloSent,
                                                  "nearest_cm": p.nearest.map { Int(($0 * 100).rounded()) }])
    }

    private func received(_ m: BumpMessage, from id: MCPeerID) {
        guard let p = peers[id] else { return }
        switch m.type {
        case BumpMessage.companion.TYPE_CAPS:
            p.peerUwb = m.uwb?.boolValue ?? false
            if let t = m.token, let data = Data(base64Encoded: t),
               let token = try? NSKeyedUnarchiver.unarchivedObject(ofClass: NIDiscoveryToken.self, from: data) {
                p.pendingToken = token
            }
            startRanging(p)
            updateMotion()
        case BumpMessage.companion.TYPE_JOLT:
            p.lastJolt = now
            if Bump.shared.joltsMatch(mine: myJolt.map { KotlinDouble(value: $0) }, theirs: KotlinDouble(value: now)) { bumped(p, how: "jolt") }
        case BumpMessage.companion.TYPE_HELLO:
            hello(m, from: p)
        default:
            guard let hs = p.handshake, card?.peer == id.displayName else { return }
            advance(hs.receive(m: m), p)
        }
    }

    /// Ranges with UWB, once both phones have it. The first time asks permission, so only on Add Friend.
    private func startRanging(_ p: Peer) {
        guard !p.ranging, let ni = p.ni, let token = p.pendingToken,
              Bump.shared.usesUwb(meUwb: uwb, peerUwb: p.peerUwb.map { KotlinBoolean(value: $0) }) else { return }
        guard onAddFriend || UserDefaults.standard.bool(forKey: Self.niAskedKey) else { return }
        UserDefaults.standard.set(true, forKey: Self.niAskedKey)
        p.ranging = true
        ni.run(NINearbyPeerConfiguration(peerToken: token))
    }

    private func distance(_ d: Float, session: NISession) {
        guard let p = peers.values.first(where: { $0.ni === session }) else { return }
        p.nearest = min(p.nearest ?? .infinity, Double(d))
        if p.proximity.feed(distanceM: Double(d), at: now) { bumped(p, how: "uwb") }
        if let h = p.pendingHello, p.proximity.agrees(at: now) { p.pendingHello = nil; hello(h, from: p) }
    }

    // MARK: Fallback: a jolt on both phones (no UWB, both on Add Friend)

    private var joltPeers: Bool {
        peers.values.contains { $0.peerUwb != nil && !Bump.shared.usesUwb(meUwb: uwb, peerUwb: KotlinBoolean(value: $0.peerUwb!)) }
    }

    private func updateMotion() {
        let want = running && Bump.shared.joltAllowed(meOnAddFriend: onAddFriend) && joltPeers && motion.isAccelerometerAvailable
        if want && !motion.isAccelerometerActive {
            motion.accelerometerUpdateInterval = 1.0 / 50
            var above = false
            motion.startAccelerometerUpdates(to: .main) { [weak self] data, _ in
                guard let self, let a = data?.acceleration else { return }
                let g = (a.x * a.x + a.y * a.y + a.z * a.z).squareRoot()
                // One jolt: the moment the force crosses 1.8 g (a shake is several; ShakeView handles those).
                if g > 1.8, !above {
                    above = true
                    MainActor.assumeIsolated { self.jolted() }
                } else if g < 1.3 { above = false }
            }
        } else if !want && motion.isAccelerometerActive {
            motion.stopAccelerometerUpdates()
        }
    }

    private func jolted() {
        if let j = myJolt, now - j < 1 { return }
        markJolt()
    }

    private func markJolt() {
        myJolt = now
        for p in peers.values where p.peerUwb != nil && !Bump.shared.usesUwb(meUwb: uwb, peerUwb: KotlinBoolean(value: p.peerUwb!)) {
            send(Bump.shared.jolt(), to: p.id)
            if Bump.shared.joltsMatch(mine: KotlinDouble(value: now), theirs: p.lastJolt.map { KotlinDouble(value: $0) }) { bumped(p, how: "jolt") }
        }
    }

    // MARK: Bump → hello → confirm → friends

    /// The phones touched: say who I am to that phone (and only to it).
    private func bumped(_ p: Peer, how: String) {
        guard card == nil, !p.helloSent else { return }
        p.helloSent = true
        UIImpactFeedbackGenerator(style: .rigid).impactOccurred()
        let a = model.account.account
        send(Bump.shared.hello(id: model.userId, name: model.settings.displayName, picture: a?.pictureUrl,
                               addFriend: onAddFriend), to: p.id)
        Diag.log("friends", "bump_discovered", ["how": how, "addFriend": onAddFriend])
        if let h = p.pendingHello { p.pendingHello = nil; hello(h, from: p) }
    }

    private func hello(_ h: BumpMessage, from p: Peer) {
        guard card == nil else { return }
        // Only believe a hello when this phone felt the bump too (or will, in a moment).
        if !p.helloSent {
            let agree = p.ranging ? p.proximity.agrees(at: now)
                                  : Bump.shared.joltsMatch(mine: myJolt.map { KotlinDouble(value: $0) }, theirs: p.lastJolt.map { KotlinDouble(value: $0) })
            if agree { bumped(p, how: p.ranging ? "uwb" : "jolt") } else { p.pendingHello = h; return }
        }
        let hs = BumpHandshake(meId: model.userId, meOnAddFriend: onAddFriend,
                               friendIds: Set(model.social.graph.friends.map(\.id)))
        let d = hs.hello(h: h)
        switch d {
        case .ignoreExisting:
            Diag.log("friends", "bump_ignored_existing")
            p.helloSent = false
            return
        case .ask, .autoAccept:
            break
        default:
            Diag.log("friends", "bump_ignored", ["why": d.name])
            p.helloSent = false
            return
        }
        p.handshake = hs
        lastTouch = Date()
        show(Card(peer: p.id.displayName, name: h.name ?? "", picture: h.picture, phase: d == .autoAccept ? .joining : .ask))
        if d == .autoAccept { confirm() }
    }

    /// I tapped Add (or both are on Add Friend).
    func confirm() {
        #if DEBUG
        if card?.peer == "demo" {
            setPhase(.joining)
            Task { try? await Task.sleep(for: .seconds(1)); setPhase(.friends) }
            return
        }
        #endif
        guard let c = card, let p = peers.values.first(where: { $0.id.displayName == c.peer }), let hs = p.handshake else { return }
        setPhase(.waiting)
        Task {
            var invite: String?
            if hs.registersInvite {
                let id = Bump.shared.doNewInviteId()
                let t = now
                do {
                    try await model.server.register(Invite(id: id, fromId: model.userId, fromName: model.settings.displayName,
                                                           groupId: nil, groupName: nil, groupExpiresAt: nil, resortId: nil,
                                                           createdAt: t, expiresAt: Bump.shared.inviteExpiry(now: t), link: false))
                    invite = id
                } catch {
                    setPhase(.failed)
                    return
                }
            }
            send(Bump.shared.yes(invite: invite), to: p.id)
            advance(hs.confirm(), p)
        }
    }

    /// I tapped Not now (or closed the card).
    func decline() {
        if let c = card, let p = peers.values.first(where: { $0.id.displayName == c.peer }) {
            if let hs = p.handshake, c.phase == .ask || c.phase == .waiting { _ = hs.decline(); send(Bump.shared.no(), to: p.id) }
            p.handshake = nil
        }
        dismiss()
    }

    private func advance(_ step: BumpStep, _ p: Peer) {
        guard let hs = p.handshake, card?.peer == p.id.displayName else { return }
        switch step {
        case .accept:
            guard let invite = hs.inviteToAccept else { return }
            setPhase(.joining)
            Task {
                do {
                    let graph = try await model.server.accept(inviteId: invite)
                    model.social.apply(server: graph)
                    send(Bump.shared.done(), to: p.id)
                    advance(hs.accepted(), p)
                } catch {
                    setPhase(await friendsNow(hs) ? .friends : .failed)
                }
            }
        case .awaitDone:
            setPhase(.joining)
            // The other phone makes it; if its "done" gets lost, ask the server.
            let peerName = p.id.displayName
            Task {
                try? await Task.sleep(for: .seconds(15))
                guard card?.peer == peerName, card?.phase == .joining else { return }
                setPhase(await friendsNow(hs) ? .friends : .failed)
            }
        case .friends:
            Task {
                if let g = try? await model.server.social() { model.social.apply(server: g) }
            }
            setPhase(.friends)
        case .declined:
            setPhase(.declined)
        default:
            break
        }
    }

    private func friendsNow(_ hs: BumpHandshake) async -> Bool {
        guard let id = hs.peerId, let g = try? await model.server.social() else { return false }
        model.social.apply(server: g)
        return g.friends.contains { $0.id == id }
    }

    private func setPhase(_ phase: Phase) {
        guard var c = card, c.phase != phase else { return }
        c.phase = phase
        withAnimation(.spring(duration: 0.45)) { card = c }
        if phase == .friends {
            UINotificationFeedbackGenerator().notificationOccurred(.success)
            Diag.log("friends", "bump_friended")
        }
        if phase == .failed || phase == .declined { UINotificationFeedbackGenerator().notificationOccurred(.warning) }
        scheduleTimeout()
    }

    // MARK: Overlay

    private func show(_ c: Card) {
        withAnimation(.spring(duration: 0.5, bounce: 0.35)) { card = c }
        showOverlay()
        scheduleTimeout()
    }

    func dismiss() {
        cardTimeout?.cancel()
        if let c = card, let p = peers.values.first(where: { $0.id.displayName == c.peer }) { p.handshake = nil; p.helloSent = false }
        withAnimation(.easeOut(duration: 0.25)) { card = nil }
        Task {
            try? await Task.sleep(for: .milliseconds(300))
            if card == nil { overlay?.isHidden = true; overlay = nil }
        }
        refresh()
    }

    /// Nobody answered: let the card go.
    private func scheduleTimeout() {
        cardTimeout?.cancel()
        guard let phase = card?.phase else { return }
        let wait: Double = switch phase {
        case .ask: Bump.shared.ASK_S
        case .waiting, .joining: Bump.shared.CONFIRM_WAIT_S
        default: 8
        }
        cardTimeout = Task { [weak self] in
            try? await Task.sleep(for: .seconds(wait))
            guard !Task.isCancelled, let self, self.card?.phase == phase else { return }
            if phase == .waiting { self.setPhase(.declined) } else { self.dismiss() }
        }
    }

    /// A window above everything (sheets and full-screen covers too), only while a bump is on screen.
    private func showOverlay() {
        guard overlay == nil,
              let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene })
                .first(where: { $0.activationState == .foregroundActive }) ?? UIApplication.shared.connectedScenes.first as? UIWindowScene
        else { return }
        let w = UIWindow(windowScene: scene)
        w.windowLevel = .alert + 1
        w.backgroundColor = .clear
        let host = UIHostingController(rootView: BumpView(bump: self).environment(model))
        host.view.backgroundColor = .clear
        w.rootViewController = host
        w.isHidden = false
        if touchesInstalled { w.addGestureRecognizer(TouchSpy { [weak self] in self?.touched() }) }
        overlay = w
    }

    #if DEBUG
    @ObservationIgnored private var simulated = false

    /// Debug builds only: launch with `-bumpDemo Anca` (and `-bumpDemoAuto YES` for both-on-Add-Friend) to see
    /// a bump without a second phone: the card, the animation, the haptics. Nothing reaches the server.
    func simulateIfAsked() {
        guard let name = UserDefaults.standard.string(forKey: "bumpDemo"), !name.isEmpty else { return }
        let auto = UserDefaults.standard.bool(forKey: "bumpDemoAuto")
        Task {
            try? await Task.sleep(for: .seconds(2.5))
            UIImpactFeedbackGenerator(style: .rigid).impactOccurred()
            show(Card(peer: "demo", name: name, picture: nil, phase: auto ? .joining : .ask))
            guard auto else { return }
            try? await Task.sleep(for: .seconds(1.2))
            setPhase(.friends)
        }
    }

    #endif

    // MARK: Sending

    private func send(_ m: BumpMessage, to id: MCPeerID) {
        guard let session, session.connectedPeers.contains(id), let data = Bump.shared.encode(m: m).data(using: .utf8) else { return }
        try? session.send(data, toPeers: [id], with: .reliable)
    }
}

// MARK: - Delegates (called off the main thread)

extension BumpToFriend: MCSessionDelegate, MCNearbyServiceAdvertiserDelegate, MCNearbyServiceBrowserDelegate, NISessionDelegate {
    nonisolated func session(_ session: MCSession, peer peerID: MCPeerID, didChange state: MCSessionState) {
        Task { @MainActor in
            switch state {
            case .connected: self.connected(peerID)
            case .notConnected: self.disconnected(peerID)
            default: break
            }
        }
    }

    nonisolated func session(_ session: MCSession, didReceive data: Data, fromPeer peerID: MCPeerID) {
        guard let s = String(data: data, encoding: .utf8), let m = Bump.shared.decode(s: s) else { return }
        Task { @MainActor in self.received(m, from: peerID) }
    }

    nonisolated func session(_ session: MCSession, didReceive stream: InputStream, withName streamName: String, fromPeer peerID: MCPeerID) {}
    nonisolated func session(_ session: MCSession, didStartReceivingResourceWithName resourceName: String, fromPeer peerID: MCPeerID, with progress: Progress) {}
    nonisolated func session(_ session: MCSession, didFinishReceivingResourceWithName resourceName: String, fromPeer peerID: MCPeerID, at localURL: URL?, withError error: Error?) {}

    nonisolated func advertiser(_ advertiser: MCNearbyServiceAdvertiser, didReceiveInvitationFromPeer peerID: MCPeerID,
                                withContext context: Data?, invitationHandler: @escaping (Bool, MCSession?) -> Void) {
        Task { @MainActor in
            guard let s = self.session, self.running, s.connectedPeers.count < Bump.shared.MAX_PEERS else { return invitationHandler(false, nil) }
            invitationHandler(true, s)
        }
    }

    nonisolated func advertiser(_ advertiser: MCNearbyServiceAdvertiser, didNotStartAdvertisingPeer error: Error) {
        Diag.log("friends", "bump_advertise_failed", ["error": (error as NSError).code], level: "warn")
    }

    nonisolated func browser(_ browser: MCNearbyServiceBrowser, foundPeer peerID: MCPeerID, withDiscoveryInfo info: [String: String]?) {
        Task { @MainActor in
            // One side invites (the smaller random name), so two phones don't cross invitations.
            guard let s = self.session, self.running, info?["v"] == "\(Bump.shared.VERSION)",
                  self.me.displayName < peerID.displayName, s.connectedPeers.count < Bump.shared.MAX_PEERS,
                  !s.connectedPeers.contains(peerID) else { return }
            browser.invitePeer(peerID, to: s, withContext: nil, timeout: 10)
        }
    }

    nonisolated func browser(_ browser: MCNearbyServiceBrowser, didNotStartBrowsingForPeers error: Error) {
        Diag.log("friends", "bump_browse_failed", ["error": (error as NSError).code], level: "warn")
    }

    nonisolated func browser(_ browser: MCNearbyServiceBrowser, lostPeer peerID: MCPeerID) {}

    nonisolated func session(_ session: NISession, didUpdate nearbyObjects: [NINearbyObject]) {
        guard let d = nearbyObjects.first?.distance else { return }
        Task { @MainActor in self.distance(d, session: session) }
    }

    nonisolated func session(_ session: NISession, didInvalidateWith error: Error) {
        Task { @MainActor in
            guard let p = self.peers.values.first(where: { $0.ni === session }) else { return }
            p.ranging = false
            p.ni = nil
            Diag.log("friends", "bump_ni_invalid", ["error": (error as NSError).code], level: "warn")
        }
    }
}

/// Sees every touch on a window, for "stop after 2 minutes without interaction", and never takes one.
private final class TouchSpy: UIGestureRecognizer, UIGestureRecognizerDelegate {
    private let onTouch: () -> Void

    init(_ onTouch: @escaping () -> Void) {
        self.onTouch = onTouch
        super.init(target: nil, action: nil)
        cancelsTouchesInView = false
        delaysTouchesBegan = false
        delaysTouchesEnded = false
        delegate = self
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        onTouch()
        state = .failed
    }

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }
}
