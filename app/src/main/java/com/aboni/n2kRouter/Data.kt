package com.aboni.n2kRouter

import java.time.Instant

fun byteToInt(v: ByteArray, offset: Int, size: Int): Long? {
    if ((size+offset)>v.size) return null
    val bytes = v.copyOfRange(offset, offset + size)
    var result = 0L
    var shift = 0
    val negative = bytes[bytes.size-1] < 0
    for (byte in bytes) {
        var ub: UByte = byte.toUByte()
        if (negative) ub = ub.inv()
        result = result or ((ub.toInt() shl shift).toLong())
        shift += 8
    }
    return if (negative)
        -(result+1)
    else
        result
}

class Data {

    class DoubleValue(offset: Int, sz: Int, sg: Boolean, sc: Double) {
        private var iValue = IntValue(offset, sz,sg)
        private val scale = sc

        var valid = false
        var value = Double.NaN

        fun parse(data: ByteArray) {
            iValue.parse(data)
            valid = iValue.valid
            if (valid) value = iValue.value * scale
        }
    }

    open class IntValue(val offset: Int, val size: Int, val signed: Boolean) {
        var value: Long = 0
        var valid: Boolean = false

        fun parse(data: ByteArray) {
            if (data.size<(offset+size)) {
                valid = false
                return
            }
            val vv = byteToInt(data, offset, size)
            if (vv==null) {
                valid = false
            } else {
                value = vv
                val invalid = if (signed) (1L shl (size * 8 - 1)) - 1   // 0x7F.. for signed
                else (1L shl (size * 8)) - 1                            // 0xFF.. for unsigned
                valid = vv != invalid
            }
        }
    }

    class TimeValue(offset: Int) : IntValue(offset,4, false) {
        fun asTime(): Instant? {
            return if (valid) Instant.ofEpochSecond(value) else null
        }
    }
    /*
    Field	        Start	Size	Type	    End
    version	        0	    1	    uint8_t	    1
    _gpsFix	        1	    1	    int8_t	    2
    _atmo	        2	    4	    uint32_t	6
    _temp	        6	    2	    int16_t	    8
    _hum	        8	    2	    int16_t	    10
    _lat	        10	    4	    int32_t	    14
    _lon	        14	    4	    int32_t	    18
    _mem	        18	    4	    int32_t	    22
    _canbus	        22	    1	    int8_t	    23
    _canbus_s	    23	    4	    int32_t	    27
    _canbus_e	    27	    4	    int32_t	    31
    _sog	        31	    2	    int16_t	    33
    _cog	        33	    2	    int16_t	    35
    _rpm	        35	    2	    uint16_t	37
    _engine_time	37	    4	    uint32_t	41
    _timestamp	    41	    4	    int32_t	    45
    _services	    45	    2	    uint16_t	47
    _rpmAdj	        47	    4	    uint32_t	51
    _current	    51	    2	    int16_t	    53
    _voltage	    53	    2	    int16_t	    55
    _soc	        55	    2	    int16_t	    57
    _n2k_source	    57	    1	    uint8_t	    58
    _stw	        58	    2	    int16_t	    60
    _water_temp	    60	    2	    int16_t	    62
    _stw_adjustment	62	    4	    uint32_t	66
    _stw_alpha	    66	    4	    uint32_t	70
    _sea_temp_offset 70	    4	    int32_t	    74   (°C x100, added to the reading)
    _sea_temp_alpha	74	    4	    uint32_t	78
    _battery_capacity 78    2       uint16_t    80
    _default_passkey  80    1       uint8_t     81
    _magn_deviation   81    2       int16_t     83
    _dop              83    2       uint16_t    85   (assumed layout, scale 0.01)
    _uere             85    2       uint16_t    87   (assumed layout, scale 0.01, meters)
    _stw_table_count  93    1       uint8_t     94   (layout v13+)
    _stw_table        94    20      5 x (uint16_t raw speed kn x100, uint16_t true speed kn x100), unused slots zero   114

    */
    var gpsFix = IntValue(1, 1, false)
    var atmo = DoubleValue(2, 4, false, 0.001)
    var temp = DoubleValue(6, 2, true, 0.1)
    var hum = DoubleValue(8,2, true, 0.01)
    var lat = DoubleValue(10,4, true, 0.000001)
    var lon = DoubleValue(14,4, true, 0.000001)
    var sog = DoubleValue(31,2, true, 0.01)
    var cog = DoubleValue(33,2, true, 0.1)
    var soc = DoubleValue(55,2, true, 1.0)
    var current = DoubleValue(51,2, true, 0.01)
    var volts = DoubleValue(53,2, true, 0.01)
    var rpm = IntValue(35,2, false)
    var canErrors = IntValue(27,4, false)
    var canSent = IntValue(23,4, false)
    var heap = IntValue(18,4, false)
    var canActive = IntValue(22,1, false)
    var engineHours = IntValue(37,4, false)
    var utcTime = TimeValue(41)
    var servicesValue = IntValue(45,2, false)
    var rpmAdj = DoubleValue(47,4, false, 0.0001)
    var n2kSrc = IntValue(57,1, false)

    var stwPaddle = DoubleValue(58,2, true, 0.01)
    var seaTemp = DoubleValue(60,2, true, 0.1)

    var stwPaddleAdjustment = DoubleValue(62,4, false, 0.01)
    var stwPaddleAlpha = DoubleValue(66,4, false, 0.01)

    /** °C the router adds to the sea temperature reading (signed). */
    var seaTempOffset = DoubleValue(70, 4, true, 0.01)

    var seaTempAlpha = DoubleValue(74, 4, false, 0.01)

    var magneticDeviation = DoubleValue(81,2,true, 0.01)

    var hdop = DoubleValue(83, 2, false, 0.01)
    var uere = DoubleValue(91, 2, false, 0.01)

    // Estimated GPS position error (meters) = DOP * UERE
    var gpsPrecision = Double.NaN
        private set
    val gpsPrecisionValid: Boolean
        get() = !gpsPrecision.isNaN()
    var batteryCapacity = IntValue(78, 2, false)

    /** The paddle calibration table the router holds; null when its firmware has none (layout < 13) or it is unreadable. */
    var stwTable: List<StwPoint>? = null

    var canSentPeriod = -1
    var canErrorsPeriod = -1
    var lastCanErrors = -1
    var lastCanSent = -1

    var version = -1

    fun parse(data: ByteArray) {
        if (data.isEmpty()) {
            appendLog("WARNING: empty telemetry payload")
            return
        }

        version = data[0].toInt()
        if (version < 10) {
            appendLog("WARNING: unsupported telemetry payload version=$version")
            return
        }

        stwTable = parseStwTable(data)
        gpsFix.parse(data)
        atmo.parse(data)
        temp.parse(data)
        hum.parse(data)
        lat.parse(data)
        lon.parse(data)
        heap.parse(data)
        canActive.parse(data)
        canSent.parse(data)
        canErrors.parse(data)
        sog.parse(data)
        cog.parse(data)
        rpm.parse(data)
        engineHours.parse(data)
        utcTime.parse(data)
        servicesValue.parse(data)
        rpmAdj.parse(data)
        current.parse(data)
        volts.parse(data)
        soc.parse(data)
        n2kSrc.parse(data)
        stwPaddle.parse(data)
        seaTemp.parse(data)
        stwPaddleAdjustment.parse(data)
        stwPaddleAlpha.parse(data)
        seaTempAlpha.parse(data)
        seaTempOffset.parse(data)
        magneticDeviation.parse(data)
        hdop.parse(data)
        uere.parse(data)
        gpsPrecision = if (hdop.valid && uere.valid) hdop.value * uere.value else Double.NaN
        batteryCapacity.parse(data)

        if (canSent.valid) {
            if (lastCanSent != -1) {
                canSentPeriod = canSent.value.toInt() - lastCanSent
            }
            lastCanSent = canSent.value.toInt()
        }

        if (canErrors.valid) {
            if (lastCanErrors != -1) {
                canErrorsPeriod = canErrors.value.toInt() - lastCanErrors
            }
            lastCanErrors = canErrors.value.toInt()
        }
    }

    fun getServices(): IntValue {
        return servicesValue
    }

    private fun parseStwTable(data: ByteArray): List<StwPoint>? {
        if (version < STW_TABLE_VERSION || data.size < STW_TABLE_END) return null
        val count = data[STW_TABLE_COUNT_OFFSET].toInt() and 0xFF
        if (count > STW_TABLE_MAX_POINTS) return null
        return List(count) { i ->
            val o = STW_TABLE_OFFSET + 4 * i
            StwPoint(byteToInt(data, o, 2)!!.toInt() and 0xFFFF, byteToInt(data, o + 2, 2)!!.toInt() and 0xFFFF)
        }
    }

    private companion object {
        const val STW_TABLE_VERSION = 13
        const val STW_TABLE_COUNT_OFFSET = 93
        const val STW_TABLE_OFFSET = 94
        const val STW_TABLE_END = STW_TABLE_OFFSET + 4 * STW_TABLE_MAX_POINTS
    }
}
