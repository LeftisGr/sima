package app.blacktree.sima.core

import java.nio.ByteBuffer

/**
 * The nine bytes a phone advertises, as service data of the SIMA service. [tag] is random and
 * changes together with the Bluetooth address, so it identifies nobody. [digest] tells a
 * neighbour, without connecting, whether there is news.
 *
 * [sos] is added only while this phone has an open call for help that its owner may be found by: the
 * low 32 bits of its id. A helper nearby then knows which signal strength belongs to that call, and
 * can walk towards it. Readers ignore any bytes after the ones they know.
 *
 * Byte 0 holds the format (2) in its high half and the most urgent priority (or 15) in its low
 * half, so that 13 bytes fit next to a 128-bit service id in one 31-byte scan response.
 * [decode] still reads format 1 (ten bytes in manufacturer data 0xFFFF), sent by 0.1.0 to 0.1.6.
 */
data class Beacon(val tag: Int, val digest: Int, val topPriority: Priority?, val sos: Int? = null) {
    fun encode(): ByteArray = ByteBuffer.allocate(if (sos == null) SIZE else SIZE + 4)
        .put((VERSION shl 4 or (topPriority?.code ?: 0xf)).toByte()).putInt(tag).putInt(digest)
        .apply { sos?.let { putInt(it) } }.array()

    companion object {
        const val SIZE = 9
        private const val VERSION = 2

        fun decode(b: ByteArray?): Beacon? {
            if (b == null || b.isEmpty()) return null
            val head = b[0].toInt() and 0xff
            if (head shr 4 == VERSION && b.size >= SIZE) {
                val buf = ByteBuffer.wrap(b, 1, b.size - 1)
                return Beacon(buf.getInt(), buf.getInt(), Priority.of(head and 0xf), if (b.size >= SIZE + 4) buf.getInt() else null)
            }
            return decodeV1(b)
        }

        /** Format 1, sent as manufacturer data by 0.1.0 to 0.1.6. */
        fun decodeV1(b: ByteArray?): Beacon? {
            if (b == null || b.size < 10 || b[0] != 1.toByte()) return null
            val buf = ByteBuffer.wrap(b, 1, b.size - 1)
            return Beacon(buf.getInt(), buf.getInt(), Priority.of(buf.get().toInt() and 0xff), if (b.size >= 14) buf.getInt() else null)
        }
    }
}

/**
 * Decides which neighbour to call and when. Pure logic, so it can be tested without a radio.
 *
 * [Peer.key] is whatever the transport uses to reach the phone (a Bluetooth address).
 */
class ConnectionPlanner(private val maxDials: Int = 3) {
    class Peer(val key: String) {
        /** Null for an iPhone, which cannot advertise the beacon. */
        var beacon: Beacon? = null
        var lastSeen = 0L
        /** Heard advertising. A phone that only connected to us uses a different address for that. */
        var scanned = false
        var newsSince = 0L
        var syncedAt = Long.MIN_VALUE / 2
        var syncedPair: Pair<Int, Int>? = null
        var failures = 0
        var notBefore = 0L
    }

    private val peers = HashMap<String, Peer>()

    fun heard(key: String, beacon: Beacon?, nowMs: Long) {
        val p = peers.getOrPut(key) { Peer(key) }
        if (beacon != null && p.beacon != beacon) {
            p.beacon = beacon
            p.newsSince = 0
            // Fresh urgent news from a phone that kept failing deserves a new attempt soon.
            if (beacon.topPriority == Priority.P0) p.notBefore = minOf(p.notBefore, nowMs + 2_000)
        }
        p.lastSeen = nowMs
        p.scanned = true
    }

    fun synced(key: String, myDigest: Int, nowMs: Long) {
        val p = peers.getOrPut(key) { Peer(key).apply { lastSeen = nowMs } }
        p.syncedAt = nowMs
        p.syncedPair = p.beacon?.let { it.digest to myDigest }
        p.newsSince = 0
        p.failures = 0
        p.notBefore = nowMs + 1_000
    }

    fun failed(key: String, nowMs: Long) {
        val p = peers[key] ?: return
        p.failures++
        p.notBefore = nowMs + (2_000L shl (p.failures - 1).coerceAtMost(5))
    }

    /** Who to call now, most urgent first. [busy] holds the keys that already have a link. */
    fun next(myTag: Int, myDigest: Int, myTop: Priority?, busy: Set<String>, dialing: Int, nowMs: Long): List<String> {
        peers.values.removeAll { nowMs - it.lastSeen > FORGET_MS }
        val room = maxDials - dialing
        if (room <= 0) return emptyList()
        return peers.values
            .filter { p ->
                p.key !in busy && nowMs - p.lastSeen < FRESH_MS && nowMs >= p.notBefore &&
                    hasNews(p, myDigest, myTop, nowMs) && myTurn(p, myTag, nowMs)
            }
            .sortedWith(
                compareBy({ minOf(it.beacon?.topPriority ?: Priority.P3, myTop ?: Priority.P3) }, { it.syncedAt }),
            )
            .take(room)
            .map { it.key }
    }

    private fun hasNews(p: Peer, myDigest: Int, myTop: Priority?, nowMs: Long): Boolean {
        val b = p.beacon ?: return nowMs - p.syncedAt > if (myTop == Priority.P0) BLIND_URGENT_MS else BLIND_MS
        return b.digest != myDigest && p.syncedPair != (b.digest to myDigest)
    }

    /** The lower tag calls. The other phone steps in if nothing happens. */
    private fun myTurn(p: Peer, myTag: Int, nowMs: Long): Boolean {
        val b = p.beacon ?: return true
        if (p.newsSince == 0L) p.newsSince = nowMs
        return Integer.compareUnsigned(myTag, b.tag) < 0 || nowMs - p.newsSince > PATIENCE_MS
    }

    /**
     * How many phones are near. One phone shows up under several Bluetooth addresses (Android
     * changes the address whenever advertising restarts and every few minutes), but keeps its tag
     * for 15 minutes, so Android phones are counted by tag. An iPhone carries no tag and is counted
     * by address. A phone that connected to us is counted only by what it advertises: the address
     * it connects from is yet another one.
     */
    fun nearby(nowMs: Long): Int {
        val recent = peers.values.filter { it.scanned && nowMs - it.lastSeen < NEARBY_MS }
        return recent.mapNotNull { it.beacon?.tag }.toSet().size + recent.count { it.beacon == null }
    }

    fun clear() = peers.clear()

    companion object {
        private const val FRESH_MS = 40_000L
        private const val NEARBY_MS = 30_000L
        private const val FORGET_MS = 10 * 60_000L
        private const val PATIENCE_MS = 4_000L
        private const val BLIND_MS = 5 * 60_000L
        private const val BLIND_URGENT_MS = 30_000L
    }
}
