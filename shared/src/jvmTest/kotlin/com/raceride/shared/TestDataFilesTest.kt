package com.raceride.shared

import com.raceride.shared.format.RrdfReader
import com.raceride.shared.format.RrdfWriter
import com.raceride.shared.format.StandardChannels
import com.raceride.shared.io.FileSink
import com.raceride.shared.io.FileSource
import com.raceride.shared.sim.SampleFiles
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The committed /testdata files must stay readable forever: this guards against format drift. */
class TestDataFilesTest {
    private val dir = File(System.getProperty("rrdf.testdata") ?: "../testdata")
    private fun read(name: String) = FileSource(File(dir, name)).use { RrdfReader.read(it) }

    @Test fun committedFilesStillMatchTheGenerator() {
        assertTrue(File(dir, "karting_3min.rrdf").readBytes().contentEquals(SampleFiles.karting()),
            "testdata/karting_3min.rrdf differs from the generator: if the format changed on purpose, run :shared:generateTestData")
    }

    @Test fun cleanFilesReadWithoutDamage() {
        for (name in listOf("karting_3min.rrdf", "dirtbike_3min.rrdf")) {
            val f = read(name)
            assertTrue(f.diagnostics.finalized && !f.diagnostics.damaged, name)
            assertEquals(18_301, f.channel(StandardChannels.IMU_ACCEL)!!.size, name)
        }
    }

    @Test fun damagedFilesRecover() {
        val t = read("truncated_karting.rrdf")
        assertTrue(t.diagnostics.truncated && t.channel(StandardChannels.IMU_ACCEL)!!.size > 8000)
        val c = read("corrupt_chunk_dirtbike.rrdf")
        assertTrue(c.diagnostics.damaged && c.channel(StandardChannels.IMU_ACCEL)!!.size > 17_000)
        val fu = read("future_v1_9_unknown_parts.rrdf")
        assertEquals(9, fu.header.minor)
    }

    @Test fun fileSinkWritesAndResumes() {
        val tmp = File.createTempFile("rrdf", ".rrdf").apply { deleteOnExit() }
        tmp.delete()
        FileSink(tmp).use { sink ->
            val w = RrdfWriter.create(sink, com.raceride.shared.format.Fixtures.metadata(com.raceride.shared.format.Fixtures.standardChannels))
            for (i in 0 until 1000) w.append(2, i * 10_000_000L, 1.0, 2.0, 3.0)
            w.flush() // crash here: not finished
        }
        FileSink(tmp).use { sink ->
            val w = RrdfWriter.resume(sink)
            for (i in 1000 until 1500) w.append(2, i * 10_000_000L, 1.0, 2.0, 3.0)
            w.finish()
        }
        val f = FileSource(tmp).use { RrdfReader.read(it) }
        assertTrue(f.diagnostics.finalized && !f.diagnostics.damaged)
        assertEquals(1500, f.channel(StandardChannels.IMU_ACCEL)!!.size)
    }
}
