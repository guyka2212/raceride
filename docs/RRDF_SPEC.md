# RRDF — Race Ride Data File, format 1.0

Status: **v1.0**, implemented by `:shared` (`com.raceride.shared.format`).
The reference implementation and the files in `/testdata` are normative where this text is unclear.

RRDF stores one recording session (karting or dirt bike) from phone sensors. Design goals:

1. **Crash-safe while recording.** The file is appended in self-validating blocks. If the app is killed
   or the battery dies, everything up to the last complete block can be read.
2. **Damage-tolerant.** A corrupted block is skipped; reading continues with the next valid block.
3. **Forward-compatible.** Readers skip block types, channels, value types and JSON keys they do not know.
4. **Compact.** Channel-based chunks, delta-encoded timestamps, byte-shuffled values, Deflate.

---

## 1. Conventions

| Item | Rule |
|---|---|
| Byte order | Little-endian for every integer and float |
| Floats | IEEE 754 `f32` / `f64` |
| Text | UTF-8, no BOM |
| CRC32 | IEEE 802.3 polynomial `0xEDB88320` (same as zlib / `java.util.zip.CRC32`). Check value: CRC32("123456789") = `0xCBF43926` |
| varint | Unsigned LEB128 (7 bits per byte, low bits first, high bit = continuation), max 10 bytes |
| Deflate | Raw Deflate, RFC 1951 (no zlib or gzip header) |
| Time | `int64` nanoseconds relative to session **t0**. t0 is the `elapsedRealtimeNanos` value stored in metadata as `t0ElapsedRealtimeNs`, taken when recording starts (after calibration). Calibration samples therefore have **negative** timestamps |
| Units | SI unless the channel says otherwise: m, m/s, m/s², rad, rad/s, hPa, µT. Latitude/longitude in degrees (WGS84) |

## 2. File layout

```
FileHeader                16 bytes
Block: METADATA           always the first block, at offset 16
Block: DATA | METADATA_PATCH | (unknown) ...   appended while recording
Block: INDEX              only after a clean stop
Trailer                   32 bytes, only after a clean stop
```

A file is valid at **every** point while it is being written: a reader never needs the INDEX or the
Trailer. They only speed up reading.

## 3. FileHeader (16 bytes)

| Offset | Size | Field | Notes |
|---|---|---|---|
| 0 | 4 | magic | `52 52 44 46` ("RRDF") |
| 4 | 2 | version | `u16` = `major << 8 \| minor`. v1.0 = `0x0100` |
| 6 | 2 | flags | `u16`, see below |
| 8 | 4 | reserved | must be written as 0 |
| 12 | 4 | header CRC | CRC32 of bytes 0–11 |

Flags:

| Bit | Name | Meaning |
|---|---|---|
| 0 | `FINALIZED` | Set by the writer after the INDEX and Trailer are written (clean stop). Readers still verify the trailer and do not trust this bit alone |
| 1 | `SIMULATED` | Data comes from the ride simulator / sample generator, not real sensors |
| 2–15 | reserved | Written as 0, ignored by readers |

Version rules:

- **Major** changes are incompatible. A reader that sees a major it does not support must refuse the
  file with a clear message ("made by a newer RaceRide, please update").
- **Minor** changes are additive only. A 1.0 reader reads any 1.x file and ignores what it does not know.
- Writers write the lowest version whose features they use.

If the header CRC does not match but the magic and major are valid, readers warn and continue (the
writer rewrites the header in place when setting `FINALIZED`; a crash at that moment must not make the
file unreadable).

## 4. Blocks

Every block starts with a 20-byte envelope:

| Offset | Size | Field | Notes |
|---|---|---|---|
| 0 | 4 | sync | `AA 52 42 4B`. Used to find the next block after damage |
| 4 | 1 | type | `u8`, see table below |
| 5 | 1 | codec | `0` = none, `1` = Deflate, `2` = Zstd (reserved; not allowed in 1.0) |
| 6 | 2 | block flags | `u16`, reserved, written as 0 |
| 8 | 4 | storedLength | `u32`, bytes of payload as stored. ≤ 16 MiB |
| 12 | 4 | rawLength | `u32`, bytes after decompression. ≤ 16 MiB. Equals `storedLength` when codec = 0 |
| 16 | 4 | CRC | CRC32 over envelope bytes 4–15 followed by the stored payload |

The payload (`storedLength` bytes) follows immediately. Writers may store any block uncompressed when
compression does not make it smaller.

Block types:

| Type | Name | Payload |
|---|---|---|
| `0x01` | METADATA | UTF-8 JSON object (§5) |
| `0x02` | METADATA_PATCH | UTF-8 JSON Merge Patch, RFC 7386 (§5.3) |
| `0x10` | DATA | One channel chunk (§6) |
| `0x20` | INDEX | Block index (§8) |
| `0x03`–`0x7F` | reserved | Future versions of this spec |
| `0x80`–`0xFF` | vendor | Experimental / private use |

**Readers skip any block whose type they do not know** (after checking its CRC), using `storedLength`.

A block is valid when: the sync bytes match, both lengths are ≤ 16 MiB, the block fits inside the file,
and the CRC matches.

## 5. Metadata

### 5.1 METADATA block

Exactly one, at offset 16. The writer fsyncs it immediately after creating the file. It is the only
block a file cannot do without: if it is unreadable, the channels cannot be interpreted and the file is
reported as unrecoverable.

```json
{
  "format": { "major": 1, "minor": 0 },
  "sessionId": "8f1c2a4e-....",
  "type": "karting",
  "startTime": "2026-12-05T14:03:21.512+02:00",
  "timeZone": "Asia/Jerusalem",
  "t0ElapsedRealtimeNs": 812345678901234,
  "durationNs": null,
  "device": { "manufacturer": "Google", "model": "Pixel 8", "sdk": 35 },
  "app": { "name": "RaceRide", "version": "0.1.0", "build": 1 },
  "track": { "name": "Kartodrom X", "trackId": null },
  "vehicle": { "name": "Rotax Max" },
  "calibration": {
    "method": "static-gravity",
    "durationNs": 3000000000,
    "gravityPhone": [0.12, 9.71, 1.30],
    "stillnessStdDev": 0.018,
    "phoneToVehicle": [1, 0, 0, 0, 1, 0, 0, 0, 1],
    "yawSource": "unresolved"
  },
  "clock": { "sensorToElapsedOffsetNs": 0 },
  "channels": [ ... ],
  "timing": { "startFinish": null, "sectors": [] },
  "summary": null,
  "user": { "title": null, "notes": null },
  "ext": {}
}
```

| Key | Required | Meaning |
|---|---|---|
| `sessionId` | yes | UUID, stable across renames and copies |
| `type` | yes | `karting` or `dirtbike` |
| `startTime` | yes | Wall-clock time of t0, ISO-8601 with UTC offset |
| `timeZone` | no | IANA zone name |
| `t0ElapsedRealtimeNs` | yes | Phone's `elapsedRealtimeNanos` at t0 |
| `durationNs` | no | Set by the final patch on clean stop. Otherwise readers use the last sample's timestamp |
| `calibration.phoneToVehicle` | no | 3×3 rotation, row-major, mapping phone axes to vehicle axes. Vehicle frame: x = forward, y = left, z = up |
| `calibration.yawSource` | no | `unresolved` (only gravity known), `motion-refined` (forward axis found from driving), `manual` (user picked the mount) |
| `clock.sensorToElapsedOffsetNs` | no | Offset measured at start between `SensorEvent.timestamp` and `elapsedRealtimeNanos` (0 on most devices). Already applied to stored timestamps; kept for diagnostics |
| `channels` | yes | Channel definitions (§7) |
| `timing` | no | Start/finish line and sector lines, each `{ "a": {lat, lon}, "b": {lat, lon} }` (see §5.4) |
| `summary` | no | Final statistics (§9) |
| `user` | no | User-editable title and notes |
| `ext` | no | Vendor extensions; any JSON |

Readers must keep keys they do not know (when an app rewrites metadata, unknown keys survive).

### 5.2 Channel definitions

```json
{ "id": 3, "name": "imu.accel", "components": ["x", "y", "z"], "valueType": "f32",
  "unit": "m/s^2", "frame": "phone", "nominalRateHz": 100, "scale": 1, "offset": 0,
  "source": "TYPE_ACCELEROMETER", "sensorName": "LSM6DSO", "derived": false }
```

| Key | Meaning |
|---|---|
| `id` | 1–65535, unique in the file. 0 is reserved |
| `name` | Registry name (§7). Names are the contract between apps; ids are per file |
| `components` | Names of the values per sample. Empty for event channels. A numeric channel with no component names has 1 component |
| `valueType` | `u8 i8 u16 i16 u32 i32 i64 f32 f64` or `event` |
| `scale`, `offset` | Physical value = stored × `scale` + `offset` (ints only; ignored for floats) |
| `unit` | Comma-separated per component when they differ |
| `frame` | `phone`, `vehicle`, `wgs84`, … |
| `derived` | `true` if computed from other channels (can be recomputed from raw data) |

A reader that does not know a channel's `valueType` must skip that channel's chunks.

### 5.3 METADATA_PATCH blocks

Each patch is an RFC 7386 JSON Merge Patch applied, in file order, on top of the METADATA object.
Uses: end-of-session summary and duration, rename, notes, calibration refinement, start/finish line
edits, channels added mid-session.

Note: a merge patch replaces arrays as a whole, so a patch that adds a channel must restate the full
`channels` array.

### 5.4 Timing lines

A timing line is a segment from `a` to `b`. `a` is on the **left** of the driving direction and `b` on
the right, so a crossing counts when the path goes from the right-hand side of `a→b` to the left-hand side.
Readers that find no crossings in that direction may try the reversed line and say so (the track may
have been driven the other way). Lines are usually 20 m (karting) to 30 m (dirt bike) wide.

- A lap ends at each start/finish crossing, interpolated between the two GPS fixes on either side.
  The first crossing starts lap 1; the time before it is not a lap.
- Sector lines are crossed in order between two start/finish crossings. A lap with a missed sector
  crossing keeps its lap time but no sector times.
- A crossing only counts after the path has been at least 30 m from the line since the last one, so
  GPS jitter while standing on the line does not create laps.

Lines can be set or moved after recording. Writers then append a METADATA_PATCH with the new `timing`
and an updated `summary` (§5.3); LAP and SECTOR events written live are left as they were, and readers
should prefer `summary.laps` over the events.

## 6. DATA blocks

Payload after decompression:

| Field | Type | Notes |
|---|---|---|
| channelId | `u16` | |
| chunkFlags | `u16` | bit 0 = values byte-shuffled. Other bits reserved |
| sequence | `u32` | Per channel, starts at 0, +1 for each chunk. A jump means a chunk was lost |
| sampleCount N | `u32` | 1–65536 |
| firstTimestamp | `i64` | ns relative to t0 |
| deltas | varint × (N − 1) | ns between consecutive samples. Timestamps never decrease within a channel |
| values | see below | |

**Numeric values** are stored column-major: all N values of component 0, then all of component 1, …
Each value uses the channel's `valueType` size. If chunk flag bit 0 is set, the whole value section was
byte-shuffled with element size = value size: byte k of element i is stored at position `k × count + i`
(count = number of elements in the section). Shuffling groups similar bytes of floats and makes Deflate
much more effective.

**Missing values**:

| Type | Missing marker |
|---|---|
| `f32`, `f64` | NaN |
| signed ints | type minimum (e.g. `i32` = −2147483648) |
| unsigned ints | type maximum (e.g. `u16` = 65535) |

Writers clamp out-of-range values so they never collide with the marker.

**Event values** (`valueType: "event"`): per sample, `u16 code`, `varint length`, then `length` bytes of
UTF-8 JSON (length may be 0).

## 7. Standard channel registry

Names are namespaced. `ext.*` is reserved for external devices (for example a Bluetooth GPS).

| Name | Components | Type | Typical rate | Source |
|---|---|---|---|---|
| `gps.fix` | lat, lon, altEllipsoid, altMsl, hAcc, vAcc, speed, speedAcc, bearing, bearingAcc | f64 | 1–10 Hz | GNSS location |
| `gnss.status` | satsUsed, satsVisible, meanCn0 | f32 | 1 Hz | `GnssStatus` |
| `imu.accel` | x, y, z (includes gravity, phone frame) | f32 | ~100 Hz | `TYPE_ACCELEROMETER` |
| `imu.accel_linear` | x, y, z (gravity removed, phone frame) | f32 | ~100 Hz | `TYPE_LINEAR_ACCELERATION` |
| `imu.gyro` | x, y, z (rad/s) | f32 | ~100 Hz | `TYPE_GYROSCOPE` |
| `imu.rotvec` | x, y, z, w (quaternion, phone → ENU world), headingAcc (rad) | f32 | ~50 Hz | `TYPE_ROTATION_VECTOR` |
| `imu.mag` | x, y, z (µT) | f32 | ~25 Hz | `TYPE_MAGNETIC_FIELD` |
| `env.pressure` | p (hPa) | f32 | ~10 Hz | `TYPE_PRESSURE` |
| `veh.accel` | long, lat, vert (m/s², gravity removed, vehicle frame) | f32 | ~100 Hz | derived |
| `veh.attitude` | roll (lean), pitch (rad) | f32 | ~50 Hz | derived |
| `sys.battery` | percent, tempC | f32 | 0.1 Hz | battery |
| `events` | — | event | on event | app |

Fields in `gps.fix` that the device does not provide are NaN (for example `bearing` when stationary).

Sign conventions for the derived channels (vehicle frame x = forward, y = left, z = up):
- `veh.accel`: `long` > 0 is accelerating, < 0 braking; `lat` > 0 is acceleration to the left
  (a left-hand turn); `vert` > 0 is up.
- `veh.attitude`: `roll` > 0 means the right side is down (leaning into a right-hand turn);
  `pitch` > 0 means the nose is up. Both in radians.

### Event codes

| Code | Name | JSON payload |
|---|---|---|
| 1 | USER_MARKER | optional `{ "label": "..." }` |
| 2 | LAP | `{ "lap": n, "lapNs": ... }` (timestamp = interpolated line crossing that ended lap n) |
| 3 | SECTOR | `{ "lap": n, "sector": k, "ns": ... }` — k is 1-based; `ns` is the time of that sector alone |
| 4 | GPS_LOST | |
| 5 | GPS_REGAINED | |
| 6 | CALIB_START | |
| 7 | CALIB_END | |
| 8 | RECORDING_RESUMED | `{ "gapNs": ... }` (app was killed and the recording continued) |
| 9 | SENSOR_ERROR | `{ "sensor": "...", "msg": "..." }` |
| 10 | LOW_STORAGE | |
| 11 | JUMP | `{ "airNs": ..., "landingG": ..., "heightM": ... }` (timestamp = takeoff; `heightM` is an estimate) |
| ≥ `0x8000` | vendor | any |

Readers ignore event codes they do not know.

## 8. INDEX block and Trailer

Written only on clean stop, in this order: INDEX block, then Trailer.

**INDEX payload** (after decompression): `u32 count`, then `count` entries of 36 bytes:

| Field | Type | Notes |
|---|---|---|
| blockType | `u8` | type of the indexed block |
| reserved | `u8` | 0 |
| channelId | `u16` | DATA only, else 0 |
| sequence | `u32` | DATA only, else 0 |
| firstTs | `i64` | DATA only, else 0 |
| lastTs | `i64` | DATA only, else 0 |
| offset | `u64` | file offset of the block envelope |
| sampleCount | `u32` | DATA only, else 0 |

Every block before the INDEX is listed (METADATA, patches, DATA and unknown types), so a reader can
load metadata only, or seek to a time range, without scanning the file.

**Trailer** (the last 32 bytes of the file):

| Offset | Size | Field |
|---|---|---|
| 0 | 8 | indexOffset (`u64`, offset of the INDEX envelope) |
| 8 | 8 | lastTimestamp (`i64`) |
| 16 | 4 | blockCount (`u32`, including the INDEX block) |
| 20 | 4 | reserved |
| 24 | 4 | CRC32 of trailer bytes 0–23 |
| 28 | 4 | magic `52 52 44 45` ("RRDE") |

The fast path is used only if the trailer CRC matches, `indexOffset` points at a valid INDEX block,
and that block ends exactly where the trailer starts. Otherwise the reader scans sequentially (§11).

## 9. Summary

Stored under `summary` by the final METADATA_PATCH. The raw channels are always the source of truth;
the summary exists so session lists load fast, and can be recomputed.

```json
{
  "durationNs": 1800000000000, "distanceM": 21450.2,
  "maxSpeedMps": 25.6, "avgSpeedMps": 18.9,
  "maxAccelG": 0.55, "maxBrakeG": 1.31, "maxLatG": 1.88,
  "elevGainM": 12.0, "elevLossM": 11.6,
  "lapCount": 42, "bestLapNs": 34426828647,
  "laps": [ { "n": 1, "startNs": 9120000000, "lapNs": 35808760443, "sectorsNs": [] } ],
  "jumpCount": null, "maxAirNs": null,
  "computedBy": { "app": "RaceRide 0.1.0", "algoVersion": 1 }
}
```

## 10. Writer rules

1. Create the file: write the header (flags 0, or `SIMULATED`), then the METADATA block, then fsync.
2. Buffer samples per channel. Write one DATA block per channel with pending samples **at least every
   2 seconds**, and immediately when a channel reaches 4096 samples. After each periodic flush, fsync
   (`FileChannel.force(false)` on Android/JVM). At most about 2–3 s of data can be lost on power loss.
3. Clean stop: flush, append a METADATA_PATCH with `durationNs` and `summary`, append the INDEX block
   and the Trailer, fsync, then rewrite the header with `FINALIZED` set (and its CRC), and fsync.
4. **Resume after a crash** (the app was killed): scan the file, truncate it to the end of the last
   valid non-INDEX block, clear `FINALIZED`, continue each channel's `sequence` where it stopped, and
   append a `RECORDING_RESUMED` event.
5. **Edit a finalized file** (rename, new start/finish line): same as resume (this drops the INDEX and
   Trailer), append the METADATA_PATCH, then finish again. If a crash happens in between, only the index
   is lost and the file is still readable by scanning.
6. A write error (for example disk full) stops the writer. The file stays readable up to the last
   complete block.

## 11. Reader algorithm

1. Read the header. Bad magic: not an RRDF file. Unknown major: refuse (§3).
2. If a valid Trailer and INDEX exist (§8), read the indexed blocks directly. Any indexed block that
   fails validation is counted as corrupted and skipped.
3. Otherwise scan from offset 16:
   - read the envelope at the current position; if the block is valid, accept it and move to its end;
   - if it is not valid, search forward byte by byte for the next sync marker that starts a valid block.
     If one is found, record the skipped range as corrupted and continue from there;
   - if none is found, the remaining bytes are a cut-off write: stop and report the file as truncated;
   - 32 bytes left that form a valid Trailer: stop (finalized file whose INDEX was damaged).
4. The first valid block must be METADATA at offset 16; otherwise the file is unrecoverable.
5. Apply all METADATA_PATCH blocks in file order.
6. Decode DATA blocks. Skip chunks of unknown channels or unknown value types. Check that each
   channel's `sequence` increases by 1 and report gaps.
7. Report diagnostics: finalized, index used, truncated, corrupted ranges and blocks, sequence gaps,
   skipped unknown blocks and channels, warnings. Apps show the user when data was lost.

## 12. Limits and sizes

| Item | Limit |
|---|---|
| Block payload | 16 MiB stored and raw |
| Samples per chunk | 65,536 (writers use 4096) |
| Channels per file | 65,535 |

A typical phone session (all channels above) is about **6 KB/s** after compression: about 20 MB per
hour, 40–45 MB for a 2-hour session.

## 13. Test files

`/testdata` holds files generated by `./gradlew :shared:generateTestData` (deterministic simulator).
A test fails if the committed files no longer match the generator, so the format cannot drift silently.

| File | Purpose |
|---|---|
| `karting_3min.rrdf` | Clean, finalized karting session with laps and a start/finish line |
| `dirtbike_3min.rrdf` | Clean, finalized dirt bike session with jumps and a 3 s GPS dropout |
| `truncated_karting.rrdf` | Karting file cut mid-block at 60%, as after a battery death |
| `corrupt_chunk_dirtbike.rrdf` | One DATA block with flipped bytes: that chunk is skipped and reported |
| `future_v1_9_unknown_parts.rrdf` | Version 1.9 with an unknown block type, an unknown channel value type and unknown metadata keys: a 1.0 reader opens it and skips them |

## 14. Changes from the draft

- INDEX entries carry `blockType` (in the former reserved field) and list every block, not only DATA,
  so metadata-only reads are fast.
- Missing-value markers for unsigned ints are the type maximum.
- Byte shuffling is defined over the whole value section.
