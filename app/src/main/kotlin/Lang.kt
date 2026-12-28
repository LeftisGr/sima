package app.blacktree.sima

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.blacktree.sima.core.Category
import app.blacktree.sima.core.CategoryGroup
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Greek on a Greek phone, English everywhere else, unless the person chose. */
object Lang {
    /** "el", "en", or empty to follow the phone. Not secret, so it lives outside the vault. */
    var choice by mutableStateOf("")
        private set

    val greek get() = if (choice.isEmpty()) Locale.getDefault().language == "el" else choice == "el"

    fun load(context: Context) {
        choice = context.getSharedPreferences("ui", Context.MODE_PRIVATE).getString("lang", "") ?: ""
    }

    fun set(context: Context, value: String) {
        choice = value
        context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putString("lang", value).apply()
        Notifier.createChannels(context)
    }
}

/** Both languages side by side, so that neither can be forgotten when a sentence changes. */
fun tr(el: String, en: String) = if (Lang.greek) el else en

fun clockTime(seconds: Long): String = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(seconds * 1000))

fun dateTime(seconds: Long): String = SimpleDateFormat("d/M HH:mm", Locale.ROOT).format(Date(seconds * 1000))

fun ageText(seconds: Long): String = when {
    seconds < 60 -> tr("μόλις τώρα", "just now")
    seconds < 3600 -> (seconds / 60).let { tr("πριν $it λεπτ" + if (it == 1L) "ό" else "ά", "$it min ago") }
    seconds < 86_400 -> (seconds / 3600).let { tr("πριν $it ώρ" + if (it == 1L) "α" else "ες", "$it h ago") }
    else -> (seconds / 86_400).let { tr("πριν $it μέρ" + if (it == 1L) "α" else "ες", "$it d ago") }
}

fun untilText(seconds: Long): String = when {
    seconds < 60 -> tr("τώρα", "now")
    seconds < 3600 -> (seconds / 60).let { tr("σε $it λεπτ" + if (it == 1L) "ό" else "ά", "in $it min") }
    else -> (seconds / 3600).let { tr("σε $it ώρ" + if (it == 1L) "α" else "ες", "in $it h") }
}

fun floorText(f: Int): String = when {
    f < -1 -> tr("Υπόγειο ${-f}", "Basement ${-f}")
    f == -1 -> tr("Υπόγειο", "Basement")
    f == 0 -> tr("Ισόγειο", "Ground floor")
    else -> tr("${f}ος όροφος", "Floor $f")
}

fun peopleText(n: Int): String = when {
    n >= 6 -> tr("6 ή περισσότερα άτομα", "6 or more people")
    n == 1 -> tr("1 άτομο", "1 person")
    else -> tr("$n άτομα", "$n people")
}

fun distanceText(m: Double): String = when {
    m < 950 -> ((m / 50).roundToInt() * 50).coerceAtLeast(50).let { tr("$it μ", "$it m") }
    m < 10_000 -> String.format(if (Lang.greek) Locale.GERMANY else Locale.US, "%.1f ", m / 1000) + tr("χλμ", "km")
    else -> "${(m / 1000).roundToInt()} " + tr("χλμ", "km")
}

fun compass(bearing: Double): String {
    val i = ((bearing + 22.5) / 45).toInt() % 8
    return if (Lang.greek) {
        listOf("βόρεια", "βορειοανατολικά", "ανατολικά", "νοτιοανατολικά", "νότια", "νοτιοδυτικά", "δυτικά", "βορειοδυτικά")[i]
    } else listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")[i]
}

fun Category.label(): String = when (this) {
    Category.NONE -> ""
    Category.SOS -> tr("Άμεση ανάγκη", "Urgent need")
    Category.EARTHQUAKE -> tr("Σεισμός", "Earthquake")
    Category.FIRE -> tr("Φωτιά", "Fire")
    Category.FLOOD -> tr("Πλημμύρα", "Flood")
    Category.COLLAPSE -> tr("Κατάρρευση κτιρίου", "Building collapse")
    Category.TRAPPED -> tr("Εγκλωβισμός", "Trapped")
    Category.EVACUATION -> tr("Βοήθεια για εκκένωση", "Help to evacuate")
    Category.CARDIAC -> tr("Καρδιά ή αναπνοή", "Heart or breathing")
    Category.INJURY -> tr("Σοβαρός τραυματισμός", "Severe injury")
    Category.UNCONSCIOUS -> tr("Απώλεια αισθήσεων", "Unconscious")
    Category.FIRST_AID -> tr("Πρώτες βοήθειες", "First aid")
    Category.MEDICAL_HELP -> tr("Ιατρική βοήθεια", "Medical help")
    Category.DOMESTIC_VIOLENCE -> tr("Ενδοοικογενειακή βία", "Domestic violence")
    Category.ATTACK -> tr("Σωματική επίθεση", "Physical attack")
    Category.THREAT -> tr("Απειλή ή εκφοβισμός", "Threat")
    Category.DANGER -> tr("Επικίνδυνη κατάσταση", "Dangerous situation")
    Category.STALKING -> tr("Παρακολούθηση ή παρενόχληση", "Stalking or harassment")
    Category.PERSONAL_DANGER -> tr("Κινδυνεύω τώρα", "I am in danger")
    Category.MISSING_PERSON -> tr("Αγνοούμενος", "Missing person")
    Category.ROAD_ACCIDENT -> tr("Τροχαίο", "Road accident")
    Category.WATER -> tr("Νερό", "Water")
    Category.FOOD -> tr("Τρόφιμα", "Food")
    Category.SHELTER -> tr("Στέγη", "Shelter")
    Category.OTHER -> tr("Άλλη ανάγκη", "Something else")
}

fun CategoryGroup.label(): String = when (this) {
    CategoryGroup.GENERAL -> tr("Γενικά", "General")
    CategoryGroup.DISASTER -> tr("Φυσική καταστροφή", "Natural disaster")
    CategoryGroup.MEDICAL -> tr("Υγεία", "Medical")
    CategoryGroup.PERSONAL -> tr("Προσωπική ασφάλεια", "Personal safety")
    CategoryGroup.OTHER -> tr("Άλλη βοήθεια", "Other help")
}
