package com.aboni.n2kRouter

import java.util.Locale

/** One point of the STW paddle calibration table: raw speed (paddle Hz / 4.8) and true speed in knots, both x100 (0.01 resolution). */
data class StwPoint(val raw100: Int, val kn100: Int)

/** Same limits as the firmware (`StwCalibration`): both columns are in (0, 50] kn; anything else would be refused by the router. */
const val STW_TABLE_MAX_POINTS = 5
private const val MAX_RAW100 = 5000
private const val MAX_KN100 = 5000

/** What the user typed in one row of the draft. */
data class StwRow(val raw: String = "", val kn: String = "")

enum class StwError { Incomplete, NotANumber, RawRange, KnRange, DuplicateRaw, NotIncreasing, TooMany }

sealed interface StwParse {
    data class Ok(val points: List<StwPoint>) : StwParse

    /** [row] is the 0-based draft row at fault, null for errors about the table as a whole. */
    data class Bad(val error: StwError, val row: Int?) : StwParse
}

private val NUMBER = Regex("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?")

/** x100 of a typed number (comma or dot), rounded to hundredths; null if it isn't a plain finite number. */
private fun scaled(text: String): Double? {
    val t = text.trim().replace(',', '.')
    if (!NUMBER.matches(t)) return null
    val v = t.toDoubleOrNull() ?: return null
    return if (v.isFinite()) Math.round(v * 100).toDouble() else null
}

/** The draft's rows as sorted points; blank rows are skipped. */
fun parseStwRows(rows: List<StwRow>): StwParse {
    val points = ArrayList<StwPoint>()
    rows.forEachIndexed { i, r ->
        val rawText = r.raw.trim()
        val knText = r.kn.trim()
        if (rawText.isEmpty() && knText.isEmpty()) return@forEachIndexed
        if (rawText.isEmpty() || knText.isEmpty()) return StwParse.Bad(StwError.Incomplete, i)
        val raw = scaled(rawText) ?: return StwParse.Bad(StwError.NotANumber, i)
        val kn = scaled(knText) ?: return StwParse.Bad(StwError.NotANumber, i)
        if (raw <= 0 || raw > MAX_RAW100) return StwParse.Bad(StwError.RawRange, i)
        if (kn <= 0 || kn > MAX_KN100) return StwParse.Bad(StwError.KnRange, i)
        points += StwPoint(raw.toInt(), kn.toInt())
    }
    points.sortBy { it.raw100 }
    val error = validateStw(points) ?: return StwParse.Ok(points)
    return StwParse.Bad(error, null)
}

/** The firmware's rules for a table, in any order of points; null when it would be accepted. */
fun validateStw(points: List<StwPoint>): StwError? {
    if (points.size > STW_TABLE_MAX_POINTS) return StwError.TooMany
    for (p in points) {
        if (p.raw100 <= 0 || p.raw100 > MAX_RAW100) return StwError.RawRange
        if (p.kn100 <= 0 || p.kn100 > MAX_KN100) return StwError.KnRange
    }
    val sorted = points.sortedBy { it.raw100 }
    for (i in 1 until sorted.size) {
        if (sorted[i].raw100 == sorted[i - 1].raw100) return StwError.DuplicateRaw
        if (sorted[i].kn100 <= sorted[i - 1].kn100) return StwError.NotIncreasing
    }
    return null
}

/** The router's commands that make its table equal to [points]: clear, then each point by ascending raw speed. */
fun stwCommands(points: List<StwPoint>): List<String> =
    listOf("Z") + points.sortedBy { it.raw100 }.map { "U${formatStwValue(it.raw100)},${formatStwValue(it.kn100)}" }

fun formatStwValue(v100: Int): String = String.format(Locale.US, "%.2f", v100 / 100.0)
