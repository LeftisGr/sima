package app.blacktree.sima

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.blacktree.sima.core.TransportState


/** The three steps, in pictures and a line each. Shown at first start and in "How it works". */
@Composable
fun HowSteps() = Panel {
    Step(null, Signal.sos, tr("Ζητάς βοήθεια", "You ask for help"),
        tr("Πατάς SOS. Το κινητό σου το στέλνει με Bluetooth στα κινητά γύρω σου που έχουν SIMA.",
            "You press SOS. Your phone sends it over Bluetooth to the phones around you that have SIMA."))
    Step(R.drawable.ic_share, MaterialTheme.colorScheme.primary, tr("Περνά από κινητό σε κινητό", "It hops from phone to phone"),
        tr("Κάθε κινητό που το λαμβάνει το δίνει στο επόμενο. Έτσι φτάνει πιο μακριά, χωρίς ίντερνετ.",
            "Every phone that gets it passes it on. That is how it travels further, without internet."))
    Step(R.drawable.ic_place, Signal.safe, tr("Σε βρίσκουν", "They find you"),
        tr("Όσοι είναι κοντά βλέπουν στον χάρτη πού είσαι και πόσο μακριά, και μπορούν να έρθουν.",
            "People nearby see on the map where you are and how far, and can come."))
}

@Composable
private fun Step(icon: Int?, colour: Color, title: String, text: String) {
    Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(colour), contentAlignment = Alignment.Center) {
            if (icon == null) Text("SOS", color = Color.White, fontWeight = FontWeight.Black, fontSize = 14.sp)
            else Icon(painterResource(icon), null, Modifier.size(24.dp), tint = Color.White)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** What SIMA needs, answered plainly, with the state of this phone right now. */
@Composable
fun HowScreen(state: UiState, go: (Screen) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val ask = rememberAsk()
    Page(tr("Πώς δουλεύει", "How it works"), back) {
        HowSteps()
        Title(tr("Τι χρειάζεται", "What it needs"))
        val problem = bluetoothProblem(state)
        Need(
            R.drawable.ic_bluetooth, "Bluetooth", tr("Απαραίτητο", "Required"), true,
            tr("Με αυτό μιλάνε τα κινητά μεταξύ τους. Χωρίς Bluetooth η SIMA δεν στέλνει ούτε ακούει σήματα.",
                "Phones talk to each other with it. Without Bluetooth SIMA neither sends nor hears signals."),
            problem == null, problem?.let { it.action() to it.fix(context, ask, go) },
        )
        Need(
            R.drawable.ic_place, tr("Θέση (GPS)", "Location (GPS)"), tr("Χρήσιμη", "Useful"), true,
            tr("Για να δουν οι άλλοι πού είσαι. Το GPS δουλεύει και χωρίς ίντερνετ, αλλά μέσα σε κτίρια αργεί.",
                "So others can see where you are. GPS works without internet too, but is slow indoors."),
            state.locationPermitted && state.locationEnabled && Permissions.precise(context),
            when {
                !state.locationPermitted -> tr("Δώσε άδεια", "Allow it") to { ask(Permissions.forLocation) }
                !Permissions.precise(context) -> tr("Δώσε ακριβή θέση (τώρα είναι «κατά προσέγγιση»)", "Allow precise location (now \"approximate\")") to { ask(Permissions.forLocation) }
                !state.locationEnabled -> tr("Άνοιξε τη θέση", "Turn location on") to { context.open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                else -> null
            },
            if (state.locationPermitted && state.locationEnabled && !Permissions.precise(context)) tr("Περίπου", "Approximate") else tr("Κλειστό", "Off"),
        )
        if (Permissions.forNotifications.isNotEmpty()) Need(
            R.drawable.ic_signal, tr("Ειδοποιήσεις", "Notifications"), tr("Χρήσιμες", "Useful"), true,
            tr("Για να χτυπήσει το κινητό όταν κάποιος κοντά ζητά βοήθεια, και με κλειστή οθόνη.",
                "So the phone rings when somebody nearby asks for help, even with the screen off."),
            Permissions.notifications(context),
            if (Permissions.notifications(context)) null else tr("Δώσε άδεια", "Allow them") to { ask(Permissions.forNotifications) },
        )
        val free = unrestricted(context)
        Need(
            R.drawable.ic_shield, tr("Να μένει ανοιχτή", "Staying on"), tr("Χρήσιμο", "Useful"), true,
            tr("Η SIMA αναμεταδίδει σήματα και όταν δεν την κοιτάς. Μερικά κινητά την κλείνουν για να κερδίσουν μπαταρία. ",
                "SIMA passes signals on while you are not looking at it. Some phones close it to save battery. ") + brandTip(),
            free,
            if (free) null else tr("Άνοιξε τις ρυθμίσεις της SIMA", "Open SIMA's settings") to {
                context.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + context.packageName)))
            },
            tr("Περιορισμένη", "Restricted"),
        )
        Need(
            R.drawable.ic_globe, tr("Ίντερνετ", "Internet"), tr("Δεν χρειάζεται", "Not needed"), false,
            tr("Η SIMA δεν περνά από κανέναν διακομιστή. Αν δύο κινητά είναι στο ίδιο Wi-Fi, ανταλλάσσουν σήματα και από εκεί.",
                "SIMA goes through no server. If two phones are on the same Wi-Fi, they also swap signals that way."),
            null, null,
        )
        Need(
            R.drawable.ic_bars, tr("Σήμα κινητής", "Mobile signal"), tr("Δεν χρειάζεται", "Not needed"), false,
            tr("Αν όμως έχεις, κάλεσε πρώτα το 112. Η SIMA στέλνει και SMS στους δικούς σου, αν τους προσθέσεις.",
                "If you do have it, call 112 first. SIMA can also text your people, if you add them."),
            null, null,
        )
        Title(tr("Καλό να ξέρεις", "Good to know"))
        Panel {
            for (line in listOf(
                tr("Δουλεύει με κινητά που έχουν κι αυτά SIMA. Όσο περισσότεροι γύρω σου την έχουν, τόσο πιο μακριά φτάνει.",
                    "It works with phones that have SIMA too. The more people around you have it, the further it reaches."),
                tr("Το Bluetooth φτάνει συνήθως μερικές δεκάδες μέτρα, λιγότερο μέσα από τοίχους.",
                    "Bluetooth usually reaches a few tens of metres, less through walls."),
                tr("Η SIMA ακούει και με κλειστή οθόνη. Δεν ειδοποιεί το 112.",
                    "SIMA listens with the screen off too. It does not alert 112."),
            )) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("•", style = MaterialTheme.typography.bodyLarge)
                Body(line)
            }
        }
        Text(
            tr("Τεχνικές λεπτομέρειες", "Technical details"),
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { go(Screen.Status) }.padding(14.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/**
 * One requirement. [ok] null means it has no state to show (internet, mobile signal), or that it is
 * still starting.
 */
@Composable
private fun Need(icon: Int, name: String, verdict: String, needed: Boolean, text: String, ok: Boolean?, fix: Pair<String, () -> Unit>?, off: String = tr("Κλειστό", "Off")) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(painterResource(icon), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer) }
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            Text(
                verdict, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                color = if (needed) MaterialTheme.colorScheme.onSurface else Signal.safe,
            )
        }
        if (ok != null) Badge(ok, off)
    }
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (fix != null) if (fix.first.isNotEmpty()) BigButton(fix.first, fix.second)
}

@Composable
private fun Badge(ok: Boolean, off: String) = Row(
    Modifier.clip(RoundedCornerShape(20.dp)).background((if (ok) Signal.safe else Signal.assist).copy(alpha = 0.14f))
        .padding(horizontal = 10.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    Icon(painterResource(if (ok) R.drawable.ic_check else R.drawable.ic_close), null, Modifier.size(16.dp), tint = if (ok) Signal.safe else Signal.assist)
    Text(if (ok) tr("Εντάξει", "OK") else off, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
        color = if (ok) Signal.safe else Signal.assist)
}

/** True when the phone does not put SIMA to sleep to save battery. */
fun unrestricted(context: android.content.Context): Boolean =
    context.getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

/** Where the switch is on the brands that close background apps the hardest. */
private fun brandTip(): String = when (android.os.Build.MANUFACTURER.lowercase()) {
    "xiaomi", "redmi", "poco" -> tr("Στο Xiaomi: Μπαταρία → «Χωρίς περιορισμούς», και άνοιξε την «Αυτόματη εκκίνηση».",
        "On Xiaomi: Battery → “No restrictions”, and turn on “Autostart”.")
    "samsung" -> tr("Στο Samsung: Μπαταρία → «Χωρίς περιορισμούς».", "On Samsung: Battery → “Unrestricted”.")
    "huawei", "honor" -> tr("Στο Huawei: Μπαταρία → Εκκίνηση εφαρμογών → SIMA → χειροκίνητη διαχείριση, όλα ανοιχτά.",
        "On Huawei: Battery → App launch → SIMA → manage manually, all on.")
    "oneplus", "oppo", "realme", "vivo" -> tr("Μπαταρία → «Να επιτρέπεται δραστηριότητα στο παρασκήνιο».",
        "Battery → “Allow background activity”.")
    else -> tr("Στις ρυθμίσεις της: Μπαταρία → «Χωρίς περιορισμούς».", "In its settings: Battery → “Unrestricted”.")
}

/** What stops SIMA from sending and hearing, with the one thing that fixes it. Null when nothing does. */
enum class BluetoothProblem(val title: () -> String, val action: () -> String) {
    NO_BLUETOOTH({ tr("Αυτό το κινητό δεν έχει Bluetooth LE", "This phone has no Bluetooth LE") }, { "" }),
    NO_PERMISSION({ tr("Η SIMA δεν έχει άδεια για Bluetooth", "SIMA has no Bluetooth permission") }, { tr("Δώσε άδεια", "Allow it") }),
    OFF({ tr("Το Bluetooth είναι κλειστό", "Bluetooth is off") }, { tr("Άνοιξε το Bluetooth", "Turn Bluetooth on") }),
    NETWORK_OFF({ tr("Το δίκτυο της SIMA είναι κλειστό", "SIMA's network is off") }, { tr("Άνοιξέ το", "Turn it on") });

    fun fix(context: android.content.Context, ask: (List<String>) -> Unit, go: (Screen) -> Unit): () -> Unit = when (this) {
        NO_BLUETOOTH -> ({})
        NO_PERMISSION -> ({ ask(Permissions.forBluetooth) })
        OFF -> ({ context.open(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) })
        NETWORK_OFF -> ({ go(Screen.Settings) })
    }
}

@Composable
fun bluetoothProblem(state: UiState): BluetoothProblem? {
    val context = LocalContext.current
    val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
    return when {
        adapter == null || state.bluetooth == TransportState.UNSUPPORTED -> BluetoothProblem.NO_BLUETOOTH
        !Permissions.bluetooth(context) -> BluetoothProblem.NO_PERMISSION
        !runCatching { adapter.isEnabled }.getOrDefault(false) || state.bluetooth == TransportState.OFF && state.meshRunning -> BluetoothProblem.OFF
        !state.prefs.meshOn -> BluetoothProblem.NETWORK_OFF
        else -> null
    }
}
