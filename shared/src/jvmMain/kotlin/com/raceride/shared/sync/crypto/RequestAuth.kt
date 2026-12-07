package com.raceride.shared.sync.crypto

import java.security.MessageDigest

/** Request signing (docs/SYNC_PROTOCOL.md §4): HMAC over method, path, time and nonce. */
object RequestAuth {
    const val HEADER_CLIENT = "X-RR-Client"
    const val HEADER_TIME = "X-RR-Time"
    const val HEADER_NONCE = "X-RR-Nonce"
    const val HEADER_SIG = "X-RR-Sig"

    const val MAX_SKEW_MS = 5 * 60_000L
    const val NONCE_TTL_MS = 10 * 60_000L

    fun signature(authKey: ByteArray, method: String, pathAndQuery: String, timeMs: Long, nonceHex: String): String =
        Hex.encode(Hkdf.hmac(authKey, "${method.uppercase()}\n$pathAndQuery\n$timeMs\n$nonceHex".toByteArray()))

    /** Headers for one request. Returns them together with the raw nonce (needed to open the response). */
    fun sign(clientId: String, authKey: ByteArray, method: String, pathAndQuery: String, timeMs: Long): Signed {
        val nonce = SyncRandom.bytes(16)
        val nonceHex = Hex.encode(nonce)
        val headers = mapOf(
            HEADER_CLIENT to clientId,
            HEADER_TIME to timeMs.toString(),
            HEADER_NONCE to nonceHex,
            HEADER_SIG to signature(authKey, method, pathAndQuery, timeMs, nonceHex),
        )
        return Signed(headers, nonce)
    }

    class Signed(val headers: Map<String, String>, val nonce: ByteArray)

    fun signatureMatches(expectedHex: String, givenHex: String): Boolean =
        MessageDigest.isEqual(expectedHex.toByteArray(), givenHex.lowercase().toByteArray())
}

/** Remembers recently used nonces so a captured request cannot be replayed. */
class NonceCache(private val ttlMs: Long = RequestAuth.NONCE_TTL_MS, private val maxEntries: Int = 50_000) {
    private val seen = LinkedHashMap<String, Long>()

    /** Records the nonce; false if it was already used within the TTL. */
    @Synchronized
    fun useOnce(nonce: String, nowMs: Long): Boolean {
        val it = seen.entries.iterator()
        while (it.hasNext()) { val e = it.next(); if (nowMs - e.value > ttlMs || seen.size > maxEntries) it.remove() else break }
        if (seen.containsKey(nonce)) return false
        seen[nonce] = nowMs
        return true
    }
}
