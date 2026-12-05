package com.raceride.shared.format

open class RrdfException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Not an RRDF file at all (bad magic, too short). */
class NotRrdfException(message: String) : RrdfException(message)

/** File was written by a newer, incompatible major version. */
class UnsupportedVersionException(val major: Int, val minor: Int) :
    RrdfException("This file uses RRDF format $major.$minor, but this app reads up to ${Rrdf.VERSION_MAJOR}.x. Please update RaceRide.")

/** The METADATA block is missing or unreadable, so channels cannot be interpreted. */
class UnrecoverableFileException(message: String) : RrdfException(message)
