package app.blacktree.sima.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * One conversation between two phones over any ordered, reliable byte pipe: a GATT link, a TCP
 * socket. Both sides run the same code. Each says what it has, asks for what it lacks, and confirms
 * what it stored. After that the link may stay open, and new messages are pushed at once.
 *
 * Frame: type (1), length (2, big endian), payload.
 *
 * Not thread safe: a transport calls it from one thread.
 */
class SyncSession(
    private val node: RelayNode,
    private val link: String,
    private val clock: () -> Long,
    private val send: (ByteArray) -> Unit,
) {
    private var buffer = ByteArray(0)
    private val wanted = LinkedHashSet<MessageId>()
    private val unconfirmed = LinkedHashSet<MessageId>()
    private val peerHas = HashSet<MessageId>()

    /** Ids the peer was told about. From then on it asks for what it wants. */
    private val announced = HashSet<MessageId>()
    private var started = false
    private var inventoryReceived = false
    private var peerSatisfied = false
    private var saidDone = false

    /** Set when the peer broke the framing. The transport closes the link. */
    var failed = false
        private set
    var received = 0
        private set
    var delivered = 0
        private set

    /** Called when the peer confirms that it stored, or already had, one of our messages. */
    var onDelivered: (MessageId) -> Unit = {}

    /** Both sides have everything they wanted. */
    val finished get() = saidDone && peerSatisfied && unconfirmed.isEmpty()

    fun start() {
        if (started) return
        started = true
        val ids = node.inventory(clock()).take(MAX_INVENTORY)
        announced += ids
        val chunks = ids.chunked(IDS_PER_FRAME).ifEmpty { listOf(emptyList()) }
        chunks.forEachIndexed { i, chunk ->
            val last: Byte = if (i == chunks.lastIndex) 1 else 0
            frame(INV, byteArrayOf(last) + encodeIds(chunk))
        }
    }

    /** Offers messages that appeared after [start]. Safe to call at any time. */
    fun pushNew() {
        if (failed || !started || !inventoryReceived) return
        for (id in node.inventory(clock())) if (id !in peerHas && announced.add(id)) sendMessage(id)
    }

    fun onBytes(bytes: ByteArray) {
        if (failed) return
        buffer += bytes
        while (!failed && buffer.size >= 3) {
            val length = ((buffer[1].toInt() and 0xff) shl 8) or (buffer[2].toInt() and 0xff)
            if (length > MAX_FRAME) return fail()
            if (buffer.size < 3 + length) return
            val type = buffer[0].toInt() and 0xff
            val payload = buffer.copyOfRange(3, 3 + length)
            buffer = buffer.copyOfRange(3 + length, buffer.size)
            handle(type, payload)
        }
    }

    private fun handle(type: Int, p: ByteArray) {
        when (type) {
            INV -> {
                if (p.isEmpty() || (p.size - 1) % 8 != 0) return fail()
                val ids = decodeIds(p, 1)
                if (peerHas.size + ids.size > MAX_INVENTORY * 2) return fail()
                peerHas += ids
                val missing = ids.filter { !node.knows(it) && it !in wanted }
                if (missing.isNotEmpty()) {
                    wanted += missing
                    frame(GET, encodeIds(missing))
                }
                if (p[0].toInt() == 1) {
                    inventoryReceived = true
                    doneIfSatisfied()
                    // Messages created since start() go out now.
                    pushNew()
                }
            }
            GET -> {
                if (p.size % 8 != 0) return fail()
                decodeIds(p, 0).forEach(::sendMessage)
            }
            MSG -> {
                if (p.size < 2) return fail()
                val raw = p.copyOfRange(1, p.size)
                val id = Crypto.id(raw)
                wanted -= id
                peerHas += id
                val code: Byte = when (node.ingest(raw, p[0].toInt() and 0xff, link, clock())) {
                    is Ingest.New -> 1.toByte().also { received++ }
                    Ingest.Duplicate -> 2
                    is Ingest.Rejected -> 3
                }
                frame(ACK, encodeIds(listOf(id)) + code)
                doneIfSatisfied()
            }
            ACK -> {
                if (p.size != 9) return fail()
                val id = decodeIds(p.copyOf(8), 0).first()
                if (unconfirmed.remove(id)) {
                    peerHas += id
                    if (p[8].toInt() != 3) {
                        delivered++
                        onDelivered(id)
                    }
                }
            }
            MISSING -> {
                // The message expired or was cancelled between the inventory and the request.
                if (p.size % 8 != 0) return fail()
                wanted -= decodeIds(p, 0).toSet()
                doneIfSatisfied()
            }
            DONE -> peerSatisfied = true
            // A newer version may add frames. Skipping them keeps old and new phones talking.
        }
    }

    private fun sendMessage(id: MessageId) {
        val e = node.envelope(id, clock()) ?: return frame(MISSING, encodeIds(listOf(id)))
        unconfirmed += id
        frame(MSG, byteArrayOf(e.hop.toByte()) + e.raw)
    }

    private fun doneIfSatisfied() {
        if (!saidDone && inventoryReceived && wanted.isEmpty()) {
            saidDone = true
            frame(DONE, ByteArray(0))
        }
    }

    private fun fail() {
        failed = true
    }

    private fun frame(type: Int, payload: ByteArray) {
        val out = ByteArrayOutputStream(3 + payload.size)
        out.write(type)
        out.write(payload.size shr 8)
        out.write(payload.size)
        out.write(payload)
        send(out.toByteArray())
    }

    companion object {
        private const val INV = 1
        private const val GET = 2
        private const val MSG = 3
        private const val ACK = 4
        private const val DONE = 5
        private const val MISSING = 6
        private const val IDS_PER_FRAME = 60
        private const val MAX_INVENTORY = 1000
        private const val MAX_FRAME = 1024

        internal fun encodeIds(ids: List<MessageId>): ByteArray {
            val out = ByteBuffer.allocate(ids.size * 8)
            ids.forEach { out.putLong(it.value) }
            return out.array()
        }

        internal fun decodeIds(p: ByteArray, offset: Int): List<MessageId> {
            val b = ByteBuffer.wrap(p, offset, p.size - offset)
            return List((p.size - offset) / 8) { MessageId(b.getLong()) }
        }
    }
}
