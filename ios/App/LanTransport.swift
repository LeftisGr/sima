import Foundation
import Network
import SimaCore

/// Phones on the same Wi-Fi, no internet needed: `_sima._tcp` over Bonjour, then the frames of PROTOCOL.md section 8
/// over TCP, as WifiTransports.kt does. The phone with the lower name calls, so two phones open one link.
/// iOS asks the person once for "local network" access; refusing it just leaves this off.
final class LanTransport {
    private static let type = "_sima._tcp"
    private static let maxLinks = 6

    private let node: RelayNode
    private let clock: () -> Int64
    private let myName = "sima-" + String(format: "%08x", UInt32.random(in: 0...UInt32.max))
    private var listener: NWListener?
    private var browser: NWBrowser?
    private var links: [String: Link] = [:]

    var onEvent: () -> Void = {}
    var peers: Int { links.count }

    init(node: RelayNode, clock: @escaping () -> Int64) {
        self.node = node
        self.clock = clock
    }

    private final class Link {
        let connection: NWConnection
        var session: SyncSession!
        init(_ c: NWConnection) { connection = c }
    }

    func start() {
        guard listener == nil else { return }
        let parameters = NWParameters.tcp
        parameters.includePeerToPeer = false
        if let l = try? NWListener(using: parameters) {
            l.service = NWListener.Service(name: myName, type: Self.type)
            l.newConnectionHandler = { [weak self] c in self?.serve("in-\(c.endpoint)", c) }
            l.stateUpdateHandler = { [weak self] s in if case .failed = s { self?.restart() } }
            l.start(queue: .main)
            listener = l
        }
        let b = NWBrowser(for: .bonjour(type: Self.type, domain: nil), using: .tcp)
        b.browseResultsChangedHandler = { [weak self] results, _ in self?.found(results) }
        b.start(queue: .main)
        browser = b
    }

    func stop() {
        listener?.cancel()
        browser?.cancel()
        links.values.forEach { $0.connection.cancel() }
        (listener, browser, links) = (nil, nil, [:])
    }

    private func restart() {
        stop()
        DispatchQueue.main.asyncAfter(deadline: .now() + 30) { [weak self] in self?.start() }
    }

    func kick() { links.values.forEach { $0.session.pushNew() } }

    private func found(_ results: Set<NWBrowser.Result>) {
        for r in results {
            guard case let .service(name, _, _, _) = r.endpoint else { continue }
            // After a network change iOS may still hold our old name and show us as "sima-… (2)": that is us.
            let other = name.components(separatedBy: " (").first ?? name
            guard other.hasPrefix("sima-"), other != myName, myName < other, links[other] == nil, links.count < Self.maxLinks else { continue }
            serve(other, NWConnection(to: r.endpoint, using: .tcp))
        }
    }

    private func serve(_ name: String, _ c: NWConnection) {
        guard links[name] == nil, links.count < Self.maxLinks else { return c.cancel() }
        let link = Link(c)
        link.session = SyncSession(node: node, link: "lan:\(name)", clock: clock) { [weak c] bytes in
            c?.send(content: Data(bytes), completion: .contentProcessed { _ in })
        }
        links[name] = link
        c.stateUpdateHandler = { [weak self] s in
            switch s {
            case .ready: link.session.start(); self?.receive(name, link)
            case .failed, .cancelled: self?.links[name] = nil; self?.onEvent()
            default: break
            }
        }
        c.start(queue: .main)
        // A link that stays silent is closed, as on Android, so that a phone that left does not hold a slot.
        DispatchQueue.main.asyncAfter(deadline: .now() + 120) { [weak self] in
            if self?.links[name] === link { c.cancel() }
        }
    }

    private func receive(_ name: String, _ link: Link) {
        link.connection.receive(minimumIncompleteLength: 1, maximumLength: 4096) { [weak self] data, _, done, error in
            if let data, !data.isEmpty {
                link.session.onBytes([UInt8](data))
                self?.onEvent()
            }
            if done || error != nil || link.session.failed { return link.connection.cancel() }
            self?.receive(name, link)
        }
    }
}
