import Foundation

/// One exchange between two phones over an ordered byte pipe. Frames as in PROTOCOL.md section 8.
public final class SyncSession {
    private let node: RelayNode, link: String, clock: () -> Int64, send: ([UInt8]) -> Void
    private var buffer: [UInt8] = []
    private var wanted = Set<MessageId>(), unconfirmed = Set<MessageId>(), peerHas = Set<MessageId>(), announced = Set<MessageId>()
    private var started = false, inventoryReceived = false, peerSatisfied = false, saidDone = false
    public private(set) var failed = false, received = 0, delivered = 0
    public var finished: Bool { saidDone && peerSatisfied && unconfirmed.isEmpty }

    public init(node: RelayNode, link: String, clock: @escaping () -> Int64, send: @escaping ([UInt8]) -> Void) {
        (self.node, self.link, self.clock, self.send) = (node, link, clock, send)
    }

    public func start() {
        guard !started else { return }
        started = true
        let ids = Array(node.inventory(clock()).prefix(1000))
        announced.formUnion(ids)
        let chunks = stride(from: 0, to: max(ids.count, 1), by: 60).map { Array(ids[$0..<min($0 + 60, ids.count)]) }
        for (i, chunk) in chunks.enumerated() { frame(1, [i == chunks.count - 1 ? 1 : 0] + encode(chunk)) }
    }

    public func pushNew() {
        guard !failed, started, inventoryReceived else { return }
        for id in node.inventory(clock()) where !peerHas.contains(id) && announced.insert(id).inserted { sendMessage(id) }
    }

    public func onBytes(_ bytes: [UInt8]) {
        guard !failed else { return }
        buffer += bytes
        while !failed, buffer.count >= 3 {
            let length = Int(buffer[1]) << 8 | Int(buffer[2])
            guard length <= 1024 else { failed = true; return }
            guard buffer.count >= 3 + length else { return }
            let type = buffer[0], payload = Array(buffer[3..<(3 + length)])
            buffer.removeFirst(3 + length)
            handle(type, payload)
        }
    }

    private func handle(_ type: UInt8, _ p: [UInt8]) {
        switch type {
        case 1:
            guard !p.isEmpty, (p.count - 1) % 8 == 0 else { failed = true; return }
            let ids = decode(p, 1)
            peerHas.formUnion(ids)
            let missing = ids.filter { !node.knows($0) && !wanted.contains($0) }
            if !missing.isEmpty { wanted.formUnion(missing); frame(2, encode(missing)) }
            if p[0] == 1 { inventoryReceived = true; doneIfSatisfied(); pushNew() }
        case 2:
            guard p.count % 8 == 0 else { failed = true; return }
            decode(p, 0).forEach(sendMessage)
        case 3:
            guard p.count >= 2 else { failed = true; return }
            let raw = Array(p[1...]), id = MessageId.of(raw)
            wanted.remove(id)
            peerHas.insert(id)
            let code: UInt8
            switch node.ingest(raw, hop: Int(p[0]), link: link, now: clock()) {
            case .new: code = 1; received += 1
            case .duplicate: code = 2
            case .rejected: code = 3
            }
            frame(4, encode([id]) + [code])
            doneIfSatisfied()
        case 4:
            guard p.count == 9 else { failed = true; return }
            let id = decode(Array(p[0..<8]), 0)[0]
            if unconfirmed.remove(id) != nil { peerHas.insert(id); if p[8] != 3 { delivered += 1 } }
        case 6:
            guard p.count % 8 == 0 else { failed = true; return }
            wanted.subtract(decode(p, 0))
            doneIfSatisfied()
        case 5: peerSatisfied = true
        default: break // A newer version may add frames.
        }
    }

    private func sendMessage(_ id: MessageId) {
        guard let e = node.envelope(id, clock()) else { return frame(6, encode([id])) }
        unconfirmed.insert(id)
        frame(3, [UInt8(e.hop)] + e.raw)
    }

    private func doneIfSatisfied() {
        if !saidDone, inventoryReceived, wanted.isEmpty { saidDone = true; frame(5, []) }
    }

    private func frame(_ type: UInt8, _ payload: [UInt8]) { send([type, UInt8(payload.count >> 8), UInt8(payload.count & 0xff)] + payload) }
    private func encode(_ ids: [MessageId]) -> [UInt8] { ids.flatMap { Wire.bytes($0.value) } }
    private func decode(_ p: [UInt8], _ offset: Int) -> [MessageId] {
        stride(from: offset, to: p.count, by: 8).map { MessageId(Wire.number(p, $0, 8)) }
    }
}
