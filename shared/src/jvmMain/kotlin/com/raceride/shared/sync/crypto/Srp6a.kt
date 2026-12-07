package com.raceride.shared.sync.crypto

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/** An SRP group: safe prime [n], generator [g], and the hash used throughout. */
class SrpGroup(val n: BigInteger, val g: BigInteger, val hashAlgorithm: String = "SHA-256") {
    internal val padLength = (n.bitLength() + 7) / 8

    companion object {
        /** RFC 5054 appendix A, 2048-bit group. */
        val RFC5054_2048 = SrpGroup(
            BigInteger(
                ("AC6BDB41324A9A9BF166DE5E1389582FAF72B6651987EE07FC3192943DB56050A37329CBB4A099ED8193E075" +
                    "7767A13DD52312AB4B03310DCD7F48A9DA04FD50E8083969EDB767B0CF6095179A163AB3661A05FBD5FAAAE8" +
                    "2918A9962F0B93B855F97993EC975EEAA80D740ADBF4FF747359D041D5C33EA71D281E446B14773BCA97B43A" +
                    "23FB801676BD207A436C6481F1D2B9078717461A5B9D32E688F87748544523B524B0D57D5EA77A2775D2ECFA" +
                    "032CFBDBF52FB3786160279004E57AE6AF874E7303CE53299CCC041C7BC308D82A5698F3A8D0C38271AE35F8" +
                    "E9DBFBB694B5C803D89F7AE435DE236D525F54759B65E372FCD68EF20FA7111F9E4AFF73"),
                16,
            ),
            BigInteger.TWO,
        )
    }
}

/**
 * SRP-6a (RFC 5054 / RFC 2945) with the formulas BouncyCastle's SRP6Client/SRP6Server use, so the
 * two interoperate (the tests check this). Used to turn the phone's 6-digit pairing code into a strong
 * shared key without the code ever crossing the network. See docs/SYNC_PROTOCOL.md §3.
 */
internal class Srp(private val group: SrpGroup) {
    private val n = group.n
    private val g = group.g

    fun hash(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance(group.hashAlgorithm)
        for (p in parts) md.update(p)
        return md.digest()
    }

    fun pad(v: BigInteger): ByteArray {
        val raw = v.toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        require(raw.size <= group.padLength) { "value larger than N" }
        return ByteArray(group.padLength - raw.size) + raw
    }

    fun num(bytes: ByteArray) = BigInteger(1, bytes)

    val k: BigInteger by lazy { num(hash(pad(n), pad(g))) }

    fun x(salt: ByteArray, identity: String, password: String): BigInteger =
        num(hash(salt, hash("$identity:$password".toByteArray(Charsets.UTF_8))))

    fun verifier(salt: ByteArray, identity: String, password: String): BigInteger = g.modPow(x(salt, identity, password), n)

    fun u(a: BigInteger, b: BigInteger) = num(hash(pad(a), pad(b)))

    fun m1(a: BigInteger, b: BigInteger, s: BigInteger) = num(hash(pad(a), pad(b), pad(s)))

    fun m2(a: BigInteger, m1: BigInteger, s: BigInteger) = num(hash(pad(a), pad(m1), pad(s)))

    fun sessionKey(s: BigInteger): ByteArray = hash(pad(s))

    /** Random exponent of 256 bits, as RFC 5054 recommends (at least 256), never 0. */
    fun randomExponent(random: SecureRandom): BigInteger {
        while (true) {
            val r = BigInteger(256, random).mod(n)
            if (r.signum() > 0) return r
        }
    }

    fun isValidPublic(v: BigInteger) = v.signum() > 0 && v.mod(n).signum() != 0 && v < n
}

/** The phone's side of one pairing attempt. */
class SrpServerSession(group: SrpGroup, private val verifier: BigInteger, random: SecureRandom = SecureRandom()) {
    private val srp = Srp(group)
    private val b = srp.randomExponent(random)
    val publicB: BigInteger = (srp.k.multiply(verifier) + group.g.modPow(b, group.n)).mod(group.n)
    private val n = group.n

    /** Result of a successful exchange: the evidence to send back and the shared session key. */
    class Result(val m2: BigInteger, val sessionKey: ByteArray)

    /** Checks the computer's proof. Returns null when the code was wrong (or the values are invalid). */
    fun verify(publicA: BigInteger, m1: BigInteger): Result? {
        if (!srp.isValidPublic(publicA)) return null
        val u = srp.u(publicA, publicB)
        if (u.signum() == 0) return null
        val s = publicA.multiply(verifier.modPow(u, n)).mod(n).modPow(b, n)
        val expected = srp.m1(publicA, publicB, s)
        if (!MessageDigest.isEqual(srp.pad(expected), srp.pad(m1.mod(n)))) return null
        return Result(srp.m2(publicA, expected, s), srp.sessionKey(s))
    }

    companion object {
        fun verifier(group: SrpGroup, salt: ByteArray, identity: String, password: String): BigInteger =
            Srp(group).verifier(salt, identity, password)
    }
}

/** The computer's side: computes A and the proof M1 from the code, then checks the phone's M2. */
class SrpClientSession(
    group: SrpGroup,
    salt: ByteArray,
    identity: String,
    password: String,
    val publicB: BigInteger,
    random: SecureRandom = SecureRandom(),
) {
    private val srp = Srp(group)
    private val n = group.n
    private val a = srp.randomExponent(random)
    val publicA: BigInteger = group.g.modPow(a, n)
    private val s: BigInteger
    val m1: BigInteger

    init {
        require(srp.isValidPublic(publicB)) { "Invalid server value" }
        val u = srp.u(publicA, publicB)
        require(u.signum() != 0) { "Invalid server value" }
        val x = srp.x(salt, identity, password)
        val base = (publicB - srp.k.multiply(group.g.modPow(x, n))).mod(n)
        s = base.modPow(a + u.multiply(x), n)
        m1 = srp.m1(publicA, publicB, s)
    }

    /** True when the phone proved it knows the same code. */
    fun verifyServer(m2: BigInteger): Boolean =
        MessageDigest.isEqual(srp.pad(srp.m2(publicA, m1, s)), srp.pad(m2.mod(n)))

    val sessionKey: ByteArray get() = srp.sessionKey(s)
}
