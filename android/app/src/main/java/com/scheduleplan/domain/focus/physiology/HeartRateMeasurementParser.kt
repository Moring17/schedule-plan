package com.scheduleplan.domain.focus.physiology

object HeartRateMeasurementParser {
    fun parse(value: ByteArray): HeartRateMeasurementParseResult {
        if (value.isEmpty()) {
            return HeartRateMeasurementParseResult.Malformed(
                HeartRateMeasurementMalformedReason.EMPTY_PACKET
            )
        }
        val flags = value[0].toInt() and 0xFF
        val heartRateIsSixteenBit = flags and 0x01 != 0
        val heartRateSize = if (heartRateIsSixteenBit) 2 else 1
        if (value.size < 1 + heartRateSize) {
            return HeartRateMeasurementParseResult.Malformed(
                HeartRateMeasurementMalformedReason.HEART_RATE_TRUNCATED
            )
        }
        val heartRateBpm = if (heartRateIsSixteenBit) {
            littleEndianUInt16(value, 1)
        } else {
            value[1].toInt() and 0xFF
        }
        var offset = 1 + heartRateSize
        val energyExpendedPresent = flags and 0x08 != 0
        val energyExpended = if (energyExpendedPresent) {
            if (value.size < offset + 2) {
                return HeartRateMeasurementParseResult.Malformed(
                    HeartRateMeasurementMalformedReason.ENERGY_EXPENDED_TRUNCATED
                )
            }
            littleEndianUInt16(value, offset).also { offset += 2 }
        } else {
            null
        }
        val rrPresent = flags and 0x10 != 0
        if (!rrPresent && offset != value.size) {
            return HeartRateMeasurementParseResult.Malformed(
                HeartRateMeasurementMalformedReason.UNEXPECTED_TRAILING_DATA
            )
        }
        if (rrPresent && (value.size - offset) % 2 != 0) {
            return HeartRateMeasurementParseResult.Malformed(
                HeartRateMeasurementMalformedReason.RR_INTERVAL_TRUNCATED
            )
        }
        val rrRaw = if (rrPresent) {
            buildList {
                while (offset < value.size) {
                    add(littleEndianUInt16(value, offset))
                    offset += 2
                }
            }
        } else {
            emptyList()
        }
        val sensorContactSupported = flags and 0x04 != 0
        val sensorContact = when {
            !sensorContactSupported -> SensorContactStatus.NOT_SUPPORTED
            flags and 0x02 != 0 -> SensorContactStatus.DETECTED
            else -> SensorContactStatus.NOT_DETECTED
        }

        return HeartRateMeasurementParseResult.Parsed(
            HeartRateMeasurement(
                heartRateBpm = heartRateBpm,
                rrSource = if (rrRaw.isEmpty()) RrSource.ABSENT else RrSource.DEVICE,
                rrRaw = rrRaw,
                energyExpended = energyExpended,
                sensorContact = sensorContact
            )
        )
    }

    private fun littleEndianUInt16(value: ByteArray, offset: Int): Int =
        (value[offset].toInt() and 0xFF) or
            ((value[offset + 1].toInt() and 0xFF) shl 8)
}
