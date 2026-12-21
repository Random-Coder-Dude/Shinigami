package Shinigami.analysis

import Shinigami.model.MatchId
import Shinigami.model.MatchPhase
import Shinigami.model.ShinigamiConfig
import edu.wpi.first.util.datalog.DataLogReader
import java.io.File
import kotlin.math.abs

data class MotorSample(val v: Double, val i: Double, val w: Double)
data class TimedValue(val tSec: Double, val value: Double)
data class BatterySample(val vBus: Double, val iTotal: Double)

data class ParsedLog(
    val file: File,
    val matchId: MatchId,
    val isFmsAttached: Boolean,
    val motorSamples: Map<String, List<MotorSample>>,
    val motorTemps: Map<String, List<TimedValue>>,
    val batteryName: String?,
    val batterySamples: List<BatterySample>,
    val canSamples: Map<String, List<Double>>
)

object WpiLogParser {

    fun parse(file: File, config: ShinigamiConfig, overrideId: MatchId? = null): ParsedLog {
        val reader = DataLogReader(file.absolutePath)
        val root = config.ntRoot.trimEnd('/')

        val fmsTopic = "/FMSInfo/FMSControlData"
        val batNameTopic = "$root/battery/name"
        val batVoltTopic = "$root/battery/voltage"
        val batCurrTopic = "$root/battery/current"

        val motorTopics = config.motors.associateWith { name ->
            MotorTopicGroup(
                v = "$root/motors/$name/voltage",
                i = "$root/motors/$name/current",
                w = "$root/motors/$name/velocity",
                t = "$root/motors/$name/temp"
            )
        }
        val canTopics = config.canBuses.associateWith { bus -> "$root/canbus/$bus/utilization" }

        val entryNames = mutableMapOf<Int, String>()
        var isEnabled = false
        var everFms = false

        var latestBatName: String? = null
        var latestBatV = Double.NaN
        var latestBatI = Double.NaN

        val latestMotorV = mutableMapOf<String, Double>()
        val latestMotorI = mutableMapOf<String, Double>()
        val latestMotorW = mutableMapOf<String, Double>()

        val motorSamples = config.motors.associateWith { mutableListOf<MotorSample>() }
        val motorTemps = config.motors.associateWith { mutableListOf<TimedValue>() }
        val batterySamples = mutableListOf<BatterySample>()
        val canSamples = config.canBuses.associateWith { mutableListOf<Double>() }

        for (record in reader) {
            if (record.isStart) {
                entryNames[record.startData.entry] = record.startData.name
                continue
            }
            if (record.isFinish || record.isSetMetadata || record.isControl) continue

            val topic = entryNames[record.entry] ?: continue
            val tSec = record.timestamp / 1_000_000.0

            if (topic == fmsTopic) {
                val word = record.integer.toInt()
                isEnabled = (word and 0x01) != 0
                if ((word and 0x10) != 0) everFms = true
                continue
            }

            if (topic == batNameTopic) {
                val str = record.string.trim()
                if (str.isNotEmpty()) latestBatName = str
                continue
            }

            if (!isEnabled) continue

            when (topic) {
                batVoltTopic -> {
                    latestBatV = record.double
                    if (!latestBatV.isNaN() && !latestBatI.isNaN()) {
                        batterySamples.add(BatterySample(latestBatV, latestBatI))
                    }
                }
                batCurrTopic -> {
                    latestBatI = record.double
                    if (!latestBatV.isNaN() && !latestBatI.isNaN()) {
                        batterySamples.add(BatterySample(latestBatV, latestBatI))
                    }
                }
                else -> {
                    for ((motor, grp) in motorTopics) {
                        when (topic) {
                            grp.v -> {
                                latestMotorV[motor] = record.double
                                tryEmitMotorSample(motor, latestMotorV, latestMotorI, latestMotorW, motorSamples)
                            }
                            grp.i -> {
                                latestMotorI[motor] = record.double
                                tryEmitMotorSample(motor, latestMotorV, latestMotorI, latestMotorW, motorSamples)
                            }
                            grp.w -> {
                                latestMotorW[motor] = record.double
                                tryEmitMotorSample(motor, latestMotorV, latestMotorI, latestMotorW, motorSamples)
                            }
                            grp.t -> {
                                val temp = record.double
                                if (!temp.isNaN()) motorTemps[motor]?.add(TimedValue(tSec, temp))
                            }
                        }
                    }
                    for ((bus, canTopic) in canTopics) {
                        if (topic == canTopic) {
                            val util = record.double
                            if (!util.isNaN()) canSamples[bus]?.add(util)
                        }
                    }
                }
            }
        }

        val id = overrideId ?: MatchId(MatchPhase.OTHER, 0, file.name)
        return ParsedLog(
            file = file,
            matchId = id,
            isFmsAttached = everFms,
            motorSamples = motorSamples,
            motorTemps = motorTemps,
            batteryName = latestBatName,
            batterySamples = batterySamples,
            canSamples = canSamples
        )
    }

    private fun tryEmitMotorSample(
        motor: String,
        vMap: Map<String, Double>,
        iMap: Map<String, Double>,
        wMap: Map<String, Double>,
        out: Map<String, MutableList<MotorSample>>
    ) {
        val v = vMap[motor] ?: return
        val i = iMap[motor] ?: return
        val w = wMap[motor] ?: return
        if (abs(v) > 1.0 && abs(w) > 0.1 && abs(i) > 1.0) {
            out[motor]?.add(MotorSample(v, i, w))
        }
    }

    private data class MotorTopicGroup(val v: String, val i: String, val w: String, val t: String)
}
