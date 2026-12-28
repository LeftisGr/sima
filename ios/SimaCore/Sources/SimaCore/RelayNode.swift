import Foundation

public enum Ingest: Equatable { case new(MessageId, hop: Int), duplicate, rejected(Reject) }

struct Entry {
    let message: Message
    var hop: Int
    let receivedAt: Int64
    let mine: Bool
    let link: String
    /// A sender's clock may run ahead, so nothing lives longer than its lifetime after arrival.
    var expiresAt: Int64 { min(message.expiresAt, receivedAt + Int64(message.ttlMinutes) * 60) }
}

/// What a helper said: seen, coming, and so on. None of it proves that anybody arrived.
public struct Reaction: Sendable {
    public let status: ResponseStatus
    public let etaMinutes: Int?
    public let position: Position?
    public let at: Int64
    public let mine: Bool
}

public struct Incident: Sendable {
    public let root: Message
    public let hop: Int, mine: Bool
    public let receivedAt: Int64, expiresAt: Int64
    /// The newest position: from the latest update, or else the one sent with the call.
    public let position: Position?
    public let updatedAt: Int64
    public let reactions: [Reaction]
    public let receipts: Int
    public let confirmed: Bool
    public let cancelled: CancelReason?
    public let floor: Int?, people: Int?, battery: Int?
    public var id: MessageId { root.id }
    public var direct: Bool { hop <= 1 }
    /// Kept for callers of the first version.
    public var responses: [(ResponseStatus, Int?)] { reactions.map { ($0.status, $0.etaMinutes) } }
}

/// Store and forward, the same rules as RelayNode.kt. Not thread safe: call it from one actor or queue.
public final class RelayNode {
    private var entries: [MessageId: Entry] = [:]
    private var seen: [MessageId: Int64] = [:]
    private var cancelled: [MessageId: CancelReason] = [:]
    private var ownRoots: [MessageId: IncidentKey] = [:]
    private var ownReactions: [MessageId: IncidentKey] = [:]
    private var receiptDue: [MessageId: Int64] = [:]
    private var budgets: [String: (tokens: Double, last: Int64)] = [:]
    private let capacity: Int

    public var onNew: (Message, Int) -> Void = { _, _ in }
    public var onChange: () -> Void = {}

    public static let clockFloor: Int64 = 1_796_083_200
    public init(capacity: Int = 600) { self.capacity = capacity }

    // MARK: receiving

    public func ingest(_ raw: [UInt8], hop: Int, link: String, now: Int64) -> Ingest {
        guard raw.count <= Wire.maxSize else { return .rejected(.tooLong) }
        guard (1...Wire.maxHops).contains(hop) else { return .rejected(.hops) }
        let id = MessageId.of(raw)
        if let e = entries[id] {
            if hop < e.hop { entries[id]?.hop = hop }
            return .duplicate
        }
        if seen[id] != nil { return .duplicate }
        guard take(link, now) else { return .rejected(.rateLimited) }
        let m: Message
        do { m = try Wire.decode(raw) } catch { return .rejected(error as? Reject ?? .malformed) }
        guard hop <= m.maxHops else { return .rejected(.hops) }
        if now >= Self.clockFloor {
            if m.expiresAt <= now { return .rejected(.expired) }
            if m.createdAt > now + 86_400 { return .rejected(.fromFuture) }
        }
        if let reject = checkContext(m) {
            remember(m, now)
            return .rejected(reject)
        }
        let entry = Entry(message: m, hop: hop, receivedAt: now, mine: false, link: link)
        if entries.count >= capacity, !evict(for: entry, now) { return .rejected(.storeFull) }
        put(entry, now)
        if m.type == .incident, cancelled[m.id] == nil { receiptDue[m.id] = now + 3 + Int64.random(in: 0..<12) }
        onNew(m, hop)
        onChange()
        return .new(m.id, hop: hop)
    }

    private func take(_ link: String, _ now: Int64) -> Bool {
        var b = budgets[link] ?? (700, now)
        if now > b.last { b.tokens = min(700, b.tokens + Double(now - b.last) * 2) }
        b.last = now
        guard b.tokens >= 1 else { budgets[link] = b; return false }
        b.tokens -= 1
        budgets[link] = b
        return true
    }

    private func checkContext(_ m: Message) -> Reject? {
        guard let type = m.type, type.needsRef else { return nil }
        if type.authorOnly, let root = entries[m.ref]?.message, root.author != m.author { return .notAuthor }
        if cancelled[m.ref] != nil, type != .cancel { return .expired }
        let related = entries.values.filter { $0.message.ref == m.ref && $0.message.type == type }
        switch type {
        case .receipt where related.count >= 12: return .rateLimited
        case .response, .update:
            let previous = related.filter { $0.message.author == m.author }
            if previous.contains(where: { $0.message.createdAt >= m.createdAt }) { return .expired }
            if previous.isEmpty, related.count >= 40 { return .rateLimited }
        default: break
        }
        return nil
    }

    private func put(_ e: Entry, _ now: Int64) {
        let m = e.message
        entries[m.id] = e
        remember(m, now)
        switch m.type {
        case .update, .response:
            drop { $0.id != m.id && $0.type == m.type && $0.ref == m.ref && $0.author == m.author }
        case .cancel:
            if entries[m.ref] != nil { applyCancel(m) }
        case .incident, .hazard, .safe:
            drop { $0.ref == m.id && ($0.type?.authorOnly ?? false) && $0.author != m.author }
            if let c = entries.values.first(where: { $0.message.type == .cancel && $0.message.ref == m.id }) { applyCancel(c.message) }
        default: break
        }
    }

    private func applyCancel(_ c: Message) {
        cancelled[c.ref] = c.cancelReason
        receiptDue[c.ref] = nil
        drop { $0.ref == c.ref && $0.type != .cancel }
    }

    private func drop(_ condition: (Message) -> Bool) { entries = entries.filter { !condition($0.value.message) } }

    private func remember(_ m: Message, _ now: Int64) {
        seen[m.id] = max(m.expiresAt, now + Int64(m.ttlMinutes) * 60) + 3600
    }

    private func evict(for newcomer: Entry, _ now: Int64) -> Bool {
        expire(now)
        if entries.count < capacity { return true }
        let others = entries.values.filter { !$0.mine }
        guard let worst = others.map(\.message.priority).max(), worst >= newcomer.message.priority else { return false }
        let candidates = others.filter { $0.message.priority == worst }
        let perLink = Dictionary(grouping: candidates, by: \.link).mapValues(\.count)
        guard let victim = candidates.max(by: { (perLink[$0.link]!, -$0.receivedAt) < (perLink[$1.link]!, -$1.receivedAt) }) else { return false }
        if worst == newcomer.message.priority, (perLink[newcomer.link] ?? 0) + 1 > perLink[victim.link]! { return false }
        entries[victim.message.id] = nil
        return true
    }

    // MARK: sending

    private func shareable(_ e: Entry, _ now: Int64) -> Bool {
        (e.expiresAt > now || now < Self.clockFloor) && (e.mine || (e.message.relayAllowed && e.hop < e.message.maxHops))
            && cancelled[e.message.id] == nil
    }

    public func inventory(_ now: Int64) -> [MessageId] {
        entries.values.filter { shareable($0, now) }
            .sorted { ($0.message.priority, -$0.receivedAt) < ($1.message.priority, -$1.receivedAt) }
            .map(\.message.id)
    }

    public func envelope(_ id: MessageId, _ now: Int64) -> (hop: Int, raw: [UInt8])? {
        guard let e = entries[id], shareable(e, now) else { return nil }
        return (e.hop + 1, e.message.raw)
    }

    public func knows(_ id: MessageId) -> Bool { entries[id] != nil || seen[id] != nil }

    /// Four bytes that change with the set of shareable messages: the beacon's "I have news".
    public func digest(_ now: Int64) -> UInt32 {
        var x: UInt64 = 0
        for e in entries.values where shareable(e, now) { x ^= e.message.id.value &* 0x9E37_79B9_7F4A_7C15 }
        return UInt32(truncatingIfNeeded: x ^ (x >> 32))
    }

    // MARK: creating

    @discardableResult
    public func create(_ type: MessageType, _ category: Category, now: Int64, position: Position? = nil,
                       sharing: LocationSharing = .exact, relay: Bool = true, drill: Bool = false,
                       people: Int? = nil, battery: Int? = nil) throws -> Message {
        let key = IncidentKey()
        let ttl = type == .safe ? 360 : [.trapped, .collapse, .missingPerson].contains(category) ? 1440 : category.sensitive ? 180 : 720
        var attributes: [UInt8: [UInt8]] = [:]
        if let people { attributes[Attr.people] = [UInt8(min(max(people, 1), 255))] }
        if let battery { attributes[Attr.battery] = [UInt8(min(max(battery, 0), 100))] }
        let shared = position?.shared(sharing)
        let m = try Wire.encode(key: key, type: type, category: category.wire, createdAt: now, ttl: ttl,
                                hops: type == .incident ? 15 : 10, position: shared,
                                approximate: shared != nil && sharing == .approximate, relay: relay, drill: drill,
                                attributes: attributes)
        ownRoots[m.id] = key
        put(Entry(message: m, hop: 0, receivedAt: now, mine: true, link: ""), now)
        onChange()
        return m
    }

    @discardableResult
    public func cancel(_ id: MessageId, _ reason: CancelReason, now: Int64) throws -> Message? {
        guard let key = ownRoots[id], let root = entries[id]?.message, cancelled[id] == nil else { return nil }
        let m = try Wire.encode(key: key, type: .cancel, category: .none, createdAt: now,
                                ttl: min(remaining(root, now) + 10, Wire.maxTtl), hops: Wire.maxHops, ref: id,
                                relay: root.relayAllowed, drill: root.drill, attributes: [Attr.reason: [reason.rawValue]])
        put(Entry(message: m, hop: 0, receivedAt: now, mine: true, link: ""), now)
        onChange()
        return m
    }

    /// A newer position, floor, number of people or battery level for one of our own calls. Each update replaces the
    /// previous one, so it repeats whatever the previous one said that this one does not change.
    @discardableResult
    public func update(_ id: MessageId, position: Position?, sharing: LocationSharing, now: Int64,
                       floor: Int? = nil, people: Int? = nil, battery: Int? = nil) throws -> Message? {
        guard let key = ownRoots[id], let root = entries[id]?.message, cancelled[id] == nil, root.expiresAt > now || now < Self.clockFloor
        else { return nil }
        let previous = entries.values.filter { $0.message.type == .update && $0.message.ref == id }
            .max { $0.message.createdAt < $1.message.createdAt }?.message
        let fresh = position?.shared(sharing)
        let shared = fresh ?? previous?.position
        let approximate = fresh != nil ? sharing == .approximate : previous?.approximate == true
        let f = floor.map { min(max($0, -5), 120) } ?? previous?.floor
        let n = people.map { min(max($0, 1), 255) } ?? previous?.people
        let b = battery.map { min(max($0, 0), 100) } ?? previous?.battery
        if shared == nil, f == nil, n == nil, b == nil { return nil }
        var attributes: [UInt8: [UInt8]] = [:]
        if let f { attributes[Attr.floor] = [UInt8(bitPattern: Int8(f))] }
        if let n { attributes[Attr.people] = [UInt8(n)] }
        if let b { attributes[Attr.battery] = [UInt8(b)] }
        let m = try Wire.encode(key: key, type: .update, category: .none, createdAt: max(now, (previous?.createdAt ?? 0) + 1),
                                ttl: remaining(root, now), hops: root.maxHops, ref: id, position: shared,
                                approximate: approximate, relay: root.relayAllowed, drill: root.drill, attributes: attributes)
        put(Entry(message: m, hop: 0, receivedAt: now, mine: true, link: ""), now)
        onChange()
        return m
    }

    @discardableResult
    public func respond(_ id: MessageId, _ status: ResponseStatus, now: Int64, eta: Int? = nil,
                        position: Position? = nil) throws -> Message? {
        guard let root = entries[id]?.message, cancelled[id] == nil, ownRoots[id] == nil else { return nil }
        let key = ownReactions[id] ?? IncidentKey()
        ownReactions[id] = key
        let last = entries.values.filter { $0.mine && $0.message.type == .response && $0.message.ref == id }.map(\.message.createdAt).max() ?? 0
        var attributes: [UInt8: [UInt8]] = [Attr.status: [status.rawValue]]
        if let eta { attributes[Attr.eta] = [UInt8(min(max(eta, 0), 255))] }
        let m = try Wire.encode(key: key, type: .response, category: .none, createdAt: max(now, last + 1),
                                ttl: remaining(root, now), hops: root.maxHops, ref: id, position: position,
                                relay: root.relayAllowed, drill: root.drill, attributes: attributes)
        put(Entry(message: m, hop: 0, receivedAt: now, mine: true, link: ""), now)
        onChange()
        return m
    }

    private func remaining(_ root: Message, _ now: Int64) -> Int { Int(min(max((root.expiresAt - now) / 60 + 1, 1), 1440)) }

    // MARK: time

    /// Expires old messages and sends due receipts. About once a second while a radio is on.
    public func tick(_ now: Int64) {
        var changed = expire(now)
        for (id, due) in receiptDue where due <= now {
            receiptDue[id] = nil
            guard let root = entries[id]?.message else { continue }
            if entries.values.filter({ $0.message.type == .receipt && $0.message.ref == id }).count >= 5 { continue }
            if let r = try? Wire.encode(key: IncidentKey(), type: .receipt, category: .none, createdAt: now,
                                        ttl: min(remaining(root, now), 60), hops: root.maxHops, ref: id, drill: root.drill) {
                put(Entry(message: r, hop: 0, receivedAt: now, mine: true, link: ""), now)
                changed = true
            }
        }
        if changed { onChange() }
    }

    @discardableResult
    private func expire(_ now: Int64) -> Bool {
        guard now >= Self.clockFloor else { return false }
        let gone = entries.values.filter { $0.expiresAt <= now }.map(\.message.id)
        for id in gone { entries[id] = nil; ownRoots[id] = nil; ownReactions[id] = nil }
        seen = seen.filter { $0.value > now }
        cancelled = cancelled.filter { seen[$0.key] != nil }
        return !gone.isEmpty
    }

    // MARK: reading

    public func incidents(_ now: Int64) -> [Incident] {
        entries.values.filter { $0.message.type?.needsRef == false && ($0.expiresAt > now || now < Self.clockFloor) }
            .sorted { $0.receivedAt > $1.receivedAt }
            .map { e in
                let related = entries.values.filter { $0.message.ref == e.message.id }
                let update = related.filter { $0.message.type == .update }.max { $0.message.createdAt < $1.message.createdAt }
                let u = update?.message
                return Incident(
                    root: e.message, hop: e.hop, mine: e.mine, receivedAt: e.receivedAt, expiresAt: e.expiresAt,
                    position: u?.position ?? e.message.position, updatedAt: u?.createdAt ?? e.message.createdAt,
                    reactions: related.compactMap { r in
                        r.message.responseStatus.map {
                            Reaction(status: $0, etaMinutes: r.message.etaMinutes, position: r.message.position,
                                     at: r.message.createdAt, mine: r.mine)
                        }
                    },
                    receipts: related.filter { $0.message.type == .receipt }.count,
                    confirmed: related.contains { $0.message.type == .confirm }, cancelled: cancelled[e.message.id],
                    floor: u?.floor ?? e.message.floor, people: u?.people ?? e.message.people,
                    battery: u?.battery ?? e.message.battery)
            }
    }

    /// The most urgent priority among the messages we would share, for the "I have news" of a beacon.
    public func topPriority(_ now: Int64) -> Priority? {
        entries.values.filter { shareable($0, now) }.map(\.message.priority).min()
    }

    // MARK: keeping

    /// Everything as bytes, keys of our own calls included: the caller must encrypt it.
    public func snapshot() -> [UInt8] {
        var out: [UInt8] = [Self.snapshotVersion]
        func put32(_ v: Int) { out += Wire.bytes(UInt32(truncatingIfNeeded: v)) }
        func put64(_ v: Int64) { out += Wire.bytes(UInt64(bitPattern: v)) }
        func blob(_ b: [UInt8]) { put32(b.count); out += b }
        put32(entries.count)
        for e in entries.values {
            blob(e.message.raw); put32(e.hop); put64(e.receivedAt); out.append(e.mine ? 1 : 0); blob(Array(e.link.utf8))
        }
        put32(seen.count)
        for (id, until) in seen { out += Wire.bytes(id.value); put64(until) }
        put32(cancelled.count)
        for (id, reason) in cancelled { out += Wire.bytes(id.value); out.append(reason.rawValue) }
        for keys in [ownRoots, ownReactions] {
            put32(keys.count)
            for (id, key) in keys { out += Wire.bytes(id.value); out += key.seed }
        }
        return out
    }

    /// The reverse of snapshot. Anything that no longer decodes is left out; a broken file gives an empty node.
    public func restore(_ b: [UInt8], now: Int64) {
        var at = 0
        func need(_ n: Int) -> Bool { at + n <= b.count }
        func int() -> Int? { guard need(4) else { return nil }; defer { at += 4 }; return Int(Wire.number(b, at, 4)) }
        func long() -> Int64? { guard need(8) else { return nil }; defer { at += 8 }; return Int64(bitPattern: Wire.number(b, at, 8)) }
        func id() -> MessageId? { long().map { MessageId(UInt64(bitPattern: $0)) } }
        func bytes(_ n: Int) -> [UInt8]? { guard n >= 0, need(n) else { return nil }; defer { at += n }; return Array(b[at..<(at + n)]) }
        guard b.first == Self.snapshotVersion else { return }
        at = 1
        var restored: [MessageId: Entry] = [:]
        guard let count = int() else { return }
        for _ in 0..<count {
            guard let rawCount = int(), let raw = bytes(rawCount), let hop = int(), let received = long(),
                  let mine = bytes(1), let linkCount = int(), let link = bytes(linkCount) else { return }
            if let m = try? Wire.decode(raw) {
                restored[m.id] = Entry(message: m, hop: hop, receivedAt: received, mine: mine[0] == 1,
                                       link: String(decoding: link, as: UTF8.self))
            }
        }
        var seenRestored: [MessageId: Int64] = [:]
        guard let seenCount = int() else { return }
        for _ in 0..<seenCount { guard let i = id(), let until = long() else { return }; seenRestored[i] = until }
        var cancelledRestored: [MessageId: CancelReason] = [:]
        guard let cancelledCount = int() else { return }
        for _ in 0..<cancelledCount {
            guard let i = id(), let r = bytes(1) else { return }
            cancelledRestored[i] = CancelReason(rawValue: r[0]) ?? .byAuthor
        }
        var keys: [[MessageId: IncidentKey]] = []
        for _ in 0..<2 {
            var k: [MessageId: IncidentKey] = [:]
            guard let n = int() else { return }
            for _ in 0..<n { guard let i = id(), let seed = bytes(32) else { return }; k[i] = try? IncidentKey(seed: seed) }
            keys.append(k)
        }
        (entries, seen, cancelled, ownRoots, ownReactions) = (restored, seenRestored, cancelledRestored, keys[0], keys[1])
        expire(now)
        onChange()
    }

    static let snapshotVersion: UInt8 = 1
}
