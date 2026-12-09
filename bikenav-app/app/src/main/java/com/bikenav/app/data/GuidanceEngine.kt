package com.bikenav.app.data

import kotlin.math.min

class GuidanceEngine {
    var route: RouteResult? = null
        private set
    private var stepIndex: Int = 0

    fun setRoute(route: RouteResult?) {
        this.route = route
        this.stepIndex = 0
    }

    fun clear() {
        route = null
        stepIndex = 0
    }

    fun isOffRoute(lat: Double, lon: Double): Boolean {
        val r = route ?: return false
        if (r.geometry.size < 2) return false
        // distance from point to polyline segments (approximate)
        var best = Float.MAX_VALUE
        val start = maxOf(0, minOf(stepIndex * 2, r.geometry.lastIndex))
        val end = minOf(r.geometry.lastIndex, start + 60)
        var i = start
        while (i < end) {
            val a = r.geometry[i]
            val b = r.geometry[i + 1]
            best = minOf(best, distancePointToSegmentMeters(lat, lon, a.first, a.second, b.first, b.second))
            i++
        }
        // also check near current/next step
        for (idx in stepIndex..minOf(stepIndex + 2, r.steps.lastIndex)) {
            val st = r.steps[idx]
            best = minOf(best, NavMath.distanceMeters(lat, lon, st.lat, st.lon))
        }
        return best > 55f
    }

    private fun distancePointToSegmentMeters(pLat: Double, pLon: Double, aLat: Double, aLon: Double, bLat: Double, bLon: Double): Float {
        // local flat approximation around point
        val cos = Math.cos(Math.toRadians(pLat))
        val ax = 0.0; val ay = 0.0
        val bx = (bLon - aLon) * cos * 111320.0
        val by = (bLat - aLat) * 110540.0
        val px = (pLon - aLon) * cos * 111320.0
        val py = (pLat - aLat) * 110540.0
        val ab2 = bx * bx + by * by
        val t = if (ab2 <= 0.0001) 0.0 else (((px * bx + py * by) / ab2).coerceIn(0.0, 1.0))
        val cx = ax + bx * t
        val cy = ay + by * t
        val dx = px - cx
        val dy = py - cy
        return Math.sqrt(dx * dx + dy * dy).toFloat()
    }

    fun mapPoints(lat: Double, lon: Double, headingDeg: Float, dest: Destination?): List<Int> {
        val pts = ArrayList<Int>()
        fun addPoint(pLat: Double, pLon: Double) {
            val d = NavMath.distanceMeters(lat, lon, pLat, pLon).toDouble()
            if (d > 2000.0) return
            val brng = Math.toRadians((NavMath.bearingDeg(lat, lon, pLat, pLon) - headingDeg).toDouble())
            val scale = 28.0 / 500.0 // 500m ~ 28px
            val r = minOf(d, 700.0) * scale
            val x = (Math.sin(brng) * r).toInt().coerceIn(-35, 35)
            val y = (Math.cos(brng) * r).toInt().coerceIn(-5, 60)
            pts.add(x); pts.add(y)
        }
        // current position
        pts.add(0); pts.add(0)
        val r = route
        if (r != null && r.geometry.isNotEmpty()) {
            // sample up to 10 points ahead
            val step = maxOf(1, r.geometry.size / 10)
            var i = 0
            while (i < r.geometry.size && pts.size < 44) {
                val p = r.geometry[i]
                addPoint(p.first, p.second)
                i += step
            }
            val last = r.geometry.last()
            addPoint(last.first, last.second)
        } else if (dest != null) {
            addPoint(dest.lat, dest.lon)
        }
        return pts.take(48)
    }

    fun compute(lat: Double, lon: Double, headingDeg: Float, hasFix: Boolean, dest: Destination?): Guidance {
        if (dest == null) {
            return Guidance(
                distanceM = 0f, distNextM = 0f, arrowDeg = 0f, bearingDeg = 0f,
                turn = "head", instruction = "Ready", road = "", hasRoute = false
            )
        }
        val totalDist = NavMath.distanceMeters(lat, lon, dest.lat, dest.lon)
        val directBearing = NavMath.bearingDeg(lat, lon, dest.lat, dest.lon)

        val r = route
        if (r == null || r.steps.isEmpty()) {
            val arrow = if (hasFix) NavMath.arrowToDestination(headingDeg, directBearing) else directBearing
            return Guidance(
                distanceM = totalDist,
                distNextM = totalDist,
                arrowDeg = arrow,
                bearingDeg = directBearing,
                turn = if (totalDist < 30f) "arrive" else "head",
                instruction = if (totalDist < 30f) "Arrive at ${dest.name}" else "Head ${NavMath.cardinal(directBearing)} to ${dest.name}",
                road = dest.name,
                hasRoute = false
            )
        }

        // Advance maneuver when we've effectively reached/passed it.
        while (stepIndex < r.steps.size - 1) {
            val cur = r.steps[stepIndex]
            val next = r.steps[min(stepIndex + 1, r.steps.lastIndex)]
            val dCur = NavMath.distanceMeters(lat, lon, cur.lat, cur.lon)
            val dNext = NavMath.distanceMeters(lat, lon, next.lat, next.lon)
            // if we are very close to current maneuver or clearly closer to next, advance
            val passed = dCur < 28f || (dNext + 12f < dCur && dCur < 80f)
            if (passed) stepIndex++ else break
        }

        // choose the upcoming maneuver to show (next step with a real turn), else destination
        var targetIdx = min(stepIndex + 1, r.steps.lastIndex)
        val upcomingIdx = (stepIndex + 1..r.steps.lastIndex).firstOrNull { r.steps[it].turn != "head" && r.steps[it].turn != "straight" } ?: targetIdx
        // if the next real turn is far, still show next step; when close, show that turn
        val distToUpcoming = NavMath.distanceMeters(lat, lon, r.steps[upcomingIdx].lat, r.steps[upcomingIdx].lon)
        val nextStep = if (distToUpcoming < 180f || upcomingIdx == targetIdx) r.steps[upcomingIdx] else r.steps[targetIdx]

        val distToNext = NavMath.distanceMeters(lat, lon, nextStep.lat, nextStep.lon)
        val bearingToNext = NavMath.bearingDeg(lat, lon, nextStep.lat, nextStep.lon)
        val arrow = if (hasFix) NavMath.arrowToDestination(headingDeg, bearingToNext) else bearingToNext
        val arriving = totalDist < 30f
        val nearTurn = distToNext < 60f
        val instr = when {
            arriving -> "Arrive at ${dest.name}"
            nearTurn && nextStep.instruction.isNotBlank() -> nextStep.instruction
            nextStep.instruction.isNotBlank() -> "In ${NavMath.formatDistance(distToNext)} ${nextStep.instruction.replaceFirstChar { c -> c.lowercase() }}"
            else -> "Continue to ${dest.name}"
        }
        val turn = when {
            arriving -> "arrive"
            nearTurn -> nextStep.turn.ifBlank { "straight" }
            distToNext < 250f -> nextStep.turn.ifBlank { "straight" } // show upcoming turn type early
            stepIndex == 0 -> "head"
            else -> "straight"
        }

        return Guidance(
            distanceM = totalDist,
            distNextM = if (arriving) totalDist else distToNext,
            arrowDeg = if (arriving) directBearing else arrow,
            bearingDeg = bearingToNext,
            turn = turn,
            instruction = instr,
            road = nextStep.road,
            hasRoute = true
        )
    }
}

data class Guidance(
    val distanceM: Float,
    val distNextM: Float,
    val arrowDeg: Float,
    val bearingDeg: Float,
    val turn: String,
    val instruction: String,
    val road: String,
    val hasRoute: Boolean
)
