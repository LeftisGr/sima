package app.blacktree.sima

import android.app.ActivityManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.blacktree.sima.core.MessageId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.MathContext

sealed interface Screen {
    data object Home : Screen
    data object Help : Screen
    data object Personal : Screen
    data object Active : Screen
    data object Incidents : Screen
    data class Detail(val id: MessageId) : Screen
    data class Find(val id: MessageId) : Screen
    data class Map(val focus: MessageId? = null) : Screen
    data object Safe : Screen
    data object Hazard : Screen
    data object Settings : Screen
    data object Contacts : Screen
    data object Regions : Screen
    data object Status : Screen
    data object How : Screen
    data object Discreet : Screen
    data object History : Screen
    data object About : Screen
    data object Cover : Screen
}

class MainActivity : ComponentActivity() {
    private val stack = mutableStateListOf<Screen>(Screen.Home)

    /** The calculator covers everything until the code is typed. */
    private var covered by mutableStateOf(true)

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        enableEdgeToEdge()
        openFrom(intent)
        setContent {
            val state by engine.state.collectAsState()
            val disguised = state.prefs.discreet.enabled && state.prefs.discreet.disguise
            SimaTheme {
                when {
                    // Before the settings are read nobody knows whether SIMA may show itself.
                    !state.loaded -> Box(Modifier.fillMaxSize())
                    !state.prefs.onboarded -> Onboarding(state)
                    (disguised && covered) || stack.last() == Screen.Cover -> Calculator(
                        code = state.prefs.discreet.code,
                        open = { covered = false; stack.remove(Screen.Cover) },
                        send = { engine.sendDiscreet() },
                        leave = { if (disguised) moveTaskToBack(true) else stack.remove(Screen.Cover) },
                    )
                    else -> Screens(state)
                }
            }
            SideEffect { protect(state.prefs.discreet.enabled, disguised) }
        }
    }

    /** With discreet mode on, the recent-apps list shows no picture and, if disguised, another name. */
    private fun protect(discreet: Boolean, disguised: Boolean) {
        if (discreet) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val name = if (disguised) tr("Αριθμομηχανή", "Calculator") else "SIMA"
        @Suppress("DEPRECATION")
        setTaskDescription(
            if (Build.VERSION.SDK_INT >= 33) ActivityManager.TaskDescription.Builder().setLabel(name)
                .setIcon(if (disguised) R.mipmap.ic_calculator else R.mipmap.ic_launcher).build()
            else ActivityManager.TaskDescription(name),
        )
    }

    @Composable
    private fun Screens(state: UiState) {
        fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
        fun go(s: Screen) {
            // The active signal replaces the screens that led to it.
            if (s == Screen.Active) { stack.clear(); stack += Screen.Home }
            stack += s
        }
        BackHandler(stack.size > 1) { back() }
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                when (val s = stack.last()) {
                    Screen.Home, Screen.Cover -> HomeScreen(state, ::go)
                    Screen.Help -> HelpScreen(state, ::go, ::back)
                    Screen.Personal -> PersonalScreen(state, ::go, ::back)
                    Screen.Active -> ActiveScreen(state, ::back)
                    Screen.Incidents -> IncidentsScreen(state, ::go, ::back)
                    is Screen.Detail -> DetailScreen(s.id, state, ::go, ::back)
                    is Screen.Find -> FindScreen(s.id, state, ::back)
                    is Screen.Map -> MapScreen(s.focus, state, ::go, ::back)
                    Screen.Safe -> SafeScreen(state, ::back)
                    Screen.Hazard -> HazardScreen(state, ::back)
                    Screen.Settings -> SettingsScreen(state, ::go, ::back)
                    Screen.Contacts -> ContactsScreen(state, ::back)
                    Screen.Regions -> RegionsScreen(::back)
                    Screen.Status -> StatusScreen(state, ::back)
                    Screen.How -> HowScreen(state, ::go, ::back)
                    Screen.Discreet -> DiscreetScreen(state, ::go, ::back)
                    Screen.History -> HistoryScreen(state, ::back)
                    Screen.About -> AboutScreen(::back)
                }
            }
            // One tap away from every screen, for whoever set the discreet mode up.
            if (state.prefs.discreet.enabled) SoftButton(
                tr("Γρήγορη έξοδος", "Quick exit"),
                {
                    covered = true
                    stack.clear()
                    stack += Screen.Home
                    if (!state.prefs.discreet.disguise) stack += Screen.Cover
                },
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp).padding(bottom = 16.dp),
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    private fun openFrom(intent: Intent?) {
        val id = intent?.action?.takeIf { it.startsWith("open:") }?.let { runCatching { MessageId.parse(it.drop(5)) }.getOrNull() } ?: return
        stack.clear()
        stack += Screen.Home
        stack += if (engine.state.value.prefs.sos?.incidentId == id.value) Screen.Active else Screen.Detail(id)
    }

    override fun onStart() {
        super.onStart()
        engine.setVisible(true)
        if (engine.state.value.prefs.onboarded) engine.locator.request(120)
    }

    override fun onStop() {
        super.onStop()
        engine.setVisible(false)
        covered = true
        stack.remove(Screen.Cover)
    }
}

/**
 * A working calculator. Holding "=" for two seconds sends the discreet signal. The answer looks
 * like ordinary calculator output: "0," means sent, "Σφάλμα" means that no channel was available.
 */
@Composable
fun Calculator(code: String, open: () -> Unit, send: () -> Boolean, leave: () -> Unit) {
    val comma = if (Lang.greek) "," else "."
    var shown by remember { mutableStateOf("0") }
    var stored by remember { mutableStateOf<BigDecimal?>(null) }
    var operation by remember { mutableStateOf<Char?>(null) }
    var fresh by remember { mutableStateOf(true) }
    BackHandler(onBack = leave)

    fun number() = shown.replace(comma, ".").trimEnd('.').toBigDecimalOrNull() ?: BigDecimal.ZERO
    fun format(v: BigDecimal): String {
        val rounded = v.round(MathContext(10)).stripTrailingZeros()
        val plain = rounded.toPlainString()
        return (if (plain.length > 14) rounded.toString() else plain).replace(".", comma)
    }

    fun compute(): String? {
        val a = stored ?: return null
        val b = number()
        return runCatching {
            format(
                when (operation) {
                    '+' -> a + b
                    '−' -> a - b
                    '×' -> a * b
                    '÷' -> a.divide(b, MathContext.DECIMAL64)
                    else -> b
                },
            )
        }.getOrElse { tr("Σφάλμα", "Error") }
    }

    fun press(k: String) {
        when {
            k == "C" -> { shown = "0"; stored = null; operation = null; fresh = true }
            k == "⌫" -> { shown = if (fresh || shown.length <= 1) "0" else shown.dropLast(1) }
            k == comma -> { if (fresh) { shown = "0$comma"; fresh = false } else if (comma !in shown) shown += comma }
            k[0].isDigit() -> {
                if (fresh || shown == "0") { shown = k; fresh = false } else if (shown.length < 14) shown += k
            }
            k == "%" -> { shown = format(number().divide(BigDecimal(100), MathContext.DECIMAL64)); fresh = true }
            k == "=" -> {
                if (code.length >= 4 && operation == null && shown == code) return open()
                compute()?.let { shown = it }
                stored = null
                operation = null
                fresh = true
            }
            else -> {
                if (operation != null && !fresh) compute()?.let { shown = it }
                stored = number()
                operation = k[0]
                fresh = true
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF101214)).safeDrawingPadding().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            shown, Modifier.weight(1.4f).fillMaxWidth().padding(16.dp), color = Color.White, textAlign = TextAlign.End,
            fontSize = if (shown.length > 9) 38.sp else 58.sp, fontWeight = FontWeight.Light, maxLines = 2,
        )
        val rows = listOf(
            listOf("C", "⌫", "%", "÷"), listOf("7", "8", "9", "×"), listOf("4", "5", "6", "−"),
            listOf("1", "2", "3", "+"), listOf("0", comma, "="),
        )
        for (row in rows) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (k in row) Key(
                k, Modifier.weight(if (k == "0") 2.08f else 1f),
                held = if (k != "=") null else ({
                    shown = if (send()) "0$comma" else tr("Σφάλμα", "Error")
                    stored = null
                    operation = null
                    fresh = true
                }),
            ) { press(k) }
        }
    }
}

@Composable
private fun Key(label: String, modifier: Modifier, held: (() -> Unit)?, press: () -> Unit) {
    val colour = when {
        label == "=" -> Color(0xFFE08A2B)
        label[0].isDigit() || label == "," || label == "." -> Color(0xFF2A2E32)
        else -> Color(0xFF3D4348)
    }
    val currentPress by rememberUpdatedState(press)
    val currentHeld by rememberUpdatedState(held)
    val scope = rememberCoroutineScope()
    Box(
        modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).background(colour)
            .semantics { role = Role.Button; onClick { currentPress(); true } }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    var done = false
                    val job = scope.launch {
                        delay(2_000)
                        currentHeld?.let { done = true; it() }
                    }
                    val up = waitForUpOrCancellation()
                    job.cancel()
                    if (up != null && !done) currentPress()
                }
            },
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Color.White, fontSize = 28.sp) }
}
