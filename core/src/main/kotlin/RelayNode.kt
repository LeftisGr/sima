package app.blacktree.sima.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.Random

sealed interface Ingest {
    class New(val message: Message, val hop: Int) : Ingest
    data object Duplicate : Ingest
    class Rejected(val reason: Reject) : Ingest
}

class Envelope(val hop: Int, val raw: ByteArray)

/** A stored message. [hop] counts radio jumps from the author: 0 is ours, 1 was heard directly. */
class Entry(val message: Message, var hop: Int, val receivedAt: Long, val mine: Boolean, val link: String) {
    /** A sender's clock may run ahead, so a message never lives longer than its TTL after arrival. */
    val expiresAt get() = minOf(message.expiresAt, receivedAt + message.ttlMinutes * 60L)
}

class Reaction(val status: ResponseStatus, val etaMinutes: Int?, val position: Position?, val at: Long, val mine: Boolean)

/** Everything known about one root message, ready to show. */
class Incident(
    val root: Message,
    val hop: Int,
    val mine: Boolean,
    val receivedAt: Long,
    val expiresAt: Long,
    val position: Position?,
    val updatedAt: Long,
    val reactions: List<Reaction>,
    val receipts: Int,
    val confirmedAt: Long?,
    val cancelled: CancelReason?,
    /** The floor the author said they are on, if they said. */
    val floor: Int? = null,
    /** How many people the author said need help, if they said. */
    val people: Int? = null,
    /** The author's battery in per cent, as last sent. */
    val battery: Int? = null,
) {
    val id get() = root.id
    val direct get() = hop <= 1
}

/**
 * The store-and-forward heart of SIMA. It knows nothing about radios: transports hand it bytes and
 * ask it what to send. Every rule that protects the network is enforced here, once, for all of them.
 *
 * Times are seconds since 1970. The class is safe to call from several threads.
 */
class RelayNode(
    private val random: Random = java.security.SecureRandom(),
    private val capacity: Int = 600,
) {
    private val entries = LinkedHashMap<MessageId, Entry>()

    /** Ids already handled, and until when a copy of them could still be valid. */
    private val seen = HashMap<MessageId, Long>()
    private val cancelled = HashMap<MessageId, CancelReason>()
    private val ownRoots = HashMap<MessageId, IncidentKey>()
    private val ownReactions = HashMap<MessageId, IncidentKey>()
    private val receiptDue = HashMap<MessageId, Long>()
    private val budgets = HashMap<String, TokenBucket>()

    /** Called outside the lock after anything changed. */
    var onChange: () -> Unit = {}

    /** Called outside the lock for each message seen for the first time, not for our own. */
    var onNew: (Message, Int) -> Unit = { _, _ -> }

    // ---- receiving -------------------------------------------------------------------------

    fun ingest(raw: ByteArray, hop: Int, link: String, now: Long): Ingest {
        val result = synchronized(this) { ingestLocked(raw, hop, link, now) }
        if (result is Ingest.New) {
            onNew(result.message, result.hop)
            onChange()
        }
        return result
    }

    private fun ingestLocked(raw: ByteArray, hop: Int, link: String, now: Long): Ingest {
        if (raw.size > Wire.MAX_SIZE) return Ingest.Rejected(Reject.TOO_LONG)
        if (hop !in 1..Wire.MAX_HOPS) return Ingest.Rejected(Reject.HOPS)
        val id = Crypto.id(raw)
        entries[id]?.let {
            if (hop < it.hop) it.hop = hop
            return Ingest.Duplicate
        }
        if (id in seen) return Ingest.Duplicate
        // Checking a signature is the expensive step, so the budget is spent before it.
        if (!budgets.getOrPut(link) { TokenBucket(LINK_BURST, LINK_PER_SECOND, now) }.take(now)) {
            return Ingest.Rejected(Reject.RATE_LIMITED)
        }
        val m = when (val d = Wire.decode(raw)) {
            is Decoded.Bad -> return Ingest.Rejected(d.reason)
            is Decoded.Ok -> d.message
        }
        if (hop > m.maxHops) return Ingest.Rejected(Reject.HOPS)
        if (clockPlausible(now)) {
            if (m.expiresAt <= now) return Ingest.Rejected(Reject.EXPIRED)
            if (m.createdAt > now + MAX_CLOCK_AHEAD) return Ingest.Rejected(Reject.FROM_FUTURE)
        }
        val entry = Entry(m, hop, now, false, link)
        checkContext(m)?.let {
            remember(m, now)
            return Ingest.Rejected(it)
        }
        if (entries.size >= capacity && !evictFor(entry, now)) return Ingest.Rejected(Reject.STORE_FULL)
        put(entry, now)
        if (m.type == MessageType.INCIDENT && m.id !in cancelled) {
            receiptDue[m.id] = now + RECEIPT_MIN_DELAY + random.nextInt(RECEIPT_SPREAD)
        }
        return Ingest.New(m, hop)
    }

    /** Rules that depend on what is already stored. */
    private fun checkContext(m: Message): Reject? {
        val type = m.type ?: return null
        if (!type.needsRef) return null
        if (type in AUTHOR_ONLY) {
            val root = entries[m.ref]?.message
            if (root != null && !root.author.contentEquals(m.author)) return Reject.NOT_AUTHOR
        }
        if (m.ref in cancelled && type != MessageType.CANCEL) return Reject.EXPIRED
        val related = entries.values.filter { it.message.ref == m.ref && it.message.type == type }
        when (type) {
            MessageType.RECEIPT -> if (related.size >= MAX_RECEIPTS) return Reject.RATE_LIMITED
            MessageType.RESPONSE, MessageType.UPDATE -> {
                val previous = related.filter { it.message.author.contentEquals(m.author) }
                if (previous.any { it.message.createdAt >= m.createdAt }) return Reject.EXPIRED
                if (previous.isEmpty() && related.size >= MAX_RESPONSES) return Reject.RATE_LIMITED
            }
            else -> {}
        }
        return null
    }

    private fun put(entry: Entry, now: Long) {
        val m = entry.message
        entries[m.id] = entry
        remember(m, now)
        when (m.type) {
            MessageType.UPDATE, MessageType.RESPONSE ->
                drop { it.id != m.id && it.type == m.type && it.ref == m.ref && it.author.contentEquals(m.author) }
            MessageType.CANCEL -> if (entries[m.ref] != null) applyCancel(m)
            MessageType.INCIDENT, MessageType.HAZARD, MessageType.SAFE -> {
                // Follow-ups can overtake their root. Forged ones are thrown out now.
                drop { it.ref == m.id && it.type in AUTHOR_ONLY && !it.author.contentEquals(m.author) }
                entries.values.firstOrNull { it.message.type == MessageType.CANCEL && it.message.ref == m.id }
                    ?.let { applyCancel(it.message) }
            }
            else -> {}
        }
    }

    private fun applyCancel(cancel: Message) {
        cancelled[cancel.ref] = cancel.cancelReason
        receiptDue.remove(cancel.ref)
        drop { it.ref == cancel.ref && it.type != MessageType.CANCEL }
    }

    private fun drop(condition: (Message) -> Boolean) {
        entries.values.removeAll { condition(it.message) }
    }

    private fun remember(m: Message, now: Long) {
        seen[m.id] = maxOf(m.expiresAt, now + m.ttlMinutes * 60L) + SEEN_MARGIN
    }

    /** Makes room by dropping the least urgent message of whichever link takes the most space. */
    private fun evictFor(newcomer: Entry, now: Long): Boolean {
        expire(now)
        if (entries.size < capacity) return true
        val worst = entries.values.filter { !it.mine }.maxOfOrNull { it.message.priority } ?: return false
        if (worst < newcomer.message.priority) return false
        val candidates = entries.values.filter { !it.mine && it.message.priority == worst }
        val perLink = candidates.groupingBy { it.link }.eachCount()
        val victim = candidates.maxWith(compareBy({ perLink[it.link] }, { -it.receivedAt }))
        val newcomerShare = (perLink[newcomer.link] ?: 0) + 1
        if (worst == newcomer.message.priority && newcomerShare > perLink.getValue(victim.link)) return false
        entries.remove(victim.message.id)
        return true
    }

    // ---- sending ---------------------------------------------------------------------------

    /** Ids this phone may pass on, most urgent first. */
    @Synchronized
    fun inventory(now: Long): List<MessageId> = entries.values
        .filter { shareable(it, now) }
        .sortedWith(compareBy({ it.message.priority }, { -it.receivedAt }))
        .map { it.message.id }

    @Synchronized
    fun envelope(id: MessageId, now: Long): Envelope? =
        entries[id]?.takeIf { shareable(it, now) }?.let { Envelope(it.hop + 1, it.message.raw) }

    @Synchronized
    fun knows(id: MessageId) = id in entries || id in seen

    private fun shareable(e: Entry, now: Long) =
        (e.expiresAt > now || !clockPlausible(now)) &&
            (e.mine || (e.message.relayAllowed && e.hop < e.message.maxHops)) &&
            e.message.id !in cancelled

    /** Four bytes that change whenever the set of shareable messages changes. Goes in the beacon. */
    @Synchronized
    fun digest(now: Long): Int {
        var x = 0L
        for (e in entries.values) if (shareable(e, now)) x = x xor (e.message.id.value * -0x61c8864680b583ebL)
        return (x xor (x ushr 32)).toInt()
    }

    @Synchronized
    fun topPriority(now: Long): Priority? =
        entries.values.filter { shareable(it, now) }.minOfOrNull { it.message.priority }

    // ---- creating --------------------------------------------------------------------------

    fun create(
        type: MessageType,
        category: Category,
        now: Long,
        position: Position? = null,
        sharing: LocationSharing = LocationSharing.EXACT,
        ttlMinutes: Int = defaultTtl(type, category),
        relayAllowed: Boolean = true,
        drill: Boolean = false,
        people: Int? = null,
        battery: Int? = null,
    ): Message {
        require(!type.needsRef)
        val key = IncidentKey.generate()
        val message = Wire.encode(
            key, type, category.wire, now, ttlMinutes, if (type == MessageType.INCIDENT) 15 else 10,
            position = Geo.share(position, sharing),
            approximate = position != null && sharing == LocationSharing.APPROXIMATE,
            relayAllowed = relayAllowed, drill = drill,
            attributes = buildMap {
                people?.let { put(Attr.PEOPLE, byteArrayOf(it.coerceIn(1, 255).toByte())) }
                battery?.let { put(Attr.BATTERY, byteArrayOf(it.coerceIn(0, 100).toByte())) }
            },
        )
        synchronized(this) {
            ownRoots[message.id] = key
            put(Entry(message, 0, now, true, OWN_LINK), now)
        }
        onChange()
        return message
    }

    /**
     * A newer position or floor for one of our own incidents. Each update replaces the previous one,
     * so it carries whatever the previous one said that this one does not change. Null when the
     * incident is not ours, no longer active, or there is nothing to say.
     */
    fun update(
        id: MessageId, position: Position?, sharing: LocationSharing, now: Long, floor: Int? = null, people: Int? = null,
        battery: Int? = null,
    ): Message? {
        return followUp(id) { root, key ->
            val previous = entries.values.filter { it.message.type == MessageType.UPDATE && it.message.ref == id }
                .maxByOrNull { it.message.createdAt }?.message
            val fresh = position?.let { Geo.share(it, sharing) }
            val shared = fresh ?: previous?.position
            val approximate = if (fresh != null) sharing == LocationSharing.APPROXIMATE else previous?.approximate == true
            val f = floor?.coerceIn(Attr.FLOORS) ?: previous?.floor
            val n = people?.coerceIn(1, 255) ?: previous?.people
            val b = battery?.coerceIn(0, 100) ?: previous?.battery
            if (shared == null && f == null && n == null && b == null) return@followUp null
            Wire.encode(
                key, MessageType.UPDATE, Category.NONE, maxOf(now, (previous?.createdAt ?: 0) + 1), remainingMinutes(root, now),
                root.maxHops, ref = id, position = shared, approximate = approximate,
                relayAllowed = root.relayAllowed, drill = root.drill,
                attributes = buildMap {
                    f?.let { put(Attr.FLOOR, byteArrayOf(it.toByte())) }
                    n?.let { put(Attr.PEOPLE, byteArrayOf(it.toByte())) }
                    b?.let { put(Attr.BATTERY, byteArrayOf(it.toByte())) }
                },
            ) to now
        }
    }

    fun confirm(id: MessageId, now: Long): Message? = followUp(id) { root, key ->
        Wire.encode(
            key, MessageType.CONFIRM, Category.NONE, now, remainingMinutes(root, now), root.maxHops, ref = id,
            relayAllowed = root.relayAllowed, drill = root.drill,
        ) to now
    }

    fun cancel(id: MessageId, reason: CancelReason, now: Long): Message? = followUp(id) { root, key ->
        Wire.encode(
            key, MessageType.CANCEL, Category.NONE, now,
            // Outlives the message it cancels, otherwise a late copy would bring the incident back.
            (remainingMinutes(root, now) + 10).coerceAtMost(Wire.MAX_TTL_MINUTES), Wire.MAX_HOPS, ref = id,
            relayAllowed = root.relayAllowed, drill = root.drill,
            attributes = mapOf(Attr.REASON to byteArrayOf(reason.code.toByte())),
        ) to now
    }

    private fun followUp(id: MessageId, build: (Message, IncidentKey) -> Pair<Message, Long>?): Message? {
        val message = synchronized(this) {
            val key = ownRoots[id] ?: return null
            val root = entries[id]?.message ?: return null
            if (id in cancelled) return null
            val (m, now) = build(root, key) ?: return null
            put(Entry(m, 0, now, true, OWN_LINK), now)
            m
        }
        onChange()
        return message
    }

    /** Our reaction to somebody else's incident. A second one replaces the first. */
    fun respond(
        id: MessageId, status: ResponseStatus, now: Long, etaMinutes: Int? = null, position: Position? = null,
    ): Message? {
        val message = synchronized(this) {
            val root = entries[id]?.message ?: return null
            if (id in cancelled || id in ownRoots) return null
            val key = ownReactions.getOrPut(id) { IncidentKey.generate() }
            val last = entries.values
                .filter { it.mine && it.message.type == MessageType.RESPONSE && it.message.ref == id }
                .maxOfOrNull { it.message.createdAt } ?: 0
            val attributes = buildMap {
                put(Attr.STATUS, byteArrayOf(status.code.toByte()))
                etaMinutes?.let { put(Attr.ETA_MINUTES, byteArrayOf(it.coerceIn(0, 255).toByte())) }
            }
            Wire.encode(
                key, MessageType.RESPONSE, Category.NONE, maxOf(now, last + 1), remainingMinutes(root, now),
                root.maxHops, ref = id, position = position?.let(Geo::approximate), approximate = position != null,
                drill = root.drill, attributes = attributes,
            ).also { put(Entry(it, 0, now, true, OWN_LINK), now) }
        }
        onChange()
        return message
    }

    private fun remainingMinutes(root: Message, now: Long) =
        ((root.expiresAt - now) / 60 + 1).coerceIn(1, Wire.MAX_TTL_MINUTES.toLong()).toInt()

    // ---- time ------------------------------------------------------------------------------

    /** Expires old messages and sends due receipts. Call about once a second while a radio is on. */
    fun tick(now: Long) {
        val changed = synchronized(this) {
            var c = expire(now)
            for (id in receiptDue.filterValues { it <= now }.keys.toList()) {
                receiptDue.remove(id)
                val root = entries[id]?.message ?: continue
                val heard = entries.values.count { it.message.type == MessageType.RECEIPT && it.message.ref == id }
                if (heard >= ENOUGH_RECEIPTS) continue
                val receipt = Wire.encode(
                    IncidentKey.generate(), MessageType.RECEIPT, Category.NONE, now,
                    remainingMinutes(root, now).coerceAtMost(RECEIPT_TTL), root.maxHops, ref = id, drill = root.drill,
                )
                put(Entry(receipt, 0, now, true, OWN_LINK), now)
                c = true
            }
            c
        }
        if (changed) onChange()
    }

    private fun expire(now: Long): Boolean {
        if (!clockPlausible(now)) return false
        val gone = entries.values.filter { it.expiresAt <= now }
        for (e in gone) {
            entries.remove(e.message.id)
            ownReactions.remove(e.message.id)
            ownRoots.remove(e.message.id)
        }
        seen.values.removeAll { it <= now }
        cancelled.keys.removeAll { it !in seen }
        budgets.values.removeAll { it.idleSince(now) > 3600 }
        return gone.isNotEmpty()
    }

    // ---- reading ---------------------------------------------------------------------------

    @Synchronized
    fun incident(id: MessageId): Incident? = entries[id]?.takeIf { it.message.type?.needsRef == false }?.let(::view)

    /** All live roots, newest first. Cancelled ones are included until they expire. */
    @Synchronized
    fun incidents(now: Long): List<Incident> = entries.values
        .filter { it.message.type?.needsRef == false && (it.expiresAt > now || !clockPlausible(now)) }
        .map(::view)
        .sortedByDescending { it.receivedAt }

    @get:Synchronized
    val size get() = entries.size

    private fun view(e: Entry): Incident {
        val related = entries.values.filter { it.message.ref == e.message.id }
        val update = related.filter { it.message.type == MessageType.UPDATE }.maxByOrNull { it.message.createdAt }
        val responses = related.filter { it.message.type == MessageType.RESPONSE }
        return Incident(
            e.message, e.hop, e.mine, e.receivedAt, e.expiresAt,
            update?.message?.position ?: e.message.position,
            update?.message?.createdAt ?: e.message.createdAt,
            responses.mapNotNull { r ->
                r.message.responseStatus?.let {
                    Reaction(it, r.message.etaMinutes, r.message.position, r.message.createdAt, r.mine)
                }
            },
            related.count { it.message.type == MessageType.RECEIPT },
            related.firstOrNull { it.message.type == MessageType.CONFIRM }?.message?.createdAt,
            cancelled[e.message.id],
            update?.message?.floor ?: e.message.floor,
            update?.message?.people ?: e.message.people,
            update?.message?.battery ?: e.message.battery,
        )
    }

    // ---- persistence -----------------------------------------------------------------------

    /** The whole state as bytes. The caller encrypts it: it holds the keys of our own incidents. */
    @Synchronized
    fun snapshot(): ByteArray {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        out.writeInt(SNAPSHOT_VERSION)
        out.writeInt(entries.size)
        for (e in entries.values) {
            out.writeByte(e.hop)
            out.writeLong(e.receivedAt)
            out.writeBoolean(e.mine)
            out.writeUTF(e.link)
            out.writeShort(e.message.raw.size)
            out.write(e.message.raw)
        }
        out.writeInt(seen.size)
        seen.forEach { (id, until) -> out.writeLong(id.value); out.writeLong(until) }
        out.writeInt(cancelled.size)
        cancelled.forEach { (id, reason) -> out.writeLong(id.value); out.writeByte(reason.code) }
        for (keys in listOf(ownRoots, ownReactions)) {
            out.writeInt(keys.size)
            keys.forEach { (id, key) -> out.writeLong(id.value); out.write(key.seed) }
        }
        return bytes.toByteArray()
    }

    /** Replaces the state. Throws when the bytes are not a snapshot, leaving the node untouched. */
    fun restore(snapshot: ByteArray, now: Long) {
        val input = DataInputStream(ByteArrayInputStream(snapshot))
        require(input.readInt() == SNAPSHOT_VERSION)
        val newEntries = ArrayList<Entry>()
        repeat(input.readInt()) {
            val hop = input.readUnsignedByte()
            val receivedAt = input.readLong()
            val mine = input.readBoolean()
            val link = input.readUTF()
            val raw = ByteArray(input.readUnsignedShort()).also(input::readFully)
            (Wire.decode(raw) as? Decoded.Ok)?.let { newEntries += Entry(it.message, hop, receivedAt, mine, link) }
        }
        val newSeen = List(input.readInt()) { MessageId(input.readLong()) to input.readLong() }
        val newCancelled =
            List(input.readInt()) { MessageId(input.readLong()) to CancelReason.of(input.readByte().toInt()) }
        fun keys() = List(input.readInt()) {
            MessageId(input.readLong()) to IncidentKey.fromSeed(ByteArray(32).also(input::readFully))
        }
        val newRoots = keys()
        val newReactions = keys()
        synchronized(this) {
            entries.clear()
            newEntries.associateByTo(entries) { it.message.id }
            seen.clear()
            seen.putAll(newSeen)
            cancelled.clear()
            cancelled.putAll(newCancelled)
            ownRoots.clear()
            ownRoots.putAll(newRoots)
            ownReactions.clear()
            ownReactions.putAll(newReactions)
            receiptDue.clear()
            expire(now)
        }
        onChange()
    }

    companion object {
        private const val SNAPSHOT_VERSION = 1
        private const val OWN_LINK = ""
        private const val MAX_CLOCK_AHEAD = 24 * 3600L
        private const val SEEN_MARGIN = 3600L
        private const val LINK_BURST = 700.0
        private const val LINK_PER_SECOND = 2.0
        private const val MAX_RECEIPTS = 12
        private const val ENOUGH_RECEIPTS = 5
        private const val MAX_RESPONSES = 40
        private const val RECEIPT_MIN_DELAY = 3
        private const val RECEIPT_SPREAD = 12
        private const val RECEIPT_TTL = 60
        private val AUTHOR_ONLY = setOf(MessageType.UPDATE, MessageType.CANCEL, MessageType.CONFIRM)

        /** 1 December 2026. A phone that reports an earlier time has lost its clock. */
        const val CLOCK_FLOOR = 1_796_083_200L

        /**
         * With a lost clock a phone cannot judge age. It then accepts and relays rather than
         * throwing away a real SOS.
         */
        fun clockPlausible(now: Long) = now >= CLOCK_FLOOR

        fun defaultTtl(type: MessageType, category: Category) = when {
            type == MessageType.SAFE -> 6 * 60
            category == Category.TRAPPED || category == Category.COLLAPSE ||
                category == Category.MISSING_PERSON -> 24 * 60
            category.sensitive -> 3 * 60
            else -> 12 * 60
        }
    }
}

internal class TokenBucket(private val burst: Double, private val perSecond: Double, private var last: Long) {
    private var tokens = burst

    fun take(now: Long): Boolean {
        if (now > last) tokens = minOf(burst, tokens + (now - last) * perSecond)
        last = now
        if (tokens < 1) return false
        tokens -= 1
        return true
    }

    fun idleSince(now: Long) = now - last
}
