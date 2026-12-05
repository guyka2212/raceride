package com.raceride.shared.sim

import java.io.File

/** Writes the sample files into the directory given as the first argument. */
fun main(args: Array<String>) {
    val dir = File(args.firstOrNull() ?: "testdata").apply { mkdirs() }
    val karting = SampleFiles.karting()
    val dirt = SampleFiles.dirtbike()
    val files = mapOf(
        "karting_3min.rrdf" to karting,
        "dirtbike_3min.rrdf" to dirt,
        "truncated_karting.rrdf" to SampleFiles.truncated(karting),
        "corrupt_chunk_dirtbike.rrdf" to SampleFiles.corrupted(dirt),
        "future_v1_9_unknown_parts.rrdf" to SampleFiles.futureMinor(),
    )
    for ((name, bytes) in files) {
        File(dir, name).writeBytes(bytes)
        println("%-34s %,10d bytes".format(name, bytes.size))
    }
}
