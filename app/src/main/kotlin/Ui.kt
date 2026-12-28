package app.blacktree.sima

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One meaning per colour, the same on the map, in lists and on buttons. */
object Signal {
    val sos = Color(0xFFE03131)
    val assist = Color(0xFFEE7D1C)
    val hazard = Color(0xFF7048E8)
    val safe = Color(0xFF1F9D57)
}

private val light = lightColorScheme(
    primary = Color(0xFF0F2536), onPrimary = Color.White,
    background = Color(0xFFF1F4F7), onBackground = Color(0xFF111A22),
    surface = Color.White, onSurface = Color(0xFF111A22),
    surfaceVariant = Color(0xFFE6EBF0), onSurfaceVariant = Color(0xFF5A6672),
    outline = Color(0xFFD5DCE3), error = Signal.sos,
    secondaryContainer = Color(0xFFE2ECF8), onSecondaryContainer = Color(0xFF0F2536),
)

private val dark = darkColorScheme(
    primary = Color(0xFFCFE0EE), onPrimary = Color(0xFF0F2536),
    background = Color(0xFF0B1117), onBackground = Color(0xFFECF0F3),
    surface = Color(0xFF151E26), onSurface = Color(0xFFECF0F3),
    surfaceVariant = Color(0xFF202B35), onSurfaceVariant = Color(0xFFAAB6C0),
    outline = Color(0xFF33414D), error = Color(0xFFFF8A80),
    secondaryContainer = Color(0xFF1C3248), onSecondaryContainer = Color(0xFFDCE9F5),
)

/** A soft lift for cards; invisible in the dark, where the lighter surface does the job. */
fun Modifier.card(shape: Shape = RoundedCornerShape(22.dp), elevation: Int = 3) =
    shadow(elevation.dp, shape, ambientColor = Color(0x22000000), spotColor = Color(0x33000000)).clip(shape)

@Composable
fun SimaTheme(content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) dark else light,
        typography = base.copy(
            headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp),
            headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
            titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold),
            titleMedium = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
            bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 24.sp),
            bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
            labelLarge = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        ),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
    }
}

/** A scrolling page with a title and a back button. Text may be enlarged, so nothing is fixed. */
@Composable
fun Page(title: String, back: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (back == null) Spacer(Modifier.size(8.dp, 52.dp))
            else IconButton(back, Modifier.size(48.dp).card(CircleShape, 2).background(MaterialTheme.colorScheme.surface)) {
                Icon(painterResource(R.drawable.ic_back), tr("Πίσω", "Back"))
            }
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.widthIn(max = 640.dp).align(Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
        }
    }
}

@Composable
fun Body(text: String, soft: Boolean = false, modifier: Modifier = Modifier, colour: Color = Color.Unspecified) = Text(
    text, modifier, style = MaterialTheme.typography.bodyLarge,
    color = if (colour != Color.Unspecified) colour else if (soft) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
)

@Composable
fun Title(text: String) = Text(
    text, Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium,
)

@Composable
fun BigButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, colour: Color = MaterialTheme.colorScheme.primary,
    on: Color = if (colour == MaterialTheme.colorScheme.primary) MaterialTheme.colorScheme.onPrimary else Color.White,
    enabled: Boolean = true,
) = Button(
    onClick, modifier.fillMaxWidth().heightIn(min = 60.dp), enabled = enabled, shape = RoundedCornerShape(20.dp),
    colors = ButtonDefaults.buttonColors(containerColor = colour, contentColor = on),
    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
    elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp, pressedElevation = 0.dp),
) { Text(text, textAlign = TextAlign.Center) }

/** A quiet white button on a card, optionally with an icon in front. */
@Composable
fun SoftButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: Int? = null, tint: Color = Color.Unspecified) = Button(
    onClick, modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = enabled, shape = RoundedCornerShape(20.dp),
    colors = ButtonDefaults.buttonColors(
        containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface,
        disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
    ),
    border = if (isSystemInDarkTheme()) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
    elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp, pressedElevation = 0.dp),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
) {
    if (icon != null) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurface else tint)
        Spacer(Modifier.width(10.dp))
    }
    Text(text, textAlign = TextAlign.Center)
}

@Composable
fun Panel(modifier: Modifier = Modifier, colour: Color = MaterialTheme.colorScheme.surface, content: @Composable ColumnScope.() -> Unit) =
    Column(
        modifier.fillMaxWidth().card().background(colour).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
    )

/** Something the person has to know before going on. */
@Composable
fun Notice(text: String) = Panel(colour = MaterialTheme.colorScheme.secondaryContainer) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
}

@Composable
fun Toggle(title: String, detail: String?, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 60.dp)
        .toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = change).padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 16.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        detail?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Switch(on, null, enabled = enabled)
}

@Composable
fun Choice(title: String, detail: String?, selected: Boolean, choose: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(selected, role = Role.RadioButton, onClick = choose).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, null, Modifier.padding(end = 14.dp))
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        detail?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A row that leads somewhere, with an optional coloured dot. */
@Composable
fun LinkRow(title: String, detail: String?, dot: Color? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().card().background(MaterialTheme.colorScheme.surface)
        .clickable(onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 18.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (dot != null) {
        Box(Modifier.size(14.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(14.dp))
    }
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        detail?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun Gap(size: Int = 8) = Spacer(Modifier.height(size.dp))
