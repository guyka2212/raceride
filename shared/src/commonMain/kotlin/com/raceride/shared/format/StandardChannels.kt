package com.raceride.shared.format

/** The standard channel registry (spec §7). IDs are assigned per file; names are the contract. */
object StandardChannels {
    const val GPS_FIX = "gps.fix"
    const val GNSS_STATUS = "gnss.status"
    const val IMU_ACCEL = "imu.accel"
    const val IMU_ACCEL_LINEAR = "imu.accel_linear"
    const val IMU_GYRO = "imu.gyro"
    const val IMU_ROTVEC = "imu.rotvec"
    const val IMU_MAG = "imu.mag"
    const val ENV_PRESSURE = "env.pressure"
    const val VEH_ACCEL = "veh.accel"
    const val VEH_ATTITUDE = "veh.attitude"
    const val SYS_BATTERY = "sys.battery"
    const val EVENTS = "events"

    val GPS_FIX_COMPONENTS = listOf(
        "lat", "lon", "altEllipsoid", "altMsl", "hAcc", "vAcc", "speed", "speedAcc", "bearing", "bearingAcc",
    )

    fun gpsFix(id: Int, rateHz: Double, source: String = "GPS_PROVIDER") = ChannelDef(
        id, GPS_FIX, GPS_FIX_COMPONENTS, ValueType.F64.id, "deg,deg,m,m,m,m,m/s,m/s,deg,deg",
        frame = "wgs84", nominalRateHz = rateHz, source = source,
    )
    fun gnssStatus(id: Int) = ChannelDef(
        id, GNSS_STATUS, listOf("satsUsed", "satsVisible", "meanCn0"), ValueType.F32.id, "count,count,dB-Hz",
        nominalRateHz = 1.0, source = "GnssStatus",
    )
    fun accel(id: Int, rateHz: Double = 100.0, sensorName: String? = null) = xyz(id, IMU_ACCEL, "m/s^2", rateHz, "TYPE_ACCELEROMETER", sensorName)
    fun accelLinear(id: Int, rateHz: Double = 100.0, sensorName: String? = null) = xyz(id, IMU_ACCEL_LINEAR, "m/s^2", rateHz, "TYPE_LINEAR_ACCELERATION", sensorName)
    fun gyro(id: Int, rateHz: Double = 100.0, sensorName: String? = null) = xyz(id, IMU_GYRO, "rad/s", rateHz, "TYPE_GYROSCOPE", sensorName)
    fun mag(id: Int, rateHz: Double = 25.0, sensorName: String? = null) = xyz(id, IMU_MAG, "uT", rateHz, "TYPE_MAGNETIC_FIELD", sensorName)
    fun rotationVector(id: Int, rateHz: Double = 50.0, sensorName: String? = null) = ChannelDef(
        id, IMU_ROTVEC, listOf("x", "y", "z", "w", "headingAcc"), ValueType.F32.id, "1,1,1,1,rad",
        frame = "phone", nominalRateHz = rateHz, source = "TYPE_ROTATION_VECTOR", sensorName = sensorName,
    )
    fun pressure(id: Int, rateHz: Double = 10.0, sensorName: String? = null) = ChannelDef(
        id, ENV_PRESSURE, listOf("p"), ValueType.F32.id, "hPa", nominalRateHz = rateHz,
        source = "TYPE_PRESSURE", sensorName = sensorName,
    )
    fun vehicleAccel(id: Int, rateHz: Double = 100.0) = ChannelDef(
        id, VEH_ACCEL, listOf("long", "lat", "vert"), ValueType.F32.id, "m/s^2",
        frame = "vehicle", nominalRateHz = rateHz, derived = true,
    )
    fun vehicleAttitude(id: Int, rateHz: Double = 50.0) = ChannelDef(
        id, VEH_ATTITUDE, listOf("roll", "pitch"), ValueType.F32.id, "rad",
        frame = "vehicle", nominalRateHz = rateHz, derived = true,
    )
    fun battery(id: Int) = ChannelDef(
        id, SYS_BATTERY, listOf("percent", "tempC"), ValueType.F32.id, "%,degC", nominalRateHz = 0.1,
    )
    fun events(id: Int) = ChannelDef(id, EVENTS, emptyList(), ValueType.EVENT.id)

    private fun xyz(id: Int, name: String, unit: String, rate: Double, source: String, sensorName: String?) =
        ChannelDef(id, name, listOf("x", "y", "z"), ValueType.F32.id, unit, frame = "phone",
            nominalRateHz = rate, source = source, sensorName = sensorName)
}
