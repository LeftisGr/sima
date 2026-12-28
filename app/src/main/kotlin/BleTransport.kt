package app.blacktree.sima

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelUuid
import android.os.SystemClock
import app.blacktree.sima.core.Beacon
import app.blacktree.sima.core.ConnectionPlanner
import app.blacktree.sima.core.PowerMode
import app.blacktree.sima.core.RelayNode
import app.blacktree.sima.core.SyncSession
import app.blacktree.sima.core.Transport
import app.blacktree.sima.core.TransportHealth
import app.blacktree.sima.core.TransportKind
import app.blacktree.sima.core.TransportState
import java.security.SecureRandom
import java.util.UUID

/**
 * Bluetooth Low Energy, the channel every SIMA phone has.
 *
 * Each phone advertises and scans at the same time. The advertisement says whether there is news;
 * if there is, one of the two connects over GATT and both run a [SyncSession]. Everything here runs
 * on one handler thread, because the Android Bluetooth stack calls back from several.
 */
@SuppressLint("MissingPermission") // Checked in start(); a revoked permission throws and is caught.
class BleTransport(
    private val context: Context,
    private val node: RelayNode,
    private val clock: () -> Long,
    private val onHealth: () -> Unit,
    /** The low 32 bits of our own open call for help, while its owner may be found by it. */
    private val findable: () -> Int? = { null },
    /** A neighbour's open call for help was heard, with this signal strength in dBm. */
    private val onSighting: (sos: Int, rssi: Int) -> Unit = { _, _ -> },
) : Transport {
    override val kind = TransportKind.BLUETOOTH

    @Volatile
    override var health = TransportHealth()
        private set

    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val adapter get() = manager?.adapter
    private val thread = HandlerThread("sima-ble").apply { start() }
    private val handler = Handler(thread.looper)
    private val planner = ConnectionPlanner()
    private val random = SecureRandom()

    private var running = false
    private var mode = PowerMode.NORMAL
    private var tag = random.nextInt()
    private var tagSince = 0L
    private var advertisingSet: AdvertisingSet? = null
    private var advertised: Beacon? = null
    private var advertisingRequested = false
    private var advertiseRetryAt = 0L
    private var scanning: ScanCallback? = null
    private var scanSince = 0L
    private var scanRetryAt = 0L
    private var scanModeUsed = -1
    private var server: BluetoothGattServer? = null
    private var txCharacteristic: BluetoothGattCharacteristic? = null
    private val links = HashMap<String, Link>()

    /** The screen shows the app, so finding neighbours quickly matters more than power. */
    @Volatile
    var foreground = false
        set(value) {
            field = value
            handler.post { if (running) adjustScan() }
        }

    // ---- a connection, in either direction --------------------------------------------------

    private abstract inner class Link(val device: BluetoothDevice) {
        val address: String = device.address
        val openedAt = SystemClock.elapsedRealtime()
        var lastActivity = openedAt
        var mtu = 23
        var ready = false
        private val queue = ArrayDeque<ByteArray>()
        private var writing = false
        private var writingSince = 0L

        val session = SyncSession(node, "ble:$address", clock) { bytes ->
            var at = 0
            val room = (mtu - 3).coerceIn(20, 509)
            while (at < bytes.size) {
                val end = minOf(bytes.size, at + room)
                queue += bytes.copyOfRange(at, end)
                at = end
            }
            pump()
        }

        fun begin() {
            if (ready) return
            ready = true
            touch()
            session.start()
        }

        fun touch() {
            lastActivity = SystemClock.elapsedRealtime()
        }

        fun pump() {
            if (writing || queue.isEmpty()) return
            writing = true
            writingSince = SystemClock.elapsedRealtime()
            if (!transmit(queue.first())) {
                // The stack is busy. The bytes stay in the queue, in order.
                handler.postDelayed({ writing = false; if (links[address] === this) pump() }, 60)
            }
        }

        fun written(ok: Boolean) {
            touch()
            writing = false
            if (!ok) return close("write failed")
            queue.removeFirstOrNull()
            pump()
        }

        fun receive(bytes: ByteArray) {
            touch()
            session.onBytes(bytes)
            if (session.failed) close("bad frames")
        }

        fun stuck(now: Long) = writing && now - writingSince > 10_000

        val quiet get() = queue.isEmpty() && !writing

        abstract fun transmit(bytes: ByteArray): Boolean
        abstract fun close(reason: String?)

        protected fun finish(reason: String?) {
            if (links[address] === this) links.remove(address)
            val now = SystemClock.elapsedRealtime()
            val ok = session.finished
            if (ok) planner.synced(address, node.digest(clock()), now)
            else if (this is Outgoing) planner.failed(address, now)
            health = health.copy(
                sent = health.sent + session.delivered,
                received = health.received + session.received,
                lastExchangeAt = if (ok) System.currentTimeMillis() else health.lastExchangeAt,
                lastError = if (ok) null else reason ?: health.lastError,
            )
            Debug.log("ble link closed ok=$ok out=${this is Outgoing} sent=${session.delivered} got=${session.received} ${reason ?: ""}")
            onHealth()
            handler.post(::plan)
        }
    }

    /** We called the other phone. */
    private inner class Outgoing(device: BluetoothDevice) : Link(device) {
        var gatt: BluetoothGatt? = null
        private var rx: BluetoothGattCharacteristic? = null
        private var discovering = false

        private val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = on {
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    touch()
                    if (!g.requestMtu(517)) discover(g)
                    // Some phones never answer the MTU request.
                    handler.postDelayed({ if (links[address] === this@Outgoing) discover(g) }, 2_000)
                } else {
                    close(if (status == 0) null else "gatt status $status")
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, size: Int, status: Int) = on {
                if (status == BluetoothGatt.GATT_SUCCESS) mtu = size
                discover(g)
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = on {
                val service = g.getService(SERVICE) ?: return@on close("no SIMA service")
                rx = service.getCharacteristic(RX) ?: return@on close("no RX")
                val tx = service.getCharacteristic(TX) ?: return@on close("no TX")
                g.setCharacteristicNotification(tx, true)
                val cccd = tx.getDescriptor(CCCD) ?: return@on close("no CCCD")
                // Without this write the other phone's answers silently go nowhere.
                val ok = if (Build.VERSION.SDK_INT >= 33) {
                    g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    run { cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(cccd) }
                }
                if (!ok) close("subscribe refused")
            }

            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = on {
                if (status == BluetoothGatt.GATT_SUCCESS) begin() else close("subscribe failed $status")
            }

            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = on {
                written(status == BluetoothGatt.GATT_SUCCESS)
            }

            @Deprecated("Called below Android 13")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT >= 33) return
                @Suppress("DEPRECATION") val bytes = c.value?.copyOf() ?: return
                on { receive(bytes) }
            }

            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
                val bytes = value.copyOf()
                on { receive(bytes) }
            }
        }

        private fun on(block: () -> Unit) {
            handler.post { if (links[address] === this) guard(block) }
        }

        fun dial() {
            gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) close("connect refused")
        }

        private fun discover(g: BluetoothGatt) {
            if (discovering) return
            discovering = true
            if (!g.discoverServices()) close("discovery refused")
        }

        override fun transmit(bytes: ByteArray): Boolean {
            val g = gatt ?: return false
            val c = rx ?: return false
            return if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    c.value = bytes
                    g.writeCharacteristic(c)
                }
            }
        }

        override fun close(reason: String?) {
            val g = gatt
            gatt = null
            runCatching { g?.disconnect() }
            // close() right after disconnect() can leave the radio link up on some phones.
            handler.postDelayed({ runCatching { g?.close() } }, 150)
            finish(reason)
        }
    }

    /** The other phone called us. */
    private inner class Incoming(device: BluetoothDevice) : Link(device) {
        override fun transmit(bytes: ByteArray): Boolean {
            val s = server ?: return false
            val c = txCharacteristic ?: return false
            return if (Build.VERSION.SDK_INT >= 33) {
                s.notifyCharacteristicChanged(device, c, false, bytes) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run { c.value = bytes; s.notifyCharacteristicChanged(device, c, false) }
            }
        }

        override fun close(reason: String?) {
            runCatching { server?.cancelConnection(device) }
            finish(reason)
        }
    }

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) = post {
            if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                (links[device.address] as? Incoming)?.close(null)
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) = post { incoming(device)?.mtu = mtu }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) = post {
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            val subscribe = value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            if (descriptor.uuid == CCCD && subscribe) incoming(device)?.begin()
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            val bytes = value?.copyOf()
            post {
                val accepted = !preparedWrite && offset == 0 && bytes != null && characteristic.uuid == RX
                if (responseNeeded) {
                    val status = if (accepted) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
                    server?.sendResponse(device, requestId, status, 0, null)
                }
                if (accepted) incoming(device)?.receive(bytes!!)
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) = post {
            (links[device.address] as? Incoming)?.written(status == BluetoothGatt.GATT_SUCCESS)
        }

        private fun post(block: () -> Unit) {
            handler.post { if (running) guard(block) }
        }
    }

    private fun incoming(device: BluetoothDevice): Incoming? {
        when (val existing = links[device.address]) {
            is Incoming -> return existing
            is Outgoing -> {
                // Both phones called each other. The one that got through wins.
                if (existing.ready) return null
                existing.close("crossed calls")
            }
            else -> {}
        }
        if (links.size >= MAX_LINKS) {
            runCatching { server?.cancelConnection(device) }
            return null
        }
        return Incoming(device).also { links[device.address] = it }
    }

    // ---- lifecycle --------------------------------------------------------------------------

    override fun start(mode: PowerMode) {
        handler.post {
            this.mode = mode
            if (!running) {
                running = true
                handler.removeCallbacks(ticker)
                handler.post(ticker)
            } else {
                guard { adjustScan() }
            }
        }
    }

    override fun stop() {
        handler.post {
            running = false
            handler.removeCallbacks(ticker)
            shutRadio()
            planner.clear()
            setState(TransportState.OFF)
        }
    }

    override fun kick() {
        handler.post {
            if (!running) return@post
            guard {
                links.values.toList().forEach { if (it.ready) it.session.pushNew() }
                refreshBeacon()
                plan()
            }
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            guard { tick() }
            if (running) handler.postDelayed(this, 1_000)
        }
    }

    private fun tick() {
        val a = adapter
        val state = when {
            a == null || !context.packageManager.hasSystemFeature("android.hardware.bluetooth_le") -> TransportState.UNSUPPORTED
            !Permissions.bluetooth(context) -> TransportState.NO_PERMISSION
            !a.isEnabled -> TransportState.OFF
            else -> null
        }
        if (state != null) {
            if (server != null || scanning != null || advertisingSet != null) shutRadio()
            return setState(state)
        }
        openServer()
        refreshBeacon()
        adjustScan()
        plan()

        val now = SystemClock.elapsedRealtime()
        for (link in links.values.toList()) {
            val idle = now - link.lastActivity
            when {
                !link.ready && now - link.openedAt > 20_000 -> link.close("timeout")
                link.stuck(now) -> link.close("stuck")
                link.session.finished && link.quiet && idle > (if (mode == PowerMode.EMERGENCY) 6_000 else 2_000) ->
                    // The caller hangs up. The other side waits a little longer, then does it too.
                    if (link is Outgoing || idle > 20_000) link.close(null)
                idle > 30_000 -> link.close("silent peer")
            }
        }
        val refused = now < advertiseRetryAt || now < scanRetryAt
        setState(if (refused) TransportState.FAILING else TransportState.READY)
    }

    private fun setState(state: TransportState) {
        val neighbours = if (state == TransportState.READY || state == TransportState.FAILING) {
            planner.nearby(SystemClock.elapsedRealtime())
        } else 0
        if (health.state != state || health.neighbours != neighbours) {
            health = health.copy(state = state, neighbours = neighbours)
            onHealth()
        }
    }

    private fun shutRadio() {
        links.values.toList().forEach { it.close("radio off") }
        links.clear()
        runCatching { scanning?.let { adapter?.bluetoothLeScanner?.stopScan(it) } }
        scanning = null
        stopAdvertising()
        runCatching { server?.close() }
        server = null
        txCharacteristic = null
    }

    /** A permission can be revoked, or Bluetooth switched off, between any two calls. */
    private inline fun guard(block: () -> Unit) {
        try {
            block()
        } catch (e: SecurityException) {
            health = health.copy(state = TransportState.NO_PERMISSION, lastError = "permission")
            onHealth()
        } catch (e: IllegalStateException) {
            health = health.copy(lastError = "bluetooth off")
        }
    }

    // ---- being found ------------------------------------------------------------------------

    private fun openServer() {
        if (server != null) return
        val s = manager.openGattServer(context, serverCallback) ?: return
        val service = BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(
            BluetoothGattCharacteristic(
                RX, BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE,
            ),
        )
        val tx = BluetoothGattCharacteristic(TX, BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0)
        tx.addDescriptor(
            BluetoothGattDescriptor(CCCD, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE),
        )
        service.addCharacteristic(tx)
        s.addService(service)
        txCharacteristic = tx
        server = s
    }

    private fun beacon(): Beacon {
        val now = clock()
        return Beacon(tag, node.digest(now), node.topPriority(now), findable())
    }

    private fun refreshBeacon() {
        val now = SystemClock.elapsedRealtime()
        if (now - tagSince > TAG_LIFETIME_MS) {
            // A new advertising set gets a new Bluetooth address, so the tag has to change with it.
            tag = random.nextInt()
            tagSince = now
            stopAdvertising()
        }
        val wanted = beacon()
        val set = advertisingSet
        if (set != null) {
            if (wanted != advertised) {
                advertised = wanted
                set.setScanResponseData(payload(wanted))
            }
            return
        }
        if (advertisingRequested || now < advertiseRetryAt) return
        val advertiser = adapter?.bluetoothLeAdvertiser ?: return
        val interval = when (mode) {
            PowerMode.EMERGENCY -> AdvertisingSetParameters.INTERVAL_LOW
            PowerMode.NORMAL -> AdvertisingSetParameters.INTERVAL_MEDIUM
            PowerMode.SAVER -> AdvertisingSetParameters.INTERVAL_HIGH
        }
        val parameters = AdvertisingSetParameters.Builder()
            .setLegacyMode(true).setConnectable(true).setScannable(true)
            .setInterval(interval).setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)
            .build()
        val data = AdvertiseData.Builder().setIncludeDeviceName(false).addServiceUuid(ParcelUuid(SERVICE)).build()
        advertised = wanted
        advertisingRequested = true
        advertiser.startAdvertisingSet(parameters, data, payload(wanted), null, null, advertisingCallback, handler)
    }

    private fun payload(b: Beacon) =
        AdvertiseData.Builder().setIncludeDeviceName(false).addServiceData(ParcelUuid(SERVICE), b.encode()).build()

    private val advertisingCallback = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(set: AdvertisingSet?, txPower: Int, status: Int) {
            advertisingRequested = false
            if (status == ADVERTISE_SUCCESS && set != null) {
                advertisingSet = set
                if (!running) stopAdvertising()
            } else {
                advertiseRetryAt = SystemClock.elapsedRealtime() + 30_000
                health = health.copy(lastError = "advertise $status")
                Debug.log("advertising refused: $status")
                onHealth()
            }
        }

        override fun onAdvertisingSetStopped(set: AdvertisingSet?) {
            if (advertisingSet === set) advertisingSet = null
        }
    }

    private fun stopAdvertising() {
        runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertisingSet(advertisingCallback) }
        advertisingSet = null
        advertised = null
        advertisingRequested = false
    }

    // ---- finding others ---------------------------------------------------------------------

    private fun adjustScan() {
        val now = SystemClock.elapsedRealtime()
        val wantedMode = when {
            mode == PowerMode.SAVER && !foreground -> ScanSettings.SCAN_MODE_LOW_POWER
            foreground || mode == PowerMode.EMERGENCY -> ScanSettings.SCAN_MODE_LOW_LATENCY
            else -> ScanSettings.SCAN_MODE_LOW_POWER
        }
        // Android quietly turns a scan that runs for long into one that finds nothing.
        val tooOld = now - scanSince > SCAN_RENEW_MS
        // It also blocks an app that starts more than five scans in thirty seconds.
        if (scanning != null && !tooOld && (scanModeUsed == wantedMode || now - scanSince < 8_000)) return
        if (now < scanRetryAt) return
        val scanner = adapter?.bluetoothLeScanner ?: return
        scanning?.let { runCatching { scanner.stopScan(it) } }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handler.post { if (running) heard(result) }
            }

            override fun onBatchScanResults(results: List<ScanResult>) {
                handler.post { if (running) results.forEach(::heard) }
            }

            override fun onScanFailed(errorCode: Int) {
                handler.post {
                    scanning = null
                    scanRetryAt = SystemClock.elapsedRealtime() + 30_000
                    health = health.copy(lastError = "scan $errorCode")
                    onHealth()
                }
            }
        }
        // The filter is required: Android stops unfiltered scans when the screen is off.
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE)).build()
        scanner.startScan(listOf(filter), ScanSettings.Builder().setScanMode(wantedMode).build(), callback)
        scanning = callback
        scanSince = now
        scanModeUsed = wantedMode
    }

    private fun heard(result: ScanResult) {
        val record = result.scanRecord
        val beacon = Beacon.decode(record?.getServiceData(ParcelUuid(SERVICE)))
            ?: Beacon.decodeV1(record?.getManufacturerSpecificData(OLD_COMPANY_ID))
        // An Android phone always carries the beacon in its scan response. Until they arrive,
        // wait rather than treat it as an iPhone and call it blindly.
        val iphone = record?.manufacturerSpecificData?.get(APPLE) != null || record?.deviceName != null
        if (beacon == null && !iphone) return
        beacon?.sos?.let { onSighting(it, result.rssi) }
        planner.heard(result.device.address, beacon, SystemClock.elapsedRealtime())
        guard { plan() }
    }

    private fun plan() {
        if (!running || server == null) return
        val a = adapter ?: return
        val now = SystemClock.elapsedRealtime()
        val mine = beacon()
        val dialing = links.values.count { it is Outgoing }
        for (address in planner.next(mine.tag, mine.digest, mine.topPriority, links.keys, dialing, now)) {
            if (links.size >= MAX_LINKS) return
            val link = Outgoing(a.getRemoteDevice(address))
            links[address] = link
            link.dial()
        }
    }

    companion object {
        val SERVICE: UUID = UUID.fromString("51a40001-9d3c-4b7e-8f62-5349f0a1c7e4")
        val RX: UUID = UUID.fromString("51a40002-9d3c-4b7e-8f62-5349f0a1c7e4")
        val TX: UUID = UUID.fromString("51a40003-9d3c-4b7e-8f62-5349f0a1c7e4")
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        /** Only read, never sent: the test id that 0.1.0 to 0.1.6 advertised under. */
        private const val OLD_COMPANY_ID = 0xFFFF
        private const val APPLE = 0x004C
        private const val MAX_LINKS = 7
        private const val TAG_LIFETIME_MS = 15 * 60_000L
        private const val SCAN_RENEW_MS = 9 * 60_000L
    }
}
