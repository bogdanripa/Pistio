import Foundation
import Network
import Observation
import Shared

/// Is there a connection? NWPathMonitor, plus a developer switch that makes the app behave as if there were none
/// (launch with `-forceOffline YES`): every call to Pistio's server and to OpenStreetMap fails at once, like in
/// airplane mode, so the offline paths can be tried in the simulator.
@MainActor
@Observable
final class Connectivity {
    static let shared = Connectivity()

    /// Developer switch: behave as offline.
    nonisolated static var forcedOffline: Bool { UserDefaults.standard.bool(forKey: "forceOffline") }

    private(set) var pathOnline = true
    /// Cellular or a personal hotspot: big downloads wait for Wi-Fi.
    private(set) var expensive = false
    private(set) var wifi = false
    var online: Bool { pathOnline && !Self.forcedOffline }

    /// Called on the main actor when the connection comes back.
    @ObservationIgnored var onBackOnline: [() -> Void] = []
    @ObservationIgnored private let monitor = NWPathMonitor()

    private init() {
        monitor.pathUpdateHandler = { [weak self] path in
            let up = path.status == .satisfied
            let costly = path.isExpensive || path.isConstrained
            let wifi = path.usesInterfaceType(.wifi) && !costly
            Task { @MainActor in
                guard let self else { return }
                let was = self.online
                self.pathOnline = up
                self.expensive = costly
                self.wifi = wifi
                if self.online != was {
                    Diag.log("net", self.online ? "online" : "offline", ["expensive": costly])
                    if self.online { self.onBackOnline.forEach { $0() } }
                }
            }
        }
        monitor.start(queue: DispatchQueue(label: "pistio.net"))
        if Self.forcedOffline { Diag.log("net", "forced_offline") }
    }
}

/// Uploads that wait for a connection (Shared `UploadQueue`): lift waits measured on the mountain today, and quick
/// messages to friends tapped without signal. Saved on the
/// phone after every change, so a relaunch neither loses nor repeats them. A batch goes about once an hour, at
/// "Finish day", or right away for live data, and only when online; failures back off (1 min to 30 min).
///
/// A second one holds what I did (`actions`: remove a friend, leave a group, "How is it?", a notification switch): the app
/// shows it at once and never waits for the server. Apart, so none of them can hold up a "Need help".
@MainActor
final class UploadStore {
    private let queue: UploadQueue
    private let server: PistioServer
    private let name: String
    private var file: URL { FileStore.directory("sync").appendingPathComponent(name) }
    private var draining = false
    /// The batch on its way.
    private var drain: Task<Void, Never>?
    /// Each upload's answer (HTTP status, 0 for none), for whoever queued it (quick messages mark theirs sent).
    var onResult: ((Upload, Int) -> Void)?
    /// Before one goes out.
    var before: ((Upload) async -> Void)?

    static func actions(_ server: PistioServer) -> UploadStore {
        UploadStore(server: server, name: "actions.json", maxAgeS: UploadQueue.companion.KEEP_ACTIONS_S)
    }

    init(server: PistioServer, name: String = "uploads.json", maxAgeS: Double = 12 * 3600) {
        self.server = server
        self.name = name
        queue = UploadQueue(intervalS: 3600, maxItems: 1000, maxAgeS: maxAgeS)
        queue.load(s: FileStore.readText(file))
        Connectivity.shared.onBackOnline.append { [weak self] in self?.tick() }
        // One look a minute is enough: the queue itself decides whether anything is due (nothing runs offline).
        Task { [weak self] in
            while true {
                try? await Task.sleep(for: .seconds(60))
                self?.tick()
            }
        }
    }

    var pending: Int { Int(queue.size) }

    func add(kind: String, body: String, urgent: Bool) {
        _ = queue.add(kind: kind, body: body, now: Date().epoch, urgent: urgent)
        save()
        tick()
    }

    /// Something I did, as the call it takes (a POST).
    func add(_ call: ServerCall) {
        _ = queue.add(call: call, now: Date().epoch)
        save()
        tick()
    }

    /// What waits under [kind], oldest first.
    func bodies(_ kind: String) -> [String] { queue.bodies(kind: kind) }

    /// Signed out: nothing of it goes out any more.
    func clear() {
        queue.drop(kinds: Set(queue.kinds))
        save()
    }

    /// Signed out: what these [kinds] still had to send goes.
    func drop(kinds: Set<String>) {
        queue.drop(kinds: kinds)
        save()
    }

    /// "Finish day": send the day's uploads at the next chance.
    func finishDay() {
        queue.requestFlush()
        save()
        tick()
    }

    func tick() {
        guard !draining, server.hasSession, queue.due(now: Date().epoch, online: Connectivity.shared.online) else { return }
        draining = true
        let batch = queue.begin(now: Date().epoch)
        drain = Task {
            var sent = 0, through = true
            for u in batch where queue.has(u: u) {
                await before?(u)
                guard queue.has(u: u) else { continue }
                // One this version can't read any more counts as refused.
                var status = 400
                if let call = UploadQueue.companion.call(u: u) { status = await server.send(call) }
                let go = queue.result(u: u, status: Int32(status), now: Date().epoch)
                onResult?(u, status)
                if (200..<300).contains(status) { sent += 1 }
                if !go {
                    through = false
                    Diag.log("sync", "upload_paused", ["status": status, "left": Int(queue.size),
                        "retryInS": Int(queue.backoff.waitS(now: Date().epoch))], level: Backoff.companion.isTransient(status: Int32(status)) ? "debug" : "warn")
                    break
                }
            }
            queue.end(now: Date().epoch)
            save()
            draining = false
            if sent > 0 { Diag.log("sync", "uploaded", ["n": sent, "left": Int(queue.size)]) }
            // A message written while this batch was going out doesn't wait for the next minute.
            if through { tick() }
        }
    }

    /// Woken for a push: iOS stops the app again as soon as we say we're done, so wait for what's going out.
    func settle() async {
        await drain?.value
        tick()
        await drain?.value
    }

    private func save() { FileStore.writeText(queue.encode(), to: file) }
}
