package app.blacktree.sima

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.blacktree.sima.core.Message
import app.blacktree.sima.core.MessageId
import app.blacktree.sima.core.ResponseStatus

/**
 * Keeps the radios alive while the app is closed. Android requires a visible notification for this;
 * when the person refused notifications, the service still runs and shows nothing in the drawer.
 */
class MeshService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        engine.service = this
        updateForeground()
        engine.startNetwork()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        updateForeground()
        return START_STICKY
    }

    fun updateForeground() {
        val state = engine.state.value
        val notification = Notifier.ongoing(this, state.prefs)
        val wantsLocation = state.prefs.sos != null && Permissions.location(this)
        val connected = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        val location = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, ID, notification, if (wantsLocation) connected or location else connected)
        } catch (e: Exception) {
            // The location type may only be added while the app is on screen. The mesh matters more.
            try {
                ServiceCompat.startForeground(this, ID, notification, connected)
            } catch (e: Exception) {
                Debug.log("foreground refused: ${e.javaClass.simpleName}")
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        engine.service = null
        engine.stopNetwork()
        super.onDestroy()
    }

    companion object {
        private const val ID = 1

        fun start(context: Context) {
            // Android 12+ needs one Bluetooth permission before this type of service may start.
            if (Build.VERSION.SDK_INT >= 31 && !Permissions.bluetooth(context)) return
            val intent = Intent(context, MeshService::class.java)
            // startForegroundService() kills the app when a slow phone takes more than a few seconds
            // to get to onCreate. While SIMA is on screen a plain start does the same without that
            // deadline; Android refuses it in the background, and only then is the other one needed.
            try {
                context.startService(intent)
            } catch (e: IllegalStateException) {
                try {
                    context.startForegroundService(intent)
                } catch (e: Exception) {
                    Debug.log("service start refused: ${e.javaClass.simpleName}")
                }
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MeshService::class.java))
        }
    }
}

/** After a restart or an update of the app, creating the process is enough: [Engine] starts the mesh. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        android.os.Handler(context.mainLooper).postDelayed({ pending.finish() }, 5_000)
    }
}

/** Two taps within three seconds send the discreet signal, also from the lock screen. */
class SosTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            label = tr("Λειτουργία", "Mode")
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTap > 3_000) {
            lastTap = now
            return
        }
        lastTap = 0
        val sent = engine.sendDiscreet()
        qsTile?.apply {
            state = if (sent) Tile.STATE_ACTIVE else Tile.STATE_UNAVAILABLE
            updateTile()
        }
    }

    companion object {
        private var lastTap = 0L

        fun enable(context: Context, on: Boolean) = context.packageManager.setComponentEnabledSetting(
            ComponentName(context, SosTile::class.java),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )

        fun enabled(context: Context) = context.packageManager.getComponentEnabledSetting(
            ComponentName(context, SosTile::class.java),
        ) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }
}

/**
 * Swaps the launcher entry. The phone's settings, its app list and the notification header keep
 * saying SIMA, and the setup screen tells the person so.
 */
object Disguise {
    fun apply(context: Context, on: Boolean) {
        fun set(name: String, enabled: Boolean) = context.packageManager.setComponentEnabledSetting(
            ComponentName(context.packageName, "app.blacktree.sima.$name"),
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        // The new entry first, so that the app always has one.
        if (on) { set("LaunchCalculator", true); set("LaunchSima", false) }
        else { set("LaunchSima", true); set("LaunchCalculator", false) }
    }
}

class Notifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var lastSound = 0L

    init {
        createChannels(context)
    }

    fun incident(m: Message, distance: Double?, prefs: Prefs, quiet: Boolean) {
        val title = (if (m.drill) tr("ΑΣΚΗΣΗ · ", "EXERCISE · ") else "") +
            tr("Κάποιος ζητά βοήθεια", "Somebody needs help")
        show(m.id, title, distance?.let { tr("Περίπου ", "About ") + distanceText(it) } ?: tr("Άγνωστη απόσταση", "Unknown distance"), ALERTS, prefs, quiet)
    }

    fun hazard(m: Message, distance: Double?, prefs: Prefs, quiet: Boolean) {
        val title = (if (m.drill) tr("ΑΣΚΗΣΗ · ", "EXERCISE · ") else "") +
            tr("Αναφορά κινδύνου, ανεπιβεβαίωτη", "Danger reported, unverified")
        val where = distance?.let { " · " + distanceText(it) } ?: ""
        show(m.id, title, (m.category?.label() ?: tr("Άλλο", "Other")) + where, INFO, prefs, quiet)
    }

    fun answer(m: Message, prefs: Prefs, quiet: Boolean) {
        val text = if (m.responseStatus == ResponseStatus.ON_THE_WAY) {
            tr("Κάποιος λέει ότι έρχεται", "Somebody says they are coming")
        } else tr("Κάποιος προσφέρεται να βοηθήσει", "Somebody offers to help")
        show(m.ref, text, tr("Άνοιξε τη SIMA για λεπτομέρειες", "Open SIMA for details"), ALERTS, prefs, quiet)
    }

    fun dismiss(id: MessageId) = manager.cancel(TAG, id.value.hashCode())

    private fun show(id: MessageId, title: String, text: String, channel: String, prefs: Prefs, quiet: Boolean) {
        if (!Permissions.notifications(context)) return
        val now = SystemClock.elapsedRealtime()
        // Several signals at once ring one time.
        val silent = quiet || !prefs.alertSound || now - lastSound < 20_000
        if (!silent) lastSound = now
        val open = PendingIntent.getActivity(
            context, id.value.hashCode(),
            Intent(context, MainActivity::class.java).setAction("open:$id").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val neutral = tr("Νέα ενημέρωση", "New update")
        val b = NotificationCompat.Builder(context, if (silent) QUIET else channel)
            .setSmallIcon(R.drawable.ic_dot)
            .setContentTitle(if (quiet) neutral else title)
            .setContentIntent(open).setAutoCancel(true).setSilent(silent)
            .setVisibility(if (quiet) NotificationCompat.VISIBILITY_SECRET else NotificationCompat.VISIBILITY_PRIVATE)
        if (!quiet) {
            b.setContentText(text).setColor(0xFFC62828.toInt())
            // What a locked screen shows.
            b.setPublicVersion(
                NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_dot)
                    .setContentTitle(tr("Σήμα από κοντινή συσκευή", "Signal from a nearby device")).build(),
            )
        }
        runCatching { manager.notify(TAG, id.value.hashCode(), b.build()) }
    }

    companion object {
        private const val TAG = "incident"
        private const val ALERTS = "alerts"
        private const val INFO = "info"
        private const val QUIET = "quiet"
        private const val ONGOING = "ongoing"

        fun createChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val alerts = NotificationChannel(ALERTS, tr("Σήματα βοήθειας", "Calls for help"), NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 800)
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build(),
                )
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            manager.createNotificationChannels(
                listOf(
                    alerts,
                    NotificationChannel(INFO, tr("Αναφορές κινδύνου", "Danger reports"), NotificationManager.IMPORTANCE_DEFAULT),
                    NotificationChannel(QUIET, tr("Αθόρυβες ενημερώσεις", "Silent updates"), NotificationManager.IMPORTANCE_LOW),
                    NotificationChannel(ONGOING, tr("Λειτουργία παρασκηνίου", "Background operation"), NotificationManager.IMPORTANCE_MIN)
                        .apply { setShowBadge(false) },
                ),
            )
        }

        fun ongoing(context: Context, prefs: Prefs): Notification {
            createChannels(context)
            val quiet = prefs.discreet.enabled || prefs.sos?.discreet == true
            val text = when {
                quiet -> tr("Ενεργό", "Active")
                prefs.sos != null -> tr("Το σήμα σου εκπέμπεται", "Your signal is being sent")
                else -> tr("Ακούει για σήματα κοντά σου", "Listening for signals near you")
            }
            return NotificationCompat.Builder(context, ONGOING)
                .setSmallIcon(R.drawable.ic_dot).setContentTitle(text).setOngoing(true).setSilent(true)
                .setVisibility(if (quiet) NotificationCompat.VISIBILITY_SECRET else NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(
                    PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
                )
                .build()
        }
    }
}
