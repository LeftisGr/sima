import Foundation
#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif

// The Swift twin of core/src/main/kotlin. docs/PROTOCOL.md is the rule, docs/vectors.json the check.

public enum MessageType: UInt8, Sendable {
    case incident = 1, hazard, safe, update, cancel, response, confirm, receipt

    public var needsRef: Bool { rawValue >= MessageType.update.rawValue }
    var authorOnly: Bool { self == .update || self == .cancel || self == .confirm }
}

public enum Priority: UInt8, Comparable, Sendable {
    case p0, p1, p2, p3
    public static func < (a: Priority, b: Priority) -> Bool { a.rawValue < b.rawValue }
}

public enum Category: UInt8, CaseIterable, Sendable {
    case none = 0, sos = 1
    case earthquake = 10, fire, flood, collapse, trapped, evacuation
    case cardiac = 20, injury, unconscious, firstAid, medicalHelp
    /// Known to the sender's phone only. See `wire`.
    case domesticViolence = 30, attack, threat, danger, stalking, personalDanger
    case missingPerson = 40, roadAccident, water, food, shelter, other

    public var sensitive: Bool { (30...39).contains(rawValue) }

    /// The category that may leave the phone.
    public var wire: Category { sensitive ? .sos : self }

    var priority: Priority {
        switch self {
        case .none: .p3
        case .evacuation, .firstAid, .medicalHelp, .missingPerson, .water, .food, .shelter, .other: .p1
        default: .p0
        }
    }
}

public enum ResponseStatus: UInt8, Sendable { case seen = 1, offering, onTheWay, assisted, withdrawn }
public enum CancelReason: UInt8, Sendable { case byAuthor = 1, resolved, mistake }
public enum LocationSharing: String, Codable, Sendable { case exact, approximate, none }

public struct Position: Equatable, Sendable {
    public var lat: Double, lon: Double, accuracyM: Int
    /// When the fix was taken, in seconds since 1970.
    public var time: Int64

    public init(lat: Double, lon: Double, accuracyM: Int, time: Int64) {
        (self.lat, self.lon, self.accuracyM, self.time) = (lat, lon, accuracyM, time)
    }

    /// The centre of a fixed one-kilometre cell, so repeated signals do not average out to the real spot.
    public var approximate: Position {
        let latStep = 1000 / 111_320.0
        let la = (floor(lat / latStep) + 0.5) * latStep
        let lonStep = 1000 / (111_320.0 * max(0.01, cos(la * .pi / 180)))
        let lo = min(180, max(-180, (floor(lon / lonStep) + 0.5) * lonStep))
        return Position(lat: la, lon: lo, accuracyM: max(accuracyM, 1000), time: time)
    }

    public func shared(_ s: LocationSharing) -> Position? {
        switch s {
        case .exact: self
        case .approximate: approximate
        case .none: nil
        }
    }
}

public struct MessageId: Hashable, Sendable, CustomStringConvertible {
    public let value: UInt64
    public init(_ v: UInt64) { value = v }
    static let none = MessageId(0)
    public var description: String {
        let s = String(value, radix: 16)
        return String(repeating: "0", count: 16 - s.count) + s
    }

    /// The first eight bytes of SHA-256 over the signed message.
    static func of(_ raw: [UInt8]) -> MessageId {
        MessageId(SHA256.hash(data: raw).prefix(8).reduce(0) { $0 << 8 | UInt64($1) })
    }
}

public enum Reject: Error, Equatable, Sendable {
    case tooShort, tooLong, version, malformed, signature, sensitiveCategory, priority, expired, fromFuture
    case ttl, hops, rateLimited, notAuthor, storeFull
}

public struct Message: Sendable {
    public let id: MessageId
    /// Nil when a newer version added a type this build does not know. It is still relayed.
    public let type: MessageType?
    public let priority: Priority
    public let category: Category?
    public let relayAllowed: Bool, drill: Bool, approximate: Bool
    public let createdAt: Int64
    public let ttlMinutes: Int, maxHops: Int
    public let ref: MessageId
    public let author: [UInt8]
    public let position: Position?
    let attributes: [UInt8: [UInt8]]
    public let raw: [UInt8]

    public var expiresAt: Int64 { createdAt + Int64(ttlMinutes) * 60 }
    public var responseStatus: ResponseStatus? { attributes[Attr.status]?.first.flatMap(ResponseStatus.init) }
    public var etaMinutes: Int? { attributes[Attr.eta]?.first.map(Int.init) }
    public var cancelReason: CancelReason { attributes[Attr.reason]?.first.flatMap(CancelReason.init) ?? .byAuthor }
    public var people: Int? { attributes[Attr.people]?.first.map(Int.init) }
    /// 0 is the ground floor, negative numbers are basements: a signed byte.
    public var floor: Int? {
        guard let b = attributes[Attr.floor], b.count == 1 else { return nil }
        let f = Int(Int8(bitPattern: b[0]))
        return (-5...120).contains(f) ? f : nil
    }
    /// The sender's battery, 0 to 100 per cent, when the message was made.
    public var battery: Int? {
        guard let b = attributes[Attr.battery], b.count == 1, b[0] <= 100 else { return nil }
        return Int(b[0])
    }
}

enum Attr {
    static let people: UInt8 = 1, eta: UInt8 = 2, status: UInt8 = 3, reason: UInt8 = 4, floor: UInt8 = 5, battery: UInt8 = 6
}

/// Ed25519 key of one signal.
public struct IncidentKey {
    let key: Curve25519.Signing.PrivateKey
    public init() { key = .init() }
    public init(seed: [UInt8]) throws { key = try .init(rawRepresentation: seed) }
    var publicKey: [UInt8] { [UInt8](key.publicKey.rawRepresentation) }
    var seed: [UInt8] { [UInt8](key.rawRepresentation) }
}

public enum Wire {
    static let header = 52, positionSize = 14, signature = 64, maxAttributes = 32
    public static let minSize = header + 1 + signature
    public static let maxSize = header + positionSize + 1 + maxAttributes + signature
    static let maxTtl = 1440, maxHops = 30

    static func encode(
        key: IncidentKey, type: MessageType, category: Category, createdAt: Int64, ttl: Int, hops: Int,
        ref: MessageId = .none, position: Position? = nil, approximate: Bool = false, relay: Bool = true,
        drill: Bool = false, attributes: [UInt8: [UInt8]] = [:]
    ) throws -> Message {
        guard !category.sensitive else { throw Reject.sensitiveCategory }
        var b: [UInt8] = [1, type.rawValue]
        b.append((relay ? 1 : 0) | (position != nil ? 2 : 0) | (drill ? 4 : 0) | (approximate ? 8 : 0))
        b += [defaultPriority(type, category).rawValue, category.rawValue]
        b += bytes(UInt32(truncatingIfNeeded: createdAt)) + bytes(UInt16(ttl)) + [UInt8(hops)] + bytes(ref.value)
        b += key.publicKey
        if let p = position {
            b += bytes(Int32((p.lat * 1e6).rounded())) + bytes(Int32((p.lon * 1e6).rounded()))
            b += bytes(UInt16(min(max(p.accuracyM, 0), 0xffff))) + bytes(UInt32(truncatingIfNeeded: p.time))
        }
        let attrs = attributes.sorted { $0.key < $1.key }.flatMap { [$0.key, UInt8($0.value.count)] + $0.value }
        b.append(UInt8(attrs.count))
        b += attrs
        return try decode(b + [UInt8](key.key.signature(for: b)))
    }

    /// Structure, signature and every rule that needs no context.
    public static func decode(_ raw: [UInt8]) throws -> Message {
        guard let first = raw.first else { throw Reject.tooShort }
        guard first == 1 else { throw Reject.version }
        guard raw.count >= minSize else { throw Reject.tooShort }
        guard raw.count <= maxSize else { throw Reject.tooLong }
        let flags = raw[2]
        guard let priority = Priority(rawValue: raw[3]) else { throw Reject.malformed }
        let created = Int64(number(raw, 5, 4)), ttl = Int(number(raw, 9, 2)), hops = Int(raw[11])
        let ref = MessageId(number(raw, 12, 8))
        let author = Array(raw[20..<52])
        var at = header
        var position: Position?
        if flags & 2 != 0 {
            guard raw.count >= minSize + positionSize else { throw Reject.tooShort }
            let lat = Double(Int32(truncatingIfNeeded: number(raw, at, 4))) / 1e6
            let lon = Double(Int32(truncatingIfNeeded: number(raw, at + 4, 4))) / 1e6
            guard abs(lat) <= 90, abs(lon) <= 180 else { throw Reject.malformed }
            position = Position(lat: lat, lon: lon, accuracyM: Int(number(raw, at + 8, 2)), time: Int64(number(raw, at + 10, 4)))
            at += positionSize
        }
        let length = Int(raw[at])
        at += 1
        guard length <= maxAttributes, raw.count - at == length + signature else { throw Reject.malformed }
        var attributes: [UInt8: [UInt8]] = [:]
        let end = at + length
        while at < end {
            guard at + 1 < end, at + 2 + Int(raw[at + 1]) <= end else { throw Reject.malformed }
            let size = Int(raw[at + 1])
            attributes[raw[at]] = Array(raw[(at + 2)..<(at + 2 + size)])
            at += 2 + size
        }
        guard (1...maxTtl).contains(ttl) else { throw Reject.ttl }
        guard (1...maxHops).contains(hops) else { throw Reject.hops }
        let category = Category(rawValue: raw[4])
        if category?.sensitive == true { throw Reject.sensitiveCategory }
        let type = MessageType(rawValue: raw[1])
        if let type {
            guard type.needsRef == (ref != .none) else { throw Reject.malformed }
            guard allowed(type, priority) else { throw Reject.priority }
            if type == .response, attributes[Attr.status]?.count != 1 { throw Reject.malformed }
        } else if priority == .p0 {
            throw Reject.priority
        }
        let signed = raw.count - signature
        guard let key = try? Curve25519.Signing.PublicKey(rawRepresentation: author),
              key.isValidSignature(Data(raw[signed...]), for: Data(raw[..<signed])) else { throw Reject.signature }
        return Message(
            id: .of(raw), type: type, priority: priority, category: category, relayAllowed: flags & 1 != 0,
            drill: flags & 4 != 0, approximate: flags & 8 != 0, createdAt: created, ttlMinutes: ttl, maxHops: hops,
            ref: ref, author: author, position: position, attributes: attributes, raw: raw)
    }

    static func defaultPriority(_ t: MessageType, _ c: Category) -> Priority {
        switch t {
        case .incident: c.priority
        case .update, .cancel, .response, .confirm: .p1
        case .hazard, .receipt: .p2
        case .safe: .p3
        }
    }

    private static func allowed(_ t: MessageType, _ p: Priority) -> Bool {
        t == .incident ? p <= .p1 : p == defaultPriority(t, .none)
    }

    static func bytes<T: FixedWidthInteger>(_ v: T) -> [UInt8] { withUnsafeBytes(of: v.bigEndian, Array.init) }

    static func number(_ b: [UInt8], _ at: Int, _ size: Int) -> UInt64 {
        b[at..<(at + size)].reduce(0) { $0 << 8 | UInt64($1) }
    }
}
