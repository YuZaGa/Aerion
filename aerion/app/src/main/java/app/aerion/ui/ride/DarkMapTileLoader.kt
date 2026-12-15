package app.aerion.ui.ride

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

/**
 * Lightweight CartoDB Dark Matter (OpenStreetMap) tile loader with memory + disk caching.
 * Zero heavy map SDKs, zero API keys; works automatically for any GPX coordinates worldwide.
 */
object DarkMapTileLoader {
    private const val TILE_SIZE = 256.0
    private val memCache = LinkedHashMap<String, Bitmap>(64, 0.75f, true)

    fun lonToTileX(lon: Double, zoom: Int): Double =
        ((lon + 180.0) / 360.0) * (1 shl zoom)

    fun latToTileY(lat: Double, zoom: Int): Double {
        val safeLat = lat.coerceIn(-85.0511, 85.0511)
        val rad = safeLat * PI / 180.0
        return (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0 * (1 shl zoom)
    }

    /** Exact Web Mercator pixel coordinate for a given (lat, lon) at [zoom]. */
    fun latLonToWorldPx(lat: Double, lon: Double, zoom: Int): Pair<Double, Double> =
        (lonToTileX(lon, zoom) * TILE_SIZE) to (latToTileY(lat, zoom) * TILE_SIZE)

    /** Picks a zoom level (11..15) so the route bbox fits comfortably inside the viewport. */
    fun pickZoomForBounds(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        viewWidthPx: Float,
        viewHeightPx: Float
    ): Int {
        for (z in 15 downTo 11) {
            val (x1, y1) = latLonToWorldPx(maxLat, minLon, z)
            val (x2, y2) = latLonToWorldPx(minLat, maxLon, z)
            val w = kotlin.math.abs(x2 - x1)
            val h = kotlin.math.abs(y2 - y1)
            if (w <= viewWidthPx * 0.65 && h <= viewHeightPx * 0.45) {
                return z
            }
        }
        return 11
    }

    suspend fun getTile(context: Context, z: Int, x: Int, y: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            val maxIndex = (1 shl z)
            if (y < 0 || y >= maxIndex) return@withContext null
            val wrappedX = ((x % maxIndex) + maxIndex) % maxIndex
            val key = "osm_${z}_${wrappedX}_${y}"

            synchronized(memCache) {
                memCache[key]?.let { return@withContext it }
            }

            val cacheDir = File(context.cacheDir, "tiles").apply { mkdirs() }
            val file = File(cacheDir, "$key.png")
            if (file.exists() && file.length() > 0) {
                BitmapFactory.decodeFile(file.absolutePath)?.let { bmp ->
                    putMem(key, bmp)
                    return@withContext bmp
                }
            }

            try {
                val url = URL("https://tile.openstreetmap.org/$z/$wrappedX/$y.png")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    setRequestProperty("User-Agent", "AerionFitness/1.0 (https://codeberg.org/Freeyourgadget/Gadgetbridge)")
                }
                if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                    val bytes = conn.inputStream.use { it.readBytes() }
                    file.writeBytes(bytes)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bmp ->
                        putMem(key, bmp)
                        return@withContext bmp
                    }
                }
            } catch (_: Exception) {
            }
            null
        }

    private fun putMem(key: String, bmp: Bitmap) {
        synchronized(memCache) {
            memCache[key] = bmp
            if (memCache.size > 80) {
                val first = memCache.entries.iterator()
                if (first.hasNext()) {
                    first.next()
                    first.remove()
                }
            }
        }
    }
}
