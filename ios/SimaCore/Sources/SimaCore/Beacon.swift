import Foundation

/// The bytes an Android phone advertises as service data of the SIMA service (PROTOCOL.md section 9). An iPhone
/// cannot send them (iOS lets apps advertise only a name and service ids), but it reads them: they say, without a
/// connection, whether the other phone has news and which open call for help it carries.
public struct Beacon: Equatable, Sendable {
    public let tag: UInt32
    public let digest: UInt32
    public let topPriority: Priority?
    /// The low 32 bits of the id of an open call for help whose owner may be found by signal strength.
    public let sos: UInt32?

    public init(tag: UInt32, digest: UInt32, topPriority: Priority?, sos: UInt32? = nil) {
        (self.tag, self.digest, self.topPriority, self.sos) = (tag, digest, topPriority, sos)
    }

    public static let size = 9

    /// Format 2: high half of byte 0 is the format, low half the most urgent priority or 15.
    public func encode() -> [UInt8] {
        var b: [UInt8] = [UInt8(2 << 4 | Int(topPriority?.rawValue ?? 0xf))]
        b += Wire.bytes(tag) + Wire.bytes(digest)
        if let sos { b += Wire.bytes(sos) }
        return b
    }

    /// Reads format 2, and format 1 that Android 0.1.0 to 0.1.6 sent as manufacturer data under 0xFFFF.
    public static func decode(_ b: [UInt8]?) -> Beacon? {
        guard let b, let head = b.first else { return nil }
        if head >> 4 == 2, b.count >= size {
            return Beacon(tag: UInt32(Wire.number(b, 1, 4)), digest: UInt32(Wire.number(b, 5, 4)),
                          topPriority: Priority(rawValue: head & 0xf), sos: b.count >= size + 4 ? UInt32(Wire.number(b, 9, 4)) : nil)
        }
        return decodeV1(b)
    }

    public static func decodeV1(_ b: [UInt8]?) -> Beacon? {
        guard let b, b.count >= 10, b[0] == 1 else { return nil }
        return Beacon(tag: UInt32(Wire.number(b, 1, 4)), digest: UInt32(Wire.number(b, 5, 4)),
                      topPriority: Priority(rawValue: b[9]), sos: b.count >= 14 ? UInt32(Wire.number(b, 10, 4)) : nil)
    }
}

/// Which nearby phones to call, and how many there are. The rules of ConnectionPlanner.kt, cut to what an iPhone
/// can do: it calls Android phones when their beacon says they have news, and other iPhones on a timer.
/// Keys are whatever the radio names a phone by (a CoreBluetooth identifier). Times are milliseconds.
public final class NeighbourBook {
    final class Peer {
        var beacon: Beacon?
        var lastSeen: Int64 = 0
        var calledAt: Int64 = .min / 2
        /// Our digest and theirs when the last exchange ended. Equal again means nothing new on either side.
        var syncedPair: (UInt32, UInt32)?
        var failures = 0
    }

    private var peers: [String: Peer] = [:]
    public static let nearbyMs: Int64 = 30_000
    /// Phones without a beacon (iPhones) cannot say they have news: call each at most this often.
    public static let blindCallMs: Int64 = 20_000

    public init() {}

    public func heard(_ key: String, beacon: Beacon?, now: Int64) {
        let p = peers[key] ?? Peer()
        peers[key] = p
        if let beacon, p.beacon != beacon { p.beacon = beacon }
        p.lastSeen = now
    }

    /// True when calling this phone now can bring or take something new.
    public func shouldCall(_ key: String, myDigest: UInt32, now: Int64) -> Bool {
        guard let p = peers[key] else { return false }
        let backoff = Int64(min(p.failures, 5)) * 15_000
        if now - p.calledAt < max(4_000, backoff) { return false }
        guard let b = p.beacon else { return now - p.calledAt >= Self.blindCallMs }
        if let pair = p.syncedPair, pair.0 == myDigest, pair.1 == b.digest { return false }
        return true
    }

    public func calling(_ key: String, now: Int64) { peers[key]?.calledAt = now }

    public func synced(_ key: String, myDigest: UInt32, now: Int64) {
        guard let p = peers[key] else { return }
        p.failures = 0
        if let b = p.beacon { p.syncedPair = (myDigest, b.digest) }
    }

    public func failed(_ key: String) { peers[key]?.failures += 1 }

    /// Phones heard in the last 30 seconds, counted once each: one Android phone advertises under a new address
    /// every few minutes, but keeps its tag until the tag also changes.
    public func nearby(now: Int64) -> Int {
        let recent = peers.values.filter { now - $0.lastSeen < Self.nearbyMs }
        return Set(recent.compactMap { $0.beacon?.tag }).count + recent.filter { $0.beacon == nil }.count
    }

    public func forget(olderThan ms: Int64, now: Int64) { peers = peers.filter { now - $0.value.lastSeen < ms } }
}
