package app.blacktree.sima.core

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    private const val EARTH_M = 6_371_000.0

    /** Side of the grid cell an approximate position is snapped to. */
    const val APPROXIMATE_CELL_M = 1_000

    fun distanceM(a: Position, b: Position) = distanceM(a.lat, a.lon, b.lat, b.lon)

    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val h = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Compass bearing from a to b, 0..360. */
    fun bearing(a: Position, b: Position): Double {
        val la1 = Math.toRadians(a.lat)
        val la2 = Math.toRadians(b.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val y = sin(dLon) * cos(la2)
        val x = cos(la1) * sin(la2) - sin(la1) * cos(la2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /**
     * Snaps to the centre of a fixed grid cell. A fixed grid, unlike random noise, gives the same
     * answer every time, so repeated messages cannot be averaged back to the real place.
     */
    fun approximate(p: Position): Position {
        val latStep = APPROXIMATE_CELL_M / 111_320.0
        val lat = (floor(p.lat / latStep) + 0.5) * latStep
        val lonStep = APPROXIMATE_CELL_M / (111_320.0 * max(0.01, cos(Math.toRadians(lat))))
        val lon = (floor(p.lon / lonStep) + 0.5) * lonStep
        return Position(lat, lon.coerceIn(-180.0, 180.0), max(p.accuracyM, APPROXIMATE_CELL_M), p.time)
    }

    fun share(p: Position?, sharing: LocationSharing): Position? = when (sharing) {
        LocationSharing.EXACT -> p
        LocationSharing.APPROXIMATE -> p?.let(::approximate)
        LocationSharing.NONE -> null
    }
}
