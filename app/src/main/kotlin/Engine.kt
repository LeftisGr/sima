package app.blacktree.sima

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import app.blacktree.sima.core.CancelReason
import app.blacktree.sima.core.Category
import app.blacktree.sima.core.Geo
import app.blacktree.sima.core.Incident
import app.blacktree.sima.core.LocationSharing
import app.blacktree.sima.core.Message
import app.blacktree.sima.core.MessageId
import app.blacktree.sima.core.MessageType
import app.blacktree.sima.core.Position
import app.blacktree.sima.core.PowerMode
import app.blacktree.sima.core.Priority
import app.blacktree.sima.core.RelayNode
import app.blacktree.sima.core.ResponseStatus
import app.blacktree.sima.core.Transport
import app.blacktree.sima.core.TransportHealth
import app.blacktree.sima.core.TransportKind
import app.blacktree.sima.core.TransportState
import app.blacktree.sima.core.choosePowerMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

class SimaApp : Application() {
    lateinit var engine: Engine
        private set

    override fun onCreate() {
        super.onCreate()
        Lang.load(this)
        engine = Engine(this)
    }
}

val Context.engine get() = (applicationContext as SimaApp).engine

/** Everything the screens show. */
/** [rssi] in dBm, averaged. [at] in elapsed-realtime milliseconds. */
data class Sighting(val rssi: Double, val at: Long)

data class UiState(
    val loaded: Boolean = false,
    val prefs: Prefs = Prefs(),
    val incidents: List<Incident> = emptyList(),
    val transports: Map<TransportKind, TransportHealth> = emptyMap(),
    val meshRunning: Boolean = false,
    val mode: PowerMode = PowerMode.NORMAL,
    val position: Position? = null,
    val locating: Boolean = false,
    val locationPermitted: Boolean = false,
    val locationEnabled: Boolean = false,
    val sms: Map<String, SmsState> = emptyMap(),
    val now: Long = 0,
) {
    val ownSos get() = prefs.sos?.incidentId?.let { id -> incidents.firstOrNull { it.id.value == id } }
    val ownSafe get() = prefs.safeId?.let { id -> incidents.firstOrNull { it.id.value == id && it.cancelled == null } }

    /** Live signals from other people that call for help. */
    val calls get() = incidents.filter { it.root.type == MessageType.INCIDENT && !it.mine && it.cancelled == null }
    val bluetooth get() = transports[TransportKind.BLUETOOTH]?.state ?: TransportState.OFF
    val neighbours get() = transports.values.maxOfOrNull { it.neighbours } ?: 0
}

/**
 * Joins the relay core with this phone: radios, position, SMS, storage and alerts. The screens only
 * read [state] and call the functions below.
 */
class Engine(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val vault = Vault(app.filesDir.resolve("vault"))
    val node = RelayNode()
    val locator = Locator(app) { onPosition() }
    val maps = MapPackages(app, scope)
    private val notifier = Notifier(app)
    private val sms = SmsChannel(app, ::onSms)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    private val transports: List<Transport> = listOf(
        BleTransport(app, node, ::now, ::refresh, ::findableSos, ::sighted),
        AwareTransport(app, node, ::now, ::refresh),
        LanTransport(app, node, ::now, ::refresh),
    )
    private val ble get() = transports.first() as BleTransport

    @Volatile
    private var prefs = Prefs()
    private var smsStates = emptyMap<String, SmsState>()
    private var running = false
    private var mode = PowerMode.NORMAL
    private var loop: Job? = null
    private var saveJob: Job? = null
    private var lastSharedAt = 0L
    private var lastShared: Position? = null
    /** The battery level our open SOS last told others, and when. */
    private var lastBattery: Int? = null
    private var lastBatteryAt = 0L
    private var wakeLock: PowerManager.WakeLock? = null
    private var visible = false

    /** Set while the service may read the position in the background. */
    @Volatile
    var service: MeshService? = null

    init {
        node.onNew = ::onNewMessage
        node.onChange = {
            transports.forEach { it.kick() }
            saveMeshSoon()
            refresh()
        }
        scope.launch {
            vault.read("prefs")?.let { bytes -> runCatching { prefs = Prefs.decode(bytes) } }
            vault.read("mesh")?.let { bytes -> runCatching { node.restore(bytes, now()) } }
            _state.value = _state.value.copy(loaded = true)
            refresh()
            if (prefs.onboarded && prefs.meshOn) MeshService.start(app)
        }
    }

    /** The phone's clock, corrected by satellites when it is clearly wrong. */
    fun now() = System.currentTimeMillis() / 1000 + locator.clockOffset

    // ---- state ------------------------------------------------------------------------------

    private var refreshJob: Job? = null

    /** Many small changes arrive together; the screens need one update. */
    fun refresh() {
        synchronized(this) {
            if (refreshJob?.isActive == true) return
            refreshJob = scope.launch {
                delay(80)
                synchronized(this@Engine) { refreshJob = null }
                publish()
            }
        }
    }

    private fun publish() {
        val now = now()
        val incidents = node.incidents(now)
        val sos = prefs.sos
        if (sos?.incidentId != null && _state.value.loaded &&
            incidents.none { it.id.value == sos.incidentId && it.cancelled == null }
        ) {
            change { it.copy(sos = null) }
        }
        _state.value = UiState(
            _state.value.loaded, prefs, incidents, transports.associate { it.kind to it.health }, running, mode,
            locator.last, locator.searching, locator.permitted, locator.enabled, smsStates, now,
        )
    }

    fun change(edit: (Prefs) -> Prefs) {
        synchronized(this) {
            prefs = edit(prefs)
            val bytes = prefs.encode()
            scope.launch { runCatching { vault.write("prefs", bytes) } }
        }
        refresh()
    }

    private fun saveMeshSoon() {
        synchronized(this) {
            if (saveJob?.isActive == true) return
            saveJob = scope.launch {
                delay(1_500)
                synchronized(this@Engine) { saveJob = null }
                runCatching { vault.write("mesh", node.snapshot()) }
            }
        }
    }

    // ---- network ----------------------------------------------------------------------------

    /** Called by [MeshService]. */
    fun startNetwork() {
        if (running) return
        running = true
        mode = wantedMode()
        transports.forEach { it.start(mode) }
        loop = scope.launch {
            var n = 0
            while (true) {
                node.tick(now())
                if (n % 10 == 0) {
                    adjustPower()
                    followPosition()
                    refresh()
                }
                n++
                delay(1_000)
            }
        }
        refresh()
    }

    fun stopNetwork() {
        running = false
        loop?.cancel()
        transports.forEach { it.stop() }
        releaseWake()
        refresh()
    }

    fun setVisible(value: Boolean) {
        visible = value
        ble.foreground = value
        if (value) refresh()
    }

    private fun wantedMode(): PowerMode {
        val b = battery(app)
        return choosePowerMode(prefs.sos?.incidentId != null, node.topPriority(now()) == Priority.P0, b.percent, b.charging)
    }

    private fun adjustPower() {
        val wanted = wantedMode()
        if (wanted != mode) {
            mode = wanted
            transports.forEach { it.start(wanted) }
        }
        if (prefs.sos?.incidentId != null && running) holdWake() else releaseWake()
    }

    /** Only while our own SOS is out: the phone must keep trying with the screen off. */
    @SuppressLint("WakelockTimeout")
    private fun holdWake() {
        val lock = wakeLock ?: app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sima:sos").apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        lock.acquire(60_000)
    }

    private fun releaseWake() {
        wakeLock?.let { if (it.isHeld) it.release() }
    }

    // ---- asking for help --------------------------------------------------------------------

    /**
     * An open SOS or request for help. Goes out at once with the position known now, if any. With
     * [nearby] false no radio is used, and only the trusted contacts are told.
     */
    fun sendSos(
        category: Category, sharing: LocationSharing = prefs.sharing, people: Int? = null, nearby: Boolean = true,
        withSms: Boolean = prefs.smsAutomatic,
    ) {
        if (prefs.sos != null) return
        val now = now()
        val message = if (!nearby) null else node.create(
            MessageType.INCIDENT, category, now, recentPosition(now), sharing, drill = prefs.drill, people = people,
            battery = battery(app).percent,
        )
        lastBattery = message?.let { battery(app).percent }
        lastBatteryAt = now
        lastShared = message?.position
        lastSharedAt = if (message?.position == null) 0 else now
        begin(ActiveSos(message?.id?.value, category.code, sharing, now, discreet = false), nearby)
        if (withSms) sendSms()
    }

    /** The signal of the discreet mode. Makes no sound, shows nothing. False when no channel worked. */
    fun sendDiscreet(): Boolean {
        val d = prefs.discreet
        if (!d.enabled) return false
        if (prefs.sos != null) return true
        val now = now()
        val position = recentPosition(now)
        val bySms = d.smsToContacts && prefs.contacts.isNotEmpty() && Permissions.sms(app)
        val nearby = d.nearbyPhones
        if (!bySms && !nearby) return false
        val message = if (!nearby) null else node.create(
            MessageType.INCIDENT, Category.PERSONAL_DANGER, now, position, d.nearbySharing, drill = prefs.drill,
        )
        lastShared = message?.position
        lastSharedAt = if (message?.position == null) 0 else now
        begin(
            ActiveSos(message?.id?.value, Category.PERSONAL_DANGER.code, d.nearbySharing, now, discreet = true), nearby,
        )
        if (bySms) sendSms()
        return true
    }

    private fun begin(sos: ActiveSos, nearby: Boolean) {
        smsStates = emptyMap()
        change { p ->
            val sensitive = sos.discreet || Category.of(sos.category)?.sensitive == true
            val keep = if (sensitive) p.discreet.keepRecord else p.keepHistory
            val record = Record(sos.startedAt, if (sos.discreet) Category.SOS.code else sos.category, 0, nearby, p.drill, sos.discreet)
            p.copy(sos = sos, history = if (keep) (listOf(record) + p.history).take(50) else p.history)
        }
        if (nearby) MeshService.start(app)
        locator.request(180, atLeastSeconds = 20)
        service?.updateForeground()
        adjustPower()
    }

    private fun recentPosition(now: Long) = locator.last?.takeIf { now - it.time < 30 * 60 }

    /** Text messages to the trusted contacts, without opening another app. */
    fun sendSms() {
        val sos = prefs.sos ?: return
        if (!Permissions.sms(app) || prefs.contacts.isEmpty()) return
        val batch = (System.currentTimeMillis() / 1000 % 1_000_000_000).toInt()
        val text = smsText()
        val hasPosition = "osm.org" in text
        change { p ->
            p.copy(
                sos = p.sos?.copy(smsBatch = batch, smsHadPosition = hasPosition),
                history = p.history.mapIndexed { i, r -> if (i == 0 && r.at == sos.startedAt) r.copy(sms = p.contacts.size) else r },
            )
        }
        smsStates = prefs.contacts.associate { it.number to SmsState.SENDING }
        sms.send(batch, prefs.contacts.map { it.number }, text)
    }

    private fun onSms(batch: Int, number: String, state: SmsState) {
        if (batch != prefs.sos?.smsBatch && state != SmsState.SENDING) return
        smsStates = smsStates + (number to state)
        refresh()
    }

    fun smsText(): String {
        val sos = prefs.sos
        val discreet = sos?.discreet == true
        val p = locator.last?.takeIf { if (discreet) prefs.discreet.smsWithLocation else sos?.sharing != LocationSharing.NONE }
        return buildString {
            if (prefs.drill) append(tr("ΔΟΚΙΜΗ, δεν είναι πραγματικό. ", "TEST, not real. "))
            append(
                if (discreet) tr(
                    "Κινδυνεύω και δεν μπορώ να μιλήσω. Μη με πάρεις τηλέφωνο. Κάλεσε το 100 ή το 112.",
                    "I am in danger and cannot talk. Do not call me. Call the police or 112.",
                ) else {
                    val category = Category.of(sos?.category ?: 1)?.takeIf { !it.sensitive && it != Category.SOS }
                    tr("Χρειάζομαι βοήθεια", "I need help") + (category?.let { " (" + it.label() + ")" } ?: "") + "."
                },
            )
            sos?.floor?.let { append(" ").append(floorText(it)).append(".") }
            sos?.people?.let { append(" ").append(peopleText(it)).append(".") }
            if (p != null) {
                append(" ").append(SmsChannel.mapLink(p))
                append(" ±").append(p.accuracyM).append(tr("μ ", "m ")).append(clockTime(p.time))
            }
        }
    }

    val siren = Siren(app)

    /** Signal strength of open calls for help heard nearby, by the low 32 bits of their id. */
    private val _sightings = MutableStateFlow<Map<Int, Sighting>>(emptyMap())
    val sightings: StateFlow<Map<Int, Sighting>> = _sightings

    /** Somebody in personal danger is never made findable: the person they fear may be the one looking. */
    private fun findableSos(): Int? = prefs.sos?.takeIf { !it.discreet && Category.of(it.category)?.sensitive != true }
        ?.incidentId?.toInt()

    private fun sighted(sos: Int, rssi: Int) {
        val now = android.os.SystemClock.elapsedRealtime()
        val old = _sightings.value[sos]?.takeIf { now - it.at < 10_000 }
        // Single readings jump by 10 dB or more. A running average shows the trend a person can follow.
        val smooth = if (old == null) rssi.toDouble() else old.rssi * 0.7 + rssi * 0.3
        _sightings.value = _sightings.value.filterValues { now - it.at < 60_000 } + (sos to Sighting(smooth, now))
    }

    /**
     * A fresh position when someone opens another person's signal or the map, so that distance and
     * direction can be shown and "I am coming" can carry where the helper is. Only on that action,
     * for a minute; never in the background. Our own open signal already keeps the receiver on.
     */
    fun lookAround() {
        if (prefs.sos != null) return
        val p = locator.last
        if (p == null || now() - p.time > 120) locator.request(60)
    }

    /** The floor the person is on, sent to every phone that has the signal. */
    fun setFloor(floor: Int) {
        val sos = prefs.sos ?: return
        sos.incidentId?.let { node.update(MessageId(it), null, sos.sharing, now(), floor) }
        change { it.copy(sos = it.sos?.copy(floor = floor)) }
    }

    /** How many people need help, sent like the floor. */
    fun setPeople(people: Int) {
        val sos = prefs.sos ?: return
        sos.incidentId?.let { node.update(MessageId(it), null, sos.sharing, now(), people = people) }
        change { it.copy(sos = it.sos?.copy(people = people)) }
    }

    /**
     * Text for an SMS to 112 that the person sends themselves from their SMS app. 112 in Greece takes
     * SMS and locates the sender's phone; the text follows its advice: what, where, when, how many.
     */
    fun sms112Own(): String {
        val sos = prefs.sos
        val p = locator.last
        return buildString {
            val category = Category.of(sos?.category ?: 1)?.takeIf { !it.sensitive && it != Category.SOS }
            append(tr("Χρειάζομαι βοήθεια", "I need help")).append(category?.let { ": " + it.label() } ?: "").append(". ")
            sos?.floor?.let { append(floorText(it)).append(". ") }
            sos?.people?.let { append(peopleText(it)).append(". ") }
            if (p != null) append(tr("Θέση: ", "Location: ")).append(SmsChannel.mapLink(p)).append(" ±").append(p.accuracyM)
                .append(tr("μ, ", "m, ")).append(clockTime(p.time)).append(". ")
            append(tr("Από την εφαρμογή SIMA.", "From the SIMA app."))
        }
    }

    /** Text for a helper who tells 112 about someone else's signal. Says plainly that it is second-hand. */
    fun sms112For(i: app.blacktree.sima.core.Incident): String = buildString {
        append(tr("Η εφαρμογή SIMA μου έδειξε ότι κάποιος κοντά μου ζητά βοήθεια. Δεν μπορώ να το επιβεβαιώσω. ",
            "The SIMA app showed me that somebody near me is asking for help. I cannot confirm it. "))
        i.root.category?.takeIf { it != Category.SOS && !it.sensitive }?.let { append(tr("Τι: ", "What: ")).append(it.label()).append(". ") }
        i.position?.let { p ->
            append(tr("Θέση του: ", "Their location: ")).append(SmsChannel.mapLink(p))
            append(if (i.root.approximate) tr(", περιοχή περίπου 1 χλμ", ", area of about 1 km") else " ±" + p.accuracyM + tr("μ", "m"))
            append(", ").append(clockTime(p.time)).append(". ")
        }
        i.floor?.let { append(floorText(it)).append(". ") }
        i.people?.let { append(peopleText(it)).append(". ") }
        append(tr("Στάλθηκε ", "Sent at ")).append(clockTime(i.root.createdAt)).append(".")
    }

    fun cancelSos(reason: CancelReason) {
        prefs.sos?.incidentId?.let { node.cancel(MessageId(it), reason, now()) }
        endSos()
    }

    private fun endSos() {
        siren.stop()
        change { it.copy(sos = null) }
        smsStates = emptyMap()
        lastShared = null
        lastSharedAt = 0
        locator.stop()
        service?.updateForeground()
        adjustPower()
    }

    fun confirmHelpArrived() {
        prefs.sos?.incidentId?.let { node.confirm(MessageId(it), now()) }
    }

    // ---- other messages ---------------------------------------------------------------------

    fun reportHazard(category: Category, sharePosition: Boolean) {
        node.create(
            MessageType.HAZARD, category, now(), recentPosition(now()),
            if (sharePosition) LocationSharing.EXACT else LocationSharing.NONE, drill = prefs.drill,
        )
    }

    /** Somebody who says they are safe no longer needs help: their own open signal ends with it. */
    fun declareSafe(sharing: LocationSharing) {
        if (prefs.sos != null) cancelSos(CancelReason.RESOLVED)
        withdrawSafe()
        val m = node.create(MessageType.SAFE, Category.NONE, now(), recentPosition(now()), sharing, drill = prefs.drill)
        change { it.copy(safeId = m.id.value) }
    }

    fun withdrawSafe() {
        prefs.safeId?.let { node.cancel(MessageId(it), CancelReason.BY_AUTHOR, now()) }
        change { it.copy(safeId = null) }
    }

    fun withdrawHazard(id: MessageId) = node.cancel(id, CancelReason.BY_AUTHOR, now())

    fun respond(id: MessageId, status: ResponseStatus, etaMinutes: Int? = null) {
        val position = if (status == ResponseStatus.ON_THE_WAY) recentPosition(now()) else null
        node.respond(id, status, now(), etaMinutes, position)
        notifier.dismiss(id)
    }

    // ---- events -----------------------------------------------------------------------------

    private fun onPosition() {
        followPosition()
        refresh()
    }

    /** While our SOS is out, sends a better position when there is one, at most once a minute. */
    private fun followPosition() {
        val sos = prefs.sos ?: return
        val now = now()
        val p = locator.last
        if (p != null) {
            val id = sos.incidentId
            if (id != null && sos.sharing != LocationSharing.NONE && worthSending(p, now)) {
                Geo.share(p, sos.sharing)?.let { shared ->
                    val level = battery(app).percent
                    if (shared != lastShared && node.update(MessageId(id), p, sos.sharing, now, battery = level.takeUnless { sos.discreet }) != null) {
                        lastShared = shared
                        lastSharedAt = now
                        lastBattery = level
                        lastBatteryAt = now
                    }
                }
            }
            val allowed = if (sos.discreet) prefs.discreet.smsWithLocation else sos.sharing != LocationSharing.NONE
            if (sos.smsBatch != 0 && !sos.smsHadPosition && allowed && p.accuracyM < 200 && now - p.time < 300) sendSms()
        }
        // Rescuers plan by the battery: tell them when it has dropped by ten points, at most every ten minutes.
        val id = sos.incidentId
        val level = battery(app).percent
        val told = lastBattery ?: level.also { lastBattery = it; lastBatteryAt = now }
        if (id != null && !sos.discreet && told - level >= 10 && now - lastBatteryAt >= 600 &&
            node.update(MessageId(id), null, sos.sharing, now, battery = level) != null
        ) {
            lastBattery = level
            lastBatteryAt = now
        }
        // Look again now and then: the person may be moving. This is the battery's main cost.
        val interval = if (battery(app).percent <= 15) 900 else 300
        if (!locator.searching && (p == null || now - p.time > interval)) locator.request(60)
    }

    private fun worthSending(p: Position, now: Long): Boolean {
        val old = lastShared ?: return true
        if (now - lastSharedAt < 60) return false
        val moved = Geo.distanceM(old, p)
        return moved > maxOf(100, old.accuracyM) || p.accuracyM * 2 < old.accuracyM || (moved > 30 && now - lastSharedAt > 600)
    }

    private fun onNewMessage(m: Message, hop: Int) {
        val p = prefs
        when (m.type) {
            MessageType.INCIDENT -> {
                if (node.incident(m.id)?.cancelled != null) return
                // Everybody hears about immediate danger. Volunteers also hear about other requests.
                if (m.priority != Priority.P0 && !p.volunteer) return
                val distance = distanceTo(m.position)
                if (distance != null && distance > ALERT_RADIUS_M) return
                notifier.incident(m, distance, p, quiet = p.discreet.enabled)
            }
            MessageType.HAZARD -> notifier.hazard(m, distanceTo(m.position), p, quiet = p.discreet.enabled)
            MessageType.CANCEL -> notifier.dismiss(m.ref)
            MessageType.RESPONSE -> if (m.ref.value == p.sos?.incidentId && p.sos.discreet.not()) {
                when (m.responseStatus) {
                    ResponseStatus.OFFERING, ResponseStatus.ON_THE_WAY -> notifier.answer(m, p, quiet = p.discreet.enabled)
                    else -> {}
                }
            }
            else -> {}
        }
    }

    fun distanceTo(p: Position?): Double? {
        val mine = locator.last ?: return null
        if (p == null || abs(now() - mine.time) > 6 * 3600) return null
        return Geo.distanceM(mine, p)
    }

    /** Deletes everything SIMA stored on this phone. Messages already passed on live on elsewhere. */
    fun eraseEverything(then: () -> Unit) {
        scope.launch {
            app.stopService(Intent(app, MeshService::class.java))
            stopNetwork()
            delay(1_800)
            vault.wipe()
            maps.deleteAll()
            Disguise.apply(app, false)
            then()
        }
    }

    companion object {
        private const val ALERT_RADIUS_M = 30_000
    }
}
