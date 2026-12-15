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
        if (legacy.exists() && routesDir.listFiles { f -> f.extension.equals("gpx", true) }.isNullOrEmpty()) {
            legacy.copyTo(File(routesDir, "migrated_route.gpx"), overwrite = true)
            legacy.delete()
        }
    }

    fun loadAll(): List<SavedJourney> {
        val imported = routesDir.listFiles { f -> f.extension.equals("gpx", true) }
            ?.sortedBy { it.name.lowercase() }
            ?.mapNotNull { file ->
                val parsed = runCatching { GpxParser.parse(file.readText(), fallbackName = file.nameWithoutExtension) }.getOrNull()
                    ?: return@mapNotNull null
                val km = getProgressKm(file.name).coerceIn(0.0, parsed.totalKm)
                SavedJourney(id = file.name, journey = parsed.copy(completedKm = km), isBuiltIn = false)
            }
            .orEmpty()

        val demo = GpxParser.sampleJourney()
        val demoKm = getProgressKm(DEMO_ID).coerceIn(0.0, demo.totalKm)
        return imported + SavedJourney(id = DEMO_ID, journey = demo.copy(completedKm = demoKm), isBuiltIn = true)
    }

    fun importGpx(xml: String, suggestedName: String = "route"): SavedJourney? {
        val parsed = GpxParser.parse(xml, fallbackName = suggestedName) ?: return null
        val safeBase = parsed.name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "route" }
        val fileName = "${safeBase}_${System.currentTimeMillis() % 10000}.gpx"
        File(routesDir, fileName).writeText(xml)
        setProgressKm(fileName, 0.0)
        setActiveRouteId(fileName)
        return SavedJourney(id = fileName, journey = parsed.copy(completedKm = 0.0), isBuiltIn = false)
    }

    fun deleteRoute(id: String) {
        if (id == DEMO_ID) return
        File(routesDir, id).delete()
        prefs.edit().remove("km_$id").apply()
        if (getActiveRouteId() == id) setActiveRouteId(DEMO_ID)
    }

    fun getActiveRouteId(): String = prefs.getString(KEY_ACTIVE, null) ?: loadAll().first().id

    fun setActiveRouteId(id: String) {
        prefs.edit().putString(KEY_ACTIVE, id).apply()
    }

    fun getProgressKm(id: String): Double = prefs.getFloat("km_$id", 0f).toDouble()

    fun setProgressKm(id: String, km: Double) {
        prefs.edit().putFloat("km_$id", km.toFloat()).apply()
    }

    companion object {
        const val DEMO_ID = "__demo__"
        private const val KEY_ACTIVE = "active_route_id"
    }
}
