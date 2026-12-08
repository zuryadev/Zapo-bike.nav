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

    fun compute(lat: Double, lon: Double, headingDeg: Float, hasFix: Boolean, dest: Destination?): Guidance {
        if (dest == null) {
            return Guidance(
                distanceM = 0f, distNextM = 0f, arrowDeg = 0f, bearingDeg = 0f,
                turn = "head", instruction = "Select a destination on map", road = "", hasRoute = false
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

        // advance step if close to current step target and next exists
        while (stepIndex < r.steps.size - 1) {
            val s = r.steps[stepIndex]
            val d = NavMath.distanceMeters(lat, lon, s.lat, s.lon)
            if (d < 25f) stepIndex++ else break
        }

        val step = r.steps[min(stepIndex, r.steps.lastIndex)]
        val nextIdx = min(stepIndex + 1, r.steps.lastIndex)
        val nextStep = r.steps[nextIdx]
        val distToNext = NavMath.distanceMeters(lat, lon, nextStep.lat, nextStep.lon)
        val bearingToNext = NavMath.bearingDeg(lat, lon, nextStep.lat, nextStep.lon)
        val arrow = if (hasFix) NavMath.arrowToDestination(headingDeg, bearingToNext) else bearingToNext
        val arriving = totalDist < 30f
        val instr = when {
            arriving -> "Arrive at ${dest.name}"
            stepIndex == 0 && step.turn == "head" -> "Head ${NavMath.cardinal(bearingToNext)}${if (nextStep.road.isNotBlank()) " on ${nextStep.road}" else ""}"
            nextStep.instruction.isNotBlank() -> nextStep.instruction
            else -> step.instruction
        }
        val turn = when {
            arriving -> "arrive"
            stepIndex == 0 && step.turn == "head" -> "head"
            else -> nextStep.turn.ifBlank { step.turn }
        }
        val shownDistNext = if (arriving) totalDist else distToNext

        return Guidance(
            distanceM = totalDist,
            distNextM = shownDistNext,
            arrowDeg = arrow,
            bearingDeg = bearingToNext,
            turn = turn,
            instruction = instr,
            road = nextStep.road.ifBlank { step.road },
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
