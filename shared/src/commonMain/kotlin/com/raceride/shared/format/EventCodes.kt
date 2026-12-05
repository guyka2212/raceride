package com.raceride.shared.format

/** Event codes for the `events` channel. Codes >= 0x8000 are vendor-defined. */
object EventCode {
    const val USER_MARKER = 1
    const val LAP = 2
    const val SECTOR = 3
    const val GPS_LOST = 4
    const val GPS_REGAINED = 5
    const val CALIB_START = 6
    const val CALIB_END = 7
    const val RECORDING_RESUMED = 8
    const val SENSOR_ERROR = 9
    const val LOW_STORAGE = 10
    const val JUMP = 11

    fun name(code: Int): String = when (code) {
        USER_MARKER -> "USER_MARKER"; LAP -> "LAP"; SECTOR -> "SECTOR"; GPS_LOST -> "GPS_LOST"
        GPS_REGAINED -> "GPS_REGAINED"; CALIB_START -> "CALIB_START"; CALIB_END -> "CALIB_END"
        RECORDING_RESUMED -> "RECORDING_RESUMED"; SENSOR_ERROR -> "SENSOR_ERROR"
        LOW_STORAGE -> "LOW_STORAGE"; JUMP -> "JUMP"
        else -> if (code >= 0x8000) "VENDOR_$code" else "UNKNOWN_$code"
    }
}
