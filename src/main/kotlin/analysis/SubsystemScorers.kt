package Shinigami.analysis

import Shinigami.model.*
import kotlin.math.max
import kotlin.math.min

object SubsystemScorers {

    fun scoreMotors(
        config: ShinigamiConfig,
        baselines: List<ParsedLog>,
        matches: List<ParsedLog>
    ): List<MotorReport> {
        return config.motors.map { motor ->
            val baseSamples = baselines.flatMap { it.motorSamples[motor].orEmpty() }
            val baseModel = LinearSolver3x3.fitMotorSurface(
                voltages = baseSamples.map { it.v },
                velocities = baseSamples.map { it.w },
                currents = baseSamples.map { it.i }
            )

            val history = matches.mapNotNull { log ->
                val samples = log.motorSamples[motor].orEmpty()
                val matchModel = LinearSolver3x3.fitMotorSurface(
                    voltages = samples.map { it.v },
                    velocities = samples.map { it.w },
                    currents = samples.map { it.i }
                )
                val drift = if (baseModel != null && matchModel != null) {
                    matchModel.driftScoreAgainst(baseModel)
                } else 0.0

                val temps = log.motorTemps[motor].orEmpty()
                val peakTemp = temps.maxOfOrNull { it.value }
                val climbRate = if (temps.size >= 2) {
                    val dtMin = (temps.last().tSec - temps.first().tSec) / 60.0
                    if (dtMin > 0.05 && peakTemp != null) (peakTemp - temps.first().value) / dtMin else 0.0
                } else null

                if (samples.isEmpty() && temps.isEmpty()) null
                else MotorMatchMetrics(
                    match = log.matchId,
                    driftScore = drift,
                    peakTempC = peakTemp,
                    thermalClimbRate = climbRate,
                    sampleCount = samples.size
                )
            }

            val latest = history.lastOrNull()
            val prev = if (history.size >= 2) history[history.size - 2] else null
            val sLatest = latest?.driftScore ?: 0.0
            val sPrev = prev?.driftScore ?: sLatest
            val tPeak = latest?.peakTempC ?: 0.0

            val pMotor = clamp(
                max(
                    2.5 * sLatest,
                    max(4.0 * max(0.0, sLatest - sPrev), 2.0 * max(0.0, tPeak - 50.0))
                ),
                0.0, 100.0
            )

            MotorReport(motor, history, pMotor)
        }
    }

    fun scoreBatteries(
        config: ShinigamiConfig,
        matches: List<ParsedLog>
    ): List<BatteryReport> {
        val latestMatch = matches.lastOrNull()?.matchId
        val grouped = matches.filter { it.batteryName != null && it.batterySamples.size >= 5 }
            .groupBy { it.batteryName!! }

        val allBatNames = (config.batteries + grouped.keys).distinct()

        return allBatNames.map { batName ->
            val batLogs = grouped[batName].orEmpty()
            val history = batLogs.map { log ->
                val samples = log.batterySamples
                val meanI = samples.map { it.iTotal }.average()
                val meanV = samples.map { it.vBus }.average()

                var num = 0.0
                var den = 0.0
                for (s in samples) {
                    val di = s.iTotal - meanI
                    val dv = s.vBus - meanV
                    num += di * dv
                    den += di * di
                }
                val rInt = if (den > 1e-6) max(0.0, -1000.0 * (num / den)) else 0.0
                val vMin = samples.minOf { it.vBus }

                // Count rising-edge brownout events (< 6.8V) instead of every 50ms sample
                var brownouts = 0
                var inBrownout = false
                for (s in samples) {
                    val below = s.vBus < 6.8
                    if (below && !inBrownout) brownouts++
                    inBrownout = below
                }

                // Ignore brownout dips in the sag penalty since brownouts have their own +25 event penalty
                val effectiveSagV = if (brownouts > 0) 9.5 else vMin
                val score = rInt + 12.0 * max(0.0, 9.5 - effectiveSagV) + 25.0 * brownouts
                BatteryMatchMetrics(log.matchId, rInt, vMin, brownouts, score)
            }

            val priority = if (history.isEmpty()) {
                0.0
            } else {
                val bLatest = history.last().score
                val bMean = history.map { it.score }.average()
                val bEff = 0.7 * bLatest + 0.3 * bMean
                val totalBrownouts = history.sumOf { it.brownoutCount }
                val baseP = clamp(4.5 * (bEff - 16.0), 0.0, 100.0)
                val withBrownout = if (totalBrownouts > 0) max(85.0, baseP) else baseP
                val recencyBoost = if (history.last().match == latestMatch) 5.0 else 0.0
                clamp(withBrownout + recencyBoost, 0.0, 100.0)
            }

            BatteryReport(batName, history, priority)
        }
    }

    fun scoreCanBuses(
        config: ShinigamiConfig,
        baselines: List<ParsedLog>,
        matches: List<ParsedLog>
    ): List<CanReport> {
        return config.canBuses.map { bus ->
            val baseSamples = baselines.flatMap { it.canSamples[bus].orEmpty() }
            val muBase = if (baseSamples.isNotEmpty()) baseSamples.average() else 0.0

            val history = matches.mapNotNull { log ->
                val samples = log.canSamples[bus].orEmpty()
                if (samples.isEmpty()) null
                else {
                    val mean = samples.average()
                    val peak = samples.max()
                    val score = mean + 0.5 * max(0.0, peak - 80.0)
                    CanMatchMetrics(log.matchId, mean, peak, score)
                }
            }

            val latest = history.lastOrNull()
            val pCan = if (latest == null) 0.0 else {
                clamp(
                    max(
                        2.0 * max(0.0, latest.meanUtil - 45.0),
                        max(
                            3.0 * max(0.0, latest.peakUtil - 65.0),
                            3.5 * max(0.0, latest.meanUtil - muBase)
                        )
                    ),
                    0.0, 100.0
                )
            }

            CanReport(bus, history, pCan)
        }
    }

    fun rankAlerts(
        motors: List<MotorReport>,
        batteries: List<BatteryReport>,
        cans: List<CanReport>
    ): List<RankedAlert> {
        val raw = mutableListOf<RankedAlert>()

        for (m in motors) {
            val tier = toTier(m.priority)
            if (tier != AlertTier.NOMINAL) {
                val last = m.history.lastOrNull()
                val tempTxt = last?.peakTempC?.let { " | Peak %.1f°C".format(it) } ?: ""
                raw.add(
                    RankedAlert(
                        "MOTOR", m.name, m.priority, tier,
                        "Drift %.1f%%%s".format(last?.driftScore ?: 0.0, tempTxt)
                    )
                )
            }
        }

        for (b in batteries) {
            val tier = toTier(b.priority)
            if (tier != AlertTier.NOMINAL) {
                val last = b.history.lastOrNull()
                raw.add(
                    RankedAlert(
                        "BATTERY", b.name, b.priority, tier,
                        "R_int %.1f mΩ | V_min %.2fV".format(last?.rIntMilliohms ?: 0.0, last?.vMin ?: 0.0)
                    )
                )
            }
        }

        for (c in cans) {
            val tier = toTier(c.priority)
            if (tier != AlertTier.NOMINAL) {
                val last = c.history.lastOrNull()
                raw.add(
                    RankedAlert(
                        "CAN", c.busName, c.priority, tier,
                        "Mean %.1f%% | Peak %.1f%%".format(last?.meanUtil ?: 0.0, last?.peakUtil ?: 0.0)
                    )
                )
            }
        }

        return raw.sortedByDescending { it.priority }
    }

    private fun toTier(p: Double): AlertTier = when {
        p >= 70.0 -> AlertTier.CRITICAL
        p >= 35.0 -> AlertTier.WATCH
        else -> AlertTier.NOMINAL
    }

    private fun clamp(v: Double, lo: Double, hi: Double): Double = max(lo, min(hi, v))
}
