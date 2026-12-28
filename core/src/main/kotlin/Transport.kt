package app.blacktree.sima.core

enum class TransportKind { BLUETOOTH, WIFI_AWARE, LOCAL_NETWORK }

enum class TransportState {
    /** The hardware or the system version does not offer it. */
    UNSUPPORTED,

    /** Supported, but switched off by the person or the system. */
    OFF,
    NO_PERMISSION,
    READY,

    /** It should work and does not. */
    FAILING,
}

data class TransportHealth(
    val state: TransportState = TransportState.OFF,
    val neighbours: Int = 0,
    /** Milliseconds since 1970 of the last completed exchange, 0 for never. */
    val lastExchangeAt: Long = 0,
    val sent: Long = 0,
    val received: Long = 0,
    val lastError: String? = null,
)

enum class PowerMode { NORMAL, SAVER, EMERGENCY }

/** A way for messages to enter and leave the phone. The bytes come from and go to [RelayNode]. */
interface Transport {
    val kind: TransportKind
    val health: TransportHealth

    /** Starts, or changes the power mode of a transport that already runs. */
    fun start(mode: PowerMode)
    fun stop()

    /** The set of messages changed: offer the new ones. */
    fun kick()
}

/** Battery and urgency decide how hard the radios work. */
fun choosePowerMode(
    ownActiveSos: Boolean, urgentNearby: Boolean, batteryPercent: Int, charging: Boolean,
): PowerMode = when {
    ownActiveSos -> PowerMode.EMERGENCY
    batteryPercent <= 15 && !charging -> PowerMode.SAVER
    urgentNearby -> PowerMode.EMERGENCY
    else -> PowerMode.NORMAL
}
