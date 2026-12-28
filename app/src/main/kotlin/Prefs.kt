package app.blacktree.sima

import app.blacktree.sima.core.LocationSharing
import org.json.JSONArray
import org.json.JSONObject

data class Contact(val name: String, val number: String)

/** What the discreet mode does when it is triggered. Everything is the person's own choice. */
data class Discreet(
    val enabled: Boolean = false,
    /** The launcher shows a calculator, and opening it shows a calculator. */
    val disguise: Boolean = false,
    /** Typed in the calculator and followed by "=", it opens SIMA. */
    val code: String = "",
    val smsToContacts: Boolean = true,
    /** Off by default: whoever is dangerous may be nearby and may have SIMA too. */
    val nearbyPhones: Boolean = false,
    val nearbySharing: LocationSharing = LocationSharing.NONE,
    val smsWithLocation: Boolean = true,
    /** Keep a note of discreet signals on this phone. */
    val keepRecord: Boolean = false,
)

/** What became of one signal we sent. Kept encrypted, on this phone only. */
data class Record(val at: Long, val category: Int, val sms: Int, val nearby: Boolean, val drill: Boolean, val discreet: Boolean)

data class ActiveSos(
    /** Null when the signal went out by SMS only. */
    val incidentId: Long?,
    val category: Int,
    val sharing: LocationSharing,
    val startedAt: Long,
    val discreet: Boolean,
    val smsBatch: Int = 0,
    val smsHadPosition: Boolean = false,
    /** The floor the person said, if they did. 0 is the ground floor. */
    val floor: Int? = null,
    /** How many people need help, if the person said. */
    val people: Int? = null,
)

data class Prefs(
    val onboarded: Boolean = false,
    val meshOn: Boolean = true,
    val volunteer: Boolean = false,
    /** Every signal is marked as an exercise. On in test releases until the person turns it off. */
    val drill: Boolean = true,
    val contacts: List<Contact> = emptyList(),
    val smsAutomatic: Boolean = false,
    val sharing: LocationSharing = LocationSharing.EXACT,
    val alertSound: Boolean = true,
    val keepHistory: Boolean = true,
    val discreet: Discreet = Discreet(),
    val sos: ActiveSos? = null,
    val safeId: Long? = null,
    val history: List<Record> = emptyList(),
) {
    fun encode(): ByteArray = JSONObject().apply {
        put("onboarded", onboarded)
        put("meshOn", meshOn)
        put("volunteer", volunteer)
        put("drill", drill)
        put("contacts", JSONArray(contacts.map { JSONObject().put("name", it.name).put("number", it.number) }))
        put("smsAutomatic", smsAutomatic)
        put("sharing", sharing.name)
        put("alertSound", alertSound)
        put("keepHistory", keepHistory)
        put("discreet", JSONObject().apply {
            put("enabled", discreet.enabled)
            put("disguise", discreet.disguise)
            put("code", discreet.code)
            put("sms", discreet.smsToContacts)
            put("nearby", discreet.nearbyPhones)
            put("nearbySharing", discreet.nearbySharing.name)
            put("smsWithLocation", discreet.smsWithLocation)
            put("keepRecord", discreet.keepRecord)
        })
        sos?.let {
            put("sos", JSONObject().apply {
                it.incidentId?.let { id -> put("id", id) }
                put("category", it.category)
                put("sharing", it.sharing.name)
                put("startedAt", it.startedAt)
                put("discreet", it.discreet)
                put("smsBatch", it.smsBatch)
                put("smsHadPosition", it.smsHadPosition)
                it.floor?.let { f -> put("floor", f) }
                it.people?.let { n -> put("people", n) }
            })
        }
        safeId?.let { put("safeId", it) }
        put("history", JSONArray(history.map {
            JSONObject().put("at", it.at).put("category", it.category).put("sms", it.sms)
                .put("nearby", it.nearby).put("drill", it.drill).put("discreet", it.discreet)
        }))
    }.toString().toByteArray()

    companion object {
        fun decode(bytes: ByteArray): Prefs {
            val o = JSONObject(String(bytes))
            val base = Prefs()
            fun JSONObject.sharing(key: String, default: LocationSharing) =
                LocationSharing.entries.firstOrNull { it.name == optString(key) } ?: default

            fun <T> JSONArray?.items(read: (JSONObject) -> T): List<T> =
                if (this == null) emptyList() else List(length()) { read(getJSONObject(it)) }

            val d = o.optJSONObject("discreet") ?: JSONObject()
            return Prefs(
                onboarded = o.optBoolean("onboarded"),
                meshOn = o.optBoolean("meshOn", base.meshOn),
                volunteer = o.optBoolean("volunteer"),
                drill = o.optBoolean("drill", base.drill),
                contacts = o.optJSONArray("contacts").items { Contact(it.getString("name"), it.getString("number")) },
                smsAutomatic = o.optBoolean("smsAutomatic"),
                sharing = o.sharing("sharing", base.sharing),
                alertSound = o.optBoolean("alertSound", base.alertSound),
                keepHistory = o.optBoolean("keepHistory", base.keepHistory),
                discreet = Discreet(
                    enabled = d.optBoolean("enabled"),
                    disguise = d.optBoolean("disguise"),
                    code = d.optString("code"),
                    smsToContacts = d.optBoolean("sms", true),
                    nearbyPhones = d.optBoolean("nearby"),
                    nearbySharing = d.sharing("nearbySharing", LocationSharing.NONE),
                    smsWithLocation = d.optBoolean("smsWithLocation", true),
                    keepRecord = d.optBoolean("keepRecord"),
                ),
                sos = o.optJSONObject("sos")?.let {
                    ActiveSos(
                        if (it.has("id")) it.getLong("id") else null, it.getInt("category"),
                        it.sharing("sharing", LocationSharing.NONE), it.getLong("startedAt"), it.getBoolean("discreet"),
                        it.optInt("smsBatch"), it.optBoolean("smsHadPosition"),
                        if (it.has("floor")) it.optInt("floor") else null,
                        if (it.has("people")) it.optInt("people") else null,
                    )
                },
                safeId = if (o.has("safeId")) o.getLong("safeId") else null,
                history = o.optJSONArray("history").items {
                    Record(
                        it.getLong("at"), it.getInt("category"), it.getInt("sms"),
                        it.getBoolean("nearby"), it.getBoolean("drill"), it.getBoolean("discreet"),
                    )
                },
            )
        }
    }
}
