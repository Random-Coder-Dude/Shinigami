package Shinigami.model

import kotlinx.serialization.Serializable

@Serializable
data class ShinigamiConfig(
    val title: String = "Shinigami — 2026 Comp Health",
    val logsDir: String = "./logs",
    val ntRoot: String = "/Shinigami",
    val includeNonFmsLogs: Boolean = false,
    val motors: List<String> = emptyList(),
    val batteries: List<String> = emptyList(),
    val canBuses: List<String> = listOf("rio")
)

enum class MatchPhase(val code: String, val order: Int) {
    PRACTICE("P", 0),
    QUALIFICATION("Q", 1),
    ELIMINATION("E", 2),
    FINAL("F", 3),
    OTHER("X", 4);

    companion object {
        fun fromCode(code: String): MatchPhase =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: OTHER
    }
}

data class MatchId(
    val phase: MatchPhase,
    val number: Int,
    val fileName: String
) : Comparable<MatchId> {
    val label: String get() = if (phase == MatchPhase.OTHER) fileName else "${phase.code}$number"

    override fun compareTo(other: MatchId): Int =
        compareValuesBy(this, other, { it.phase.order }, { it.number }, { it.fileName })
}

data class MotorMatchMetrics(
    val match: MatchId,
    val driftScore: Double,       // S_m (%)
    val peakTempC: Double?,       // T_peak (°C)
    val thermalClimbRate: Double?, // dT/dt (°C/min)
    val sampleCount: Int
)

data class MotorReport(
    val name: String,
    val history: List<MotorMatchMetrics>,
    val priority: Double          // P_motor in [0, 100]
)

data class BatteryMatchMetrics(
    val match: MatchId,
    val rIntMilliohms: Double,    // R_int (mOhm)
    val vMin: Double,             // V_min (V)
    val brownoutCount: Int,       // N_brownouts
    val score: Double             // B_m
)

data class BatteryReport(
    val name: String,
    val history: List<BatteryMatchMetrics>,
    val priority: Double          // P_battery in [0, 100]
)

data class CanMatchMetrics(
    val match: MatchId,
    val meanUtil: Double,         // mu_CAN (%)
    val peakUtil: Double,         // u_peak (%)
    val score: Double             // C_m
)

data class CanReport(
    val busName: String,
    val history: List<CanMatchMetrics>,
    val priority: Double          // P_can in [0, 100]
)

enum class AlertTier { CRITICAL, WATCH, NOMINAL }

data class RankedAlert(
    val subsystemType: String,    // "MOTOR" | "BATTERY" | "CAN"
    val targetName: String,
    val priority: Double,
    val tier: AlertTier,
    val summary: String
)

data class EventDiagnosticsReport(
    val config: ShinigamiConfig,
    val baselineFiles: List<String>,
    val matches: List<MatchId>,
    val motorReports: List<MotorReport>,
    val batteryReports: List<BatteryReport>,
    val canReports: List<CanReport>,
    val alerts: List<RankedAlert>
)
