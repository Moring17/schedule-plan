package com.scheduleplan.domain.focus.physiology

data class HeartRatePacket(
    val sessionId: Long,
    val connectionGeneration: Long,
    val sequenceNo: Long,
    val receivedAtMillis: Long,
    val measurement: HeartRateMeasurement
)

data class TimedRrInterval(
    val sessionId: Long,
    val connectionGeneration: Long,
    val sequenceNo: Long,
    val indexInPacket: Int,
    val raw: Int,
    val durationMillis: Double,
    val endedAtMillis: Double
)

data class PhysiologyWindowRange(
    val startedAtMillis: Long,
    val endedAtMillis: Long
)

sealed interface RrTimelineResult {
    data class Built(
        val intervals: List<TimedRrInterval>
    ) : RrTimelineResult

    data class Invalid(
        val reason: RrTimelineInvalidReason
    ) : RrTimelineResult
}

enum class RrTimelineInvalidReason {
    DUPLICATE_PACKET
}

object RrTimeline {
    private const val WINDOW_MILLIS = 60_000L
    private const val STEP_MILLIS = 30_000L

    fun build(packets: List<HeartRatePacket>): RrTimelineResult {
        val packetKeys = packets.map { packet ->
            Triple(packet.sessionId, packet.connectionGeneration, packet.sequenceNo)
        }
        if (packetKeys.distinct().size != packetKeys.size) {
            return RrTimelineResult.Invalid(RrTimelineInvalidReason.DUPLICATE_PACKET)
        }
        val orderedPackets = packets.sortedWith(
            compareBy<HeartRatePacket> { it.receivedAtMillis }
                .thenBy { it.connectionGeneration }
                .thenBy { it.sequenceNo }
        )
        return RrTimelineResult.Built(
            intervals = orderedPackets.flatMap(::intervalsForPacket)
        )
    }

    fun candidateWindows(
        sessionStartedAtMillis: Long,
        throughMillis: Long
    ): List<PhysiologyWindowRange> {
        val firstEnd = sessionStartedAtMillis + WINDOW_MILLIS
        if (throughMillis < firstEnd) return emptyList()
        return buildList {
            var windowEnd = firstEnd
            while (windowEnd <= throughMillis) {
                add(
                    PhysiologyWindowRange(
                        startedAtMillis = windowEnd - WINDOW_MILLIS,
                        endedAtMillis = windowEnd
                    )
                )
                windowEnd += STEP_MILLIS
            }
        }
    }

    private fun intervalsForPacket(packet: HeartRatePacket): List<TimedRrInterval> {
        val durations = packet.measurement.rrRaw.map(::rrMillis)
        val endedAt = MutableList(durations.size) { 0.0 }
        var nextEnd = packet.receivedAtMillis.toDouble()
        for (index in durations.indices.reversed()) {
            endedAt[index] = nextEnd
            nextEnd -= durations[index]
        }
        return packet.measurement.rrRaw.mapIndexed { index, raw ->
            TimedRrInterval(
                sessionId = packet.sessionId,
                connectionGeneration = packet.connectionGeneration,
                sequenceNo = packet.sequenceNo,
                indexInPacket = index,
                raw = raw,
                durationMillis = durations[index],
                endedAtMillis = endedAt[index]
            )
        }
    }

    private fun rrMillis(raw: Int): Double = raw * 1_000.0 / 1_024.0
}
