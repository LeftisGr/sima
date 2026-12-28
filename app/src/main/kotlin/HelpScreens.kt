package app.blacktree.sima

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.blacktree.sima.core.CancelReason
import app.blacktree.sima.core.Category
import app.blacktree.sima.core.CategoryGroup
import app.blacktree.sima.core.Geo
import app.blacktree.sima.core.Incident
import app.blacktree.sima.core.LocationSharing
import app.blacktree.sima.core.MessageId
import app.blacktree.sima.core.MessageType
import app.blacktree.sima.core.Priority
import app.blacktree.sima.core.ResponseStatus
import app.blacktree.sima.core.TransportState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

fun Context.open(intent: Intent) {
    runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

fun Incident.colour() = when (root.type) {
    MessageType.SAFE -> Signal.safe
    MessageType.HAZARD -> Signal.hazard
    else -> if (root.priority == Priority.P0) Signal.sos else Signal.assist
}

fun Incident.title(): String {
    val what = root.category?.label()?.takeIf { it.isNotEmpty() } ?: tr("Άλλη ανάγκη", "Something else")
    return (if (root.drill) tr("ΑΣΚΗΣΗ · ", "EXERCISE · ") else "") + when (root.type) {
        MessageType.SAFE -> tr("Κάποιος δήλωσε ασφαλής", "Somebody reported safe")
        MessageType.HAZARD -> tr("Κίνδυνος: ", "Danger: ") + what
        else -> what
    }
}

@Composable
fun incidentLine(i: Incident, state: UiState): String {
    val engine = LocalContext.current.engine
    val parts = arrayListOf(ageText(state.now - i.root.createdAt))
    engine.distanceTo(i.position)?.let { parts += tr("περίπου ", "about ") + distanceText(it) }
    parts += if (i.direct) tr("απευθείας", "direct") else tr("μέσω άλλων", "relayed")
    return parts.joinToString(" · ")
}

/**
 * The map is the page: it shows at a glance who needs help around you. A card floats over its lower
 * part with one thing to do (SOS, or ending your own signal) and the few that matter after it.
 * Whatever stops SIMA from working is said there too, with the button that fixes it.
 */
@Composable
fun HomeScreen(state: UiState, go: (Screen) -> Unit) {
    val context = LocalContext.current
    val engine = context.engine
    val density = LocalDensity.current
    var sheet by remember { mutableIntStateOf(0) }
    val ask = rememberAsk()
    val problem = bluetoothProblem(state)
    // Asked here, not only when the app comes to the front: on a cold start the settings are not
    // read yet at that moment, and the map would stay on all of Greece.
    LaunchedEffect(state.locationPermitted, state.locationEnabled) {
        if (state.locationPermitted && state.locationEnabled) engine.locator.request(120)
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val under = with(density) { sheet.toDp() } - 28.dp
        Box(Modifier.fillMaxSize().padding(bottom = under.coerceAtLeast(0.dp))) {
            val map = SignalMap(null, state, go, Modifier.fillMaxSize())
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(state, problem, Modifier.weight(1f)) { go(Screen.How) }
                    RoundIcon(R.drawable.ic_help, tr("Πώς δουλεύει", "How it works")) { go(Screen.How) }
                    RoundIcon(R.drawable.ic_settings, tr("Ρυθμίσεις", "Settings")) { go(Screen.Settings) }
                }
                if (state.prefs.drill) {
                    Gap()
                    Chip(tr("Άσκηση: τα σήματα είναι δοκιμαστικά", "Exercise: signals are a test")) { go(Screen.Settings) }
                }
                if (state.position == null && state.locationPermitted && state.locationEnabled) {
                    Gap()
                    Chip(tr("Ψάχνω πού βρίσκεσαι…", "Finding where you are…")) { engine.locator.request(120) }
                }
                Box(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.Bottom) {
                    Attribution()
                    Box(Modifier.weight(1f))
                    Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.End) {
                        RoundIcon(R.drawable.ic_my_location, tr("Πού είμαι", "Where I am")) {
                            engine.locator.request(120, 10)
                            state.position?.let { map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.lat, it.lon), 15.0)) }
                        }
                        RoundIcon(R.drawable.ic_map, tr("Μεγάλος χάρτης", "Full map")) { go(Screen.Map()) }
                    }
                }
                Gap(28)
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { sheet = it.height }
                .card(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp), 16)
                .background(MaterialTheme.colorScheme.background)
                .padding(start = 18.dp, end = 18.dp, top = 10.dp)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outline))
            val sos = state.prefs.sos
            if (sos != null) {
                val reached = state.ownSos?.receipts ?: 0
                Panel(Modifier.clickable { go(Screen.Active) }, colour = Signal.sos) {
                    Text(tr("Το σήμα σου εκπέμπεται", "Your signal is going out"), style = MaterialTheme.typography.titleLarge, color = Color.White)
                    Text(
                        when {
                            sos.incidentId == null -> tr("Πάτησε για λεπτομέρειες.", "Tap for details.")
                            reached == 0 -> tr("Δεν έχει φτάσει ακόμα σε άλλο κινητό. Πάτησε για λεπτομέρειες.", "It has not reached another phone yet. Tap for details.")
                            reached == 1 -> tr("Το έλαβε 1 κινητό. Πάτησε για λεπτομέρειες.", "1 phone received it. Tap for details.")
                            else -> tr("Το έλαβαν $reached κινητά. Πάτησε για λεπτομέρειες.", "$reached phones received it. Tap for details.")
                        }, color = Color.White.copy(alpha = 0.92f),
                    )
                }
                BigButton(tr("Είμαι καλά, σταμάτα το σήμα", "I am fine, stop my signal"), { engine.cancelSos(CancelReason.RESOLVED) }, colour = Signal.safe)
            } else {
                if (problem != null) ProblemCard(problem, problem.fix(context, ask, go))
                SosButton(tap = { go(Screen.Help) }, hold = {
                    engine.sendSos(Category.SOS)
                    go(Screen.Active)
                }, diameter = 172)
                Text(
                    tr("Κράτα το πατημένο για SOS · πάτα το για επιλογές", "Hold for SOS · tap for choices"),
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val calls = state.calls
            if (calls.isNotEmpty()) LinkRow(
                if (calls.size == 1) tr("1 σήμα βοήθειας κοντά σου", "1 call for help near you")
                else tr("${calls.size} σήματα βοήθειας κοντά σου", "${calls.size} calls for help near you"),
                calls.first().let { it.title() + " · " + incidentLine(it, state) },
                calls.minByOrNull { it.root.priority }?.colour(),
            ) { go(Screen.Incidents) }
            Row(Modifier.widthIn(max = 640.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (sos == null) SoftButton(
                    if (state.ownSafe != null) tr("Ασφαλής ✓", "Safe ✓") else tr("Είμαι ασφαλής", "I am safe"),
                    { go(Screen.Safe) }, Modifier.weight(1f), icon = R.drawable.ic_shield, tint = Signal.safe,
                )
                SoftButton(tr("Κλήση 112", "Call 112"), { context.open(SmsChannel.dial112()) }, Modifier.weight(1f), icon = R.drawable.ic_phone, tint = Signal.sos)
            }
            UpdateNotice()
        }
    }
}

@Composable
private fun RoundIcon(icon: Int, label: String, onClick: () -> Unit) = IconButton(
    onClick, Modifier.size(52.dp).card(CircleShape).background(MaterialTheme.colorScheme.surface),
) { Icon(painterResource(icon), label, Modifier.size(24.dp)) }

@Composable
private fun Chip(text: String, onClick: () -> Unit) = Text(
    text,
    Modifier.card(RoundedCornerShape(20.dp), 2).background(MaterialTheme.colorScheme.surface)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
    style = MaterialTheme.typography.bodyMedium,
)

/** Said where the SOS button is, because it is the reason the button would not work. */
@Composable
private fun ProblemCard(problem: BluetoothProblem, fix: () -> Unit) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(R.drawable.ic_bluetooth), null, Modifier.size(26.dp), tint = Signal.assist)
        Column(Modifier.weight(1f)) {
            Text(problem.title(), style = MaterialTheme.typography.titleMedium)
            Text(tr("Χωρίς αυτό, η SIMA δεν στέλνει ούτε ακούει σήματα.", "Without it, SIMA neither sends nor hears signals."),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (problem != BluetoothProblem.NO_BLUETOOTH) BigButton(problem.action(), fix, colour = Signal.assist)
}

/** One line on whether the phone can send and hear right now. The first problem wins. */
@Composable
private fun StatusPill(state: UiState, problem: BluetoothProblem?, modifier: Modifier, onClick: () -> Unit) {
    val (text, good) = when {
        problem != null -> problem.title() to false
        !state.locationPermitted -> tr("Χωρίς άδεια θέσης", "No location permission") to false
        !state.locationEnabled -> tr("Η θέση είναι κλειστή", "Location is off") to false
        !Permissions.precise(LocalContext.current) -> tr("Η θέση είναι μόνο κατά προσέγγιση", "Location is only approximate") to false
        state.neighbours == 0 -> tr("Κανένα κινητό με SIMA κοντά", "No phone with SIMA near") to true
        state.neighbours == 1 -> tr("1 κινητό με SIMA κοντά", "1 phone with SIMA near") to true
        else -> tr("${state.neighbours} κινητά με SIMA κοντά", "${state.neighbours} phones with SIMA near") to true
    }
    Row(
        modifier.card(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surface)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(11.dp).clip(CircleShape).background(if (good) Signal.safe else Signal.assist))
        Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
    }
}

/** Tap to choose what is happening, hold for 1.2 seconds to send at once. */
@Composable
private fun SosButton(tap: () -> Unit, hold: () -> Unit, diameter: Int = 236) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val label = tr("Ζήτα βοήθεια, SOS", "Ask for help, SOS")
    val now = tr("Στείλε SOS αμέσως", "Send SOS now")
    Box(
        Modifier.size(diameter.dp)
            .semantics {
                contentDescription = label
                role = Role.Button
                onClick { tap(); true }
                customActions = listOf(CustomAccessibilityAction(now) { hold(); true })
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    var sent = false
                    val job = scope.launch {
                        progress.animateTo(1f, tween(1_200, easing = LinearEasing))
                        sent = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        hold()
                    }
                    val up = waitForUpOrCancellation()
                    job.cancel()
                    scope.launch { progress.snapTo(0f) }
                    if (up != null && !sent) tap()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val pulse = rememberInfiniteTransition(label = "pulse")
        val wave by pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(2_200, easing = LinearEasing)), label = "wave")
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            // Two soft rings that keep widening: the button is alive and listening.
            for (k in 0..1) {
                val t = (wave + k * 0.5f) % 1f
                drawCircle(Signal.sos.copy(alpha = 0.22f * (1 - t)), r * (0.80f + 0.20f * t))
            }
            drawCircle(
                Brush.radialGradient(listOf(Color(0xFFFF5A52), Signal.sos, Color(0xFFB71C1C)), center, r * 0.80f),
                r * 0.78f,
            )
            val inset = 7.dp.toPx()
            drawArc(
                Signal.sos, -90f, 360f * progress.value, false, androidx.compose.ui.geometry.Offset(inset, inset),
                androidx.compose.ui.geometry.Size(size.width - 2 * inset, size.height - 2 * inset),
                style = Stroke(10.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        Text("SOS", color = Color.White, fontSize = (diameter / 4).sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
    }
}

@Composable
fun HelpScreen(state: UiState, go: (Screen) -> Unit, back: () -> Unit) {
    val engine = LocalContext.current.engine
    fun send(c: Category) {
        engine.sendSos(c)
        go(Screen.Active)
    }
    Page(tr("Τι συμβαίνει;", "What is happening?"), back) {
        BigButton(tr("Στείλε SOS τώρα", "Send SOS now"), { send(Category.SOS) }, Modifier.height(76.dp), Signal.sos)
        Body(
            when (state.prefs.sharing) {
                LocationSharing.EXACT -> tr("Στέλνεται και η ακριβής θέση σου, σε κάθε κινητό με SIMA που θα λάβει το σήμα.",
                    "Your exact location is sent too, to every phone with SIMA that receives the signal.")
                LocationSharing.APPROXIMATE -> tr("Στέλνεται η περιοχή σου, όχι το ακριβές σημείο.", "Your area is sent, not the exact spot.")
                LocationSharing.NONE -> tr("Η θέση σου δεν στέλνεται. Αλλάζει στις Ρυθμίσεις.", "Your location is not sent. Change this in Settings.")
            }, soft = true,
        )
        for (group in listOf(CategoryGroup.DISASTER, CategoryGroup.MEDICAL)) {
            Title(group.label())
            CategoryGrid(Category.entries.filter { it.group == group }, ::send)
        }
        Title(CategoryGroup.PERSONAL.label())
        SoftButton(tr("Με απειλεί ή με χτυπά κάποιος", "Somebody threatens or hurts me"), { go(Screen.Personal) })
        Title(CategoryGroup.OTHER.label())
        CategoryGrid(Category.entries.filter { it.group == CategoryGroup.OTHER }, ::send)
        Title(tr("Δεν κινδυνεύεις, αλλά είδες κίνδυνο;", "Not in danger, but you saw one?"))
        SoftButton(tr("Ανάφερε κίνδυνο στην περιοχή", "Report a danger in the area"), { go(Screen.Hazard) })
    }
}

@Composable
private fun CategoryGrid(items: List<Category>, choose: (Category) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (pair in items.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (c in pair) SoftButton(c.label(), { choose(c) }, Modifier.weight(1f))
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

/** Personal danger is routed differently: the person decides who hears it and what they learn. */
@Composable
fun PersonalScreen(state: UiState, go: (Screen) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val engine = context.engine
    val smsReady = state.prefs.contacts.isNotEmpty() && Permissions.sms(context)
    var nearby by remember { mutableStateOf(!smsReady) }
    var sms by remember { mutableStateOf(smsReady) }
    var sharing by remember { mutableStateOf(LocationSharing.APPROXIMATE) }
    Page(tr("Προσωπική ασφάλεια", "Personal safety"), back) {
        Notice(
            tr("Αν μπορείς να μιλήσεις, κάλεσε το 100 ή το 112. Για ενδοοικογενειακή βία, η γραμμή 15900 απαντά όλο το 24ωρο.",
                "If you can talk, call the police on 100, or 112. For domestic violence in Greece, line 15900 answers day and night."),
        )
        Body(tr("Αν δεν μπορείς να μιλήσεις αλλά έχεις σήμα, στείλε SMS στο 112: εντοπίζει τη θέση σου. Αν σου έχει δοθεί το Panic Button της Αστυνομίας, ή έχεις την επίσημη εφαρμογή του 112, προτίμησέ τα: ειδοποιούν απευθείας τις αρχές, ενώ η SIMA όχι.",
            "If you cannot talk but have signal, send an SMS to 112: it locates your phone. If the Police gave you the Panic Button, or you have the official 112 app, prefer them: they alert the authorities directly, SIMA does not."), soft = true)
        if (!state.prefs.drill) SoftButton(tr("SMS στο 112", "SMS to 112"), {
            context.open(SmsChannel.composer(listOf("112"), tr("Κινδυνεύω και δεν μπορώ να μιλήσω. Μη με πάρετε τηλέφωνο.", "I am in danger and cannot talk. Do not call me.")))
        })
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (n in listOf("112", "100", "15900")) {
                SoftButton(n, { context.open(Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:$n"))) }, Modifier.weight(1f))
            }
        }
        Title(tr("Ποιος θα το μάθει;", "Who will know?"))
        Panel {
            Toggle(
                tr("Οι άνθρωποί μου, με SMS", "My trusted people, by SMS"),
                if (smsReady) state.prefs.contacts.joinToString { it.name }
                else tr("Όρισε πρώτα επαφές και άδεια SMS στις Ρυθμίσεις.", "First add contacts and allow SMS in Settings."),
                sms, enabled = smsReady,
            ) { sms = it }
            Toggle(
                tr("Κοντινά κινητά με SIMA", "Nearby phones with SIMA"),
                tr("Βλέπουν μόνο ότι κάποιος ζητά βοήθεια, όχι τον λόγο. Αν αυτός που σε απειλεί έχει SIMA, θα το δει και εκείνος.",
                    "They see only that somebody needs help, not why. If the person who threatens you has SIMA, they will see it too."),
                nearby,
            ) { nearby = it }
        }
        if (nearby) {
            Title(tr("Τι θέση στέλνεται στα κοντινά κινητά;", "What location do nearby phones get?"))
            Panel { SharingChoices(sharing) { sharing = it } }
        }
        BigButton(tr("Στείλε σήμα", "Send signal"), {
            engine.sendSos(Category.PERSONAL_DANGER, if (nearby) sharing else LocationSharing.EXACT, nearby = nearby, withSms = sms)
            go(Screen.Active)
        }, colour = Signal.sos, enabled = nearby || sms)
        SoftButton(tr("Ρύθμισε τη διακριτική λειτουργία", "Set up discreet mode"), { go(Screen.Discreet) })
    }
}

@Composable
fun SharingChoices(value: LocationSharing, choose: (LocationSharing) -> Unit) {
    Choice(tr("Ακριβής", "Exact"), tr("Για να σε βρουν πιο γρήγορα", "So people find you faster"), value == LocationSharing.EXACT) { choose(LocationSharing.EXACT) }
    Choice(tr("Κατά προσέγγιση", "Approximate"), tr("Τετράγωνο ενός χιλιομέτρου", "A one-kilometre square"), value == LocationSharing.APPROXIMATE) { choose(LocationSharing.APPROXIMATE) }
    Choice(tr("Καμία", "None"), null, value == LocationSharing.NONE) { choose(LocationSharing.NONE) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActiveScreen(state: UiState, back: () -> Unit) {
    val context = LocalContext.current
    val engine = context.engine
    val sos = state.prefs.sos
    LaunchedEffect(sos == null) {
        // The page can open a moment before the new signal shows up in the state.
        if (sos == null) { delay(1500); back() }
    }
    if (sos == null) return
    val i = state.ownSos
    Page(if (sos.incidentId == null) tr("Ειδοποίησες τους δικούς σου", "Your people were told") else tr("Το σήμα σου εκπέμπεται", "Your signal is going out"), back) {
        if (state.prefs.drill) Notice(tr("Άσκηση: όσοι το λάβουν βλέπουν ότι είναι δοκιμή.", "Exercise: receivers see that it is a test."))
        if (sos.incidentId != null) Panel(colour = Signal.sos) {
            val reached = i?.receipts ?: 0
            Text(
                when (reached) {
                    0 -> tr("Δεν έχει φτάσει ακόμα σε άλλο κινητό", "It has not reached another phone yet")
                    1 -> tr("Το έλαβε 1 κινητό", "1 phone received it")
                    else -> tr("Το έλαβαν τουλάχιστον $reached κινητά", "At least $reached phones received it")
                }, style = MaterialTheme.typography.titleLarge, color = Color.White,
            )
            Body(
                if (reached == 0) tr("Η SIMA συνεχίζει να προσπαθεί, και με κλειστή οθόνη. Κράτα το Bluetooth ανοιχτό.",
                    "SIMA keeps trying, also with the screen off. Keep Bluetooth on.")
                else tr("Το ότι το έλαβε ένα κινητό δεν σημαίνει ότι το είδε άνθρωπος.", "A phone receiving it does not mean a person saw it."), colour = Color.White.copy(alpha = 0.9f),
            )
            val p = i?.position
            Body(
                when {
                    p == null && sos.sharing == LocationSharing.NONE -> tr("Χωρίς θέση, όπως διάλεξες.", "Without location, as you chose.")
                    p == null -> tr("Χωρίς θέση ακόμα. Θα σταλεί μόλις βρεθεί.", "No location yet. It is sent as soon as it is found.")
                    else -> tr("Θέση που στάλθηκε: ±${p.accuracyM} μ, ", "Location sent: ±${p.accuracyM} m, ") + ageText(state.now - p.time)
                }, colour = Color.White.copy(alpha = 0.9f),
            )
        }
        if (sos.incidentId != null && state.bluetooth == TransportState.OFF) Panel {
            Text(tr("Το Bluetooth είναι κλειστό", "Bluetooth is off"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            Body(tr("Χωρίς αυτό, το σήμα δεν φτάνει στα κοντινά κινητά.", "Without it, the signal does not reach nearby phones."))
            BigButton(tr("Άνοιξε το Bluetooth", "Turn on Bluetooth"), { context.open(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }, colour = Signal.sos)
        }
        i?.reactions?.filter { it.status != ResponseStatus.WITHDRAWN }?.takeIf { it.isNotEmpty() }?.let { list ->
            Panel {
                Text(tr("Απαντήσεις", "Answers"), style = MaterialTheme.typography.titleMedium)
                for (r in list.sortedByDescending { it.status.code }) Body(
                    when (r.status) {
                        ResponseStatus.ON_THE_WAY -> tr("Κάποιος λέει ότι έρχεται", "Somebody says they are coming") +
                            (r.etaMinutes?.let { tr(", σε περίπου $it λεπτά", ", in about $it minutes") } ?: "")
                        ResponseStatus.OFFERING -> tr("Κάποιος προσφέρεται να βοηθήσει", "Somebody offers to help")
                        ResponseStatus.ASSISTED -> tr("Κάποιος λέει ότι σε βοήθησε", "Somebody says they helped you")
                        else -> tr("Κάποιος το είδε", "Somebody saw it")
                    } + " · " + ageText(state.now - r.at),
                )
                Body(tr("Οι εθελοντές δηλώνουν μόνοι τους ότι βοηθούν. Η SIMA δεν έχει ελέγξει ποιοι είναι.",
                    "Volunteers sign up themselves. SIMA has not checked who they are."), soft = true)
                if (i.confirmedAt == null) SoftButton(tr("Ναι, ήρθε βοήθεια", "Yes, help arrived"), { engine.confirmHelpArrived() })
                else Body(tr("Επιβεβαίωσες ότι ήρθε βοήθεια.", "You confirmed that help arrived."))
            }
        }
        BigButton(tr("Είμαι καλά, σταμάτα το σήμα", "I am fine, stop my signal"), { engine.cancelSos(CancelReason.RESOLVED) }, colour = Signal.safe)
        Text(
            tr("Στάλθηκε κατά λάθος", "Sent by mistake"),
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { engine.cancelSos(CancelReason.MISTAKE) }.padding(12.dp),
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Title(tr("Αν έχεις σήμα κινητής", "If you have mobile signal"))
        SoftButton(tr("Κλήση 112", "Call 112"), { context.open(SmsChannel.dial112()) }, icon = R.drawable.ic_phone, tint = Signal.sos)
        Sms112(state.prefs.drill) { engine.sms112Own() }
        if (state.prefs.contacts.isNotEmpty()) Panel {
            Text(tr("SMS στους δικούς σου", "SMS to your people"), style = MaterialTheme.typography.titleMedium)
            for (c in state.prefs.contacts) Body(
                c.name + ": " + when (state.sms[c.number]) {
                    SmsState.SENDING -> tr("στέλνεται", "sending")
                    SmsState.SENT -> tr("έφυγε από το κινητό σου", "left your phone")
                    SmsState.DELIVERED -> tr("παραδόθηκε στο κινητό του", "delivered to their phone")
                    SmsState.FAILED -> tr("δεν στάλθηκε", "not sent")
                    null -> tr("δεν έχει σταλεί", "not sent yet")
                },
            )
            SoftButton(tr("Στείλε SMS", "Send SMS"), {
                if (Permissions.sms(context)) engine.sendSms()
                else context.open(SmsChannel.composer(state.prefs.contacts.map { it.number }, engine.smsText()))
            })
        }
        Panel {
            Text(tr("Αν έχεις ίντερνετ", "If you have internet"), style = MaterialTheme.typography.titleMedium)
            Body(tr("Στείλε το ίδιο μήνυμα, με τη θέση σου, σε όποιον θέλεις με Viber, WhatsApp, Messenger ή email.",
                "Send the same message, with your location, to anyone you choose by WhatsApp, Viber, Messenger or email."), soft = true)
            SoftButton(tr("Στείλε με άλλη εφαρμογή", "Send with another app"), {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, engine.smsText())
                context.open(Intent.createChooser(send, tr("Στείλε με", "Send with")))
            })
        }
        // Someone hiding from a person is not asked for a floor and is never made to beep.
        val findable = !sos.discreet && Category.of(sos.category)?.sensitive != true
        if (findable) Title(tr("Βοήθησε να σε βρουν", "Help them find you"))
        if (findable) Panel {
            Text(tr("Σε ποιον όροφο είσαι;", "Which floor are you on?"), style = MaterialTheme.typography.titleMedium)
            Body(
                sos.floor?.let { tr("Στάλθηκε: ", "Sent: ") + floorText(it) + tr(". Πάτα άλλον αν άλλαξε.", ". Tap another if it changed.") }
                    ?: tr("Σε πολυκατοικία βοηθά όποιον έρχεται να σε βρει.", "In a block of flats it helps whoever comes to find you."),
                soft = true,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (f in -1..12) {
                    val label = when (f) { -1 -> tr("Υπόγειο", "Basement"); 0 -> tr("Ισόγειο", "Ground"); else -> "$f" }
                    Choice(label, f == sos.floor) { engine.setFloor(f) }
                }
            }
        }
        if (findable) Panel {
            Text(tr("Πόσοι είστε που χρειάζεστε βοήθεια;", "How many of you need help?"), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (n in 1..6) Choice(if (n == 6) "6+" else "$n", n == sos.people) { engine.setPeople(n) }
            }
        }
        if (findable) {
            val loud by engine.siren.on.collectAsState()
            Panel {
                Text(tr("Να σε βρουν από τον ήχο", "Let them find you by sound"), style = MaterialTheme.typography.titleMedium)
                Body(tr("Το κινητό σφυρίζει δυνατά τρεις φορές και αναβοσβήνει ο φακός, ξανά και ξανά. Άνοιξέ το όταν ακούς ανθρώπους κοντά: σε συντρίμμια, πίσω από πόρτα, σε άλλον όροφο.",
                    "The phone beeps loudly three times and the torch flashes, again and again. Turn it on when you hear people near you: under debris, behind a door, on another floor."), soft = true)
                if (loud) BigButton(tr("Σταμάτα τον ήχο", "Stop the sound"), { engine.siren.stop() })
                else SoftButton(tr("Σφύριξε και αναβόσβησε", "Beep and flash"), { engine.siren.start() })
            }
        }
    }
}

@Composable
fun IncidentsScreen(state: UiState, go: (Screen) -> Unit, back: () -> Unit) {
    Page(tr("Σήματα", "Signals"), back) {
        val shown = state.incidents.filter { it.cancelled == null && !(it.mine && it.root.type == MessageType.INCIDENT) }
        if (shown.isEmpty()) {
            Body(tr("Δεν έχει φτάσει κανένα σήμα. Μόλις φτάσει κάποιο, θα το δεις εδώ, ακόμα και χωρίς ίντερνετ.",
                "No signal has arrived. When one does, it appears here, even without internet."), soft = true)
        }
        for (i in shown.sortedWith(compareBy({ it.root.priority }, { -it.root.createdAt }))) {
            LinkRow(i.title(), incidentLine(i, state), i.colour()) { go(Screen.Detail(i.id)) }
        }
    }
}

@Composable
fun DetailScreen(id: MessageId, state: UiState, go: (Screen) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val engine = context.engine
    val i = state.incidents.firstOrNull { it.id == id }
    if (i == null) {
        Page(tr("Σήμα", "Signal"), back) { Body(tr("Αυτό το σήμα έληξε.", "This signal has expired.")) }
        return
    }
    val call = i.root.type == MessageType.INCIDENT
    LaunchedEffect(id) { engine.lookAround() }
    Page(i.title(), back) {
        i.cancelled?.let {
            Notice(
                if (it == CancelReason.RESOLVED) tr("Έληξε: ο αποστολέας λέει ότι είναι καλά.", "Over: the sender says they are fine.")
                else tr("Ο αποστολέας απέσυρε το σήμα.", "The sender withdrew the signal."),
            )
        }
        Panel {
            Fact(tr("Στάλθηκε", "Sent"), clockTime(i.root.createdAt) + ", " + ageText(state.now - i.root.createdAt))
            val p = i.position
            if (p == null) Fact(tr("Θέση", "Location"), tr("δεν δόθηκε", "not given")) else {
                engine.distanceTo(p)?.let { d ->
                    val direction = state.position?.let { ", " + compass(Geo.bearing(it, p)) } ?: ""
                    Fact(tr("Απόσταση", "Distance"), tr("περίπου ", "about ") + distanceText(d) + direction)
                }
                Fact(tr("Ακρίβεια θέσης", "Location accuracy"), "±" + (if (p.accuracyM < 950) tr("${p.accuracyM} μ", "${p.accuracyM} m") else distanceText(p.accuracyM.toDouble())) + (if (i.root.approximate) tr(", σκόπιμα κατά προσέγγιση", ", approximate on purpose") else ""))
                Fact(tr("Τελευταία θέση", "Last position"), ageText(state.now - p.time))
            }
            i.floor?.let { Fact(tr("Όροφος", "Floor"), floorText(it)) }
            i.people?.let { Fact(tr("Άτομα", "People"), peopleText(it)) }
            i.battery?.let { Fact(tr("Μπαταρία του κινητού", "Phone battery"), "$it%" + if (it <= 15) tr(", σχεδόν άδεια", ", almost empty") else "") }
            Fact(
                tr("Πώς έφτασε", "How it arrived"),
                if (i.direct) tr("απευθείας από τον αποστολέα", "directly from the sender")
                else tr("μέσω άλλων κινητών, ${i.hop} άλματα", "through other phones, ${i.hop} hops"),
            )
            Fact(tr("Λήγει", "Expires"), untilText(i.expiresAt - state.now))
        }
        when (i.root.type) {
            MessageType.HAZARD -> Notice(tr("Ανεπιβεβαίωτη αναφορά. Το έστειλε κάποιος κοντά, δεν το έχει ελέγξει καμία αρχή.",
                "Unverified report. Somebody nearby sent it; no authority has checked it."))
            MessageType.SAFE -> Notice(tr("Ίσχυε τη στιγμή που στάλθηκε. Δεν αποδεικνύει ότι ισχύει τώρα.",
                "It was true when it was sent. It does not prove that it is true now."))
            else -> if (i.root.category == Category.SOS || i.root.category == null) Notice(
                tr("Δεν ξέρουμε τι συμβαίνει. Κάλεσε το 112. Μην πας μόνος και μην έρθεις σε αντιπαράθεση με κανέναν.",
                    "We do not know what is happening. Call 112. Do not go alone and do not confront anybody."),
            )
        }
        if (i.position != null) SoftButton(tr("Δες το στον χάρτη", "Show on the map"), { go(Screen.Map(i.id)) })
        if (call && !i.mine && i.cancelled == null && i.root.category?.sensitive != true) {
            SoftButton(tr("Βρες το κινητό του από κοντά", "Find their phone up close"), { go(Screen.Find(i.id)) })
        }
        if (i.mine && i.cancelled == null) {
            SoftButton(tr("Απόσυρέ το", "Withdraw it"), { if (i.root.type == MessageType.SAFE) engine.withdrawSafe() else engine.withdrawHazard(i.id); back() })
        }
        if (call && !i.mine && i.cancelled == null) Respond(i, state)
    }
}

/**
 * Opens the SMS app with a ready text to 112; the person reads it and presses send. Never in an
 * exercise: a test must not reach the emergency services.
 */
@Composable
private fun Sms112(drill: Boolean, text: () -> String) {
    val context = LocalContext.current
    if (drill) Body(tr("Σε άσκηση δεν προτείνεται SMS στο 112.", "In an exercise there is no SMS to 112."), soft = true)
    else SoftButton(tr("SMS στο 112, με έτοιμο κείμενο", "SMS to 112, text ready"), {
        context.open(SmsChannel.composer(listOf("112"), text()))
    })
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    val size = Modifier.heightIn(min = 52.dp).widthIn(min = 64.dp)
    if (selected) androidx.compose.material3.Button(onClick, size) { Text(label) }
    else androidx.compose.material3.OutlinedButton(onClick, size) { Text(label) }
}

@Composable
private fun Fact(name: String, value: String) = Column {
    Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
}

@Composable
private fun Respond(i: Incident, state: UiState) {
    val context = LocalContext.current
    val engine = context.engine
    val others = i.reactions.count { !it.mine && it.status in listOf(ResponseStatus.OFFERING, ResponseStatus.ON_THE_WAY, ResponseStatus.ASSISTED) }
    val mine = i.reactions.firstOrNull { it.mine }?.status
    if (others > 0) Body(tr("Έχουν προσφερθεί ήδη: $others", "Already offered to help: $others"))
    if (i.confirmedAt != null) Body(tr("Ο αποστολέας επιβεβαίωσε ότι ήρθε βοήθεια.", "The sender confirmed that help arrived."))
    BigButton(tr("Κλήση 112", "Call 112"), { context.open(SmsChannel.dial112()) })
    Sms112(i.root.drill || state.prefs.drill) { engine.sms112For(i) }
    if (!state.prefs.volunteer) {
        Body(tr("Για να απαντήσεις, δήλωσε εθελοντής. Δεν χρειάζεται εγγραφή και το αλλάζεις όποτε θέλεις.",
            "To answer, become a volunteer. No registration, and you can change it any time."), soft = true)
        SoftButton(tr("Θέλω να βοηθάω", "I want to help"), { engine.change { it.copy(volunteer = true) } })
        return
    }
    when (mine) {
        null, ResponseStatus.SEEN, ResponseStatus.WITHDRAWN -> {
            BigButton(tr("Μπορώ να βοηθήσω", "I can help"), { engine.respond(i.id, ResponseStatus.OFFERING) }, colour = Signal.safe)
        }
        ResponseStatus.OFFERING -> {
            Body(tr("Είπες ότι μπορείς να βοηθήσεις. Αν ξεκινάς, σε πόση ώρα φτάνεις;", "You offered to help. If you are setting off, how long will it take?"))
            Body(tr("Μαζί στέλνεται και η θέση σου, για να βλέπει από πού έρχεσαι. Τη βλέπει κάθε κινητό που έχει το σήμα.",
                "Your location goes with it, so they can see where you are coming from. Every phone that has the signal sees it."), soft = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (m in listOf(5, 15, 30)) SoftButton(tr("$m λ", "$m min"), { engine.respond(i.id, ResponseStatus.ON_THE_WAY, m) }, Modifier.weight(1f))
            }
        }
        ResponseStatus.ON_THE_WAY -> {
            Body(tr("Ο αποστολέας βλέπει ότι έρχεσαι.", "The sender sees that you are coming."))
            BigButton(tr("Έδωσα βοήθεια", "I gave help"), { engine.respond(i.id, ResponseStatus.ASSISTED) }, colour = Signal.safe)
        }
        ResponseStatus.ASSISTED -> Body(tr("Δήλωσες ότι βοήθησες. Μόνο ο αποστολέας μπορεί να το επιβεβαιώσει.", "You said you helped. Only the sender can confirm it."))
    }
    if (mine == ResponseStatus.OFFERING || mine == ResponseStatus.ON_THE_WAY) {
        SoftButton(tr("Δεν μπορώ τελικά", "I cannot after all"), { engine.respond(i.id, ResponseStatus.WITHDRAWN) })
    }
}

@Composable
fun SafeScreen(state: UiState, back: () -> Unit) {
    val engine = LocalContext.current.engine
    var sharing by remember { mutableStateOf(LocationSharing.APPROXIMATE) }
    Page(tr("Είμαι ασφαλής", "I am safe"), back) {
        val own = state.ownSafe
        if (own != null) {
            Notice(tr("Δήλωσες ότι είσαι ασφαλής στις ${clockTime(own.root.createdAt)}. Σβήνει μόνο του στις ${clockTime(own.expiresAt)}.",
                "You reported safe at ${clockTime(own.root.createdAt)}. It disappears by itself at ${clockTime(own.expiresAt)}."))
            BigButton(tr("Ανανέωσέ το", "Renew it"), { engine.declareSafe(sharing) }, colour = Signal.safe)
            SoftButton(tr("Απόσυρέ το", "Withdraw it"), { engine.withdrawSafe() })
        } else {
            if (state.prefs.sos != null) Notice(tr("Το σήμα βοήθειάς σου είναι ακόμα ανοιχτό. Με αυτό το κουμπί σταματά, και οι γύρω μαθαίνουν ότι είσαι καλά.",
                "Your call for help is still open. This button stops it, and people around learn that you are fine."))
            Body(tr("Τα κοντινά κινητά μαθαίνουν ότι κάποιος στην περιοχή είναι καλά. Δεν στέλνεται το όνομά σου. Ισχύει για 6 ώρες.",
                "Nearby phones learn that somebody in the area is fine. Your name is not sent. It lasts 6 hours."))
            Title(tr("Να σταλεί η θέση σου;", "Send your location?"))
            Panel { SharingChoices(sharing) { sharing = it } }
            BigButton(
                if (state.prefs.sos != null) tr("Είμαι ασφαλής, σταμάτα το σήμα", "I am safe, stop my signal") else tr("Είμαι ασφαλής", "I am safe"),
                { engine.declareSafe(sharing); back() }, colour = Signal.safe,
            )
        }
    }
}

@Composable
fun HazardScreen(state: UiState, back: () -> Unit) {
    val engine = LocalContext.current.engine
    LaunchedEffect(Unit) { engine.locator.request(60) }
    val kinds = listOf(
        Category.FIRE, Category.FLOOD, Category.COLLAPSE, Category.EARTHQUAKE, Category.ROAD_ACCIDENT, Category.OTHER,
    )
    var chosen by remember { mutableStateOf<Category?>(null) }
    val usable = state.position != null && state.now - state.position.time < 1800
    Page(tr("Ανάφερε κίνδυνο", "Report a danger"), back) {
        Body(tr("Στέλνεται στα κοντινά κινητά ως ανεπιβεβαίωτη αναφορά, με τη θέση που βρίσκεσαι τώρα.",
            "Goes to nearby phones as an unverified report, with your position right now."))
        Panel { for (c in kinds) Choice(c.label(), null, chosen == c) { chosen = c } }
        if (!usable) Body(tr("Περιμένω τη θέση σου. Χωρίς θέση, η αναφορά δεν βοηθά κανέναν.", "Waiting for your position. Without it the report helps nobody."), soft = true)
        BigButton(tr("Στείλε την αναφορά", "Send the report"), { engine.reportHazard(chosen!!, true); back() }, enabled = chosen != null && usable, colour = Signal.hazard)
    }
}
