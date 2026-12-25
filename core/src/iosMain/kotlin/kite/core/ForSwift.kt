package kite.core

/* Swift cannot use Kotlin's default arguments or copy(), so these give it short, named edits. */

fun blankMission(id: String, name: String, mapping: Boolean) = Mission(id = id, name = name, kind = if (mapping) MissionKind.MAPPING else MissionKind.WAYPOINTS,
    waypoints = emptyList(), mapping = if (mapping) MappingSettings(emptyList()) else null)

fun Mission.renamed(to: String) = copy(name = to)
fun Mission.finishing(home: Boolean) = copy(finish = if (home) FinishAction.RETURN_HOME else FinishAction.HOVER)
fun Mission.withPoints(points: List<Waypoint>) = copy(waypoints = points)
fun Mission.withMapping(settings: MappingSettings) = copy(mapping = settings)
/** Adds a point that carries on with the last one's height, speed and camera angle. */
fun Mission.adding(point: GeoPoint) = copy(waypoints = waypoints + (waypoints.lastOrNull()?.copy(position = point, actions = emptyList()) ?: Waypoint(point, 30.0)))

fun Waypoint.withHeight(height: Double) = copy(height = height)
fun Waypoint.withSpeed(speed: Double) = copy(speed = speed)
fun Waypoint.facing(heading: Double?) = copy(heading = heading)
fun Waypoint.tilted(pitch: Double) = copy(gimbalPitch = pitch)
fun Waypoint.toggling(action: WaypointAction) = copy(actions = if (action in actions) actions - action else (actions + action).sorted())

fun MappingSettings.withArea(points: List<GeoPoint>) = copy(area = points)
fun MappingSettings.withPreset(p: MappingPreset) = copy(preset = p)
fun MappingSettings.withHeight(m: Double) = copy(heightAboveGround = m)
fun MappingSettings.withFront(v: Double) = copy(frontOverlap = v)
fun MappingSettings.withSide(v: Double) = copy(sideOverlap = v)
fun MappingSettings.withSpeed(v: Double) = copy(maxSpeed = v)
fun MappingSettings.withBearing(v: Double?) = copy(lineBearing = v)
fun MappingSettings.withTerrain(on: Boolean) = copy(followTerrain = on)

fun fnActionAt(index: Int) = FnAction.entries.getOrElse(index) { FnAction.CAMERA_TILT }

fun MissionProgress.save() = "$leg;$along;${takeoff?.lat ?: ""};${takeoff?.lon ?: ""}"
fun progressFrom(text: String): MissionProgress? {
    val p = text.split(';'); val lat = p.getOrNull(2)?.toDoubleOrNull(); val lon = p.getOrNull(3)?.toDoubleOrNull()
    return MissionProgress(p[0].toIntOrNull() ?: return null, p.getOrNull(1)?.toDoubleOrNull() ?: 0.0, if (lat != null && lon != null) GeoPoint(lat, lon) else null)
}
fun splitForBatteries(m: Mission, home: GeoPoint) = Estimator.split(m, home)
