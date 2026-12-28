package app.blacktree.sima.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

private const val NOW = 1_800_000_000L
private val KOZANI = Position(40.3007, 21.7889, 12, NOW - 5)

private fun RelayNode.sos(now: Long = NOW, category: Category = Category.SOS) =
    create(MessageType.INCIDENT, category, now, KOZANI)

/** Runs one full exchange between two nodes, cutting the bytes into BLE-sized pieces. */
private fun sync(a: RelayNode, b: RelayNode, now: Long = NOW, mtu: Int = 20, linkA: String = "b", linkB: String = "a"): Pair<SyncSession, SyncSession> {
    val toA = ArrayDeque<ByteArray>()
    val toB = ArrayDeque<ByteArray>()
    val sa = SyncSession(a, linkA, { now }) { it.toList().chunked(mtu).forEach { c -> toB += c.toByteArray() } }
    val sb = SyncSession(b, linkB, { now }) { it.toList().chunked(mtu).forEach { c -> toA += c.toByteArray() } }
    sa.start()
    sb.start()
    while (toA.isNotEmpty() || toB.isNotEmpty()) {
        toB.removeFirstOrNull()?.let(sb::onBytes)
        toA.removeFirstOrNull()?.let(sa::onBytes)
    }
    return sa to sb
}

class WireTest {
    @Test fun roundTrip() {
        val key = IncidentKey.generate()
        val m = Wire.encode(
            key, MessageType.INCIDENT, Category.TRAPPED, NOW, 720, 15, position = KOZANI,
            attributes = mapOf(Attr.PEOPLE to byteArrayOf(3)),
        )
        val d = (Wire.decode(m.raw) as Decoded.Ok).message
        assertEquals(MessageType.INCIDENT, d.type)
        assertEquals(Category.TRAPPED, d.category)
        assertEquals(Priority.P0, d.priority)
        assertEquals(KOZANI.lat, d.position!!.lat, 1e-6)
        assertEquals(KOZANI.lon, d.position!!.lon, 1e-6)
        assertEquals(12, d.position!!.accuracyM)
        assertEquals(3, d.people)
        assertEquals(m.id, d.id)
        assertTrue("fits a Wi-Fi Aware message", m.raw.size + 1 <= 255)
        println("SOS with position: ${m.raw.size} bytes")
    }

    @Test fun everySingleBitFlipIsRejected() {
        val raw = Wire.encode(IncidentKey.generate(), MessageType.INCIDENT, Category.FIRE, NOW, 60, 15, position = KOZANI).raw
        for (i in raw.indices) for (bit in 0 until 8) {
            val bad = raw.copyOf()
            bad[i] = (bad[i].toInt() xor (1 shl bit)).toByte()
            assertTrue("byte $i bit $bit", Wire.decode(bad) is Decoded.Bad)
        }
    }

    @Test fun randomBytesNeverCrash() {
        val r = Random(7)
        repeat(20_000) {
            val b = ByteArray(r.nextInt(200)).also(r::nextBytes)
            if (b.isNotEmpty() && r.nextBoolean()) b[0] = 1
            assertTrue(Wire.decode(b) is Decoded.Bad)
        }
    }

    @Test fun everyTruncationIsRejected() {
        val raw = Wire.encode(IncidentKey.generate(), MessageType.SAFE, Category.NONE, NOW, 60, 5).raw
        for (n in raw.indices) assertTrue(Wire.decode(raw.copyOf(n)) is Decoded.Bad)
        assertTrue(Wire.decode(raw + 0) is Decoded.Bad)
    }

    @Test fun sensitiveCategoriesCannotBeEncoded() {
        for (c in Category.entries.filter { it.sensitive }) {
            assertEquals(Category.SOS, c.wire)
            assertTrue(runCatching {
                Wire.encode(IncidentKey.generate(), MessageType.INCIDENT, c, NOW, 60, 5)
            }.isFailure)
        }
    }

    @Test fun domesticViolenceLooksExactlyLikeAnySos() {
        val a = RelayNode().create(MessageType.INCIDENT, Category.DOMESTIC_VIOLENCE, NOW, KOZANI, ttlMinutes = 180)
        val b = RelayNode().create(MessageType.INCIDENT, Category.SOS, NOW, KOZANI, ttlMinutes = 180)
        // Everything before the author's one-time key.
        assertArrayEquals(a.raw.copyOf(20), b.raw.copyOf(20))
    }

    @Test fun hazardCannotClaimSosPriority() {
        assertTrue(runCatching {
            Wire.encode(IncidentKey.generate(), MessageType.HAZARD, Category.FIRE, NOW, 60, 5, priority = Priority.P0)
        }.isFailure)
    }

    /** Vectors let the Swift implementation prove that it speaks the same language. */
    @Test fun vectors() {
        val key = IncidentKey.fromSeed(ByteArray(32) { it.toByte() })
        val root = Wire.encode(key, MessageType.INCIDENT, Category.TRAPPED, NOW, 1440, 15, position = KOZANI,
            attributes = mapOf(Attr.PEOPLE to byteArrayOf(2)))
        val cases = linkedMapOf(
            "incident_trapped" to root,
            "incident_no_position" to Wire.encode(key, MessageType.INCIDENT, Category.SOS, NOW, 720, 15),
            "incident_approximate" to Wire.encode(key, MessageType.INCIDENT, Category.SOS, NOW, 180, 15,
                position = Geo.approximate(KOZANI), approximate = true, relayAllowed = false),
            "safe" to Wire.encode(key, MessageType.SAFE, Category.NONE, NOW, 360, 10, drill = true),
            "update" to Wire.encode(key, MessageType.UPDATE, Category.NONE, NOW + 60, 1440, 15, ref = root.id, position = KOZANI),
            "response" to Wire.encode(IncidentKey.fromSeed(ByteArray(32) { 9 }), MessageType.RESPONSE, Category.NONE, NOW + 90,
                1439, 15, ref = root.id, attributes = mapOf(Attr.STATUS to byteArrayOf(3), Attr.ETA_MINUTES to byteArrayOf(10))),
            "cancel" to Wire.encode(key, MessageType.CANCEL, Category.NONE, NOW + 120, 1440, 30, ref = root.id,
                attributes = mapOf(Attr.REASON to byteArrayOf(2))),
        )
        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        val json = cases.entries.joinToString(",\n", "{\n", "\n}\n") { (name, m) ->
            "  \"$name\": {\"id\": \"${m.id}\", \"raw\": \"${hex(m.raw)}\"}"
        }
        val file = File(System.getProperty("sima.vectors"))
        if (!file.exists()) file.writeText(json)
        assertEquals("the wire format changed", file.readText().replace("\r", ""), json)
    }
}

class RelayTest {
    @Test fun sosTravelsThroughFivePhones() {
        val phones = List(5) { RelayNode() }
        val sos = phones[0].sos()
        for (i in 0 until 4) sync(phones[i], phones[i + 1])
        val last = phones[4].incident(sos.id)!!
        assertEquals(4, last.hop)
        assertFalse(last.direct)
        assertTrue(phones[1].incident(sos.id)!!.direct)
    }

    @Test fun storeAndForwardWhenAuthorIsGone() {
        val a = RelayNode()
        val carrier = RelayNode()
        val c = RelayNode()
        val sos = a.sos()
        sync(a, carrier)
        sync(carrier, c, NOW + 1800)
        assertEquals(2, c.incident(sos.id)!!.hop)
    }

    @Test fun sameMessageThroughTwoTransportsIsOneIncident() {
        val a = RelayNode()
        val b = RelayNode()
        var alerts = 0
        b.onNew = { _, _ -> alerts++ }
        val sos = a.sos()
        sync(a, b, linkB = "bluetooth")
        assertTrue(b.ingest(sos.raw, 1, "wifi", NOW) is Ingest.Duplicate)
        sync(a, b, linkB = "lan")
        assertEquals(1, alerts)
        assertEquals(1, b.incidents(NOW).size)
    }

    @Test fun shorterRouteWins() {
        val b = RelayNode()
        val sos = RelayNode().sos()
        b.ingest(sos.raw, 4, "x", NOW)
        b.ingest(sos.raw, 1, "y", NOW)
        assertTrue(b.incident(sos.id)!!.direct)
    }

    @Test fun hopLimitStopsTheMessage() {
        val m = Wire.encode(IncidentKey.generate(), MessageType.INCIDENT, Category.FIRE, NOW, 60, 2)
        val phones = List(4) { RelayNode() }
        phones[0].ingest(m.raw, 1, "x", NOW)
        for (i in 0 until 3) sync(phones[i], phones[i + 1])
        assertNotNull(phones[1].incident(m.id))
        assertNull(phones[2].incident(m.id))
        assertEquals(Reject.HOPS, (phones[3].ingest(m.raw, 3, "x", NOW) as Ingest.Rejected).reason)
    }

    @Test fun messageMarkedNoRelayStaysWithDirectNeighbours() {
        val phones = List(3) { RelayNode() }
        val m = phones[0].create(MessageType.INCIDENT, Category.SOS, NOW, relayAllowed = false)
        sync(phones[0], phones[1])
        sync(phones[1], phones[2])
        assertNotNull(phones[1].incident(m.id))
        assertNull(phones[2].incident(m.id))
    }

    @Test fun cancelReachesEveryoneAndWipesTheIncident() {
        val a = RelayNode(); val b = RelayNode(); val c = RelayNode()
        val sos = a.sos()
        sync(a, b); sync(b, c)
        a.cancel(sos.id, CancelReason.RESOLVED, NOW + 60)
        sync(a, b, NOW + 61); sync(b, c, NOW + 62)
        assertEquals(CancelReason.RESOLVED, c.incident(sos.id)!!.cancelled)
        assertFalse(sos.id in c.inventory(NOW + 62))
    }

    @Test fun cancelThatOvertakesTheSosStillCounts() {
        val a = RelayNode()
        val sos = a.sos()
        val cancel = a.cancel(sos.id, CancelReason.MISTAKE, NOW + 5)!!
        val b = RelayNode()
        b.ingest(cancel.raw, 3, "x", NOW + 6)
        b.ingest(sos.raw, 3, "y", NOW + 7)
        assertNotNull(b.incident(sos.id)!!.cancelled)
    }

    @Test fun strangerCannotCancelMoveOrConfirm() {
        val a = RelayNode()
        val sos = a.sos()
        for (type in listOf(MessageType.CANCEL, MessageType.UPDATE, MessageType.CONFIRM)) {
            val forged = Wire.encode(IncidentKey.generate(), type, Category.NONE, NOW + 1, 60, 10, ref = sos.id, position = KOZANI)
            val late = RelayNode()
            late.ingest(sos.raw, 1, "x", NOW)
            assertEquals(Reject.NOT_AUTHOR, (late.ingest(forged.raw, 1, "evil", NOW + 2) as Ingest.Rejected).reason)
            // And when the forgery arrives first.
            val early = RelayNode()
            early.ingest(forged.raw, 1, "evil", NOW + 2)
            early.ingest(sos.raw, 1, "x", NOW + 3)
            val seen = early.incident(sos.id)!!
            assertNull(seen.cancelled)
            assertNull(seen.confirmedAt)
            assertEquals(NOW, seen.updatedAt)
        }
    }

    @Test fun expiredMessagesDisappearAndCannotBeReplayed() {
        val a = RelayNode(); val b = RelayNode()
        val m = a.create(MessageType.INCIDENT, Category.FIRE, NOW, ttlMinutes = 10)
        sync(a, b)
        b.tick(NOW + 601)
        assertNull(b.incident(m.id))
        assertEquals(Ingest.Duplicate, b.ingest(m.raw, 1, "x", NOW + 602))
        assertEquals(Reject.EXPIRED, (RelayNode().ingest(m.raw, 1, "x", NOW + 602) as Ingest.Rejected).reason)
        val muchLater = NOW + 48 * 3600
        b.tick(muchLater)
        assertEquals(Reject.EXPIRED, (b.ingest(m.raw, 1, "x", muchLater) as Ingest.Rejected).reason)
    }

    @Test fun clockThatRunsAheadDoesNotExtendLife() {
        val m = Wire.encode(IncidentKey.generate(), MessageType.INCIDENT, Category.SOS, NOW + 10 * 3600, 60, 5)
        val b = RelayNode()
        assertTrue(b.ingest(m.raw, 1, "x", NOW) is Ingest.New)
        b.tick(NOW + 3601)
        assertNull(b.incident(m.id))
        assertEquals(Ingest.Duplicate, b.ingest(m.raw, 1, "x", NOW + 3602))
        val farFuture = Wire.encode(IncidentKey.generate(), MessageType.INCIDENT, Category.SOS, NOW + 30 * 3600, 60, 5)
        assertEquals(Reject.FROM_FUTURE, (b.ingest(farFuture.raw, 1, "x", NOW) as Ingest.Rejected).reason)
    }

    @Test fun phoneThatLostItsClockStillReceivesAndRelays() {
        val lost = RelayNode()
        val sos = RelayNode().sos()
        val wrong = 1_577_836_800L // 1 January 2020
        assertTrue(lost.ingest(sos.raw, 1, "x", wrong) is Ingest.New)
        lost.tick(wrong + 5)
        assertEquals(1, lost.incidents(wrong + 5).size)
        assertTrue(sos.id in lost.inventory(wrong + 5))
    }

    @Test fun newerPositionReplacesOlder() {
        val a = RelayNode(); val b = RelayNode()
        val sos = a.sos()
        val first = a.update(sos.id, KOZANI.copy(lat = 40.31), LocationSharing.EXACT, NOW + 60)!!
        a.update(sos.id, KOZANI.copy(lat = 40.32), LocationSharing.EXACT, NOW + 120)
        sync(a, b, NOW + 121)
        assertEquals(40.32, b.incident(sos.id)!!.position!!.lat, 1e-6)
        assertTrue(b.ingest(first.raw, 1, "replay", NOW + 122) is Ingest.Rejected)
        assertEquals(40.32, b.incident(sos.id)!!.position!!.lat, 1e-6)
    }

    @Test fun floorTravelsAndSurvivesLaterPositions() {
        val a = RelayNode(); val b = RelayNode()
        val sos = a.sos()
        assertNull("nothing to say", a.update(sos.id, null, LocationSharing.EXACT, NOW + 30))
        a.update(sos.id, null, LocationSharing.EXACT, NOW + 60, floor = 4)
        sync(a, b, NOW + 61)
        assertEquals(4, b.incident(sos.id)!!.floor)
        assertEquals("the root position stays", KOZANI.lat, b.incident(sos.id)!!.position!!.lat, 1e-4)
        a.update(sos.id, KOZANI.copy(lat = 40.32), LocationSharing.EXACT, NOW + 120)
        sync(a, b, NOW + 121)
        assertEquals("a newer position keeps the floor", 4, b.incident(sos.id)!!.floor)
        assertEquals(40.32, b.incident(sos.id)!!.position!!.lat, 1e-6)
        a.update(sos.id, null, LocationSharing.EXACT, NOW + 180, floor = -1)
        sync(a, b, NOW + 181)
        assertEquals(-1, b.incident(sos.id)!!.floor)
        assertEquals("a newer floor keeps the position", 40.32, b.incident(sos.id)!!.position!!.lat, 1e-6)
        a.update(sos.id, null, LocationSharing.EXACT, NOW + 240, people = 3)
        sync(a, b, NOW + 241)
        assertEquals(3, b.incident(sos.id)!!.people)
        assertEquals("people keep the floor", -1, b.incident(sos.id)!!.floor)
        assertNull(RelayNode().sos().let { RelayNode().apply { ingest(it.raw, 1, "x", NOW) }.incident(it.id)!!.floor })
    }

    @Test fun offerIsNotConfirmation() {
        val a = RelayNode(); val b = RelayNode()
        val sos = a.sos()
        sync(a, b)
        b.respond(sos.id, ResponseStatus.OFFERING, NOW + 10)
        b.respond(sos.id, ResponseStatus.ON_THE_WAY, NOW + 11, etaMinutes = 7)
        sync(a, b, NOW + 12)
        val mine = a.incident(sos.id)!!
        assertEquals(listOf(ResponseStatus.ON_THE_WAY), mine.reactions.map { it.status })
        assertEquals(7, mine.reactions.single().etaMinutes)
        assertNull(mine.confirmedAt)
        assertNull("a helper cannot confirm for the author", b.confirm(sos.id, NOW + 13))
        a.confirm(sos.id, NOW + 20)
        sync(a, b, NOW + 21)
        assertNotNull(b.incident(sos.id)!!.confirmedAt)
    }

    @Test fun receiptsComeBackAndDoNotFlood() {
        val hub = RelayNode()
        val sos = hub.sos()
        val crowd = List(60) { RelayNode() }
        crowd.forEach { sync(hub, it) }
        for (t in 1L..40L) crowd.forEach { it.tick(NOW + t); sync(hub, it, NOW + t) }
        val receipts = hub.incident(sos.id)!!.receipts
        println("60 phones produced $receipts receipts")
        assertTrue("$receipts", receipts in 1..12)
    }

    @Test fun spammerCannotPushOutAnSos() {
        val node = RelayNode(capacity = 50)
        val sos = RelayNode().sos()
        node.ingest(sos.raw, 1, "honest", NOW)
        repeat(300) {
            node.ingest(Wire.encode(IncidentKey.generate(), MessageType.SAFE, Category.NONE, NOW, 60, 5).raw, 1, "spam", NOW)
            node.ingest(Wire.encode(IncidentKey.generate(), MessageType.INCIDENT, Category.SOS, NOW, 60, 5).raw, 1, "spam", NOW)
        }
        assertNotNull(node.incident(sos.id))
        assertTrue(node.size <= 50)
        val second = RelayNode().sos(NOW + 1)
        assertTrue("a full store still takes a new honest SOS", node.ingest(second.raw, 1, "other", NOW + 1) is Ingest.New)
    }

    @Test fun oneLinkCannotBurnTheBattery() {
        val node = RelayNode()
        val results = List(1500) {
            node.ingest(Wire.encode(IncidentKey.generate(), MessageType.SAFE, Category.NONE, NOW, 60, 5).raw, 1, "spam", NOW)
        }
        assertTrue(results.any { it is Ingest.Rejected && it.reason == Reject.RATE_LIMITED })
    }

    @Test fun stateSurvivesRestart() {
        val a = RelayNode(); val b = RelayNode()
        val sos = a.sos()
        val again = RelayNode().apply { restore(a.snapshot(), NOW + 5) }
        sync(again, b, NOW + 6)
        assertNotNull(b.incident(sos.id))
        assertNotNull("can still cancel after a restart", again.cancel(sos.id, CancelReason.MISTAKE, NOW + 7))
        val afterCancel = RelayNode().apply { restore(again.snapshot(), NOW + 8) }
        assertEquals(CancelReason.MISTAKE, afterCancel.incident(sos.id)!!.cancelled)
        assertTrue(runCatching { afterCancel.restore(byteArrayOf(1, 2, 3), NOW) }.isFailure)
        assertNotNull(afterCancel.incident(sos.id))
    }

    @Test fun approximatePositionHidesTheRealOne() {
        val m = RelayNode().create(MessageType.INCIDENT, Category.THREAT, NOW, KOZANI, LocationSharing.APPROXIMATE)
        assertTrue(m.approximate)
        assertTrue(m.position!!.accuracyM >= 1000)
        val near = Geo.approximate(KOZANI.copy(lat = KOZANI.lat + 0.0001))
        assertEquals("a fixed grid cannot be averaged out", m.position!!.lat, near.lat, 1e-6)
        assertTrue(Geo.distanceM(m.position!!, KOZANI) < 800)
        assertNull(RelayNode().create(MessageType.INCIDENT, Category.SOS, NOW, KOZANI, LocationSharing.NONE).position)
    }
}

class SyncTest {
    @Test fun bothSidesEndUpEqualAndFinish() {
        val a = RelayNode(); val b = RelayNode()
        repeat(120) { a.create(MessageType.SAFE, Category.NONE, NOW - it) }
        repeat(80) { b.create(MessageType.HAZARD, Category.FIRE, NOW - it) }
        val (sa, sb) = sync(a, b)
        assertTrue(sa.finished && sb.finished)
        assertEquals(200, a.size)
        assertEquals(200, b.size)
        assertEquals(a.digest(NOW), b.digest(NOW))
        assertEquals(120, sa.delivered)
        val (again, _) = sync(a, b)
        assertEquals("nothing is sent twice", 0, again.delivered)
    }

    @Test fun openLinkCarriesNewSosAtOnce() {
        val a = RelayNode(); val b = RelayNode()
        lateinit var sb: SyncSession
        val toA = ArrayDeque<ByteArray>()
        val sa = SyncSession(a, "b", { NOW }) { sb.onBytes(it) }
        sb = SyncSession(b, "a", { NOW }) { toA += it }
        fun pump() { while (toA.isNotEmpty()) sa.onBytes(toA.removeFirst()) }
        sa.start(); sb.start(); pump()
        val sos = a.sos()
        sa.pushNew(); pump()
        assertNotNull(b.incident(sos.id))
        assertTrue(sa.finished)
    }

    @Test fun garbageClosesTheSessionWithoutDamage() {
        val r = Random(3)
        repeat(500) {
            val node = RelayNode()
            val sos = node.sos()
            val s = SyncSession(node, "evil", { NOW }) {}
            s.start()
            repeat(20) { s.onBytes(ByteArray(r.nextInt(60)).also(r::nextBytes)) }
            assertNotNull(node.incident(sos.id))
            assertEquals(1, node.size)
        }
    }

    @Test fun unknownFrameIsSkipped() {
        val a = RelayNode()
        val s = SyncSession(a, "x", { NOW }) {}
        s.start()
        s.onBytes(byteArrayOf(99, 0, 2, 1, 1) + byteArrayOf(1, 0, 1, 1) + byteArrayOf(5, 0, 0))
        assertFalse(s.failed)
        assertTrue(s.finished)
    }
}

class PlannerTest {
    private val news = Beacon(0x10, 111, Priority.P0)

    @Test fun beaconRoundTrip() {
        assertEquals(news, Beacon.decode(news.encode()))
        assertEquals(Beacon(-5, -9, null), Beacon.decode(Beacon(-5, -9, null).encode()))
        val findable = Beacon(7, 8, Priority.P0, sos = -123456)
        assertEquals(13, findable.encode().size)
        assertEquals("fits next to a 128-bit service id", true, 2 + 16 + findable.encode().size <= 31)
        assertEquals(findable, Beacon.decode(findable.encode()))
        assertEquals("a reader of nine bytes ignores the rest", news.copy(sos = null), Beacon.decode(news.encode().copyOf(9)))
        assertNull(Beacon.decode(byteArrayOf(0x30, 0, 0, 0, 0, 0, 0, 0, 0)))
        // What 0.1.0 to 0.1.6 send: version 1, tag, digest, priority, optional sos.
        val old = byteArrayOf(1, 0, 0, 0, 7, 0, 0, 0, 8, 0, -1, -2, 29, -64)
        assertEquals(findable, Beacon.decode(old))
        assertEquals(Beacon(7, 8, null), Beacon.decode(byteArrayOf(1, 0, 0, 0, 7, 0, 0, 0, 8, -1)))
        assertNull(Beacon.decode(null))
    }

    @Test fun onePhoneUnderManyAddressesCountsOnce() {
        val p = ConnectionPlanner()
        // The same phone restarted advertising four times: four addresses, one tag.
        for ((n, address) in listOf("a1", "a2", "a3", "a4").withIndex()) p.heard(address, Beacon(0x42, n, null), n * 1_000L)
        p.heard("b", Beacon(0x43, 1, null), 4_000)
        p.heard("iphone", null, 4_000)
        p.synced("connected-from", 5, 4_500) // The same phone "b", connecting from another address.
        assertEquals(3, p.nearby(5_000))
        assertEquals("gone quiet", 0, p.nearby(40_000))
    }

    @Test fun sameDigestMeansNoCall() {
        val p = ConnectionPlanner()
        p.heard("a", news, 0)
        assertTrue(p.next(1, 111, null, emptySet(), 0, 10_000).isEmpty())
        assertEquals(listOf("a"), p.next(1, 5, null, emptySet(), 0, 10_000))
    }

    @Test fun lowerTagCallsFirstAndTheOtherStepsIn() {
        val p = ConnectionPlanner()
        p.heard("a", news, 0)
        assertTrue(p.next(0x20, 5, null, emptySet(), 0, 100).isEmpty())
        assertEquals(listOf("a"), p.next(0x20, 5, null, emptySet(), 0, 5_000))
    }

    @Test fun syncedPairIsNotCalledAgainUntilSomethingChanges() {
        val p = ConnectionPlanner()
        p.heard("a", news, 0)
        p.synced("a", 5, 1_000)
        assertTrue(p.next(1, 5, null, emptySet(), 0, 20_000).isEmpty())
        assertEquals(listOf("a"), p.next(1, 6, null, emptySet(), 0, 20_000))
    }

    @Test fun failuresBackOffAndUrgentGoesFirst() {
        val p = ConnectionPlanner(maxDials = 1)
        p.heard("calm", Beacon(0x30, 1, Priority.P3), 0)
        p.heard("sos", Beacon(0x31, 2, Priority.P0), 0)
        assertEquals(listOf("sos"), p.next(1, 5, null, emptySet(), 0, 100))
        p.failed("sos", 100)
        assertEquals(listOf("calm"), p.next(1, 5, null, emptySet(), 0, 200))
        assertEquals(listOf("sos"), p.next(1, 5, null, emptySet(), 0, 3_000))
    }

    @Test fun iphoneWithoutBeaconIsCalledPeriodically() {
        val p = ConnectionPlanner()
        p.heard("iphone", null, 1_000)
        assertEquals(listOf("iphone"), p.next(1, 5, null, emptySet(), 0, 1_000))
        p.synced("iphone", 5, 2_000)
        p.heard("iphone", null, 20_000)
        assertTrue(p.next(1, 5, null, emptySet(), 0, 20_000).isEmpty())
        p.heard("iphone", null, 40_000)
        assertEquals(listOf("iphone"), p.next(1, 5, Priority.P0, emptySet(), 0, 40_000))
    }

    @Test fun powerMode() {
        assertEquals(PowerMode.EMERGENCY, choosePowerMode(true, false, 3, false))
        assertEquals(PowerMode.SAVER, choosePowerMode(false, true, 10, false))
        assertEquals(PowerMode.NORMAL, choosePowerMode(false, false, 80, false))
    }
}

/** A town of phones that meet at random. This checks the relay rules, not a radio. */
class TownSimulation {
    @Test fun sosSpreadsThroughMovingCrowd() {
        val r = Random(42)
        val phones = List(100) { RelayNode() }
        val x = DoubleArray(100) { r.nextDouble() * 1000 }
        val y = DoubleArray(100) { r.nextDouble() * 1000 }
        val sos = phones[0].sos()
        var t = 0L
        var reached = 0
        while (t < 3600) {
            t += 30
            for (i in phones.indices) {
                x[i] = (x[i] + r.nextGaussian() * 25).coerceIn(0.0, 1000.0)
                y[i] = (y[i] + r.nextGaussian() * 25).coerceIn(0.0, 1000.0)
                phones[i].tick(NOW + t)
            }
            for (i in phones.indices) for (j in i + 1 until phones.size) {
                val near = Math.hypot(x[i] - x[j], y[i] - y[j]) < 30
                // A third of the meetings fail, like real Bluetooth connections do.
                if (near && r.nextInt(3) != 0 && phones[i].digest(NOW + t) != phones[j].digest(NOW + t)) {
                    sync(phones[i], phones[j], NOW + t, mtu = 244, linkA = "$j", linkB = "$i")
                }
            }
            reached = phones.count { it.incident(sos.id) != null }
            if (t % 600 == 0L) println("simulation: after ${t / 60} min $reached of 100 phones have the SOS")
        }
        assertTrue("$reached", reached >= 60)
        assertTrue("the author hears back", phones[0].incident(sos.id)!!.receipts > 0)
    }
}
