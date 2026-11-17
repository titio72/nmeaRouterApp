package com.aboni.n2kRouter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StwTableTest {
    private fun ok(vararg rows: StwRow) = (parseStwRows(rows.toList()) as StwParse.Ok).points
    private fun bad(vararg rows: StwRow) = parseStwRows(rows.toList()) as StwParse.Bad

    @Test fun commandsAreClearThenAscendingUpserts() {
        val points = listOf(StwPoint(2400, 550), StwPoint(300, 90), StwPoint(960, 200))
        assertEquals(listOf("Z", "U3.00,0.90", "U9.60,2.00", "U24.00,5.50"), stwCommands(points))
        assertEquals(listOf("Z"), stwCommands(emptyList()))
    }

    @Test fun valuesFormatWithTwoDecimalsAndADot() {
        assertEquals("9.60", formatStwValue(960))
        assertEquals("0.05", formatStwValue(5))
    }

    @Test fun parseAcceptsCommaAndSpaces() {
        assertEquals(listOf(StwPoint(960, 200)), ok(StwRow(" 9,6 ", "2")))
    }

    @Test fun valuesRoundToHundredths() {
        assertEquals(listOf(StwPoint(960, 200)), ok(StwRow("9.604", "2")))
    }

    @Test fun blankRowsAreSkippedAndResultIsSorted() {
        val rows = arrayOf(StwRow("9.6", "2"), StwRow(), StwRow("3", "0.9"), StwRow("  ", ""), StwRow())
        assertEquals(listOf(StwPoint(300, 90), StwPoint(960, 200)), ok(*rows))
        assertEquals(emptyList<StwPoint>(), ok(StwRow(), StwRow()))
    }

    @Test fun halfFilledRowIsIncomplete() {
        assertEquals(StwParse.Bad(StwError.Incomplete, 1), bad(StwRow("1", "0.5"), StwRow("3", "")))
        assertEquals(StwParse.Bad(StwError.Incomplete, 0), bad(StwRow("", "1")))
    }

    @Test fun junkIsNotANumber() {
        for (junk in listOf("abc", "NaN", "Infinity", "-Infinity", "1.2.3")) {
            assertEquals(junk, StwParse.Bad(StwError.NotANumber, 1), bad(StwRow("1", "0.5"), StwRow(junk, "1")))
            assertEquals(junk, StwParse.Bad(StwError.NotANumber, 0), bad(StwRow("1", junk)))
        }
    }

    @Test fun rangesAreChecked() {
        assertEquals(StwError.RawRange, bad(StwRow("-1", "1")).error)
        assertEquals(StwError.RawRange, bad(StwRow("0", "1")).error)
        assertEquals(StwError.RawRange, bad(StwRow("1e3", "1")).error)
        assertEquals(StwError.RawRange, bad(StwRow("50.01", "1")).error)
        assertEquals(StwError.RawRange, bad(StwRow("60", "1")).error)
        assertEquals(StwError.RawRange, bad(StwRow("100", "1")).error)
        assertEquals(StwError.KnRange, bad(StwRow("3", "0")).error)
        assertEquals(StwError.KnRange, bad(StwRow("3", "-2")).error)
        assertEquals(StwError.KnRange, bad(StwRow("3", "50.01")).error)
        assertEquals(listOf(StwPoint(5000, 5000)), ok(StwRow("50", "50")))
    }

    @Test fun duplicateRawIsRejected() {
        assertEquals(StwError.DuplicateRaw, bad(StwRow("9.6", "1"), StwRow("9.60", "2")).error)
    }

    @Test fun trueSpeedMustIncreaseWithRawSpeed() {
        assertEquals(StwError.NotIncreasing, bad(StwRow("3", "2"), StwRow("9.6", "2")).error)
        assertEquals(StwError.NotIncreasing, bad(StwRow("3", "3"), StwRow("9.6", "2")).error)
        // typed out of order but increasing once sorted
        assertEquals(2, ok(StwRow("9.6", "2"), StwRow("3", "0.9")).size)
    }

    @Test fun identityAndShrinkingPointsAreValid() {
        assertEquals(listOf(StwPoint(100, 100), StwPoint(500, 450)), ok(StwRow("1", "1"), StwRow("5", "4.5")))
    }

    @Test fun validateEnforcesTheFirmwareRules() {
        assertNull(validateStw(emptyList()))
        assertNull(validateStw((1..5).map { StwPoint(it * 100, it * 100) }))
        assertEquals(StwError.TooMany, validateStw((1..6).map { StwPoint(it * 100, it * 100) }))
        assertEquals(StwError.RawRange, validateStw(listOf(StwPoint(0, 10))))
        assertEquals(StwError.RawRange, validateStw(listOf(StwPoint(5001, 10))))
        assertEquals(StwError.KnRange, validateStw(listOf(StwPoint(10, 5001))))
        assertEquals(StwError.DuplicateRaw, validateStw(listOf(StwPoint(10, 10), StwPoint(10, 20))))
        assertEquals(StwError.NotIncreasing, validateStw(listOf(StwPoint(10, 20), StwPoint(20, 10))))
    }
}
