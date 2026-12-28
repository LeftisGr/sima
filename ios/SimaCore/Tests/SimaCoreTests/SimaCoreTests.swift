import Foundation
import XCTest
@testable import SimaCore

/// The Swift core must read every message the Kotlin core wrote, byte for byte, and agree on its id.
final class SimaCoreTests: XCTestCase {
    let now: Int64 = 1_797_000_000

    func testKotlinVectors() throws {
        let url = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
            .appendingPathComponent("../../../../docs/vectors.json").standardized
        let vectors = try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as! [String: [String: Any]]
        XCTAssertFalse(vectors.isEmpty)
        for (name, v) in vectors {
            let hex = v["raw"] as! String
            let raw = stride(from: 0, to: hex.count, by: 2).map {
                UInt8(hex[hex.index(hex.startIndex, offsetBy: $0)...].prefix(2), radix: 16)!
            }
            let m = try Wire.decode(raw)
            XCTAssertEqual(m.id.description, v["id"] as? String, name)
            var broken = raw
            broken[30] ^= 1
            XCTAssertThrowsError(try Wire.decode(broken), name)
        }
    }

    func testSensitiveCategoryNeverLeaves() throws {
        let node = RelayNode()
        let m = try node.create(.incident, .domesticViolence, now: now)
        XCTAssertEqual(m.category, .sos)
    }

    func testChainOfFivePhones() throws {
        let phones = (0..<5).map { _ in RelayNode() }
        let sos = try phones[0].create(.incident, .trapped, now: now,
                                       position: Position(lat: 40.3, lon: 21.79, accuracyM: 8, time: now), people: 3)
        XCTAssertEqual(sos.raw.count, 134, "same size as the SOS with position and people in CoreTest.kt")
        for i in 0..<4 { exchange(phones[i], phones[i + 1]) }
        XCTAssertEqual(phones[4].incidents(now).first?.hop, 4)
        XCTAssertEqual(try phones[0].cancel(sos.id, .resolved, now: now + 60)?.type, .cancel)
        for i in 0..<4 { exchange(phones[i], phones[i + 1], at: now + 61) }
        XCTAssertEqual(phones[4].incidents(now + 61).first?.cancelled, .resolved)
    }

    /// The same bytes CoreTest.kt checks: what Android 0.1.7 sends, and what 0.1.0 to 0.1.6 sent.
    func testBeaconFormats() {
        let findable = Beacon(tag: 7, digest: 8, topPriority: .p0, sos: UInt32(bitPattern: -123456))
        XCTAssertEqual(findable.encode(), [0x20, 0, 0, 0, 7, 0, 0, 0, 8, 0xff, 0xfe, 0x1d, 0xc0])
        XCTAssertEqual(Beacon.decode(findable.encode()), findable)
        XCTAssertEqual(Beacon.decode(Array(findable.encode().prefix(9)))?.sos, nil)
        XCTAssertEqual(Beacon.decode([1, 0, 0, 0, 7, 0, 0, 0, 8, 0, 0xff, 0xfe, 0x1d, 0xc0]), findable)
        XCTAssertEqual(Beacon.decode([1, 0, 0, 0, 7, 0, 0, 0, 8, 0xff]), Beacon(tag: 7, digest: 8, topPriority: nil))
        XCTAssertEqual(Beacon(tag: 7, digest: 8, topPriority: nil).encode()[0], 0x2f)
        XCTAssertNil(Beacon.decode([0x30, 0, 0, 0, 0, 0, 0, 0, 0]))
        XCTAssertNil(Beacon.decode(nil))
    }

    func testOnePhoneUnderManyAddressesCountsOnce() {
        let book = NeighbourBook()
        for (n, key) in ["a1", "a2", "a3", "a4"].enumerated() {
            book.heard(key, beacon: Beacon(tag: 0x42, digest: UInt32(n), topPriority: nil), now: Int64(n) * 1000)
        }
        book.heard("b", beacon: Beacon(tag: 0x43, digest: 1, topPriority: nil), now: 4000)
        book.heard("iphone", beacon: nil, now: 4000)
        XCTAssertEqual(book.nearby(now: 5000), 3)
        XCTAssertEqual(book.nearby(now: 40_000), 0)
    }

    func testCallsOnlyWhenThereIsNews() {
        let book = NeighbourBook()
        book.heard("a", beacon: Beacon(tag: 1, digest: 5, topPriority: nil), now: 0)
        XCTAssertTrue(book.shouldCall("a", myDigest: 9, now: 10_000))
        book.calling("a", now: 10_000)
        book.synced("a", myDigest: 9, now: 11_000)
        XCTAssertFalse(book.shouldCall("a", myDigest: 9, now: 60_000), "nothing changed on either side")
        XCTAssertTrue(book.shouldCall("a", myDigest: 10, now: 60_000), "we have news")
        book.heard("i", beacon: nil, now: 0)
        XCTAssertTrue(book.shouldCall("i", myDigest: 9, now: 0))
        book.calling("i", now: 0)
        XCTAssertFalse(book.shouldCall("i", myDigest: 9, now: 15_000))
        XCTAssertTrue(book.shouldCall("i", myDigest: 9, now: 21_000))
    }

    func testUpdatesCarryFloorPeopleAndBattery() throws {
        let a = RelayNode(), b = RelayNode()
        let sos = try a.create(.incident, .trapped, now: now, people: 2, battery: 80)
        XCTAssertEqual(sos.battery, 80)
        XCTAssertNotNil(try a.update(sos.id, position: nil, sharing: .exact, now: now + 10, floor: -1))
        XCTAssertNotNil(try a.update(sos.id, position: Position(lat: 37.98, lon: 23.72, accuracyM: 12, time: now + 20),
                                     sharing: .exact, now: now + 20, battery: 64))
        exchange(a, b, at: now + 30)
        let seen = try XCTUnwrap(b.incidents(now + 30).first)
        XCTAssertEqual(seen.floor, -1, "the second update repeats the floor of the first")
        XCTAssertEqual(seen.people, 2)
        XCTAssertEqual(seen.battery, 64)
        XCTAssertEqual(seen.position?.accuracyM, 12)
        XCTAssertNil(try b.update(sos.id, position: nil, sharing: .exact, now: now + 40, floor: 2), "not b's call")
    }

    func testSnapshotKeepsOwnCallsCancellable() throws {
        let a = RelayNode()
        let sos = try a.create(.incident, .sos, now: now)
        _ = try a.respond(sos.id, .seen, now: now)
        let copy = RelayNode()
        copy.restore(a.snapshot(), now: now + 5)
        XCTAssertEqual(copy.incidents(now + 5).map(\.id), [sos.id])
        XCTAssertTrue(copy.incidents(now + 5)[0].mine)
        XCTAssertEqual(try copy.cancel(sos.id, .resolved, now: now + 6)?.type, .cancel)
        let broken = RelayNode()
        broken.restore(Array(a.snapshot().prefix(40)), now: now)
        XCTAssertTrue(broken.incidents(now).isEmpty)
    }

    /// Two sessions wired back to back, as a radio link would.
    private func exchange(_ a: RelayNode, _ b: RelayNode, at time: Int64? = nil) {
        let t = time ?? now
        var toA: [[UInt8]] = [], toB: [[UInt8]] = []
        let sa = SyncSession(node: a, link: "b", clock: { t }) { toB.append($0) }
        let sb = SyncSession(node: b, link: "a", clock: { t }) { toA.append($0) }
        sa.start(); sb.start()
        for _ in 0..<20 where !(toA.isEmpty && toB.isEmpty) {
            let (x, y) = (toA, toB)
            toA = []; toB = []
            x.forEach(sa.onBytes); y.forEach(sb.onBytes)
        }
    }
}
