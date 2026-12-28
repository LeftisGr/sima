package app.blacktree.sima

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.net.wifi.aware.AttachCallback
import android.net.wifi.aware.DiscoverySession
import android.net.wifi.aware.DiscoverySessionCallback
import android.net.wifi.aware.PeerHandle
import android.net.wifi.aware.PublishConfig
import android.net.wifi.aware.PublishDiscoverySession
import android.net.wifi.aware.SubscribeConfig
import android.net.wifi.aware.SubscribeDiscoverySession
import android.net.wifi.aware.WifiAwareManager
import android.net.wifi.aware.WifiAwareSession
import android.os.Handler
import android.os.HandlerThread
import app.blacktree.sima.core.Beacon
import app.blacktree.sima.core.Ingest
import app.blacktree.sima.core.MessageId
import app.blacktree.sima.core.PowerMode
import app.blacktree.sima.core.RelayNode
import app.blacktree.sima.core.SyncSession
import app.blacktree.sima.core.Transport
import app.blacktree.sima.core.TransportHealth
import app.blacktree.sima.core.TransportKind
import app.blacktree.sima.core.TransportState
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Wi-Fi Aware: phone to phone over Wi-Fi, without a router and usually further than Bluetooth.
 * Only some Android phones have it.
 *
 * A whole SIMA message fits in one Aware message, so no connection is ever set up. Aware messages can
 * get lost or arrive twice; [RelayNode] ignores copies, and what gets lost is offered again.
 */
@SuppressLint("MissingPermission")
class AwareTransport(
    private val context: Context,
    private val node: RelayNode,
    private val clock: () -> Long,
    private val onHealth: () -> Unit,
) : Transport {
    override val kind = TransportKind.WIFI_AWARE

    @Volatile
    override var health = TransportHealth()
        private set

    private val manager = context.getSystemService(WifiAwareManager::class.java)
    private val handler = Handler(HandlerThread("sima-aware").apply { start() }.looper)
    private val tag = SecureRandom().nextInt()
    private var running = false
    private var attaching = false
    private var session: WifiAwareSession? = null
    private var publish: PublishDiscoverySession? = null
    private var subscribe: SubscribeDiscoverySession? = null
    private var published: Beacon? = null

    private class Peer(val handle: PeerHandle, var beacon: Beacon, var heardAt: Long) {
        val done = HashSet<MessageId>()
        val tries = HashMap<MessageId, Int>()
    }

    private val peers = HashMap<Int, Peer>()
    private val inFlight = HashMap<Int, Pair<Peer, MessageId>>()
    private var nextMessage = 1

    override fun start(mode: PowerMode) {
        handler.post {
            if (running) return@post
            running = true
            handler.post(ticker)
        }
    }

    override fun stop() {
        handler.post {
            running = false
            handler.removeCallbacks(ticker)
            close()
            set(TransportState.OFF)
        }
    }

    override fun kick() {
        handler.post { if (running) guard { announce(); offerAll() } }
    }

    private val ticker = object : Runnable {
        override fun run() {
            guard(::tick)
            if (running) handler.postDelayed(this, 15_000)
        }
    }

    private fun guard(block: () -> Unit) = try {
        block()
    } catch (e: SecurityException) {
        set(TransportState.NO_PERMISSION)
    } catch (e: RuntimeException) {
        health = health.copy(lastError = e.javaClass.simpleName)
        close()
    }

    private fun tick() {
        val state = when {
            manager == null || !context.packageManager.hasSystemFeature("android.hardware.wifi.aware") -> TransportState.UNSUPPORTED
            !Permissions.wifi(context) -> TransportState.NO_PERMISSION
            !manager.isAvailable -> TransportState.OFF
            else -> TransportState.READY
        }
        if (state != TransportState.READY) {
            close()
            return set(state)
        }
        val now = System.currentTimeMillis()
        peers.values.removeAll { now - it.heardAt > 10 * 60_000 }
        if (session == null && !attaching) {
            attaching = true
            manager!!.attach(attachCallback, handler)
        }
        announce()
        offerAll()
        set(TransportState.READY)
    }

    private val attachCallback = object : AttachCallback() {
        override fun onAttached(s: WifiAwareSession) {
            attaching = false
            if (!running) return s.close()
            session = s
            guard {
                val beacon = beacon()
                published = beacon
                s.publish(
                    PublishConfig.Builder().setServiceName(SERVICE).setServiceSpecificInfo(beacon.encode()).build(),
                    object : Discovery() {
                        override fun onPublishStarted(d: PublishDiscoverySession) { publish = d }
                    }, handler,
                )
                s.subscribe(
                    SubscribeConfig.Builder().setServiceName(SERVICE).build(),
                    object : Discovery() {
                        override fun onSubscribeStarted(d: SubscribeDiscoverySession) { subscribe = d }

                        override fun onServiceDiscovered(peer: PeerHandle, info: ByteArray?, match: List<ByteArray>?) {
                            val b = Beacon.decode(info) ?: return
                            val p = peers[b.tag]
                            if (p == null) peers[b.tag] = Peer(peer, b, System.currentTimeMillis())
                            else { p.beacon = b; p.heardAt = System.currentTimeMillis() }
                            guard(::offerAll)
                        }
                    }, handler,
                )
            }
        }

        override fun onAttachFailed() {
            attaching = false
            health = health.copy(lastError = "attach")
        }

        override fun onAwareSessionTerminated() = close()
    }

    private open inner class Discovery : DiscoverySessionCallback() {
        override fun onMessageReceived(peer: PeerHandle, message: ByteArray) {
            if (message.size < 2) return
            val result = node.ingest(message.copyOfRange(1, message.size), message[0].toInt() and 0xff, "aware", clock())
            if (result is Ingest.New) {
                health = health.copy(received = health.received + 1, lastExchangeAt = System.currentTimeMillis())
                onHealth()
            }
        }

        override fun onMessageSendSucceeded(id: Int) {
            val (peer, message) = inFlight.remove(id) ?: return
            peer.done += message
            health = health.copy(sent = health.sent + 1, lastExchangeAt = System.currentTimeMillis())
            guard(::offerAll)
        }

        override fun onMessageSendFailed(id: Int) {
            // The next round tries again, up to three times for each message and phone.
            inFlight.remove(id)
        }

        override fun onSessionTerminated() {
            publish = null
            subscribe = null
        }
    }

    private fun beacon() = clock().let { Beacon(tag, node.digest(it), node.topPriority(it)) }

    private fun announce() {
        val p = publish ?: return
        val b = beacon()
        if (b == published) return
        published = b
        p.updatePublish(PublishConfig.Builder().setServiceName(SERVICE).setServiceSpecificInfo(b.encode()).build())
    }

    private fun offerAll() {
        val channel: DiscoverySession = subscribe ?: return
        val now = clock()
        val digest = node.digest(now)
        for (peer in peers.values) {
            if (peer.beacon.digest == digest) continue
            for (id in node.inventory(now)) {
                // The queue in the Wi-Fi chip is short.
                if (inFlight.size >= 6) return
                val tries = peer.tries[id] ?: 0
                if (id in peer.done || tries >= 3 || inFlight.containsValue(peer to id)) continue
                val e = node.envelope(id, now) ?: continue
                val number = nextMessage++
                peer.tries[id] = tries + 1
                inFlight[number] = peer to id
                channel.sendMessage(peer.handle, number, byteArrayOf(e.hop.toByte()) + e.raw)
            }
        }
    }

    private fun close() {
        runCatching { session?.close() }
        session = null
        publish = null
        subscribe = null
        published = null
        peers.clear()
        inFlight.clear()
    }

    private fun set(state: TransportState) {
        val next = health.copy(state = state, neighbours = peers.size)
        if (next != health) {
            health = next
            onHealth()
        }
    }

    companion object {
        private const val SERVICE = "app.blacktree.sima.v1"
    }
}

/**
 * Phones on the same Wi-Fi network, including one whose internet is down: a shelter, a school, a
 * hotspot somebody opened. Phones find each other with mDNS and exchange messages over TCP.
 */
class LanTransport(
    private val context: Context,
    private val node: RelayNode,
    private val clock: () -> Long,
    private val onHealth: () -> Unit,
) : Transport {
    override val kind = TransportKind.LOCAL_NETWORK

    @Volatile
    override var health = TransportHealth()
        private set

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val handler = Handler(HandlerThread("sima-lan").apply { start() }.looper)
    private val myName = "sima-" + java.lang.Long.toHexString(SecureRandom().nextLong())
    private val links = ConcurrentHashMap<String, Link>()
    private var multicast: WifiManager.MulticastLock? = null
    private var network: Network? = null
    private var server: ServerSocket? = null
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private val toResolve = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var running = false

    override fun start(mode: PowerMode) {
        handler.post {
            if (running) return@post
            running = true
            update()
            // No INTERNET capability: a Wi-Fi network without internet is the case that matters most.
            val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            runCatching { connectivity.registerNetworkCallback(request, networkCallback, handler) }
        }
    }

    override fun stop() {
        handler.post {
            if (!running) return@post
            running = false
            runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
            leave()
            update()
        }
    }

    override fun kick() = links.values.forEach { it.kick() }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) {
            if (network == n) return
            leave()
            network = n
            join(n)
            update()
        }

        override fun onLost(n: Network) {
            if (network != n) return
            leave()
            update()
        }
    }

    private fun join(n: Network) {
        val socket = runCatching { ServerSocket(0) }.getOrElse {
            health = health.copy(lastError = "server socket")
            return
        }
        server = socket
        Thread({ acceptLoop(socket) }, "sima-lan-accept").start()
        multicast = context.getSystemService(WifiManager::class.java)?.createMulticastLock("sima")?.apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
        val info = NsdServiceInfo().apply {
            serviceName = myName
            serviceType = TYPE
            port = socket.localPort
        }
        registration = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) = Debug.log("lan registered on ${socket.localPort}")
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) { health = health.copy(lastError = "register $e") }
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) {}
        }
        discovery = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(i: NsdServiceInfo) {
                handler.post {
                    // The lower name calls, so two phones open one connection and not two. After a network
                    // change Android may still hold our old name and register us as "sima-… (2)": that is us,
                    // and dialling it would count this phone as its own neighbour.
                    val other = i.serviceName.substringBefore(" (")
                    if (running && other.startsWith("sima-") && other != myName && myName < other) {
                        toResolve += i
                        resolveNext()
                    }
                }
            }

            override fun onServiceLost(i: NsdServiceInfo) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) { health = health.copy(lastError = "discover $e") }
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
        }
        runCatching {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration)
            nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, discovery)
        }
    }

    /** Android resolves one service at a time and fails the rest. */
    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving) return
        val next = toResolve.removeFirstOrNull() ?: return
        resolving = true
        nsd.resolveService(next, object : NsdManager.ResolveListener {
            override fun onResolveFailed(i: NsdServiceInfo, e: Int) = done { }

            override fun onServiceResolved(i: NsdServiceInfo) = done {
                val host = i.host ?: return@done
                val n = network ?: return@done
                if (links.containsKey(i.serviceName) || links.size >= MAX_LINKS) return@done
                Thread({
                    val socket = runCatching {
                        n.socketFactory.createSocket().apply { connect(InetSocketAddress(host, i.port), 6_000) }
                    }.getOrNull()
                    if (socket != null) serve(i.serviceName, socket)
                }, "sima-lan-link").start()
            }

            private fun done(block: () -> Unit) {
                handler.post {
                    resolving = false
                    if (running) block()
                    resolveNext()
                }
            }
        })
    }

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            val socket = runCatching { s.accept() }.getOrNull() ?: return
            if (links.size >= MAX_LINKS) {
                runCatching { socket.close() }
                continue
            }
            Thread({ serve("in-${socket.inetAddress.hostAddress}:${socket.port}", socket) }, "sima-lan-link").start()
        }
    }

    private inner class Link(private val socket: Socket) {
        private val events = LinkedBlockingQueue<ByteArray>()

        fun kick() { events.offer(KICK) }
        fun close() { runCatching { socket.close() }; events.offer(END) }

        /** One thread reads the socket; this one owns the session and writes. */
        fun run() {
            val out = socket.getOutputStream()
            val session = SyncSession(node, "lan:${socket.inetAddress.hostAddress}", clock) { out.write(it) }
            Thread({
                runCatching {
                    val buffer = ByteArray(2048)
                    while (true) {
                        val n = socket.getInputStream().read(buffer)
                        if (n < 0) break
                        events.put(buffer.copyOf(n))
                    }
                }
                events.offer(END)
            }, "sima-lan-read").start()
            session.start()
            var sent = 0
            var got = 0
            while (!session.failed) {
                val e = events.poll(20, TimeUnit.SECONDS)
                if (e === END) break
                if (e === KICK || e == null) session.pushNew() else session.onBytes(e)
                if (session.delivered != sent || session.received != got) {
                    health = health.copy(
                        sent = health.sent + session.delivered - sent, received = health.received + session.received - got,
                        lastExchangeAt = System.currentTimeMillis(),
                    )
                    sent = session.delivered
                    got = session.received
                    Debug.log("lan exchange sent=$sent got=$got")
                    onHealth()
                }
            }
        }
    }

    private fun serve(name: String, socket: Socket) {
        val link = Link(socket)
        if (links.putIfAbsent(name, link) != null) return link.close()
        update()
        runCatching {
            socket.tcpNoDelay = true
            socket.keepAlive = true
            link.run()
        }
        link.close()
        links.remove(name)
        update()
    }

    private fun leave() {
        links.values.forEach { it.close() }
        runCatching { server?.close() }
        server = null
        registration?.let { runCatching { nsd.unregisterService(it) } }
        registration = null
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discovery = null
        runCatching { multicast?.release() }
        multicast = null
        toResolve.clear()
        network = null
    }

    private fun update() {
        val state = if (running && network != null) TransportState.READY else TransportState.OFF
        val next = health.copy(state = state, neighbours = links.size)
        if (next != health) {
            health = next
            onHealth()
        }
    }

    companion object {
        private const val TYPE = "_sima._tcp."
        private const val MAX_LINKS = 12
        private val KICK = ByteArray(0)
        private val END = ByteArray(0)
    }
}
