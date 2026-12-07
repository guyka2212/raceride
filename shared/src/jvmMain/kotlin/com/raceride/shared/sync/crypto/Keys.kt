package com.raceride.shared.sync.crypto

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object Hex {
    private const val DIGITS = "0123456789abcdef"

    fun encode(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (x in b) { sb.append(DIGITS[(x.toInt() shr 4) and 0xF]); sb.append(DIGITS[x.toInt() and 0xF]) }
        return sb.toString()
    }

    fun decode(s: String): ByteArray {
        require(s.length % 2 == 0) { "odd hex length" }
        return ByteArray(s.length / 2) { i ->
            val hi = Character.digit(s[2 * i], 16); val lo = Character.digit(s[2 * i + 1], 16)
            require(hi >= 0 && lo >= 0) { "not hex" }
            ((hi shl 4) or lo).toByte()
        }
    }
}

/** HKDF with HMAC-SHA256 (RFC 5869). */
object Hkdf {
    fun derive(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmac(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var pos = 0
        var counter = 1
        while (pos < length) {
            t = hmac(prk, t + info + byteArrayOf(counter++.toByte()))
            val n = minOf(t.size, length - pos)
            t.copyInto(out, pos, 0, n)
            pos += n
        }
        return out
    }

    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
}

/** The two working keys derived from a pairing's master key (docs/SYNC_PROTOCOL.md §2). */
class PairKeys(masterKey: ByteArray) {
    init { require(masterKey.size == 32) { "master key must be 32 bytes" } }
    val authKey: ByteArray = Hkdf.derive(masterKey, ByteArray(0), "rrdf-v1 auth".toByteArray(), 32)
    val encKey: ByteArray = Hkdf.derive(masterKey, ByteArray(0), "rrdf-v1 enc".toByteArray(), 32)

    companion object {
        /** The master key both sides compute after a successful SRP exchange. */
        fun masterFromPairing(srpSessionKey: ByteArray, deviceId: String, clientId: String): ByteArray =
            Hkdf.derive(srpSessionKey, "rrdf-v1 pair".toByteArray(), "$deviceId|$clientId".toByteArray(), 32)
    }
}

object SyncRandom {
    val secure = SecureRandom()
    fun bytes(n: Int) = ByteArray(n).also { secure.nextBytes(it) }

    /** Uniform 6-digit code, leading zeros allowed. */
    fun pairingCode(): String = "%06d".format(secure.nextInt(1_000_000))
}

/** SHA-256 of a whole stream, for download verification. */
fun sha256Hex(input: java.io.InputStream): String {
    val md = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(64 * 1024)
    while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
    return Hex.encode(md.digest())
}
