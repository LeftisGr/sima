package app.blacktree.sima

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.blacktree.sima.core.MessageId
import app.blacktree.sima.core.MessageType
import app.blacktree.sima.core.Priority
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource

private const val MARKERS = "sima-markers"
private const val ME = "sima-me"

@Composable
fun MapScreen(focus: MessageId?, state: UiState, go: (Screen) -> Unit, back: () -> Unit) {
    val engine = LocalContext.current.engine
    val packages by engine.maps.state.collectAsState()
    LaunchedEffect(Unit) { engine.lookAround() } // Never shortens the receiver time of our own open signal.
    Box(Modifier.fillMaxSize()) {
        val map = SignalMap(focus, state, go, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(
                Modifier.padding(8.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surface).padding(end = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(back, Modifier.size(56.dp)) { Icon(painterResource(R.drawable.ic_back), tr("Πίσω", "Back")) }
                Legend()
            }
            Box(Modifier.weight(1f))
            FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MapButton(tr("Πού είμαι", "Where I am")) {
                    engine.locator.request(60, 10)
                    state.position?.let { map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.lat, it.lon), 14.0)) }
                }
                MapButton(tr("Ανάφερε κίνδυνο", "Report danger")) { go(Screen.Hazard) }
                if (packages.installed.isEmpty()) MapButton(tr("Κατέβασε δρόμους", "Download streets")) { go(Screen.Regions) }
            }
            Attribution()
        }
    }
}

@Composable
fun Attribution() = Text(
    "© OpenStreetMap", Modifier.padding(12.dp).clip(RoundedCornerShape(6.dp))
        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)).padding(horizontal = 6.dp, vertical = 2.dp),
    style = MaterialTheme.typography.bodySmall,
)

/**
 * The offline map with the signals on it. Tapping a signal opens it. Without a position yet the
 * map shows Greece, and moves to the person once their position arrives.
 */
@Composable
fun SignalMap(focus: MessageId?, state: UiState, go: (Screen) -> Unit, modifier: Modifier = Modifier): MapLibreMap? {
    val context = LocalContext.current
    val engine = context.engine
    val packages by engine.maps.state.collectAsState()
    val dark = isSystemInDarkTheme()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var centred by remember { mutableStateOf(false) }
    val open by rememberUpdatedState { id: MessageId -> go(Screen.Detail(id)) }
    val view = remember {
        MapLibre.getInstance(context.applicationContext)
        MapView(context).apply { onCreate(null) }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> {}
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            view.onPause()
            view.onStop()
            view.onDestroy()
        }
    }
    LaunchedEffect(Unit) {
        view.getMapAsync { m ->
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isAttributionEnabled = false // Shown permanently, larger.
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            m.uiSettings.isCompassEnabled = false
            m.setMinZoomPreference(4.0)
            m.setMaxZoomPreference(17.0)
            val at = focus?.let { f -> engine.node.incident(f)?.position } ?: engine.locator.last
            centred = at != null
            m.cameraPosition = CameraPosition.Builder()
                .target(if (at != null) LatLng(at.lat, at.lon) else LatLng(38.6, 23.9))
                .zoom(if (at == null) 5.6 else if (packages.installed.isEmpty()) 11.0 else 15.0).build()
            m.addOnMapClickListener { p ->
                val s = m.projection.toScreenLocation(p)
                val r = 24 * context.resources.displayMetrics.density
                val hit = m.queryRenderedFeatures(android.graphics.RectF(s.x - r, s.y - r, s.x + r, s.y + r), MARKERS).firstOrNull()
                hit?.getStringProperty("id")?.let { open(MessageId.parse(it)) }
                hit != null
            }
            map = m
        }
    }
    LaunchedEffect(map, state.position != null) {
        val m = map ?: return@LaunchedEffect
        val p = state.position ?: return@LaunchedEffect
        if (!centred) {
            centred = true
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lon), if (packages.installed.isEmpty()) 11.0 else 15.0))
        }
    }
    LaunchedEffect(map, packages.base, packages.installed, dark, Lang.greek) {
        if (packages.base == null) return@LaunchedEffect
        map?.setStyle(Style.Builder().fromJson(MapStyle.json(packages, dark))) { s ->
            s.addSource(GeoJsonSource(ME))
            s.addSource(GeoJsonSource(MARKERS))
            s.addLayer(
                CircleLayer("$ME-halo", ME).withProperties(
                    PropertyFactory.circleRadius(24f), PropertyFactory.circleColor("#1f6fd6"), PropertyFactory.circleOpacity(0.18f),
                ),
            )
            s.addLayer(
                CircleLayer(ME, ME).withProperties(
                    PropertyFactory.circleRadius(8f), PropertyFactory.circleColor("#1f6fd6"),
                    PropertyFactory.circleStrokeColor("#ffffff"), PropertyFactory.circleStrokeWidth(3f),
                ),
            )
            s.addLayer(
                CircleLayer(MARKERS, MARKERS).withProperties(
                    PropertyFactory.circleRadius(Expression.get("size")), PropertyFactory.circleColor(Expression.toColor(Expression.get("colour"))),
                    PropertyFactory.circleOpacity(Expression.get("opacity")),
                    PropertyFactory.circleStrokeColor("#ffffff"), PropertyFactory.circleStrokeWidth(2.5f),
                ),
            )
            s.addLayer(
                SymbolLayer("$MARKERS-text", MARKERS).withProperties(
                    PropertyFactory.textField(Expression.get("label")), PropertyFactory.textFont(arrayOf("m")),
                    PropertyFactory.textSize(13f), PropertyFactory.textOffset(arrayOf(0f, 1.3f)), PropertyFactory.textAnchor("top"),
                    PropertyFactory.textColor(if (dark) "#ffffff" else "#1d2327"),
                    PropertyFactory.textHaloColor(if (dark) "#14171a" else "#ffffff"), PropertyFactory.textHaloWidth(1.6f),
                ),
            )
            style = s
        }
    }
    LaunchedEffect(style, state.incidents, state.position, state.now / 60) {
        val s = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>(MARKERS)?.setGeoJson(markers(state))
        s.getSourceAs<GeoJsonSource>(ME)?.setGeoJson(
            collection(listOfNotNull(state.position?.let { point(it.lat, it.lon, JSONObject()) })),
        )
    }
    AndroidView({ view }, modifier)
    return map
}

@Composable
private fun Legend() = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    for ((colour, text) in listOf(
        Signal.sos to "SOS", Signal.assist to tr("Ανάγκη", "Need"), Signal.hazard to tr("Κίνδυνος", "Danger"), Signal.safe to tr("Ασφαλής", "Safe"),
    )) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(11.dp).clip(CircleShape).background(colour))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun MapButton(text: String, onClick: () -> Unit) = Button(
    onClick, shape = RoundedCornerShape(24.dp),
    colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.onSurface),
) { Text(text, style = MaterialTheme.typography.bodyMedium) }

private fun point(lat: Double, lon: Double, properties: JSONObject) = JSONObject().put("type", "Feature").put("properties", properties)
    .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray(listOf(lon, lat))))

private fun collection(features: List<JSONObject>) =
    JSONObject().put("type", "FeatureCollection").put("features", JSONArray(features)).toString()

/** Cancelled and expired signals are left out. An old position is drawn fainter and says its age. */
private fun markers(state: UiState): String = collection(
    state.incidents.filter { it.cancelled == null && it.position != null }.map { i ->
        val p = i.position!!
        val age = state.now - p.time
        point(
            p.lat, p.lon,
            JSONObject().put("id", i.id.toString())
                .put("colour", when (i.root.type) {
                    MessageType.SAFE -> "#1f9d57"
                    MessageType.HAZARD -> "#7048e8"
                    else -> if (i.root.priority == Priority.P0) "#e03131" else "#ee7d1c"
                })
                .put("size", if (i.root.type == MessageType.INCIDENT) 13 else 9)
                .put("opacity", if (age > 3600) 0.55 else 1.0)
                .put("label", (if (i.root.drill) tr("Άσκηση, ", "Exercise, ") else "") + ageText(age) +
                    if (i.root.type == MessageType.HAZARD) tr("\nανεπιβεβαίωτο", "\nunverified") else ""),
        )
    },
)
