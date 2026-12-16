package app.aerion.data

import android.content.Context
import java.io.File

data class SavedJourney(
    val id: String,
    val journey: VirtualJourney,
    val isBuiltIn: Boolean = false
)

/**
 * Stores multiple imported GPX routes in filesDir/routes/ with per-route saved progress (km).
 */
class JourneyLibrary(private val context: Context) {
    private val routesDir = File(context.filesDir, "routes").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("aerion_routes", Context.MODE_PRIVATE)

    init {
        // Migrate legacy single route.gpx if present
        val legacy = File(context.filesDir, "route.gpx")
        if (legacy.exists() && gpxFiles().isEmpty()) {
            legacy.copyTo(File(routesDir, "migrated_route.gpx"), overwrite = true)
            legacy.delete()
        }
    }

    private fun gpxFiles(): List<File> =
        routesDir.listFiles { f -> f.isFile && f.extension.equals("gpx", true) }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()

    fun loadAll(): List<SavedJourney> {
        val imported = gpxFiles().mapNotNull { file ->
            val parsed = runCatching {
                GpxParser.parse(file.readText(), fallbackName = file.nameWithoutExtension)
            }.getOrNull() ?: return@mapNotNull null
            val km = getProgressKm(file.name).coerceIn(0.0, parsed.totalKm)
            SavedJourney(id = file.name, journey = parsed.copy(completedKm = km), isBuiltIn = false)
        }

        val demo = GpxParser.sampleJourney()
        val demoKm = getProgressKm(DEMO_ID).coerceIn(0.0, demo.totalKm)
        return imported + SavedJourney(id = DEMO_ID, journey = demo.copy(completedKm = demoKm), isBuiltIn = true)
    }

    fun importGpx(xml: String, suggestedName: String = "route"): SavedJourney? {
        val parsed = GpxParser.parse(xml, fallbackName = suggestedName) ?: return null
        val safeBase = parsed.name.lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "route" }
            .take(48)
        val fileName = uniqueFileName(safeBase)
        File(routesDir, fileName).writeText(xml)
        setProgressKm(fileName, 0.0)
        setActiveRouteId(fileName)
        return SavedJourney(id = fileName, journey = parsed.copy(completedKm = 0.0), isBuiltIn = false)
    }

    private fun uniqueFileName(base: String): String {
        val stamp = System.currentTimeMillis()
        var candidate = "${base}_$stamp.gpx"
        var suffix = 1
        while (File(routesDir, candidate).exists()) {
            candidate = "${base}_${stamp}_$suffix.gpx"
            suffix++
        }
        return candidate
    }

    fun deleteRoute(id: String) {
        if (id == DEMO_ID) return
        File(routesDir, id).delete()
        prefs.edit().remove("km_$id").apply()
        // Re-resolve the active route so an invalid/deleted id never survives.
        getActiveRouteId()
    }

    fun getActiveRouteId(): String {
        val saved = prefs.getString(KEY_ACTIVE, null)
        if (saved != null && (saved == DEMO_ID || File(routesDir, saved).isFile)) return saved
        val fallback = gpxFiles().firstOrNull()?.name ?: DEMO_ID
        setActiveRouteId(fallback)
        return fallback
    }

    fun setActiveRouteId(id: String) {
        prefs.edit().putString(KEY_ACTIVE, id).apply()
    }

    fun getProgressKm(id: String): Double = prefs.getFloat("km_$id", 0f).toDouble()

    fun setProgressKm(id: String, km: Double) {
        if (!km.isFinite()) return
        prefs.edit().putFloat("km_$id", km.coerceAtLeast(0.0).toFloat()).apply()
    }

    companion object {
        const val DEMO_ID = "__demo__"
        private const val KEY_ACTIVE = "active_route_id"
    }
}
