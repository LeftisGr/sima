package app.blacktree.sima

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Tells test users that a newer release is on the download page. One small file, read at most every six
 * hours while the app is open, and only when there is internet. Nothing about the phone is sent with it,
 * and the app never installs anything itself: the person opens the page and decides.
 */
object Updates {
    const val PAGE = "https://blacktree.app/sima"
    private val _newer = MutableStateFlow<String?>(null)
    val newer: StateFlow<String?> = _newer
    @Volatile private var checkedAt = 0L

    suspend fun check() = withContext(Dispatchers.IO) {
        if (BuildConfig.PLAY) return@withContext
        val now = System.currentTimeMillis()
        if (now - checkedAt < 6 * 3_600_000L) return@withContext
        checkedAt = now
        runCatching {
            val c = URL("$PAGE/version.json").openConnection() as HttpURLConnection
            c.connectTimeout = 8_000
            c.readTimeout = 8_000
            c.useCaches = false
            try {
                val j = JSONObject(c.inputStream.use { String(it.readBytes()) })
                if (j.getInt("versionCode") > BuildConfig.VERSION_CODE) _newer.value = j.getString("versionName")
            } finally {
                c.disconnect()
            }
        }.onFailure { checkedAt = 0L } // No internet: try again next time the screen opens.
    }
}

/** A quiet line, shown only when a newer release exists. */
@Composable
fun UpdateNotice() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { Updates.check() }
    val version by Updates.newer.collectAsState()
    val v = version ?: return
    Text(
        tr("Υπάρχει νεότερη έκδοση ($v). Πάτησε για να την κατεβάσεις.", "A newer release ($v) is out. Tap to download it."),
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Button) { context.open(Intent(Intent.ACTION_VIEW, Uri.parse(Updates.PAGE))) }.padding(16.dp),
        style = MaterialTheme.typography.bodyMedium,
    )
}
