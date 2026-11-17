package com.aboni.n2kRouter

import java.util.Locale

/** One point of the STW paddle calibration table: frequency and speed, both x100 (0.01 resolution). */
data class StwPoint(val hz100: Int, val kn100: Int)

/** Same limits as the firmware (`StwCalibration`): anything else would be refused by the router. */
const val STW_TABLE_MAX_POINTS = 5
private const val MAX_HZ100 = 30000
private const val MAX_KN100 = 5000

/** What the user typed in one row of the draft. */
data class StwRow(val hz: String = "", val kn: String = "")

enum class StwError { Incomplete, NotANumber, HzRange, KnRange, DuplicateHz, NotIncreasing, TooMany }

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
        val hzText = r.hz.trim()
        val knText = r.kn.trim()
        if (hzText.isEmpty() && knText.isEmpty()) return@forEachIndexed
        if (hzText.isEmpty() || knText.isEmpty()) return StwParse.Bad(StwError.Incomplete, i)
        val hz = scaled(hzText) ?: return StwParse.Bad(StwError.NotANumber, i)
        val kn = scaled(knText) ?: return StwParse.Bad(StwError.NotANumber, i)
        if (hz <= 0 || hz > MAX_HZ100) return StwParse.Bad(StwError.HzRange, i)
        if (kn <= 0 || kn > MAX_KN100) return StwParse.Bad(StwError.KnRange, i)
        points += StwPoint(hz.toInt(), kn.toInt())
    }
    points.sortBy { it.hz100 }
    val error = validateStw(points) ?: return StwParse.Ok(points)
    return StwParse.Bad(error, null)
}

/** The firmware's rules for a table, in any order of points; null when it would be accepted. */
fun validateStw(points: List<StwPoint>): StwError? {
    if (points.size > STW_TABLE_MAX_POINTS) return StwError.TooMany
    for (p in points) {
        if (p.hz100 <= 0 || p.hz100 > MAX_HZ100) return StwError.HzRange
        if (p.kn100 <= 0 || p.kn100 > MAX_KN100) return StwError.KnRange
    }
    val sorted = points.sortedBy { it.hz100 }
    for (i in 1 until sorted.size) {
        if (sorted[i].hz100 == sorted[i - 1].hz100) return StwError.DuplicateHz
        if (sorted[i].kn100 <= sorted[i - 1].kn100) return StwError.NotIncreasing
    }
    return null
}

/** The router's commands that make its table equal to [points]: clear, then each point by ascending Hz. */
fun stwCommands(points: List<StwPoint>): List<String> =
    listOf("Z") + points.sortedBy { it.hz100 }.map { "U${formatStwValue(it.hz100)},${formatStwValue(it.kn100)}" }

fun formatStwValue(v100: Int): String = String.format(Locale.US, "%.2f", v100 / 100.0)
