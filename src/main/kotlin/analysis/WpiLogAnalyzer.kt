package Shinigami.analysis

import Shinigami.model.*
import java.io.File

object WpiLogAnalyzer {

    private val MATCH_REGEX = Regex("""_([PQEF])(\d+)\.wpilog$""", RegexOption.IGNORE_CASE)
    private val BASELINE_REGEX = Regex("""^(baseline|normal).*\.wpilog$""", RegexOption.IGNORE_CASE)

    fun analyze(config: ShinigamiConfig): EventDiagnosticsReport {
        val dir = File(config.logsDir)
        val allFiles = dir.listFiles { f -> f.isFile && f.extension.equals("wpilog", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?: emptyList()

        val explicitBaselines = allFiles.filter { BASELINE_REGEX.matches(it.name) }
        val candidateLogs = allFiles.filterNot { BASELINE_REGEX.matches(it.name) }

        val parsedBaselines = explicitBaselines.map { WpiLogParser.parse(it, config) }
        val parsedMatchesAll = candidateLogs.mapNotNull { file ->
            val m = MATCH_REGEX.find(file.name)
            if (m != null) {
                val phase = MatchPhase.fromCode(m.groupValues[1])
                val num = m.groupValues[2].toIntOrNull() ?: 0
                WpiLogParser.parse(file, config, MatchId(phase, num, file.name))
            } else if (config.includeNonFmsLogs) {
                WpiLogParser.parse(file, config, MatchId(MatchPhase.OTHER, 0, file.name))
            } else null
        }.filter { config.includeNonFmsLogs || it.isFmsAttached || MATCH_REGEX.containsMatchIn(it.file.name) }
            .sortedBy { it.matchId }

        val effectiveBaselines = parsedBaselines.ifEmpty { parsedMatchesAll.take(2) }
        val timelineMatches = if (parsedBaselines.isNotEmpty()) parsedMatchesAll else parsedMatchesAll.drop(2)

        val motorReports = SubsystemScorers.scoreMotors(config, effectiveBaselines, timelineMatches)
        val batteryReports = SubsystemScorers.scoreBatteries(config, timelineMatches)
        val canReports = SubsystemScorers.scoreCanBuses(config, effectiveBaselines, timelineMatches)
        val alerts = SubsystemScorers.rankAlerts(motorReports, batteryReports, canReports)

        return EventDiagnosticsReport(
            config = config,
            baselineFiles = effectiveBaselines.map { it.file.name },
            matches = timelineMatches.map { it.matchId },
            motorReports = motorReports,
            batteryReports = batteryReports,
            canReports = canReports,
            alerts = alerts
        )
    }
}
