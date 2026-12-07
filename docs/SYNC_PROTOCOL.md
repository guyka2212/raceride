# RaceRide sync protocol, v1

How the desktop app finds the phone, pairs with it once, and downloads recordings.
Wi-Fi and USB use the same protocol; they only differ in how the desktop reaches the phone's server.

## 1. Transport and discovery

The phone app runs a small HTTP/1.1 server (Ktor CIO). It runs only while the **Sync** screen is
open, or while *Keep sync on* is enabled; in the second case a foreground service with a notification keeps it alive.

- **Port:** the first free port in 47821–47830, on all interfaces.
- **Wi-Fi:** the phone advertises the DNS-SD service `_rrdf._tcp` (Android NSD), with TXT records
  `v=1` (protocol) and `id=<deviceId>`. The desktop browses with mDNS. It also offers manual `IP[:port]` entry for networks that block multicast.
- **USB:** the desktop polls `adb devices`. For each authorised device it runs
  `adb -s <serial> forward tcp:0 tcp:<port>` for each port in the range, until `GET /v1/info` answers.
  Traffic then goes through `127.0.0.1:<forwarded port>`. adb comes from the PATH, the Android SDK, or
  a copy of Google's platform-tools that the user agreed to download.

## 2. Identities and keys

- **Phone:** `deviceId` (random UUID, made once) and `deviceName` (the phone model, editable).
- **Computer:** `clientId` (random UUID, made once) and `clientName` (the host name).
- **Pairing result:** a 32-byte `masterKey` per (phone, computer) pair. Two keys are derived from it with HKDF-SHA256
  (RFC 5869, empty salt):
  - `authKey = HKDF(masterKey, info="rrdf-v1 auth", 32)`
  - `encKey  = HKDF(masterKey, info="rrdf-v1 enc", 32)`
- **Storage:** the phone keeps its paired computers in app-private storage, encrypted with an AES key
  held in the Android Keystore. The desktop keeps paired phones in its config folder. That file is
  readable only by the user on Linux (mode 600). On Windows it relies on the user profile's ACL.

## 3. Pairing (SRP-6a with the 6-digit code)

The user taps **Pair a computer** on the phone. The phone shows a random 6-digit code and opens
pairing for 5 minutes. The code never travels over the network. SRP-6a is a password-authenticated key
exchange: someone who records the exchange cannot test codes offline, and a wrong guess costs a live
attempt. The phone allows **3 wrong attempts per code**, then closes pairing until the user asks for a new code.

**Parameters:**
- the RFC 5054 2048-bit group, generator g = 2, hash H = SHA-256;
- `PAD(x)` = big-endian, left-padded to the byte length of N;
- identity `I = "rrdf"` and password `P` = the 6 digits as ASCII.

| Step | Who | Computes |
|---|---|---|
| setup | phone | random salt `s` (16 B); `x = H(s ‖ H(I ‖ ":" ‖ P))`; `v = g^x mod N` |
| `POST /v1/pair/start` `{clientId, clientName}` | phone | `b` random; `k = H(PAD(N) ‖ PAD(g))`; `B = (k·v + g^b) mod N` → `{pairingId, salt, B}` |
| | computer | `a` random; `A = g^a mod N`; `u = H(PAD(A) ‖ PAD(B))`; `S = (B − k·g^x)^(a + u·x) mod N` |
| `POST /v1/pair/finish` `{pairingId, A, M1}` | computer | `M1 = H(PAD(A) ‖ PAD(B) ‖ PAD(S))` |
| | phone | rejects `A mod N = 0`; `S = (A·v^u)^b mod N`; checks M1 → `{M2, deviceId, deviceName}` with `M2 = H(PAD(A) ‖ PAD(M1) ‖ PAD(S))` |
| | computer | checks M2 (proves the phone knew the code too) |

Both sides then compute `masterKey = HKDF(salt = "rrdf-v1 pair", ikm = H(PAD(S)), info = deviceId ‖ "|" ‖ clientId, 32)`.
Numbers travel as lowercase hex, and the salt as hex. These formulas match BouncyCastle's `SRP6Client`/`SRP6Server`, which the tests use as a reference.

The phone answers `403 pairing_closed` when no code is showing, and `401 wrong_code` with
`attemptsLeft`, or `423 locked` after the third miss. Pairing again with an already paired `clientId` replaces its key.

## 4. Authenticated requests

Every request except `/v1/info` and `/v1/pair/*` carries:

```
X-RR-Client: <clientId>
X-RR-Time:   <phone time, unix ms>
X-RR-Nonce:  <16 random bytes, hex>
X-RR-Sig:    hex(HMAC-SHA256(authKey, METHOD "\n" PATH_AND_QUERY "\n" TIME "\n" NONCE))
```

The phone checks the signature (in constant time), that the time is within ±5 minutes of its own clock, and that
the nonce has not been seen in the last 10 minutes. The computer learns the phone's clock from
`/v1/info.serverTimeMs`, so a wrong PC clock does not matter. Errors: `401 unknown_client` (the computer
must pair again), `401 bad_signature`, `401 stale_request`.

## 5. Encrypted responses

Successful authenticated responses have the content type `application/x-rrdf-sealed` and the header `X-RR-IV: <8 random bytes hex>`.
The body is a sequence of frames:

```
u32 BE  header = (final ? 0x80000000 : 0) | plaintextLength      (plaintextLength ≤ 65536)
bytes   AES-256-GCM(encKey, nonce = IV ‖ u32 BE frameIndex,
                    aad = "rrdf-v1" ‖ requestNonce(16 B) ‖ u32 BE frameIndex ‖ finalByte,
                    plaintext) — ciphertext ‖ 16-byte tag
```

The last frame has the final bit set and may be empty. Putting the request nonce in the AAD ties the response to its request, so an old response cannot be
replayed. The final bit catches a cut-off body. A reader that hits end-of-stream before a final frame
treats the response as incomplete. Error responses (4xx/5xx) are plain JSON `{ "error": "<code>", "message": "…" }`.

## 6. Endpoints

| Method and path | Auth | Response |
|---|---|---|
| `GET /v1/info` | none | `{protocol, deviceId, deviceName, appVersion, pairingOpen, allowDelete, serverTimeMs}` |
| `POST /v1/pair/start` | none | see §3 |
| `POST /v1/pair/finish` | none | see §3 |
| `GET /v1/hello` | yes | `{deviceId, deviceName, clientName}`: checks that the pairing is still valid |
| `GET /v1/sessions` | yes | `{sessions: [PhoneSession…]}` (metadata only) |
| `GET /v1/sessions/{id}` | yes | `{sessionId, sizeBytes, sha256, modifiedMs}` |
| `GET /v1/sessions/{id}/file?offset=N&size=S` | yes | file bytes from offset N |
| `DELETE /v1/sessions/{id}` | yes | `{deleted: true}`, or `403 delete_disabled` |

`PhoneSession`: `sessionId, fileName, sizeBytes, modifiedMs, type, startTime, title, trackName,
vehicleName, durationNs, distanceM, maxSpeedMps, lapCount, finalized, damaged, simulated, recording`.

**Downloads resume** by offset:
1. The computer asks for the size and SHA-256 (`GET /v1/sessions/{id}`).
2. It downloads into a `.part` file, sending `size` so the phone answers `409 changed` if the file
   changed in between. If the connection drops, it continues from the `.part` length.
3. When the file is complete, it checks the SHA-256 and only then moves the file into the library.

The session being recorded right now is listed with `recording: true`. Its file request answers `409 recording`.

**Deleting over sync** is off by default. The user can turn on *Allow computers to delete sessions* on the
phone's Sync screen. The desktop offers delete only for sessions it has already downloaded and verified.

## 7. What this does and does not protect

- **Protected:**
  - Only paired computers can list or download sessions.
  - Others on the same Wi-Fi cannot read the files or the session list.
  - Responses cannot be forged, replayed or truncated without the computer noticing.
  - Guessing the code online is limited to 3 tries per code; with 10^6 codes that is a 0.0003 % chance.
- **Not protected:**
  - The `/v1/info` answer (phone model, app version) is public on the local network.
  - The request path, and therefore which session id is downloaded, is visible.
  - Anyone with access to the computer's user account can read the stored keys.
  - Anyone can still see that a phone runs RaceRide on the network.
