package com.raceride.shared.sync.server

import com.raceride.shared.sync.ErrorDto
import com.raceride.shared.sync.PairFinishRequest
import com.raceride.shared.sync.PairFinishResponse
import com.raceride.shared.sync.PairStartRequest
import com.raceride.shared.sync.PairStartResponse
import com.raceride.shared.sync.SyncProtocol
import com.raceride.shared.sync.crypto.Hex
import com.raceride.shared.sync.crypto.PairKeys
import com.raceride.shared.sync.crypto.SrpGroup
import com.raceride.shared.sync.crypto.SrpServerSession
import com.raceride.shared.sync.crypto.SyncRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.math.BigInteger
import java.util.UUID

/** Result of a pairing step: a value to send, or an HTTP status with an error body. */
sealed interface PairOutcome<out T> {
    data class Ok<T>(val value: T) : PairOutcome<T>
    data class Fail(val status: Int, val error: ErrorDto) : PairOutcome<Nothing>
}

/**
 * The phone's pairing state: shows a 6-digit code for [SyncProtocol.PAIRING_WINDOW_MS], allows
 * [SyncProtocol.PAIRING_ATTEMPTS] wrong guesses, then locks until the user asks for a new code.
 */
class PairingManager(
    private val store: PairingStore,
    private val deviceId: () -> String,
    private val listener: () -> SyncListener? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
    private val group: SrpGroup = SrpGroup.RFC5054_2048,
) {
    sealed interface State {
        data object Closed : State
        data class Open(val code: String, val expiresAtMs: Long, val attemptsLeft: Int) : State
        /** Too many wrong codes: pairing stays closed until a new code is requested. */
        data object Locked : State
        data class Paired(val clientName: String) : State
    }

    private class Pending(val session: SrpServerSession, val clientId: String, val clientName: String, val createdMs: Long)

    private val _state = MutableStateFlow<State>(State.Closed)
    val state: StateFlow<State> = _state.asStateFlow()

    private var salt = ByteArray(0)
    private var verifier = BigInteger.ZERO
    private val pending = LinkedHashMap<String, Pending>()

    val isOpen: Boolean get() = (refresh() as? State.Open) != null

    /** Shows a fresh code (replacing any old one). */
    @Synchronized
    fun open(): String {
        val code = SyncRandom.pairingCode()
        salt = SyncRandom.bytes(16)
        verifier = SrpServerSession.verifier(group, salt, SyncProtocol.SRP_IDENTITY, code)
        pending.clear()
        _state.value = State.Open(code, clock() + SyncProtocol.PAIRING_WINDOW_MS, SyncProtocol.PAIRING_ATTEMPTS)
        return code
    }

    @Synchronized
    fun close() {
        pending.clear()
        _state.value = State.Closed
    }

    @Synchronized
    private fun refresh(): State {
        val s = _state.value
        if (s is State.Open && clock() > s.expiresAtMs) { pending.clear(); _state.value = State.Closed }
        return _state.value
    }

    @Synchronized
    fun start(req: PairStartRequest): PairOutcome<PairStartResponse> {
        when (refresh()) {
            is State.Open -> Unit
            State.Locked -> return locked()
            else -> return closed()
        }
        if (req.clientId.isBlank() || req.clientId.length > 64) return bad("clientId")
        val session = SrpServerSession(group, verifier)
        val id = UUID.randomUUID().toString()
        if (pending.size >= 8) pending.remove(pending.keys.first())
        pending[id] = Pending(session, req.clientId, req.clientName.take(80), clock())
        return PairOutcome.Ok(PairStartResponse(id, Hex.encode(salt), session.publicB.toString(16)))
    }

    @Synchronized
    fun finish(req: PairFinishRequest): PairOutcome<PairFinishResponse> {
        val state = refresh()
        val p = pending.remove(req.pairingId)
        if (state == State.Locked) return locked()
        if (state !is State.Open) return closed()
        if (p == null) return PairOutcome.Fail(400, ErrorDto(ErrorDto.UNKNOWN_PAIRING, "Pairing attempt not found. Start again."))
        val a = req.a.toBigIntegerOrNull(16) ?: return bad("a")
        val m1 = req.m1.toBigIntegerOrNull(16) ?: return bad("m1")

        val result = p.session.verify(a, m1)
        if (result == null) {
            val left = state.attemptsLeft - 1
            listener()?.onRejected("Wrong pairing code from ${p.clientName}")
            return if (left <= 0) {
                pending.clear()
                _state.value = State.Locked
                locked()
            } else {
                _state.value = state.copy(attemptsLeft = left)
                PairOutcome.Fail(401, ErrorDto(ErrorDto.WRONG_CODE, "Wrong code.", attemptsLeft = left))
            }
        }

        val now = clock()
        val client = PairedClient(p.clientId, p.clientName, PairKeys.masterFromPairing(result.sessionKey, deviceId(), p.clientId), now, now)
        store.save(client)
        pending.clear()
        _state.value = State.Paired(p.clientName)
        listener()?.onPaired(client)
        return PairOutcome.Ok(PairFinishResponse(result.m2.toString(16), deviceId(), ""))
    }

    private fun closed() = PairOutcome.Fail(403, ErrorDto(ErrorDto.PAIRING_CLOSED, "Tap \"Pair a computer\" on the phone to show a code."))
    private fun locked() = PairOutcome.Fail(423, ErrorDto(ErrorDto.LOCKED, "Too many wrong codes. Ask the phone for a new code."))
    private fun bad(field: String) = PairOutcome.Fail(400, ErrorDto(ErrorDto.BAD_REQUEST, "Invalid $field"))
}
