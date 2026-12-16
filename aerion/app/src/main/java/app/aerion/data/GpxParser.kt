package app.aerion.data

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight, zero-dependency GPX track parser for offline Virtual Journeys.
 *
 * Tracks may come from BRouter/Strava/Garmin and use different attribute orders,
 * single quotes, self-closing points, no elevation, or XML entities in the name.
 * The parser therefore prefers a real XML parse and only falls back to a tolerant
 * tag scanner if the document is not well-formed.
 */
object GpxParser {
    private val TRACK_NAME_REGEX = Regex(
        """<(?:[\w.-]+:)?trk\b[^>]*>.*?<(?:[\w.-]+:)?name\b[^>]*>(.*?)</(?:[\w.-]+:)?name>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val ANY_NAME_REGEX = Regex(
        """<(?:[\w.-]+:)?name\b[^>]*>(.*?)</(?:[\w.-]+:)?name>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val PAIRED_POINT_REGEX = Regex(
        """<(?:[\w.-]+:)?(?:trkpt|rtept|wpt)\b([^>]*)>(.*?)</(?:[\w.-]+:)?(?:trkpt|rtept|wpt)>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val SELF_CLOSING_POINT_REGEX = Regex(
        """<(?:[\w.-]+:)?(?:trkpt|rtept|wpt)\b([^>]*)/>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val ATTRIBUTE_REGEX = Regex(
        """([\w:.-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')"""
    )
    private val ELE_REGEX = Regex(
        """<(?:[\w.-]+:)?ele\b[^>]*>(.*?)</(?:[\w.-]+:)?ele>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )

    private data class RawPoint(val lat: Double, val lon: Double, val elevationM: Double?)

    fun parse(gpxXml: String, fallbackName: String = "Imported Journey"): VirtualJourney? {
        val parsed = parseWithXml(gpxXml)
            ?: parseWithTagScanner(gpxXml)
            ?: return null
        if (parsed.points.size < 2) return null

        val name = parsed.name?.trim().orEmpty().ifBlank { fallbackName }
        val result = ArrayList<RoutePoint>(parsed.points.size)
        var totalKm = 0.0
        var lastElevation = 0.0
        for (i in parsed.points.indices) {
            val (lat, lon, ele) = parsed.points[i]
            val elevation = ele ?: lastElevation
            lastElevation = elevation
            var grade = 0.0
            if (i > 0) {
                val (prevLat, prevLon, _) = parsed.points[i - 1]
                val segKm = haversineKm(prevLat, prevLon, lat, lon)
                totalKm += segKm
                if (segKm > 0.005) {
                    grade = ((elevation - lastElevationBetween(parsed.points, i)) / (segKm * 1000.0)) * 100.0
                }
            }
            result.add(RoutePoint(lat, lon, elevation, totalKm, grade.coerceIn(-20.0, 20.0)))
        }
        if (totalKm < 0.001) return null
        val hasElevation = parsed.points.any { it.elevationM != null }
        return VirtualJourney(
            name = name,
            points = result,
            totalKm = totalKm,
            hasElevation = hasElevation
        )
    }

    private fun lastElevationBetween(points: List<RawPoint>, index: Int): Double {
        if (index <= 0) return points.firstOrNull()?.elevationM ?: 0.0
        return points[index - 1].elevationM ?: points.take(index).lastOrNull { it.elevationM != null }?.elevationM ?: 0.0
    }

    private data class ParsedGpx(val name: String?, val points: List<RawPoint>)

    private fun parseWithXml(gpxXml: String): ParsedGpx? {
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { isXIncludeAware = false }
            }
            val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(gpxXml)))

            val name = sequenceOf("trk", "rte", "metadata")
                .flatMap { parentTag ->
                    val parents = doc.getElementsByTagNameNS("*", parentTag)
                    (0 until parents.length).asSequence().mapNotNull { idx ->
                        (parents.item(idx) as? Element)?.getElementsByTagNameNS("*", "name")?.item(0)?.textContent
                    }
                }
                .firstOrNull { it.isNotBlank() }
                ?: doc.getElementsByTagNameNS("*", "name").item(0)?.textContent

            val nodes = doc.getElementsByTagNameNS("*", "trkpt").let { list ->
                if (list.length > 0) list else doc.getElementsByTagNameNS("*", "rtept")
            }
            val points = mutableListOf<RawPoint>()
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as? Element ?: continue
                val lat = el.getAttribute("lat").trim().toDoubleOrNull() ?: continue
                val lon = el.getAttribute("lon").trim().toDoubleOrNull() ?: continue
                val eleNode = el.getElementsByTagNameNS("*", "ele").item(0)
                val ele = eleNode?.textContent?.trim()?.replace(',', '.')?.toDoubleOrNull()
                points.add(RawPoint(lat, lon, ele))
            }
            if (points.size < 2) return@runCatching null
            ParsedGpx(name, points)
        }.getOrNull()
    }

    private fun parseWithTagScanner(gpxXml: String): ParsedGpx? {
        val rawName = TRACK_NAME_REGEX.find(gpxXml)?.groupValues?.get(1)
            ?: ANY_NAME_REGEX.find(gpxXml)?.groupValues?.get(1)
        val name = rawName?.let(::decodeXmlEntities)?.trim()

        val points = mutableListOf<RawPoint>()
        PAIRED_POINT_REGEX.findAll(gpxXml).forEach { match ->
            val attrs = parseAttributes(match.groupValues[1])
            val lat = attrs["lat"]?.toDoubleOrNull()
            val lon = attrs["lon"]?.toDoubleOrNull()
            val ele = ELE_REGEX.find(match.groupValues[2])?.groupValues?.get(1)
                ?.trim()?.replace(',', '.')?.toDoubleOrNull()
            if (lat != null && lon != null) points.add(RawPoint(lat, lon, ele))
        }
        if (points.size < 2) {
            SELF_CLOSING_POINT_REGEX.findAll(gpxXml).forEach { match ->
                val attrs = parseAttributes(match.groupValues[1])
                val lat = attrs["lat"]?.toDoubleOrNull()
                val lon = attrs["lon"]?.toDoubleOrNull()
                if (lat != null && lon != null) points.add(RawPoint(lat, lon, null))
            }
        }
        if (points.size < 2) return null
        return ParsedGpx(name, points)
    }

    private fun parseAttributes(raw: String): Map<String, String> =
        ATTRIBUTE_REGEX.findAll(raw).associate { match ->
            val value = match.groupValues[2].ifEmpty { match.groupValues[3] }
            match.groupValues[1].lowercase() to decodeXmlEntities(value)
        }

    private fun decodeXmlEntities(value: String): String {
        if (!value.contains('&')) return value
        val builder = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '&') {
                val end = value.indexOf(';', startIndex = i + 1)
                if (end > i) {
                    val entity = value.substring(i + 1, end)
                    val decoded = when {
                        entity == "amp" -> "&"
                        entity == "lt" -> "<"
                        entity == "gt" -> ">"
                        entity == "quot" -> "\""
                        entity == "apos" -> "'"
                        entity.startsWith("#x", ignoreCase = true) ->
                            entity.substring(2).toIntOrNull(16)?.toChar()?.toString()
                        entity.startsWith("#") ->
                            entity.substring(1).toIntOrNull()?.toChar()?.toString()
                        else -> null
                    }
                    if (decoded != null) {
                        builder.append(decoded)
                        i = end + 1
                        continue
                    }
                }
            }
            builder.append(c)
            i++
        }
        return builder.toString()
    }

    /** Built-in rolling coastal/hill sample journey so the Ride cockpit works out of the box. */
    fun sampleJourney(): VirtualJourney {
        val pts = mutableListOf<RoutePoint>()
        var km = 0.0
        val count = 40
        for (i in 0 until count) {
            val t = i.toDouble() / (count - 1)
            val lat = 44.0 + t * 0.28 + sin(t * Math.PI * 2.5) * 0.02
            val lon = -73.4 + cos(t * Math.PI * 1.8) * 0.04 + t * 0.08
            val ele = 90.0 + sin(t * Math.PI * 3.0) * 65.0 + t * 80.0
            val grade = if (i == 0) 0.0 else ((ele - pts.last().elevationM) / 1000.0) * 100.0
            if (i > 0) km += 1.0
            pts.add(RoutePoint(lat, lon, ele, km, grade.coerceIn(-12.0, 12.0)))
        }
        return VirtualJourney(name = "Demo Route", points = pts, totalKm = km, hasElevation = true)
    }

    private fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }
}
