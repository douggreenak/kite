package kite.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int

@Serializable enum class WaypointAction { TAKE_PHOTO, START_VIDEO, STOP_VIDEO, HOVER_5S }
@Serializable enum class FinishAction { HOVER, RETURN_HOME }
@Serializable enum class MissionKind { WAYPOINTS, MAPPING }

/**
 * One point on the route.
 * [height] is metres above the takeoff point, because that is what the Mini 2 measures.
 * [speed] and [photoSpacing] apply to the leg that arrives at this point.
 */
@Serializable
data class Waypoint(
    val position: GeoPoint,
    val height: Double,
    val speed: Double = 5.0,
    /** Compass heading, or null to face the direction of travel. */
    val heading: Double? = null,
    /** Camera tilt: 0 is level, -90 is straight down. */
    val gimbalPitch: Double = 0.0,
    val photoSpacing: Double? = null,
    val actions: List<WaypointAction> = emptyList(),
)

@Serializable
data class MappingSettings(
    val area: List<GeoPoint>,
    val preset: MappingPreset = MappingPreset.TERRAIN_3D,
    val heightAboveGround: Double = 60.0,
    val frontOverlap: Double = 0.8,
    val sideOverlap: Double = 0.7,
    val maxSpeed: Double = 6.0,
    /** Bearing of the flight lines, or null to choose the quickest. */
    val lineBearing: Double? = null,
    val followTerrain: Boolean = false,
)

@Serializable
data class Mission(
    val formatVersion: Int = FORMAT,
    val id: String,
    val name: String,
    val kind: MissionKind = MissionKind.WAYPOINTS,
    val waypoints: List<Waypoint>,
    val finish: FinishAction = FinishAction.RETURN_HOME,
    val mapping: MappingSettings? = null,
    /** Where takeoff was assumed when terrain heights were worked out. */
    val plannedTakeoff: GeoPoint? = null,
) {
    companion object {
        const val FORMAT = 1
        private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

        /** Throws IllegalArgumentException with a readable message when the file is unusable. */
        @Throws(IllegalArgumentException::class)
        fun fromJson(text: String): Mission {
            val version = try {
                json.parseToJsonElement(text).jsonObject["formatVersion"]?.jsonPrimitive?.int
            } catch (e: Exception) { throw IllegalArgumentException("This is not a Kite mission file.") }
                ?: throw IllegalArgumentException("This is not a Kite mission file.")
            require(version <= FORMAT) { "This mission was made by a newer version of Kite." }
            val m = try { json.decodeFromString<Mission>(text) } catch (e: Exception) {
                throw IllegalArgumentException("This mission file is damaged.")
            }
            val ok = m.waypoints.all {
                it.position.lat in -90.0..90.0 && it.position.lon in -180.0..180.0 && it.height.isFinite() &&
                    it.speed.isFinite() && it.gimbalPitch.isFinite() && (it.photoSpacing == null || it.photoSpacing > 0)
            }
            require(ok) { "This mission file has values that make no sense." }
            return m
        }
    }

    fun toJson(): String = json.encodeToString(this)

    fun toKml(): String {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val line = waypoints.joinToString(" ") { "${it.position.lon},${it.position.lat},${it.height}" }
        return """<?xml version="1.0" encoding="UTF-8"?>
<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>${esc(name)}</name>
<Placemark><name>${esc(name)}</name><LineString><altitudeMode>relativeToGround</altitudeMode><coordinates>$line</coordinates></LineString></Placemark>
</Document></kml>
"""
    }

    val length: Double get() = waypoints.zipWithNext { a, b -> distance(a.position, b.position) }.sum()
}

object KmlImport {
    /** Reads the first polygon or line in a KML file. */
    fun points(kml: String): List<GeoPoint> {
        val body = Regex("<coordinates>([^<]*)</coordinates>").find(kml)?.groupValues?.get(1) ?: return emptyList()
        val pts = body.trim().split(Regex("\\s+")).mapNotNull { t ->
            val c = t.split(','); val lon = c.getOrNull(0)?.toDoubleOrNull(); val lat = c.getOrNull(1)?.toDoubleOrNull()
            if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) GeoPoint(lat, lon) else null
        }
        return if (pts.size > 1 && pts.first() == pts.last()) pts.dropLast(1) else pts
    }
}
