package com.raceride.shared.sync

import com.raceride.shared.sync.crypto.Hex
import com.raceride.shared.sync.crypto.PairKeys
import com.raceride.shared.sync.crypto.SrpClientSession
import com.raceride.shared.sync.crypto.SrpGroup
import com.raceride.shared.sync.server.InMemoryPairingStore
import com.raceride.shared.sync.server.PairOutcome
import com.raceride.shared.sync.server.PairingManager
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PairingManagerTest {
    private var now = 1_000_000L
    private val store = InMemoryPairingStore()
    private val pm = PairingManager(store, { "phone-1" }, clock = { now })

    /** Runs the computer's side of pairing with [code]. */
    private fun attempt(code: String, clientId: String = "pc-1"): Pair<PairOutcome<PairFinishResponse>, SrpClientSession?> {
        val start = pm.start(PairStartRequest(clientId, "Laptop"))
        if (start !is PairOutcome.Ok) return (start as PairOutcome.Fail) to null
        val c = SrpClientSession(SrpGroup.RFC5054_2048, Hex.decode(start.value.salt), SyncProtocol.SRP_IDENTITY, code, start.value.b.toBigInteger(16))
        return pm.finish(PairFinishRequest(start.value.pairingId, c.publicA.toString(16), c.m1.toString(16))) to c
    }

    @Test fun closedByDefault() {
        val r = pm.start(PairStartRequest("pc", "x"))
        assertEquals(403, (r as PairOutcome.Fail).status)
    }

    @Test fun correctCodePairsAndStoresTheSameKey() {
        val code = pm.open()
        val (r, client) = attempt(code)
        val ok = assertIs<PairOutcome.Ok<PairFinishResponse>>(r)
        assertTrue(client!!.verifyServer(ok.value.m2.toBigInteger(16)))
        val stored = assertNotNull(store.find("pc-1"))
        assertContentEquals(PairKeys.masterFromPairing(client.sessionKey, "phone-1", "pc-1"), stored.masterKey)
        assertIs<PairingManager.State.Paired>(pm.state.value)
        assertEquals(403, (pm.start(PairStartRequest("pc-2", "y")) as PairOutcome.Fail).status) // closed again
    }

    @Test fun threeWrongCodesLock() {
        val code = pm.open()
        val wrong = if (code == "000000") "000001" else "000000"
        val first = attempt(wrong).first as PairOutcome.Fail
        assertEquals(401, first.status); assertEquals(2, first.error.attemptsLeft)
        assertEquals(1, (attempt(wrong).first as PairOutcome.Fail).error.attemptsLeft)
        assertEquals(423, (attempt(wrong).first as PairOutcome.Fail).status)
        // Even the right code is refused now.
        assertEquals(423, (attempt(code).first as PairOutcome.Fail).status)
        assertEquals(PairingManager.State.Locked, pm.state.value)
        // A new code works.
        assertIs<PairOutcome.Ok<*>>(attempt(pm.open()).first)
    }

    @Test fun codeExpires() {
        val code = pm.open()
        now += SyncProtocol.PAIRING_WINDOW_MS + 1
        assertEquals(403, (attempt(code).first as PairOutcome.Fail).status)
    }

    @Test fun pairingIdIsSingleUse() {
        val code = pm.open()
        val start = pm.start(PairStartRequest("pc", "x")) as PairOutcome.Ok
        val c = SrpClientSession(SrpGroup.RFC5054_2048, Hex.decode(start.value.salt), SyncProtocol.SRP_IDENTITY, "999999".takeIf { it != code } ?: "999998", start.value.b.toBigInteger(16))
        pm.finish(PairFinishRequest(start.value.pairingId, c.publicA.toString(16), c.m1.toString(16)))
        val again = pm.finish(PairFinishRequest(start.value.pairingId, c.publicA.toString(16), c.m1.toString(16)))
        assertEquals(400, (again as PairOutcome.Fail).status)
    }
}
