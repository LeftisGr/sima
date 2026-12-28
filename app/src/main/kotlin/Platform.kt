package app.blacktree.sima

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.telephony.SmsManager
import android.util.AtomicFile
import android.util.Log
import androidx.core.content.ContextCompat
import app.blacktree.sima.core.Position
import java.io.File
import java.security.KeyStore
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.abs

/** Log lines exist in debug builds only, and never contain a category, a position or a number. */
object Debug {
    fun log(message: String) {
        if (BuildConfig.DEBUG) Log.i("SIMA", message)
    }
}

object Permissions {
    fun has(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    val forBluetooth = if (Build.VERSION.SDK_INT >= 31) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
    } else listOf(Manifest.permission.ACCESS_FINE_LOCATION)

    val forLocation = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    val forNotifications = if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
    val forWifi = if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.NEARBY_WIFI_DEVICES) else emptyList()

    fun bluetooth(c: Context) = forBluetooth.all { has(c, it) }
    fun location(c: Context) = forLocation.any { has(c, it) }
    /** "Approximate" only gives a spot within a couple of kilometres: no use to somebody coming to find you. */
    fun precise(c: Context) = has(c, Manifest.permission.ACCESS_FINE_LOCATION)
    fun notifications(c: Context) = forNotifications.all { has(c, it) }
    fun sms(c: Context) = has(c, Manifest.permission.SEND_SMS)
    fun wifi(c: Context) = if (Build.VERSION.SDK_INT >= 33) {
        forWifi.all { has(c, it) }
    } else has(c, Manifest.permission.ACCESS_FINE_LOCATION)
}

/**
 * Files encrypted with a key that never leaves the phone's Keystore. Everything SIMA remembers goes
 * through here: messages, the keys of our own incidents, trusted contacts, the discreet settings.
 */
class Vault(private val folder: File) {
    init {
        folder.mkdirs()
    }

    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build(),
            )
            generateKey()
        }
    }

    @Synchronized
    fun write(name: String, data: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key); updateAAD(name.toByteArray()) }
        val sealed = cipher.iv + cipher.doFinal(data)
        val file = AtomicFile(File(folder, name))
        val out = file.startWrite()
        try {
            out.write(sealed)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    /** Null when there is nothing, or when it cannot be opened any more. */
    @Synchronized
    fun read(name: String): ByteArray? = runCatching {
        val sealed = AtomicFile(File(folder, name)).readFully()
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12))
        cipher.updateAAD(name.toByteArray())
        cipher.doFinal(sealed, 12, sealed.size - 12)
    }.getOrNull()

    @Synchronized
    fun wipe() {
        folder.listFiles()?.forEach { it.delete() }
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
    }

    private companion object {
        const val ALIAS = "sima-vault"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}

/**
 * The phone's own location receiver. No Google services, no internet. The receiver runs only while
 * somebody asked for a position.
 */
@SuppressLint("MissingPermission")
class Locator(private val context: Context, private val onChange: () -> Unit) {
    private val manager = context.getSystemService(LocationManager::class.java)

    @Volatile
    var last: Position? = null
        private set

    /** Seconds to add to the phone's clock, learned from satellites. Zero when they agree. */
    @Volatile
    var clockOffset = 0L
        private set

    @Volatile
    var searching = false
        private set

    private var stopAt = 0L
    private val main = android.os.Handler(Looper.getMainLooper())

    val permitted get() = Permissions.location(context)
    val enabled get() = manager != null && runCatching { manager.isLocationEnabledCompat() }.getOrDefault(false)

    private fun LocationManager.isLocationEnabledCompat() = if (Build.VERSION.SDK_INT >= 28) isLocationEnabled else {
        isProviderEnabled(LocationManager.GPS_PROVIDER) || isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            accept(l)
            if (l.hasAccuracy() && l.accuracy <= 25 && System.currentTimeMillis() > earliestStop) stop()
        }

        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}

        @Deprecated("Required below Android 10")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {
        }
    }

    private var earliestStop = 0L

    private fun accept(l: Location) {
        val now = System.currentTimeMillis()
        if (l.provider == LocationManager.GPS_PROVIDER && l.time > 0) {
            val age = (android.os.SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
            val offset = (l.time + age - now) / 1000
            clockOffset = if (abs(offset) > 90) offset else 0
        }
        val time = l.time / 1000
        val accuracy = if (l.hasAccuracy()) l.accuracy.toInt() else 500
        val old = last
        // A rough new fix does not replace a precise recent one.
        if (old != null && time - old.time < 60 && accuracy > old.accuracyM * 2) return
        last = Position(l.latitude, l.longitude, accuracy, time)
        onChange()
    }

    /** Turns the receiver on for up to [seconds]; it stops earlier when the position is good. */
    fun request(seconds: Int, atLeastSeconds: Int = 0) {
        main.post {
            if (!permitted || manager == null) return@post
            // Each provider on its own: with "approximate" location only, asking GPS throws, and
            // that must not stop the network and fused providers from answering.
            manager.allProviders.mapNotNull { p -> runCatching { manager.getLastKnownLocation(p) }.getOrNull() }
                .maxByOrNull { it.time }?.let { if (last == null || it.time / 1000 > last!!.time) accept(it) }
            earliestStop = System.currentTimeMillis() + atLeastSeconds * 1000L
            stopAt = System.currentTimeMillis() + seconds * 1000L
            if (!searching) {
                val fused = if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER else "fused"
                val wanted = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, fused)
                    .filter { it in manager.allProviders && runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
                searching = wanted.count { p ->
                    runCatching { manager.requestLocationUpdates(p, 2_000L, 0f, listener, Looper.getMainLooper()) }.isSuccess
                } > 0
            }
            main.removeCallbacks(stopper)
            main.postDelayed(stopper, seconds * 1000L)
            onChange()
        }
    }

    private val stopper = Runnable { stop() }

    fun stop() {
        main.post {
            if (!searching) return@post
            searching = false
            manager?.removeUpdates(listener)
            onChange()
        }
    }
}

enum class SmsState { SENDING, SENT, DELIVERED, FAILED }

/**
 * Text messages over the phone network. Works without internet and without any SIMA server.
 *
 * SENT means the network took the message. DELIVERED means the other phone reported receiving it,
 * which many networks never report. Neither means that somebody read it.
 */
class SmsChannel(private val context: Context, private val onState: (batch: Int, number: String, SmsState) -> Unit) {
    private val codes = AtomicInteger((System.currentTimeMillis() and 0xfffffff).toInt())

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val number = i.getStringExtra("number") ?: return
            val batch = i.getIntExtra("batch", 0)
            when (i.action) {
                ACTION_SENT -> onState(batch, number, if (resultCode == Activity.RESULT_OK) SmsState.SENT else SmsState.FAILED)
                ACTION_DELIVERED -> onState(batch, number, SmsState.DELIVERED)
            }
        }
    }

    init {
        val filter = IntentFilter(ACTION_SENT).apply { addAction(ACTION_DELIVERED) }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    val possible get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    /** Sends without showing anything. Needs the SEND_SMS permission. */
    fun send(batch: Int, numbers: List<String>, text: String) {
        val manager = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else {
            @Suppress("DEPRECATION") SmsManager.getDefault()
        }
        for (number in numbers) {
            onState(batch, number, SmsState.SENDING)
            try {
                val parts = manager.divideMessage(text)
                // Only the last part reports back, so one contact gives one answer.
                fun callbacks(action: String) = ArrayList<PendingIntent?>(parts.size).apply {
                    repeat(parts.size - 1) { add(null) }
                    add(
                        PendingIntent.getBroadcast(
                            context, codes.incrementAndGet(),
                            Intent(action).setPackage(context.packageName).putExtra("number", number).putExtra("batch", batch),
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
                        ),
                    )
                }
                manager.sendMultipartTextMessage(number, null, parts, callbacks(ACTION_SENT), callbacks(ACTION_DELIVERED))
            } catch (e: Exception) {
                onState(batch, number, SmsState.FAILED)
            }
        }
    }

    companion object {
        private const val ACTION_SENT = "app.blacktree.sima.SMS_SENT"
        private const val ACTION_DELIVERED = "app.blacktree.sima.SMS_DELIVERED"

        /** Opens the phone's own SMS app with the text ready. The person presses send. */
        fun composer(numbers: List<String>, text: String) =
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + numbers.joinToString(";"))).putExtra("sms_body", text)

        /** Opens the dialler with 112 filled in. The person presses call. */
        fun dial112() = Intent(Intent.ACTION_DIAL, Uri.parse("tel:112"))

        fun mapLink(p: Position) = String.format(Locale.US, "https://osm.org/?mlat=%.5f&mlon=%.5f", p.lat, p.lon)
    }
}

data class Battery(val percent: Int, val charging: Boolean)

fun battery(context: Context): Battery {
    val m = context.getSystemService(BatteryManager::class.java)
    val percent = m?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: 100
    return Battery(percent, m?.isCharging == true)
}
