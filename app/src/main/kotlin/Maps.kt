package app.blacktree.sima

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class Region(
    val id: String, val el: String, val en: String, val bbox: List<Double>, val version: Int, val file: String,
    val size: Long, val sha256: String,
) {
    val name get() = if (Lang.greek) el else en
}

enum class PackageState { ABSENT, DOWNLOADING, PAUSED, CHECKING, READY, UPDATE, FAILED }

data class PackageStatus(val state: PackageState, val bytes: Long = 0)

data class MapState(
    val base: File? = null,
    val regions: List<Region> = emptyList(),
    val status: Map<String, PackageStatus> = emptyMap(),
    /** Installed files, by region. Changes only when the map has to be redrawn. */
    val installed: Map<String, File> = emptyMap(),
) {
    val used get() = installed.values.sumOf { it.length() } + (base?.length() ?: 0)
}

/**
 * The map files on this phone. Greece in outline ships with the app; detailed regions are downloaded
 * once and then work without any network. A region is used only after its SHA-256 matched.
 */
class MapPackages(private val context: Context, private val scope: CoroutineScope) {
    private val folder = context.filesDir.resolve("maps").apply { mkdirs() }
    private val _state = MutableStateFlow(MapState())
    val state: StateFlow<MapState> = _state
    private val jobs = HashMap<String, Job>()

    init {
        scope.launch(Dispatchers.IO) {
            val base = File(folder, "greece-${BuildConfig.BASE_MAP_VERSION}.pmtiles")
            if (!base.exists()) {
                val part = File(folder, "base.part")
                context.assets.open("greece.pmtiles").use { i -> part.outputStream().use { i.copyTo(it) } }
                part.renameTo(base)
            }
            folder.listFiles { f -> f.name.startsWith("greece-") && f != base }?.forEach { it.delete() }
            _state.update { it.copy(base = base) }
            val saved = File(folder, "catalogue.json")
            val text = if (saved.exists()) saved.readText() else asset()
            load(runCatching { parse(text) }.getOrElse { parse(asset()) })
        }
    }

    private fun asset() = context.assets.open("catalogue.json").use { String(it.readBytes()) }

    private fun parse(text: String): List<Region> {
        val o = JSONObject(text)
        require(o.getInt("format") == 1)
        val list = o.getJSONArray("regions")
        return List(list.length()) { i ->
            val r = list.getJSONObject(i)
            val file = r.getString("file")
            require(file.matches(Regex("[a-z0-9-]+\\.pmtiles")))
            val box = r.getJSONArray("bbox")
            Region(
                r.getString("id"), r.getString("el"), r.getString("en"), List(4) { box.getDouble(it) },
                r.getInt("version"), file, r.getLong("size"), r.getString("sha256"),
            )
        }
    }

    private fun load(regions: List<Region>) {
        val installed = HashMap<String, File>()
        val status = HashMap<String, PackageStatus>()
        for (r in regions) {
            val current = File(folder, r.file)
            val older = folder.listFiles { f -> f.name.matches(Regex(Regex.escape(r.id) + "-\\d+\\.pmtiles")) }?.maxByOrNull { it.name }
            val part = File(folder, r.file + ".part")
            status[r.id] = when {
                current.exists() -> PackageStatus(PackageState.READY, r.size)
                part.exists() -> PackageStatus(PackageState.PAUSED, part.length())
                older != null -> PackageStatus(PackageState.UPDATE)
                else -> PackageStatus(PackageState.ABSENT)
            }
            (if (current.exists()) current else older)?.let { installed[r.id] = it }
        }
        _state.update { it.copy(regions = regions, status = status, installed = installed) }
    }

    /** Asks the server for newer maps. Silent when there is no internet. */
    fun checkForUpdates() {
        if (jobs.values.any { it.isActive }) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val c = URL(BuildConfig.MAPS_URL + "catalogue.json").openConnection() as HttpURLConnection
                c.connectTimeout = 8_000
                c.readTimeout = 8_000
                val text = c.inputStream.use { String(it.readBytes()) }
                val regions = parse(text)
                File(folder, "catalogue.json").writeText(text)
                load(regions)
            }
        }
    }

    fun download(r: Region) {
        if (jobs[r.id]?.isActive == true) return
        jobs[r.id] = scope.launch(Dispatchers.IO) {
            val part = File(folder, r.file + ".part")
            set(r, PackageState.DOWNLOADING, part.length())
            // A weak signal drops the connection often. Each attempt continues where the last one stopped,
            // and a stream that ends early is just another dropped connection, never a reason to start over.
            var attempt = 0
            while (isActive && part.length() < r.size) {
                val before = part.length()
                try {
                    fetch(r, part)
                    if (part.length() <= before) throw java.io.IOException("no progress")
                    attempt = 0
                } catch (e: java.io.IOException) {
                    if (++attempt > 6) return@launch set(r, if (part.length() > 0) PackageState.PAUSED else PackageState.FAILED, part.length())
                    set(r, PackageState.DOWNLOADING, part.length())
                    delay(2_000L * attempt)
                }
            }
            if (!isActive) return@launch set(r, PackageState.PAUSED, part.length())
            try {
                set(r, PackageState.CHECKING, r.size)
                if (part.length() != r.size || hash(part) != r.sha256) {
                    part.delete()
                    return@launch set(r, PackageState.FAILED, 0)
                }
                val old = _state.value.installed[r.id]
                val target = File(folder, r.file)
                part.renameTo(target)
                _state.update { it.copy(installed = it.installed + (r.id to target)) }
                set(r, PackageState.READY, r.size)
                if (old != null && old != target) old.delete()
            } catch (e: java.io.IOException) {
                set(r, if (part.length() > 0) PackageState.PAUSED else PackageState.FAILED, part.length())
            }
        }
    }

    /** One connection: appends to [part] until the server stops sending. */
    private suspend fun fetch(r: Region, part: File) = kotlinx.coroutines.coroutineScope {
        val c = URL(BuildConfig.MAPS_URL + r.file).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 20_000
        val have = part.length()
        if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
        try {
            val append = c.responseCode == 206
            if (c.responseCode != 200 && !append) throw java.io.IOException("HTTP ${c.responseCode}")
            var total = if (append) have else 0
            c.inputStream.use { input ->
                FileOutputStream(part, append).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var shown = 0L
                    while (isActive) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > r.size) {
                            part.delete()
                            throw java.io.IOException("too long")
                        }
                        out.write(buffer, 0, n)
                        if (total - shown > 400_000) {
                            shown = total
                            set(r, PackageState.DOWNLOADING, total)
                        }
                    }
                }
            }
        } finally {
            c.disconnect()
        }
    }

    fun pause(r: Region) {
        jobs[r.id]?.cancel()
        set(r, PackageState.PAUSED, File(folder, r.file + ".part").length())
    }

    fun delete(r: Region) {
        jobs[r.id]?.cancel()
        scope.launch(Dispatchers.IO) {
            jobs[r.id]?.join()
            _state.update { it.copy(installed = it.installed - r.id) }
            folder.listFiles { f -> f.name.startsWith(r.id + "-") }?.forEach { it.delete() }
            set(r, PackageState.ABSENT, 0)
        }
    }

    fun deleteAll() = _state.value.regions.forEach(::delete)

    private fun set(r: Region, state: PackageState, bytes: Long) =
        _state.update { it.copy(status = it.status + (r.id to PackageStatus(state, bytes))) }

    private fun hash(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i ->
            val b = ByteArray(1 shl 16)
            while (true) {
                val n = i.read(b)
                if (n < 0) break
                d.update(b, 0, n)
            }
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }
}

/** Builds a MapLibre style whose every source, font and layer lives on the phone. */
object MapStyle {
    fun json(state: MapState, dark: Boolean): String {
        val c = if (dark) Colours.dark else Colours.light
        val sources = JSONObject()
        val layers = JSONArray()
        layers.put(layer("background", "background", null, null).put("paint", JSONObject().put("background-color", c.water)))
        fun add(id: String, file: File, min: Double) {
            sources.put(
                id, JSONObject().put("type", "vector").put("url", "pmtiles://file://" + file.absolutePath)
                    .put("attribution", "© OpenStreetMap"),
            )
            shapes(id, min, c).forEach(layers::put)
        }
        state.base?.let { add("base", it, 0.0) }
        state.installed.forEach { (id, file) -> add(id, file, 10.0) }
        // Names go last, above the shapes of every source.
        state.base?.let { names("base", 0.0, c).forEach(layers::put) }
        state.installed.keys.forEach { id -> names(id, 10.0, c).forEach(layers::put) }
        return JSONObject().put("version", 8).put("glyphs", "asset://glyphs/{fontstack}/{range}.pbf")
            .put("sources", sources).put("layers", layers).toString()
    }

    private class Colours(
        val water: String, val land: String, val green: String, val urban: String, val building: String, val road: String,
        val mainRoad: String, val highway: String, val border: String, val text: String, val halo: String, val help: String,
    ) {
        companion object {
            val light = Colours("#a9cbe0", "#f4f1ea", "#dbe7cf", "#ebe6dc", "#ddd5c8", "#ffffff", "#fbe3a5", "#f2b85c", "#9a8f9f", "#33302c", "#ffffff", "#b3261e")
            val dark = Colours("#16252f", "#22262a", "#263129", "#2a2e33", "#353a40", "#454b52", "#6b5d3c", "#8f6f35", "#7b7484", "#e8e4dc", "#14171a", "#ff8a80")
        }
    }

    private fun layer(id: String, type: String, source: String?, sourceLayer: String?) =
        JSONObject().put("id", id).put("type", type).apply {
            source?.let { put("source", it) }
            sourceLayer?.let { put("source-layer", it) }
        }

    private fun kinds(vararg k: String) = JSONArray(listOf("in", "kind") + k)

    private fun widths(vararg stops: Double) =
        JSONArray(listOf<Any>("interpolate", JSONArray(listOf<Any>("exponential", 1.6)), JSONArray(listOf("zoom"))) + stops.toList())

    private fun shapes(s: String, min: Double, c: Colours): List<JSONObject> {
        fun fill(name: String, from: String, colour: String, filter: JSONArray? = null) =
            layer("$s-$name", "fill", s, from).put("minzoom", min).put("paint", JSONObject().put("fill-color", colour))
                .apply { filter?.let { put("filter", it) } }

        fun line(name: String, from: String, colour: String, width: Any, filter: JSONArray? = null, zoom: Double = min) =
            layer("$s-$name", "line", s, from).put("minzoom", maxOf(min, zoom))
                .put("layout", JSONObject().put("line-cap", "round").put("line-join", "round"))
                .put("paint", JSONObject().put("line-color", colour).put("line-width", width))
                .apply { filter?.let { put("filter", it) } }

        return listOf(
            fill("earth", "earth", c.land),
            fill("green", "landuse", c.green, kinds("park", "forest", "wood", "nature_reserve", "national_park", "grass", "garden", "protected_area")),
            fill("urban", "landuse", c.urban, kinds("residential", "industrial", "commercial", "hospital", "school", "university")),
            fill("water", "water", c.water, JSONArray(listOf("==", "\$type", "Polygon"))),
            line("river", "water", c.water, widths(8.0, 0.5, 14.0, 2.5), JSONArray(listOf("==", "\$type", "LineString"))),
            fill("building", "buildings", c.building).put("minzoom", maxOf(min, 13.0)),
            line("path", "roads", c.road, widths(13.0, 0.6, 18.0, 4.0), kinds("path", "other"), 13.0),
            line("minor", "roads", c.road, widths(11.0, 0.5, 14.0, 2.5, 18.0, 14.0), kinds("minor_road"), 11.0),
            line("rail", "roads", c.border, 1.0, kinds("rail"), 11.0),
            line("main", "roads", c.mainRoad, widths(7.0, 0.6, 12.0, 2.5, 18.0, 18.0), kinds("major_road")),
            line("highway", "roads", c.highway, widths(5.0, 0.8, 12.0, 4.0, 18.0, 22.0), kinds("highway")),
            line("border", "boundaries", c.border, 1.0, kinds("country")),
        )
    }

    private fun names(s: String, min: Double, c: Colours): List<JSONObject> {
        val own = JSONArray(listOf<Any>("get", "name"))
        val field = JSONArray(
            listOf<Any>("coalesce", JSONArray(listOf("get", if (Lang.greek) "name:el" else "name:en")), own),
        )

        fun text(name: String, from: String, size: Any, filter: JSONArray, zoom: Double, colour: String = c.text, font: String = "r") =
            layer("$s-$name", "symbol", s, from).put("minzoom", maxOf(min, zoom)).put("filter", filter)
                .put(
                    "layout", JSONObject().put("text-field", field).put("text-font", JSONArray(listOf(font)))
                        .put("text-size", size).put("text-max-width", 8),
                )
                .put("paint", JSONObject().put("text-color", colour).put("text-halo-color", c.halo).put("text-halo-width", 1.4))

        // The base map keeps its names until detailed maps take over, then both show the same towns.
        val list = arrayListOf(
            text("place", "places", widths(5.0, 11.0, 9.0, 14.0, 14.0, 19.0), kinds("locality"), 5.0, font = "m")
                .apply { getJSONObject("layout").put("symbol-sort-key", JSONArray(listOf<Any>("get", "min_zoom"))) },
        )
        if (s == "base") {
            list += text("country", "places", 13, kinds("country"), 3.0, font = "m").put("maxzoom", 7.0)
        } else {
            list += text("area", "places", 12, kinds("neighbourhood", "macrohood"), 13.0)
            list += layer("$s-street", "symbol", s, "roads").put("minzoom", 14.0)
                .put("layout", JSONObject().put("symbol-placement", "line").put("text-field", field)
                    .put("text-font", JSONArray(listOf("r"))).put("text-size", 12))
                .put("paint", JSONObject().put("text-color", c.text).put("text-halo-color", c.halo).put("text-halo-width", 1.4))
            list += text("help", "pois", 13, kinds("hospital", "clinic", "pharmacy", "police", "fire_station", "doctors"), 13.0, c.help, "m")
        }
        return list
    }
}
