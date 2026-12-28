package app.blacktree.sima

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.blacktree.sima.core.Category
import app.blacktree.sima.core.LocationSharing
import app.blacktree.sima.core.TransportKind
import app.blacktree.sima.core.TransportState

/** Asks Android for permissions; after a refusal that Android will not ask about again, opens its settings. */
@Composable
fun rememberAsk(then: () -> Unit = {}): (List<String>) -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val refused = result.filterValues { !it }.keys
        val activity = context as? Activity
        if (refused.isNotEmpty() && result.values.none { it } && activity != null &&
            refused.none { activity.shouldShowRequestPermissionRationale(it) }
        ) context.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)))
        context.engine.run {
            if (state.value.prefs.meshOn) MeshService.start(context)
            refresh()
        }
        then()
    }
    return { launcher.launch(it.toTypedArray()) }
}

@Composable
fun SettingsScreen(state: UiState, go: (Screen) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val engine = context.engine
    var askDrill by remember { mutableStateOf(false) }
    var askErase by remember { mutableStateOf(false) }
    Page(tr("Ρυθμίσεις", "Settings"), back) {
        Panel {
            Toggle(
                tr("Λειτουργία άσκησης", "Exercise mode"),
                tr("Κάθε σήμα γράφει ότι είναι δοκιμή", "Every signal says it is a test"), state.prefs.drill,
            ) { on -> if (on) engine.change { it.copy(drill = true) } else askDrill = true }
            Toggle(
                tr("Εθελοντής", "Volunteer"),
                tr("Ειδοποιείσαι και για μη επείγουσες ανάγκες και μπορείς να απαντάς", "You also hear about less urgent needs, and you can answer"),
                state.prefs.volunteer,
            ) { on -> engine.change { it.copy(volunteer = on) } }
            Toggle(
                tr("Συμμετοχή στο δίκτυο", "Take part in the network"),
                tr("Το κινητό σου λαμβάνει και μεταφέρει σήματα στο παρασκήνιο", "Your phone receives and passes on signals in the background"),
                state.prefs.meshOn,
            ) { on ->
                engine.change { it.copy(meshOn = on) }
                if (on) MeshService.start(context) else MeshService.stop(context)
            }
            Toggle(tr("Ήχος στα σήματα βοήθειας", "Sound for calls for help"), null, state.prefs.alertSound) { on ->
                engine.change { it.copy(alertSound = on) }
            }
        }
        LinkRow(tr("Οι άνθρωποί μου", "My trusted people"), state.prefs.contacts.joinToString { it.name }.ifEmpty { tr("Κανένας ακόμα", "Nobody yet") }) { go(Screen.Contacts) }
        LinkRow(tr("Χάρτες χωρίς ίντερνετ", "Offline maps"), null) { go(Screen.Regions) }
        LinkRow(tr("Διακριτική λειτουργία", "Discreet mode"), if (state.prefs.discreet.enabled) tr("Ενεργή", "On") else tr("Ανενεργή", "Off")) { go(Screen.Discreet) }
        LinkRow(tr("Κατάσταση συστήματος", "System status"), tr("Bluetooth, Wi-Fi, GPS, άδειες", "Bluetooth, Wi-Fi, GPS, permissions")) { go(Screen.Status) }
        Title(tr("Θέση στο κανονικό SOS", "Location in an ordinary SOS"))
        Panel { SharingChoices(state.prefs.sharing) { v -> engine.change { it.copy(sharing = v) } } }
        Title(tr("Γλώσσα", "Language"))
        Panel {
            Choice(tr("Όπως το κινητό", "Same as the phone"), null, Lang.choice == "") { Lang.set(context, "") }
            Choice("Ελληνικά", null, Lang.choice == "el") { Lang.set(context, "el") }
            Choice("English", null, Lang.choice == "en") { Lang.set(context, "en") }
        }
        Title(tr("Τι κρατά το κινητό σου", "What your phone keeps"))
        Panel {
            Toggle(
                tr("Ιστορικό των δικών μου σημάτων", "History of my own signals"),
                tr("Μόνο εδώ, κρυπτογραφημένο. Τα σήματα των άλλων σβήνουν όταν λήξουν.", "Only here, encrypted. Other people's signals disappear when they expire."),
                state.prefs.keepHistory,
            ) { on -> engine.change { it.copy(keepHistory = on) } }
            if (state.prefs.history.isNotEmpty()) SoftButton(tr("Δες το ιστορικό", "See the history"), { go(Screen.History) })
        }
        LinkRow(tr("Σχετικά με τη SIMA", "About SIMA"), tr("Έκδοση ", "Version ") + BuildConfig.VERSION_NAME) { go(Screen.About) }
        SoftButton(tr("Σβήσε τα πάντα από αυτό το κινητό", "Erase everything on this phone"), { askErase = true })
    }
    if (askDrill) Confirm(
        tr("Να κλείσει η άσκηση;", "Turn exercise mode off?"),
        tr("Τα σήματά σου θα φαίνονται πραγματικά σε όποιον τα λάβει. Αυτή είναι δοκιμαστική έκδοση: σε πραγματική ανάγκη κάλεσε πρώτα το 112.",
            "Your signals will look real to whoever receives them. This is a test release: in a real emergency call 112 first."),
        tr("Κλείσε την άσκηση", "Turn it off"), { engine.change { it.copy(drill = false) } },
    ) { askDrill = false }
    if (askErase) Confirm(
        tr("Να σβηστούν όλα;", "Erase everything?"),
        tr("Επαφές, ρυθμίσεις, ιστορικό, μηνύματα και χάρτες φεύγουν οριστικά από αυτό το κινητό. Ένα ενεργό σήμα σου συνεχίζει να υπάρχει σε όσα κινητά το έλαβαν, και δεν θα μπορείς να το ακυρώσεις.",
            "Contacts, settings, history, messages and maps leave this phone for good. An active signal lives on in the phones that received it, and you will not be able to cancel it."),
        tr("Σβήσε τα", "Erase"), { engine.eraseEverything { android.os.Process.killProcess(android.os.Process.myPid()) } },
    ) { askErase = false }
}

@Composable
fun Confirm(title: String, text: String, action: String, act: () -> Unit, close: () -> Unit) = AlertDialog(
    onDismissRequest = close, title = { Text(title) }, text = { Text(text, style = MaterialTheme.typography.bodyLarge) },
    confirmButton = { TextButton({ act(); close() }) { Text(action) } },
    dismissButton = { TextButton(close) { Text(tr("Όχι", "No")) } },
)

@Composable
fun ContactsScreen(state: UiState, back: () -> Unit) {
    val context = LocalContext.current
    val engine = context.engine
    var name by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    val ask = rememberAsk()
    // Android hands over the one contact the person picks. SIMA never sees the address book.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.data?.let { uri ->
            runCatching {
                context.contentResolver.query(
                    uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null,
                )?.use { c -> if (c.moveToFirst()) { name = c.getString(0) ?: ""; number = c.getString(1) ?: "" } }
            }
        }
    }
    val clean = number.filter { it.isDigit() || it == '+' }
    Page(tr("Οι άνθρωποί μου", "My trusted people"), back) {
        Body(tr("Παίρνουν SMS όταν το ζητήσεις. Δουλεύει χωρίς ίντερνετ, αρκεί να υπάρχει σήμα κινητής. Ο πάροχός σου χρεώνει τα SMS κανονικά.",
            "They get an SMS when you ask for it. It works without internet if there is mobile signal. Your operator charges for SMS as usual."))
        for (c in state.prefs.contacts) Panel {
            Text(c.name, style = MaterialTheme.typography.titleMedium)
            Body(c.number, soft = true)
            TextButton({ engine.change { p -> p.copy(contacts = p.contacts - c) } }) { Text(tr("Αφαίρεση", "Remove")) }
        }
        if (state.prefs.contacts.size < 5) Panel {
            SoftButton(tr("Διάλεξε από τις επαφές", "Choose from contacts"), {
                runCatching { pick.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) }
            })
            OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text(tr("Όνομα", "Name")) }, singleLine = true)
            OutlinedTextField(
                number, { number = it.take(20) }, Modifier.fillMaxWidth(), label = { Text(tr("Κινητό", "Mobile number")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            )
            BigButton(tr("Πρόσθεσε", "Add"), {
                engine.change { p -> p.copy(contacts = p.contacts.filter { it.number != clean } + Contact(name.trim(), clean)) }
                name = ""
                number = ""
            }, enabled = name.isNotBlank() && clean.length in 8..16)
        }
        Panel {
            val allowed = Permissions.sms(context)
            Toggle(
                tr("SMS μόλις στείλω SOS", "SMS as soon as I send an SOS"),
                if (allowed) tr("Φεύγει μόνο του, χωρίς άλλο πάτημα", "Goes out by itself, without another tap")
                else tr("Χωρίς την άδεια, ανοίγει η εφαρμογή SMS με έτοιμο κείμενο και πατάς εσύ αποστολή", "Without the permission your SMS app opens with the text ready, and you press send"),
                state.prefs.smsAutomatic && allowed,
            ) { on ->
                engine.change { it.copy(smsAutomatic = on) }
                if (on && !allowed) ask(listOf(Manifest.permission.SEND_SMS))
            }
        }
    }
}

@Composable
fun StatusScreen(state: UiState, back: () -> Unit) {
    val context = LocalContext.current
    val engine = context.engine
    var turn by remember { mutableIntStateOf(0) }
    val ask = rememberAsk { turn++ }
    LaunchedEffect(Unit) { engine.locator.request(90) }
    Page(tr("Κατάσταση συστήματος", "System status"), back) {
        for (kind in TransportKind.entries) {
            val h = state.transports[kind] ?: continue
            Panel {
                Text(
                    when (kind) {
                        TransportKind.BLUETOOTH -> "Bluetooth"
                        TransportKind.WIFI_AWARE -> tr("Wi-Fi χωρίς router", "Wi-Fi without a router")
                        TransportKind.LOCAL_NETWORK -> tr("Κοινό δίκτυο Wi-Fi", "Shared Wi-Fi network")
                    }, style = MaterialTheme.typography.titleMedium,
                )
                Body(
                    when (h.state) {
                        TransportState.READY -> tr("Ενεργό", "On")
                        TransportState.OFF -> when (kind) {
                            TransportKind.LOCAL_NETWORK -> tr("Δεν είσαι σε δίκτυο Wi-Fi", "Not on a Wi-Fi network")
                            else -> tr("Κλειστό", "Off")
                        }
                        TransportState.NO_PERMISSION -> tr("Λείπει η άδεια", "Not allowed")
                        TransportState.UNSUPPORTED -> tr("Αυτό το κινητό δεν το διαθέτει", "This phone does not have it")
                        TransportState.FAILING -> tr("Δεν ανταποκρίνεται, ξαναδοκιμάζω", "Not responding, trying again")
                    } + if (h.state == TransportState.READY) tr(" · κοντά: ${h.neighbours}", " · nearby: ${h.neighbours}") else "",
                )
                if (h.lastExchangeAt > 0) Body(
                    tr("Τελευταία ανταλλαγή ", "Last exchange ") + ageText(state.now - h.lastExchangeAt / 1000) +
                        tr(" · έστειλε ${h.sent}, έλαβε ${h.received}", " · sent ${h.sent}, received ${h.received}"), soft = true,
                )
                if (kind == TransportKind.BLUETOOTH && h.state == TransportState.NO_PERMISSION) {
                    SoftButton(tr("Δώσε άδεια", "Allow"), { ask(Permissions.forBluetooth) })
                }
                if (kind == TransportKind.BLUETOOTH && h.state == TransportState.OFF) {
                    SoftButton(tr("Ρυθμίσεις Bluetooth", "Bluetooth settings"), { context.open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) })
                }
                if (kind == TransportKind.WIFI_AWARE && h.state == TransportState.NO_PERMISSION && Permissions.forWifi.isNotEmpty()) {
                    SoftButton(tr("Δώσε άδεια", "Allow"), { ask(Permissions.forWifi) })
                }
            }
        }
        Panel {
            Text("GPS", style = MaterialTheme.typography.titleMedium)
            val p = state.position
            Body(
                when {
                    !state.locationPermitted -> tr("Λείπει η άδεια", "Not allowed")
                    !state.locationEnabled -> tr("Η τοποθεσία είναι κλειστή στο κινητό", "Location is off on this phone")
                    p == null -> tr("Ψάχνω δορυφόρους. Χωρίς ίντερνετ μπορεί να πάρει μερικά λεπτά, κατά προτίμηση έξω.", "Looking for satellites. Without internet it can take a few minutes, best outdoors.")
                    else -> tr("±${p.accuracyM} μ, ", "±${p.accuracyM} m, ") + ageText(state.now - p.time)
                },
            )
            if (!state.locationPermitted) SoftButton(tr("Δώσε άδεια", "Allow"), { ask(Permissions.forLocation) })
            else if (!state.locationEnabled) SoftButton(tr("Άνοιξε την τοποθεσία", "Turn location on"), { context.open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) })
            if (engine.locator.clockOffset != 0L) Body(tr("Το ρολόι του κινητού είναι λάθος. Η SIMA χρησιμοποιεί την ώρα των δορυφόρων.", "This phone's clock is wrong. SIMA uses satellite time."))
        }
        Panel {
            Text(tr("Ειδοποιήσεις", "Notifications"), style = MaterialTheme.typography.titleMedium)
            val ok = Permissions.notifications(context)
            Body(if (ok) tr("Επιτρέπονται", "Allowed") else tr("Χωρίς αυτές δεν μαθαίνεις για σήματα όταν η SIMA είναι κλειστή", "Without them you do not hear about signals while SIMA is closed"))
            if (!ok) SoftButton(tr("Δώσε άδεια", "Allow"), { ask(Permissions.forNotifications) })
        }
        Panel {
            Text(tr("Μπαταρία", "Battery"), style = MaterialTheme.typography.titleMedium)
            Body(tr("Μερικά κινητά κλείνουν εφαρμογές στο παρασκήνιο για να κερδίσουν μπαταρία. Τότε η SIMA σταματά να ακούει. Βάλε τη στις εφαρμογές «χωρίς περιορισμούς».",
                "Some phones close background apps to save battery. SIMA then stops listening. Set it to “unrestricted”."))
            SoftButton(tr("Ρυθμίσεις μπαταρίας", "Battery settings"), { context.open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) })
        }
    }
}

@Composable
fun RegionsScreen(back: () -> Unit) {
    val engine = LocalContext.current.engine
    val maps by engine.maps.state.collectAsState()
    LaunchedEffect(Unit) { engine.maps.checkForUpdates() }
    fun mb(b: Long) = "${(b + 500_000) / 1_000_000} MB"
    Page(tr("Χάρτες χωρίς ίντερνετ", "Offline maps"), back) {
        Body(tr("Ο βασικός χάρτης της Ελλάδας υπάρχει ήδη. Κατέβασε την περιοχή σου για δρόμους, νοσοκομεία και φαρμακεία. Χρειάζεται ίντερνετ μόνο τώρα.",
            "The basic map of Greece is already here. Download your region for streets, hospitals and pharmacies. Internet is needed only now."))
        Body(tr("Χώρος που πιάνουν: ", "Space used: ") + mb(maps.used), soft = true)
        for (r in maps.regions) {
            val s = maps.status[r.id] ?: continue
            Panel {
                Text(r.name, style = MaterialTheme.typography.titleMedium)
                Body(
                    when (s.state) {
                        PackageState.ABSENT -> mb(r.size)
                        PackageState.DOWNLOADING -> tr("Κατεβαίνει, ", "Downloading, ") + "${mb(s.bytes)} / ${mb(r.size)}"
                        PackageState.PAUSED -> tr("Σε παύση, ", "Paused, ") + "${mb(s.bytes)} / ${mb(r.size)}"
                        PackageState.CHECKING -> tr("Έλεγχος αρχείου", "Checking the file")
                        PackageState.READY -> tr("Έτοιμος, δουλεύει χωρίς ίντερνετ", "Ready, works without internet")
                        PackageState.UPDATE -> tr("Υπάρχει νεότερος, ", "A newer one exists, ") + mb(r.size)
                        PackageState.FAILED -> tr("Δεν κατέβηκε. Έλεγξε το ίντερνετ και δοκίμασε ξανά.", "Not downloaded. Check the internet and try again.")
                    }, soft = true,
                )
                if (s.state == PackageState.DOWNLOADING) LinearProgressIndicator({ s.bytes.toFloat() / r.size }, Modifier.fillMaxWidth().padding(vertical = 6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (s.state) {
                        PackageState.DOWNLOADING -> SoftButton(tr("Παύση", "Pause"), { engine.maps.pause(r) }, Modifier.weight(1f))
                        PackageState.PAUSED -> SoftButton(tr("Συνέχεια", "Resume"), { engine.maps.download(r) }, Modifier.weight(1f))
                        PackageState.ABSENT, PackageState.FAILED -> SoftButton(tr("Κατέβασε", "Download"), { engine.maps.download(r) }, Modifier.weight(1f))
                        PackageState.UPDATE -> SoftButton(tr("Ενημέρωσε", "Update"), { engine.maps.download(r) }, Modifier.weight(1f))
                        else -> {}
                    }
                    if (s.state in listOf(PackageState.READY, PackageState.PAUSED, PackageState.UPDATE)) {
                        SoftButton(tr("Διαγραφή", "Delete"), { engine.maps.delete(r) }, Modifier.weight(1f))
                    }
                }
            }
        }
        Body("© OpenStreetMap contributors (ODbL), Protomaps", soft = true)
    }
}

@Composable
fun HistoryScreen(state: UiState, back: () -> Unit) {
    val engine = LocalContext.current.engine
    var ask by remember { mutableStateOf(false) }
    Page(tr("Τα σήματά μου", "My signals"), back) {
        for (r in state.prefs.history) Panel {
            Text(dateTime(r.at), style = MaterialTheme.typography.titleMedium)
            Body(
                listOfNotNull(
                    if (r.drill) tr("Άσκηση", "Exercise") else null,
                    Category.of(r.category)?.label(),
                    if (r.nearby) tr("προς κοντινά κινητά", "to nearby phones") else null,
                    if (r.sms > 0) tr("SMS σε ${r.sms}", "SMS to ${r.sms}") else null,
                ).joinToString(" · "),
            )
        }
        if (state.prefs.history.isEmpty()) Body(tr("Δεν υπάρχει τίποτα εδώ.", "Nothing here."), soft = true)
        else SoftButton(tr("Σβήσε το ιστορικό", "Delete the history"), { ask = true })
    }
    if (ask) Confirm(
        tr("Να σβηστεί το ιστορικό;", "Delete the history?"),
        tr("Αν μπορεί να χρειαστεί ως αποδεικτικό, κράτησέ το. Δεν επαναφέρεται.", "Keep it if you may need it as evidence. It cannot be restored."),
        tr("Σβήσε το", "Delete"), { engine.change { it.copy(history = emptyList()) } },
    ) { ask = false }
}

@Composable
fun AboutScreen(back: () -> Unit) = Page(tr("Σχετικά με τη SIMA", "About SIMA"), back) {
    Body(tr("Η SIMA στέλνει σήματα βοήθειας από κινητό σε κινητό, χωρίς ίντερνετ, χωρίς εγγραφή και χωρίς διακομιστή. Είναι δωρεάν και δεν έχει διαφημίσεις.",
        "SIMA sends calls for help from phone to phone, without internet, registration or a server. It is free and has no ads."))
    Title(tr("Τι δεν μπορεί να κάνει", "What it cannot do"))
    Body(tr("Χρειάζεται άλλα κινητά με SIMA κοντά. Το Bluetooth φτάνει συνήθως μερικές δεκάδες μέτρα, λιγότερο μέσα σε κτίρια.",
        "It needs other phones with SIMA nearby. Bluetooth usually reaches some tens of metres, less inside buildings."))
    Body(tr("Δεν ειδοποιεί το 112 ούτε άλλη υπηρεσία. Αυτό το κάνεις εσύ, με κλήση.", "It does not alert 112 or any other service. You do that, by calling."))
    Body(tr("Δεν μπορεί να ελέγξει αν ένα σήμα είναι αληθινό ή ποιος το έστειλε.", "It cannot check whether a signal is true or who sent it."))
    Body(tr("Όποιος έχει SIMA κοντά μπορεί να διαβάσει ένα ανοιχτό σήμα, μαζί με τη θέση αν την έστειλες.", "Anybody nearby with SIMA can read an open signal, with its location if you sent it."))
    Title(tr("Αυτή είναι δοκιμαστική έκδοση", "This is a test release"))
    Body(tr("Δεν έχει ελεγχθεί από ανεξάρτητο φορέα. Μη βασιστείς σε αυτήν για τη ζωή σου ή τη ζωή άλλου.", "No independent body has examined it. Do not rely on it for your life or anybody else's."))
    Title(tr("Χάρτες", "Maps"))
    Body(tr("Δεδομένα © συνεισφέροντες OpenStreetMap, άδεια ODbL. Πλακίδια Protomaps. Σχεδίαση MapLibre. Γραμματοσειρά Noto Sans.",
        "Data © OpenStreetMap contributors, ODbL. Tiles by Protomaps. Drawn by MapLibre. Noto Sans typeface."), soft = true)
    if (!BuildConfig.PLAY) Title(tr("Ενημερώσεις", "Updates"))
    if (!BuildConfig.PLAY) Body(tr("Όταν έχεις ίντερνετ, η SIMA κοιτάζει στο blacktree.app/sima αν βγήκε νεότερη έκδοση. Δεν στέλνει τίποτα για σένα και δεν εγκαθιστά τίποτα μόνη της.",
        "With internet, SIMA checks blacktree.app/sima for a newer release. It sends nothing about you and installs nothing by itself."), soft = true)
    UpdateNotice()
    Title(tr("Κώδικας τρίτων", "Third-party code"))
    Body(tr("MapLibre Native (BSD-2), Bouncy Castle (MIT), AndroidX, Jetpack Compose και Kotlin (Apache-2.0).", "MapLibre Native (BSD-2), Bouncy Castle (MIT), AndroidX, Jetpack Compose and Kotlin (Apache-2.0)."), soft = true)
    val context = LocalContext.current
    var texts by remember { mutableStateOf<String?>(null) }
    if (texts == null) SoftButton(tr("Δείξε τα κείμενα των αδειών", "Show the licence texts"), {
        texts = runCatching { context.assets.open("licenses.txt").bufferedReader().readText() }.getOrDefault("")
    }) else Body(texts!!, soft = true)
    Title(tr("Όροι και απόρρητο", "Terms and privacy"))
    LinkRow(tr("Πολιτική απορρήτου", "Privacy Policy"), "blacktree.app/sima/privacy") { context.open(legalPage("privacy")) }
    LinkRow(tr("Όροι χρήσης", "Terms of Use"), "blacktree.app/sima/terms") { context.open(legalPage("terms")) }
    Body("BlackTree Software · info@blacktree.app", soft = true)
}

/** The page in the app's language. */
fun legalPage(name: String) = android.content.Intent(
    android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://blacktree.app/sima/$name" + if (Lang.greek) "" else "#en"),
)

@Composable
fun DiscreetScreen(state: UiState, go: (Screen) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val engine = context.engine
    val d = state.prefs.discreet
    val ask = rememberAsk()
    var code by remember { mutableStateOf(d.code) }
    var tile by remember { mutableStateOf(SosTile.enabled(context)) }
    fun set(edit: (Discreet) -> Discreet) = engine.change { it.copy(discreet = edit(it.discreet)) }
    Page(tr("Διακριτική λειτουργία", "Discreet mode"), back) {
        Body(tr("Για όποιον κινδυνεύει από άνθρωπο που μπορεί να δει το κινητό του. Στέλνεις σήμα αθόρυβα, από μια οθόνη που μοιάζει με αριθμομηχανή.",
            "For anybody in danger from a person who may see their phone. You send a signal silently, from a screen that looks like a calculator."))
        Notice(tr("Αν κάποιος ελέγχει το κινητό σου, ίσως δει ότι έχεις τη SIMA: φαίνεται στις ρυθμίσεις, στις εφαρμογές και στη χρήση μπαταρίας. Τα SMS φαίνονται στα απεσταλμένα. Αν φοβάσαι ότι σε παρακολουθεί, πιο ασφαλές είναι ένα άλλο κινητό ή η γραμμή 15900.",
            "If somebody controls your phone, they may see that you have SIMA: it shows in settings, in the app list and in battery use. SMS stay in your sent messages. If you fear you are being monitored, another phone or line 15900 is safer."))
        Panel {
            Toggle(tr("Ενεργή", "On"), tr("Χωρίς ήχο, χωρίς δόνηση, με ουδέτερες ειδοποιήσεις", "No sound, no vibration, neutral notifications"), d.enabled) { on ->
                set { it.copy(enabled = on, disguise = on && it.disguise) }
                if (!on) {
                    Disguise.apply(context, false)
                    SosTile.enable(context, false)
                    tile = false
                }
            }
        }
        if (!d.enabled) return@Page

        Title(tr("1. Ποιος ειδοποιείται", "1. Who is told"))
        Panel {
            val smsOk = state.prefs.contacts.isNotEmpty() && Permissions.sms(context)
            Toggle(
                tr("Οι άνθρωποί μου, με SMS", "My trusted people, by SMS"),
                state.prefs.contacts.joinToString { it.name }.ifEmpty { tr("Δεν έχεις ορίσει κανέναν", "You have not added anybody") }, d.smsToContacts,
            ) { on -> set { it.copy(smsToContacts = on) } }
            if (d.smsToContacts && state.prefs.contacts.isEmpty()) SoftButton(tr("Πρόσθεσε ανθρώπους", "Add people"), { go(Screen.Contacts) })
            if (d.smsToContacts && !Permissions.sms(context)) SoftButton(tr("Επίτρεψε τα SMS", "Allow SMS"), { ask(listOf(Manifest.permission.SEND_SMS)) })
            if (d.smsToContacts) Toggle(tr("Μαζί και η θέση μου", "Include my location"), null, d.smsWithLocation) { on -> set { it.copy(smsWithLocation = on) } }
            Toggle(
                tr("Και κοντινά κινητά με SIMA", "Also nearby phones with SIMA"),
                tr("Χωρίς τον λόγο. Αν έχει SIMA και αυτός που φοβάσαι, θα το δει.", "Without the reason. If the person you fear has SIMA, they will see it."), d.nearbyPhones,
            ) { on -> set { it.copy(nearbyPhones = on) } }
            if (d.nearbyPhones) SharingChoices(d.nearbySharing) { v -> set { it.copy(nearbySharing = v) } }
            if (!(d.smsToContacts && smsOk) && !d.nearbyPhones) {
                Text(tr("Έτσι όπως είναι τώρα, το σήμα δεν θα φτάσει σε κανέναν.", "As it is now, the signal would reach nobody."), color = MaterialTheme.colorScheme.error)
            }
        }

        Title(tr("2. Πώς το στέλνεις", "2. How you send it"))
        Panel {
            Body(tr("Στην αριθμομηχανή, κράτα πατημένο το = για 2 δευτερόλεπτα. Αν γράψει «0,» το σήμα έφυγε. Αν γράψει «Σφάλμα», δεν έφυγε.",
                "In the calculator, hold = for 2 seconds. If it shows “0.” the signal went out. If it shows “Error”, it did not."))
            SoftButton(tr("Δες την αριθμομηχανή", "See the calculator"), { go(Screen.Cover) })
            Toggle(
                tr("Κουμπί στις γρήγορες ρυθμίσεις", "Button in quick settings"),
                tr("Δουλεύει και με κλειδωμένη οθόνη, με δύο γρήγορα πατήματα. Λέγεται «Λειτουργία» και το προσθέτεις εσύ στο πάνω μενού του κινητού.",
                    "Works on the lock screen too, with two quick taps. It is called “Mode”, and you add it to the phone's top menu yourself."), tile,
            ) { on -> SosTile.enable(context, on); tile = on }
        }

        Title(tr("3. Πώς φαίνεται", "3. How it looks"))
        Panel {
            Body(tr("Κωδικός για να ανοίγεις τη SIMA μέσα από την αριθμομηχανή: γράψε τον και πάτα =.", "Code that opens SIMA from the calculator: type it and press =."))
            OutlinedTextField(
                code, { v -> code = v.filter(Char::isDigit).take(8) }, Modifier.fillMaxWidth(), label = { Text(tr("4 έως 8 ψηφία", "4 to 8 digits")) },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            if (code != d.code) SoftButton(tr("Αποθήκευσε τον κωδικό", "Save the code"), { set { it.copy(code = code) } }, enabled = code.length >= 4)
            Toggle(
                tr("Εικονίδιο αριθμομηχανής", "Calculator icon"),
                if (d.code.length < 4) tr("Βάλε πρώτα κωδικό", "Set a code first")
                else tr("Το εικονίδιο γίνεται «Αριθμομηχανή» και η εφαρμογή ανοίγει ως αριθμομηχανή. Μπορεί να αλλάξει θέση στην αρχική οθόνη. Αν ξεχάσεις τον κωδικό, χρειάζεται νέα εγκατάσταση.",
                    "The icon becomes “Calculator”, and the app opens as a calculator. It may move on the home screen. If you forget the code, you have to reinstall."),
                d.disguise, enabled = d.code.length >= 4,
            ) { on ->
                set { it.copy(disguise = on) }
                Disguise.apply(context, on)
            }
        }

        Title(tr("4. Τι μένει στο κινητό", "4. What stays on the phone"))
        Panel {
            Toggle(
                tr("Κράτα ώρα και αποστολή", "Keep time and delivery"),
                tr("Κρυπτογραφημένα, μέσα στη SIMA. Μπορεί να χρειαστούν ως αποδεικτικό.", "Encrypted, inside SIMA. You may need them as evidence."), d.keepRecord,
            ) { on -> set { it.copy(keepRecord = on) } }
            if (Build.VERSION.SDK_INT >= 33) Body(
                tr("Η ειδοποίηση που κρατά τη SIMA ανοιχτή γράφει το όνομα SIMA. Για να μη φαίνεται, κλείσε τις ειδοποιήσεις της από τις ρυθμίσεις του κινητού.",
                    "The notification that keeps SIMA running carries the name SIMA. To hide it, turn its notifications off in the phone's settings."), soft = true,
            )
        }
        Column { Body(tr("Δοκίμασέ το τώρα, με ανοιχτή τη λειτουργία άσκησης, ώστε να ξέρεις τι θα δεις.", "Try it now, with exercise mode on, so that you know what to expect.")) }
    }
}

@Composable
fun Onboarding(state: UiState) {
    val context = LocalContext.current
    val engine = context.engine
    var step by remember { mutableIntStateOf(0) }
    var turn by remember { mutableIntStateOf(0) }
    val ask = rememberAsk { turn++ }
    fun finish() {
        engine.change { it.copy(onboarded = true) }
        MeshService.start(context)
        engine.locator.request(60)
    }
    Page(if (step == 0) "SIMA" else tr("Άδειες", "Permissions"), if (step > 0) ({ step-- }) else null) {
        if (step == 0) {
            Text(tr("Βοήθεια, ακόμα και χωρίς δίκτυο", "Help, even without a network"), style = MaterialTheme.typography.headlineMedium)
            Body(tr("Χωρίς ίντερνετ, χωρίς σήμα κινητής. Μόνο Bluetooth, από κινητό σε κινητό.",
                "No internet, no mobile signal. Only Bluetooth, from phone to phone."), soft = true)
            HowSteps()
            Notice(tr("Δοκιμαστική έκδοση. Η SIMA δεν ειδοποιεί το 112 και δεν το αντικαθιστά. Αν υπάρχει γραμμή, κάλεσε πρώτα το 112.",
                "Test release. SIMA does not alert 112 and does not replace it. If you have a line, call 112 first."))
            Body(tr("Χωρίς εγγραφή, χωρίς διαφημίσεις, χωρίς διακομιστή. Ό,τι ξέρει η SIMA για σένα μένει στο κινητό σου.",
                "No registration, no ads, no server. What SIMA knows about you stays on your phone."))
            Text(
                tr("Με τη χρήση δέχεσαι τους Όρους χρήσης. Διάβασε και την Πολιτική απορρήτου.", "By using it you accept the Terms of Use. Read the Privacy Policy too."),
                Modifier.clickable(role = Role.Button) { context.open(legalPage("terms")) }.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
            )
            BigButton(tr("Συνέχεια", "Continue"), { step = 1 })
        } else {
            @Suppress("UNUSED_EXPRESSION") turn
            Permission(tr("Bluetooth", "Bluetooth"), tr("Για να στέλνει και να λαμβάνει σήματα. Χωρίς αυτό η SIMA δεν δουλεύει.", "To send and receive signals. SIMA does not work without it."), Permissions.bluetooth(context)) { ask(Permissions.forBluetooth) }
            Permission(tr("Τοποθεσία", "Location"), tr("Για να ξέρουν πού είσαι όταν ζητάς βοήθεια, και όσο το σήμα σου είναι ανοιχτό, ακόμα και με κλειστή οθόνη. Και για να βλέπεις πόσο μακριά είναι όποιος ζητά βοήθεια. Η θέση σου δεν φεύγει ποτέ από το κινητό χωρίς να στείλεις σήμα.", "So people know where you are when you ask for help, and for as long as your signal is on, even with the screen off. And to show how far away somebody asking for help is. Your location never leaves the phone unless you send a signal."), state.locationPermitted || Permissions.location(context)) { ask(Permissions.forLocation) }
            if (Permissions.forNotifications.isNotEmpty()) Permission(tr("Ειδοποιήσεις", "Notifications"), tr("Για να μαθαίνεις όταν κάποιος κοντά ζητά βοήθεια.", "To hear when somebody nearby asks for help."), Permissions.notifications(context)) { ask(Permissions.forNotifications) }
            Panel {
                Toggle(tr("Θέλω να βοηθάω ως εθελοντής", "I want to help as a volunteer"), tr("Προαιρετικό, αλλάζει όποτε θέλεις", "Optional, change it any time"), state.prefs.volunteer) { on -> engine.change { it.copy(volunteer = on) } }
            }
            BigButton(tr("Ξεκίνα", "Start"), ::finish, enabled = Permissions.bluetooth(context))
            if (!Permissions.bluetooth(context)) SoftButton(tr("Συνέχεια χωρίς Bluetooth", "Continue without Bluetooth"), ::finish)
        }
    }
}

@Composable
private fun Permission(name: String, why: String, granted: Boolean, ask: () -> Unit) = Panel {
    Text(name, style = MaterialTheme.typography.titleMedium)
    Body(why, soft = true)
    if (granted) Text(tr("Δόθηκε ✓", "Allowed ✓"), color = Signal.safe, style = MaterialTheme.typography.labelLarge)
    else SoftButton(tr("Επίτρεψε", "Allow"), ask)
}
