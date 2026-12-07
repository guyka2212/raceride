package com.raceride.shared.sync

import com.raceride.shared.sync.crypto.Hex
import com.raceride.shared.sync.crypto.Hkdf
import com.raceride.shared.sync.crypto.NonceCache
import com.raceride.shared.sync.crypto.OpeningInputStream
import com.raceride.shared.sync.crypto.SealedBodyException
import com.raceride.shared.sync.crypto.SealingOutputStream
import com.raceride.shared.sync.crypto.SrpClientSession
import com.raceride.shared.sync.crypto.SrpGroup
import com.raceride.shared.sync.crypto.SrpServerSession
import com.raceride.shared.sync.crypto.SyncRandom
import org.bouncycastle.crypto.agreement.srp.SRP6Client
import org.bouncycastle.crypto.agreement.srp.SRP6Server
import org.bouncycastle.crypto.agreement.srp.SRP6VerifierGenerator
import org.bouncycastle.crypto.digests.SHA256Digest
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.SecureRandom
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncCryptoTest {
    private val group = SrpGroup.RFC5054_2048
    private val id = SyncProtocol.SRP_IDENTITY
    private val salt = Hex.decode("beb25379d1a8581eb5a727673a2441ee")

    @Test fun groupIsASafePrime() {
        assertEquals(2048, group.n.bitLength())
        assertTrue(group.n.isProbablePrime(64))
        assertTrue(group.n.subtract(BigInteger.ONE).shiftRight(1).isProbablePrime(64))
    }

    @Test fun srpRoundTripAgreesOnKey() {
        val v = SrpServerSession.verifier(group, salt, id, "042917")
        val server = SrpServerSession(group, v)
        val client = SrpClientSession(group, salt, id, "042917", server.publicB)
        val r = assertNotNull(server.verify(client.publicA, client.m1))
        assertTrue(client.verifyServer(r.m2))
        assertContentEquals(client.sessionKey, r.sessionKey)
    }

    @Test fun srpWrongCodeIsRejected() {
        val server = SrpServerSession(group, SrpServerSession.verifier(group, salt, id, "042917"))
        val client = SrpClientSession(group, salt, id, "042918", server.publicB)
        assertNull(server.verify(client.publicA, client.m1))
    }

    @Test fun srpRejectsZeroA() {
        val server = SrpServerSession(group, SrpServerSession.verifier(group, salt, id, "1"))
        assertNull(server.verify(BigInteger.ZERO, BigInteger.ONE))
        assertNull(server.verify(group.n, BigInteger.ONE))
    }

    /** Our client against BouncyCastle's server: proves the formulas match a reference implementation. */
    @Test fun interopOurClientWithBouncyCastleServer() {
        val rnd = SecureRandom()
        val v = SRP6VerifierGenerator().apply { init(group.n, group.g, SHA256Digest()) }.generateVerifier(salt, id.toByteArray(), "123456".toByteArray())
        assertEquals(v, SrpServerSession.verifier(group, salt, id, "123456"))
        val bc = SRP6Server().apply { init(group.n, group.g, v, SHA256Digest(), rnd) }
        val b = bc.generateServerCredentials()
        val ours = SrpClientSession(group, salt, id, "123456", b)
        bc.calculateSecret(ours.publicA)
        assertTrue(bc.verifyClientEvidenceMessage(ours.m1))
        assertTrue(ours.verifyServer(bc.calculateServerEvidenceMessage()))
        assertContentEquals(bc.calculateSessionKey().toByteArray().stripSign().padTo(32), ours.sessionKey)
    }

    /** BouncyCastle's client against our server. */
    @Test fun interopBouncyCastleClientWithOurServer() {
        val ours = SrpServerSession(group, SrpServerSession.verifier(group, salt, id, "654321"))
        val bc = SRP6Client().apply { init(group.n, group.g, SHA256Digest(), SecureRandom()) }
        val a = bc.generateClientCredentials(salt, id.toByteArray(), "654321".toByteArray())
        bc.calculateSecret(ours.publicB)
        val r = assertNotNull(ours.verify(a, bc.calculateClientEvidenceMessage()))
        assertTrue(bc.verifyServerEvidenceMessage(r.m2))
    }

    @Test fun hkdfMatchesRfc5869Case1() {
        val okm = Hkdf.derive(
            ByteArray(22) { 0x0b },
            Hex.decode("000102030405060708090a0b0c"),
            Hex.decode("f0f1f2f3f4f5f6f7f8f9"),
            42,
        )
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", Hex.encode(okm))
    }

    @Test fun pairingCodesAreSixDigits() {
        repeat(200) { assertTrue(Regex("\\d{6}").matches(SyncRandom.pairingCode())) }
    }

    private val key = SyncRandom.bytes(32)
    private val reqNonce = SyncRandom.bytes(16)

    private fun seal(data: ByteArray): Pair<ByteArray, ByteArray> {
        val out = ByteArrayOutputStream()
        val s = SealingOutputStream(out, key, reqNonce)
        // Write in odd-sized pieces to cross frame boundaries.
        var i = 0
        while (i < data.size) { val n = minOf(7777, data.size - i); s.write(data, i, n); i += n }
        s.close()
        return out.toByteArray() to s.ivPrefix
    }

    private fun open(sealed: ByteArray, iv: ByteArray, nonce: ByteArray = reqNonce) =
        OpeningInputStream(ByteArrayInputStream(sealed), key, iv, nonce).readBytes()

    @Test fun sealedRoundTripAcrossFrames() {
        for (size in listOf(0, 1, 65536, 65537, 300_000)) {
            val data = Random(size).nextBytes(size)
            val (sealed, iv) = seal(data)
            assertContentEquals(data, open(sealed, iv), "size $size")
        }
    }

    @Test fun sealedDetectsTruncation() {
        val (sealed, iv) = seal(Random(1).nextBytes(200_000))
        // Cut exactly after the first full frame: the final frame is missing.
        val firstFrame = 4 + 65536 + 16
        assertFailsWith<SealedBodyException> { open(sealed.copyOf(firstFrame), iv) }
        assertFailsWith<SealedBodyException> { open(sealed.copyOf(sealed.size - 1), iv) }
    }

    @Test fun sealedDetectsTamperingAndWrongRequest() {
        val (sealed, iv) = seal("hello".toByteArray())
        val bad = sealed.copyOf().also { it[6] = (it[6].toInt() xor 1).toByte() }
        assertFailsWith<SealedBodyException> { open(bad, iv) }
        assertFailsWith<SealedBodyException> { open(sealed, iv, SyncRandom.bytes(16)) }
        // Clearing the final flag must fail too (it is authenticated).
        val unflagged = sealed.copyOf().also { it[0] = 0 }
        assertFailsWith<SealedBodyException> { open(unflagged, iv) }
    }

    @Test fun nonceCacheRejectsReplays() {
        val c = NonceCache(ttlMs = 1000)
        assertTrue(c.useOnce("a", 0))
        assertFalse(c.useOnce("a", 500))
        assertTrue(c.useOnce("b", 600))
        assertTrue(c.useOnce("a", 2000)) // expired, may be used again
    }

    private fun ByteArray.stripSign() = if (size > 1 && this[0] == 0.toByte()) copyOfRange(1, size) else this
    private fun ByteArray.padTo(n: Int) = if (size >= n) this else ByteArray(n - size) + this
}
