package com.scheduleplan.domain.focus.analysis

internal data class FocusInterval(
    val startedAtMillis: Long,
    val endedAtMillis: Long
) {
    val durationMillis: Long
        get() = endedAtMillis - startedAtMillis
}

internal object FocusIntervalMath {
    fun clipAndMerge(
        intervals: List<FocusInterval>,
        range: FocusInterval
    ): List<FocusInterval> {
        val clipped = intervals.mapNotNull { interval ->
            val start = maxOf(interval.startedAtMillis, range.startedAtMillis)
            val end = minOf(interval.endedAtMillis, range.endedAtMillis)
            if (end > start) FocusInterval(start, end) else null
        }.sortedBy(FocusInterval::startedAtMillis)

        return clipped.fold(emptyList()) { merged, interval ->
            val previous = merged.lastOrNull()
            if (previous == null || interval.startedAtMillis > previous.endedAtMillis) {
                merged + interval
            } else {
                merged.dropLast(1) + previous.copy(
                    endedAtMillis = maxOf(previous.endedAtMillis, interval.endedAtMillis)
                )
            }
        }
    }

    fun totalDuration(intervals: List<FocusInterval>): Long =
        intervals.sumOf(FocusInterval::durationMillis)

    fun durationOutside(
        intervals: List<FocusInterval>,
        removed: List<FocusInterval>
    ): Long = intervals.sumOf { interval ->
        interval.durationMillis - overlapDuration(interval, removed)
    }

    fun longestIncludedDuration(
        range: FocusInterval,
        neutral: List<FocusInterval>,
        chargeable: List<FocusInterval>
    ): Long {
        val boundaries = buildSet {
            add(range.startedAtMillis)
            add(range.endedAtMillis)
            neutral.forEach { interval ->
                add(interval.startedAtMillis)
                add(interval.endedAtMillis)
            }
            chargeable.forEach { interval ->
                add(interval.startedAtMillis)
                add(interval.endedAtMillis)
            }
        }.sorted()

        var longest = 0L
        var current = 0L
        boundaries.zipWithNext().forEach { (start, end) ->
            when {
                neutral.any { it.startedAtMillis <= start && it.endedAtMillis >= end } -> Unit
                chargeable.any { it.startedAtMillis <= start && it.endedAtMillis >= end } -> {
                    longest = maxOf(longest, current)
                    current = 0L
                }
                else -> current += end - start
            }
        }
        return maxOf(longest, current)
    }

    private fun overlapDuration(
        interval: FocusInterval,
        others: List<FocusInterval>
    ): Long = others.sumOf { other ->
        (minOf(interval.endedAtMillis, other.endedAtMillis) -
            maxOf(interval.startedAtMillis, other.startedAtMillis)).coerceAtLeast(0L)
    }
}
