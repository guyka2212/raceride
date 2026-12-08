package com.raceride.shared.export

import com.raceride.shared.analysis.Resample
import com.raceride.shared.format.ChannelSeries
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.StandardChannels

/**
 * CSV of every channel in a session.
 *
 * - **All samples** ([rateHz] = null): one row per distinct timestamp, every recorded value exactly as
 *   stored, cells empty where a channel has no sample at that time. Includes the calibration
 *   (negative times). Very large for long sessions (100 Hz × 2 h ≈ 720 000 rows).
 * - **Resampled** ([rateHz] set): one row every 1/[rateHz] s from t0 to the end, each channel averaged
 *   over the row's time slot (angles: nearest sample). Easy to open in a spreadsheet.
 *
 * Columns: `time_s`, then `<channel>.<component> [unit]` for each channel, then `event`.
 */
object CsvExporter {
    private const val MAX_GAP_NS = 1_000_000_000L

    private class Col(val header: String, val series: ChannelSeries, val component: Int, val decimals: Int, val angle: Boolean)

    fun write(file: RrdfFile, out: Appendable, rateHz: Double? = null) {
        val channels = file.channels.values
            .filter { it.def.name != StandardChannels.EVENTS && it.columns.isNotEmpty() && it.size > 0 }
            .sortedBy { it.def.id }
        val cols = channels.flatMap { ch ->
            val comps = ch.def.components.ifEmpty { listOf("value") }
            val units = unitsOf(ch.def.unit, comps.size)
            comps.indices.filter { it < ch.columns.size }.map { k ->
                val u = units[k]
                val name = comps[k]
                Col(
                    header = "${ch.def.name}.$name" + if (u.isNotBlank()) " [$u]" else "",
                    series = ch, component = k,
                    decimals = if (u == "deg") 8 else 6,
                    angle = u == "deg" && (name.contains("bearing", true) || name.contains("heading", true) || name.contains("yaw", true)),
                )
            }
        }
        out.append((listOf("time_s") + cols.map { it.header } + "event").joinToString(",") { Num.csv(it) }).append("\r\n")
        if (rateHz == null) writeExact(file, channels, cols, out) else writeResampled(file, cols, out, rateHz)
    }

    private fun unitsOf(unit: String, n: Int): List<String> {
        val parts = unit.split(',')
        return if (parts.size == n) parts.map { it.trim() } else List(n) { unit.trim() }
    }

    private fun eventText(file: RrdfFile, i: Int): String = file.events[i].let { e -> if (e.json.isBlank()) e.name else "${e.name} ${e.json}" }

    private fun writeExact(file: RrdfFile, channels: List<ChannelSeries>, cols: List<Col>, out: Appendable) {
        val cursor = IntArray(channels.size)
        val colsByChannel = channels.map { ch -> cols.withIndex().filter { it.value.series === ch } }
        var ev = 0
        val cells = arrayOfNulls<String>(cols.size)
        while (true) {
            var t = Long.MAX_VALUE
            channels.forEachIndexed { c, ch -> if (cursor[c] < ch.size) t = minOf(t, ch.timestamps[cursor[c]]) }
            if (ev < file.events.size) t = minOf(t, file.events[ev].timestampNs)
            if (t == Long.MAX_VALUE) break
            cells.fill(null)
            channels.forEachIndexed { c, ch ->
                val i = cursor[c]
                if (i < ch.size && ch.timestamps[i] == t) {
                    for ((idx, col) in colsByChannel[c]) cells[idx] = Num.compact(ch.columns[col.component][i], col.decimals)
                    cursor[c]++
                }
            }
            val event = if (ev < file.events.size && file.events[ev].timestampNs == t) eventText(file, ev++) else ""
            row(out, Num.seconds(t), cells, event)
        }
    }

    private fun writeResampled(file: RrdfFile, cols: List<Col>, out: Appendable, rateHz: Double) {
        require(rateHz > 0 && rateHz <= 1000) { "rate must be in (0, 1000] Hz" }
        val step = (1e9 / rateHz).toLong()
        val end = file.lastTimestampNs
        if (end < 0) return
        val n = (end / step + 1).toInt()
        val grid = cols.map { c ->
            val col = c.series.columns[c.component]
            if (c.angle) nearest(c.series.timestamps, col::get, step, n)
            else Resample.averaged(c.series.timestamps, col, 0L, step, n, MAX_GAP_NS)
        }
        // Events go to the row whose slot contains them; several in one slot are joined with " | ".
        val events = arrayOfNulls<String>(n)
        file.events.forEachIndexed { i, e ->
            val r = ((e.timestampNs + step / 2) / step).toInt()
            if (e.timestampNs >= -step / 2 && r in 0 until n) events[r] = listOfNotNull(events[r], eventText(file, i)).joinToString(" | ")
        }
        val cells = arrayOfNulls<String>(cols.size)
        for (i in 0 until n) {
            for (k in cols.indices) cells[k] = grid[k][i].takeUnless { it.isNaN() }?.let { Num.compact(it, cols[k].decimals) }
            row(out, Num.seconds(i * step), cells, events[i].orEmpty())
        }
    }

    private fun nearest(ts: LongArray, get: (Int) -> Double, step: Long, n: Int): DoubleArray {
        val out = DoubleArray(n) { Double.NaN }
        if (ts.isEmpty()) return out
        var j = 0
        for (i in 0 until n) {
            val t = i * step
            while (j + 1 < ts.size && ts[j + 1] <= t) j++
            val k = if (j + 1 < ts.size && ts[j + 1] - t < t - ts[j]) j + 1 else j
            if (kotlin.math.abs(ts[k] - t) <= MAX_GAP_NS / 2) out[i] = get(k)
        }
        return out
    }

    private fun row(out: Appendable, time: String, cells: Array<String?>, event: String) {
        out.append(time)
        for (c in cells) { out.append(','); if (c != null) out.append(c) }
        out.append(',').append(Num.csv(event)).append("\r\n")
    }
}
