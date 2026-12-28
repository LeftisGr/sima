package app.blacktree.sima

import android.os.SystemClock
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.blacktree.sima.core.MessageId
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Hot and cold with the Bluetooth signal of the phone that asked for help. GPS cannot tell a floor or
 * a flat; signal strength can tell a helper whether they are getting closer. It is a trend, not a
 * distance: walls, bodies and the way the phone is held change it a lot.
 */
@Composable
fun FindScreen(id: MessageId, state: UiState, back: () -> Unit) {
    val engine = LocalContext.current.engine
    val i = state.incidents.firstOrNull { it.id == id }
    val sightings by engine.sightings.collectAsState()
    var clock by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); clock = SystemClock.elapsedRealtime() } }
    // The value five seconds ago, to say whether the signal grows or fades.
    val past = remember { ArrayDeque<Pair<Long, Double>>() }
    val s = sightings[id.value.toInt()]?.takeIf { clock - it.at < 8_000 }
    if (s != null && (past.isEmpty() || past.last().first != s.at)) {
        past.addLast(s.at to s.rssi)
        while (past.size > 1 && s.at - past.first().first > 6_000) past.removeFirst()
    }
    val trend = past.firstOrNull()?.takeIf { s != null && s.at - it.first >= 3_000 }?.let { s!!.rssi - it.second }

    Page(tr("Βρες το κινητό", "Find the phone"), back) {
        if (i == null || i.cancelled != null) {
            Body(tr("Αυτό το σήμα έκλεισε.", "This signal has ended."))
            return@Page
        }
        Panel {
            Text(
                when {
                    s == null -> tr("Δεν ακούγεται τώρα", "Not heard right now")
                    s.rssi > -60 -> tr("Πολύ κοντά, λίγα μέτρα", "Very close, a few metres")
                    s.rssi > -75 -> tr("Κοντά", "Close")
                    s.rssi > -88 -> tr("Πιο μακριά", "Further away")
                    else -> tr("Πολύ αδύναμο", "Very weak")
                },
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
            )
            LinearProgressIndicator(
                progress = { s?.let { ((it.rssi + 100) / 60).toFloat().coerceIn(0.02f, 1f) } ?: 0f },
                Modifier.fillMaxWidth().height(18.dp),
            )
            Body(
                when {
                    trend == null -> ""
                    trend > 3 -> tr("Δυναμώνει: πας σωστά.", "Getting stronger: right way.")
                    trend < -3 -> tr("Αδυναμώνει: γύρνα πίσω.", "Getting weaker: turn back.")
                    else -> tr("Ίδιο περίπου.", "About the same.")
                },
            )
            if (s != null) Body("${s.rssi.roundToInt()} dBm", soft = true)
        }
        i.floor?.let { Notice(tr("Είπε ότι είναι: ", "They said they are on: ") + floorText(it)) }
        Body(
            if (s == null) tr("Πήγαινε προς τη θέση του σήματος ή στον όροφο που είπε. Το Bluetooth φτάνει μερικές δεκάδες μέτρα, λιγότερο μέσα από τοίχους. Χρειάζεται SIMA 0.1.2 ή νεότερη στο κινητό του.",
                "Go towards the signal's location or the floor they said. Bluetooth reaches some tens of metres, less through walls. Their phone needs SIMA 0.1.2 or newer.")
            else tr("Περπάτα αργά και στάσου λίγα δευτερόλεπτα σε κάθε σημείο. Κράτα το κινητό μπροστά σου: το σώμα σου κόβει το σήμα. Δοκίμασε σε κάθε όροφο, κοντά στις πόρτες. Φώναξε, και ζήτα του να πατήσει «Σφύριξε και αναβόσβησε».",
                "Walk slowly and stop a few seconds at each spot. Hold the phone in front of you: your body blocks the signal. Try each floor, near the doors. Call out, and ask them to press “Beep and flash”."),
            soft = true,
        )
        Body(tr("Η ένδειξη δείχνει αν πλησιάζεις, όχι ακριβή απόσταση. Κάλεσε το 112 και μην μπεις μόνος σε επικίνδυνο κτίριο.",
            "It shows whether you are getting closer, not an exact distance. Call 112 and do not enter a dangerous building alone."), soft = true)
    }
}
