package com.raceride.shared.format

import com.raceride.shared.io.ByteArraySource
import com.raceride.shared.sim.SampleFiles
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class VersionTest {
    @Test fun newerMajorIsRefusedWithClearError() {
        val bytes = Fixtures.writeSmall(seconds = 1).toByteArray()
        FileHeader.encode(0, version = 2 shl 8).copyInto(bytes)
        val e = assertFailsWith<UnsupportedVersionException> { RrdfReader.read(ByteArraySource(bytes)) }
        assertEquals(2, e.major)
    }

    @Test fun newerMinorWithUnknownPartsIsReadable() {
        val f = RrdfReader.read(ByteArraySource(SampleFiles.futureMinor()))
        assertEquals(1, f.header.major)
        assertEquals(9, f.header.minor)
        assertEquals(1, f.diagnostics.skippedUnknownBlocks)
        assertEquals(setOf(40), f.diagnostics.skippedUnknownChannels)
        assertTrue(!f.diagnostics.damaged, f.diagnostics.toString())
        // unknown metadata is preserved in the raw JSON
        assertEquals("from v1.9", f.metadataJson["futureField"]!!.jsonObject["hello"]!!.jsonPrimitive.content)
        assertTrue(f.channel(StandardChannels.IMU_ACCEL)!!.size > 1000)
    }

    @Test fun headerChecksumMismatchIsOnlyAWarning() {
        val bytes = Fixtures.writeSmall(seconds = 1).toByteArray()
        bytes[8] = 1 // reserved byte, covered by header CRC
        val f = RrdfReader.read(ByteArraySource(bytes))
        assertTrue(!f.diagnostics.headerCrcOk)
        assertTrue(f.diagnostics.warnings.isNotEmpty())
    }
}
