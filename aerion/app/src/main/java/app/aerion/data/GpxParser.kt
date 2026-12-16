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

    /** Built-in demo journey: the Seine riverside cycle path in Paris, Eiffel Tower to Bastille. */
    fun sampleJourney(): VirtualJourney {
        val coords = listOf(
            48.8600 to 2.2938,
            48.8605 to 2.2960,
            48.8610 to 2.2985,
            48.8615 to 2.3008,
            48.8620 to 2.3030,
            48.8625 to 2.3055,
            48.8628 to 2.3080,
            48.8630 to 2.3105,
            48.8633 to 2.3128,
            48.8632 to 2.3150,
            48.8630 to 2.3175,
            48.8628 to 2.3200,
            48.8625 to 2.3225,
            48.8622 to 2.3250,
            48.8618 to 2.3275,
            48.8615 to 2.3300,
            48.8610 to 2.3325,
            48.8605 to 2.3350,
            48.8600 to 2.3375,
            48.8593 to 2.3395,
            48.8585 to 2.3410,
            48.8575 to 2.3425,
            48.8562 to 2.3445,
            48.8550 to 2.3468,
            48.8538 to 2.3486,
            48.8525 to 2.3495,
            48.8515 to 2.3510,
            48.8505 to 2.3525,
            48.8495 to 2.3545,
            48.8485 to 2.3568,
            48.8475 to 2.3590,
            48.8465 to 2.3612,
            48.8455 to 2.3632,
            48.8448 to 2.3652,
            48.8449 to 2.3655,
            48.8460 to 2.3668,
            48.8472 to 2.3676,
            48.8483 to 2.3682,
            48.8492 to 2.3687,
            48.8500 to 2.3685,
            48.8520 to 2.3690
        )
        val pts = ArrayList<RoutePoint>(coords.size)
        var km = 0.0
        for (i in coords.indices) {
            val (lat, lon) = coords[i]
            val ele = 35.0 + sin(i * 0.45) * 2.5
            var grade = 0.0
            if (i > 0) {
                val (prevLat, prevLon) = coords[i - 1]
                val segKm = haversineKm(prevLat, prevLon, lat, lon)
                km += segKm
                if (segKm > 0.001) {
                    grade = ((ele - pts.last().elevationM) / (segKm * 1000.0)) * 100.0
                }
            }
            pts.add(RoutePoint(lat, lon, ele, km, grade.coerceIn(-12.0, 12.0)))
        }
        return VirtualJourney(name = "Seine Riverside - Paris", points = pts, totalKm = km, hasElevation = true)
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
