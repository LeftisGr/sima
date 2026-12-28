package app.blacktree.sima.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Why a message was refused. */
enum class Reject {
    TOO_SHORT, TOO_LONG, VERSION, MALFORMED, SIGNATURE, SENSITIVE_CATEGORY, PRIORITY, EXPIRED, FROM_FUTURE,
    TTL, HOPS, RATE_LIMITED, NOT_AUTHOR, STORE_FULL
}

sealed interface Decoded {
    class Ok(val message: Message) : Decoded
    class Bad(val reason: Reject) : Decoded
}

/**
 * SIMA wire format, version 1. The normative description is docs/PROTOCOL.md; docs/vectors.json
 * holds test vectors that every implementation has to reproduce. All integers are big endian.
 */
object Wire {
    const val VERSION = 1
    const val MAX_ATTR_BYTES = 32
    const val MAX_TTL_MINUTES = 24 * 60
    const val MAX_HOPS = 30
    private const val HEADER = 52
    private const val POSITION = 14
    private const val SIGNATURE = 64
    const val MIN_SIZE = HEADER + 1 + SIGNATURE

    /** 163 bytes, so an envelope fits in one Wi-Fi Aware message and one BLE write at a normal MTU. */
    const val MAX_SIZE = HEADER + POSITION + 1 + MAX_ATTR_BYTES + SIGNATURE

    private const val FLAG_RELAY = 1
    private const val FLAG_POSITION = 2
    private const val FLAG_DRILL = 4
    private const val FLAG_APPROXIMATE = 8

    fun encode(
        key: IncidentKey,
        type: MessageType,
        category: Category,
        createdAt: Long,
        ttlMinutes: Int,
        maxHops: Int,
        priority: Priority = defaultPriority(type, category),
        ref: MessageId = MessageId.NONE,
        position: Position? = null,
        approximate: Boolean = false,
        relayAllowed: Boolean = true,
        drill: Boolean = false,
        attributes: Map<Int, ByteArray> = emptyMap(),
    ): Message {
        require(!category.sensitive) { "A sensitive category must never be encoded" }
        require(ttlMinutes in 1..MAX_TTL_MINUTES)
        require(maxHops in 1..MAX_HOPS)
        require(type.needsRef == (ref != MessageId.NONE))
        require(priorityAllowed(type, priority))
        val attrs = ByteArrayOutputStream()
        for ((tag, value) in attributes.toSortedMap()) {
            attrs.write(tag)
            attrs.write(value.size)
            attrs.write(value)
        }
        require(attrs.size() <= MAX_ATTR_BYTES)

        val body = ByteBuffer.allocate(HEADER + (if (position != null) POSITION else 0) + 1 + attrs.size())
        body.put(VERSION.toByte())
        body.put(type.code.toByte())
        var flags = 0
        if (relayAllowed) flags = flags or FLAG_RELAY
        if (position != null) flags = flags or FLAG_POSITION
        if (drill) flags = flags or FLAG_DRILL
        if (approximate) flags = flags or FLAG_APPROXIMATE
        body.put(flags.toByte())
        body.put(priority.code.toByte())
        body.put(category.code.toByte())
        body.putInt(createdAt.toInt())
        body.putShort(ttlMinutes.toShort())
        body.put(maxHops.toByte())
        body.putLong(ref.value)
        body.put(ByteArray(HEADER - 32 - body.position()))
        body.put(key.publicKey)
        if (position != null) {
            body.putInt((position.lat * 1e6).roundToInt())
            body.putInt((position.lon * 1e6).roundToInt())
            body.putShort(position.accuracyM.coerceIn(0, 0xffff).toShort())
            body.putInt(position.time.toInt())
        }
        body.put(attrs.size().toByte())
        body.put(attrs.toByteArray())
        val signed = body.array()
        val raw = signed + key.sign(signed)
        return (decode(raw) as Decoded.Ok).message
    }

    /** Structure, signature and rules that need no context. Time and rate checks live in [RelayNode]. */
    fun decode(raw: ByteArray): Decoded {
        if (raw.isEmpty()) return Decoded.Bad(Reject.TOO_SHORT)
        if (raw[0].toInt() != VERSION) return Decoded.Bad(Reject.VERSION)
        if (raw.size < MIN_SIZE) return Decoded.Bad(Reject.TOO_SHORT)
        if (raw.size > MAX_SIZE) return Decoded.Bad(Reject.TOO_LONG)
        val b = ByteBuffer.wrap(raw)
        b.get()
        val typeCode = b.get().toInt() and 0xff
        val flags = b.get().toInt() and 0xff
        val priority = Priority.of(b.get().toInt() and 0xff) ?: return Decoded.Bad(Reject.MALFORMED)
        val categoryCode = b.get().toInt() and 0xff
        val createdAt = b.getInt().toLong() and 0xffffffffL
        val ttl = b.getShort().toInt() and 0xffff
        val maxHops = b.get().toInt() and 0xff
        val ref = MessageId(b.getLong())
        b.position(HEADER - 32)
        val author = ByteArray(32).also { b.get(it) }

        var position: Position? = null
        if (flags and FLAG_POSITION != 0) {
            if (raw.size < MIN_SIZE + POSITION) return Decoded.Bad(Reject.TOO_SHORT)
            val lat = b.getInt() / 1e6
            val lon = b.getInt() / 1e6
            val accuracy = b.getShort().toInt() and 0xffff
            val time = b.getInt().toLong() and 0xffffffffL
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return Decoded.Bad(Reject.MALFORMED)
            position = Position(lat, lon, accuracy, time)
        }
        val attrLength = b.get().toInt() and 0xff
        if (attrLength > MAX_ATTR_BYTES || b.remaining() != attrLength + SIGNATURE) {
            return Decoded.Bad(Reject.MALFORMED)
        }
        val attributes = HashMap<Int, ByteArray>()
        val attrEnd = b.position() + attrLength
        while (b.position() < attrEnd) {
            val tag = b.get().toInt() and 0xff
            if (b.position() >= attrEnd) return Decoded.Bad(Reject.MALFORMED)
            val length = b.get().toInt() and 0xff
            if (b.position() + length > attrEnd) return Decoded.Bad(Reject.MALFORMED)
            attributes[tag] = ByteArray(length).also { b.get(it) }
        }

        if (ttl !in 1..MAX_TTL_MINUTES) return Decoded.Bad(Reject.TTL)
        if (maxHops !in 1..MAX_HOPS) return Decoded.Bad(Reject.HOPS)
        val type = MessageType.of(typeCode)
        val category = Category.of(categoryCode)
        if (category?.sensitive == true) return Decoded.Bad(Reject.SENSITIVE_CATEGORY)
        if (type != null) {
            if (type.needsRef != (ref != MessageId.NONE)) return Decoded.Bad(Reject.MALFORMED)
            if (!priorityAllowed(type, priority)) return Decoded.Bad(Reject.PRIORITY)
            if (type == MessageType.RESPONSE && attributes[Attr.STATUS]?.size != 1) return Decoded.Bad(Reject.MALFORMED)
        } else if (priority == Priority.P0) {
            // An unknown type may not claim the top priority.
            return Decoded.Bad(Reject.PRIORITY)
        }
        val signedLength = raw.size - SIGNATURE
        if (!Crypto.verify(author, raw, signedLength, raw, signedLength)) return Decoded.Bad(Reject.SIGNATURE)

        return Decoded.Ok(
            Message(
                Crypto.id(raw), type, priority, category, flags and FLAG_RELAY != 0, flags and FLAG_DRILL != 0,
                flags and FLAG_APPROXIMATE != 0, createdAt, ttl, maxHops, ref, author, position, attributes, raw,
            )
        )
    }

    fun defaultPriority(type: MessageType, category: Category) = when (type) {
        MessageType.INCIDENT -> category.priority
        MessageType.UPDATE, MessageType.CANCEL, MessageType.RESPONSE, MessageType.CONFIRM -> Priority.P1
        MessageType.HAZARD, MessageType.RECEIPT -> Priority.P2
        MessageType.SAFE -> Priority.P3
    }

    /** A hazard or a safe status cannot dress up as an SOS to jump the queue. */
    private fun priorityAllowed(type: MessageType, p: Priority) = when (type) {
        MessageType.INCIDENT -> p <= Priority.P1
        MessageType.UPDATE, MessageType.CANCEL, MessageType.RESPONSE, MessageType.CONFIRM -> p == Priority.P1
        MessageType.HAZARD, MessageType.RECEIPT -> p == Priority.P2
        MessageType.SAFE -> p == Priority.P3
    }
}
