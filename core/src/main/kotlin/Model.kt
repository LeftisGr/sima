package app.blacktree.sima.core

/**
 * What a message is. Codes are wire format: never renumber or reuse.
 */
enum class MessageType(val code: Int, val needsRef: Boolean) {
    /** Somebody asks for help. Its id is the incident id. */
    INCIDENT(1, false),

    /** An unverified report of a danger at a place. */
    HAZARD(2, false),

    /** "I am safe", valid only until it expires. */
    SAFE(3, false),

    /** A newer position for an incident. Only its author can produce one. */
    UPDATE(4, true),

    /** The author withdraws or closes an incident, hazard or safe status. */
    CANCEL(5, true),

    /** Somebody reacts to an incident. See [ResponseStatus]. */
    RESPONSE(6, true),

    /** The author confirms that help actually arrived. */
    CONFIRM(7, true),

    /** A device (not a person) says the incident reached it. */
    RECEIPT(8, true);

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

enum class Priority(val code: Int) {
    P0(0), P1(1), P2(2), P3(3);

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

enum class CategoryGroup { GENERAL, DISASTER, MEDICAL, PERSONAL, OTHER }

/**
 * Emergency categories. Codes are wire format.
 *
 * Personal-safety categories exist on the sender's phone only. [wire] turns every one of them into
 * [SOS], so a receiver cannot tell a domestic violence call from any other SOS, and [Wire] refuses
 * to encode or accept them.
 */
enum class Category(val code: Int, val group: CategoryGroup, val priority: Priority) {
    NONE(0, CategoryGroup.GENERAL, Priority.P3),
    SOS(1, CategoryGroup.GENERAL, Priority.P0),

    EARTHQUAKE(10, CategoryGroup.DISASTER, Priority.P0),
    FIRE(11, CategoryGroup.DISASTER, Priority.P0),
    FLOOD(12, CategoryGroup.DISASTER, Priority.P0),
    COLLAPSE(13, CategoryGroup.DISASTER, Priority.P0),
    TRAPPED(14, CategoryGroup.DISASTER, Priority.P0),
    EVACUATION(15, CategoryGroup.DISASTER, Priority.P1),

    CARDIAC(20, CategoryGroup.MEDICAL, Priority.P0),
    INJURY(21, CategoryGroup.MEDICAL, Priority.P0),
    UNCONSCIOUS(22, CategoryGroup.MEDICAL, Priority.P0),
    FIRST_AID(23, CategoryGroup.MEDICAL, Priority.P1),
    MEDICAL_HELP(24, CategoryGroup.MEDICAL, Priority.P1),

    DOMESTIC_VIOLENCE(30, CategoryGroup.PERSONAL, Priority.P0),
    ATTACK(31, CategoryGroup.PERSONAL, Priority.P0),
    THREAT(32, CategoryGroup.PERSONAL, Priority.P0),
    DANGER(33, CategoryGroup.PERSONAL, Priority.P0),
    STALKING(34, CategoryGroup.PERSONAL, Priority.P0),
    PERSONAL_DANGER(35, CategoryGroup.PERSONAL, Priority.P0),

    MISSING_PERSON(40, CategoryGroup.OTHER, Priority.P1),
    ROAD_ACCIDENT(41, CategoryGroup.OTHER, Priority.P0),
    WATER(42, CategoryGroup.OTHER, Priority.P1),
    FOOD(43, CategoryGroup.OTHER, Priority.P1),
    SHELTER(44, CategoryGroup.OTHER, Priority.P1),
    OTHER(45, CategoryGroup.OTHER, Priority.P1);

    val sensitive get() = group == CategoryGroup.PERSONAL

    /** The category that is allowed to leave the phone. */
    val wire get() = if (sensitive) SOS else this

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

/** What a person says about an incident. None of these proves that anybody arrived. */
enum class ResponseStatus(val code: Int) {
    SEEN(1), OFFERING(2), ON_THE_WAY(3), ASSISTED(4), WITHDRAWN(5);

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

enum class CancelReason(val code: Int) {
    BY_AUTHOR(1), RESOLVED(2), MISTAKE(3);

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code } ?: BY_AUTHOR
    }
}

/** A position. [time] is when the fix was taken, not when it was sent. Seconds since 1970. */
data class Position(val lat: Double, val lon: Double, val accuracyM: Int, val time: Long)

/** How much of the position a person lets out. */
enum class LocationSharing { EXACT, APPROXIMATE, NONE }

/** Eight bytes: the start of SHA-256 over the signed message. Cannot be chosen by the sender. */
@JvmInline
value class MessageId(val value: Long) {
    override fun toString() = java.lang.Long.toUnsignedString(value, 16).padStart(16, '0')

    companion object {
        val NONE = MessageId(0)
        fun parse(s: String) = MessageId(java.lang.Long.parseUnsignedLong(s, 16))
    }
}

/** A decoded message. [raw] is the signed encoding and is what gets relayed, byte for byte. */
class Message(
    val id: MessageId,
    /** Null when a newer version of the protocol added a type this build does not know. */
    val type: MessageType?,
    val priority: Priority,
    /** Null when a newer version added a category this build does not know. */
    val category: Category?,
    val relayAllowed: Boolean,
    val drill: Boolean,
    val approximate: Boolean,
    val createdAt: Long,
    val ttlMinutes: Int,
    val maxHops: Int,
    val ref: MessageId,
    val author: ByteArray,
    val position: Position?,
    val attributes: Map<Int, ByteArray>,
    val raw: ByteArray,
) {
    val expiresAt get() = createdAt + ttlMinutes * 60L
    val responseStatus get() = attributes[Attr.STATUS]?.firstOrNull()?.let { ResponseStatus.of(it.toInt() and 0xff) }
    val etaMinutes get() = attributes[Attr.ETA_MINUTES]?.firstOrNull()?.let { it.toInt() and 0xff }
    val people get() = attributes[Attr.PEOPLE]?.firstOrNull()?.let { it.toInt() and 0xff }
    val cancelReason get() = CancelReason.of(attributes[Attr.REASON]?.firstOrNull()?.toInt() ?: 1)

    /** 0 is the ground floor, negative numbers are basements. A signed byte on the wire. */
    val floor get() = attributes[Attr.FLOOR]?.takeIf { it.size == 1 }?.get(0)?.toInt()?.takeIf { it in Attr.FLOORS }

    /** The sender's battery, 0 to 100 per cent, when the message was made. */
    val battery get() = attributes[Attr.BATTERY]?.takeIf { it.size == 1 }?.get(0)?.toInt()?.takeIf { it in 0..100 }
}

/** Attribute tags. Unknown tags are carried and relayed but ignored. */
object Attr {
    const val PEOPLE = 1
    const val ETA_MINUTES = 2
    const val STATUS = 3
    const val REASON = 4
    const val FLOOR = 5
    const val BATTERY = 6
    val FLOORS = -5..120
}
