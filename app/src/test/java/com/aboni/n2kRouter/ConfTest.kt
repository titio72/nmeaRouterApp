package com.aboni.n2kRouter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfTest {
    @Test fun configurationIsTwelveCharsWithTheTableLast() {
        assertEquals(12, Conf().toByteArray().size)
        assertEquals("000000000001", String(Conf().apply { bSTW_TABLE = true }.toByteArray()))
    }

    @Test fun bit11OfTheServicesWordIsTheTable() {
        val c = Conf().apply { copyFrom(0x800) }
        assertTrue(c.bSTW_TABLE)
        assertFalse(c.bGPS || c.bLOG || c.bSTW_PADDLE)
    }

    @Test fun olderFirmwareReportsElevenCharsAndTheTableIsOff() {
        assertFalse(Conf().apply { copyFrom("11111111111".toByteArray()) }.bSTW_TABLE)
        assertTrue(Conf().apply { copyFrom("000000000001".toByteArray()) }.bSTW_TABLE)
    }

    @Test fun copyingKeepsTheTableBit() {
        val c = Conf().apply { copyFrom(Conf().apply { bSTW_TABLE = true }) }
        assertTrue(c.bSTW_TABLE)
    }
}
