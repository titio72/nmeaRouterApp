package com.aboni.n2kRouter

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aboni.marine.ui.settings.PENDING_TEXT
import com.aboni.marine.ui.theme.MarineTheme
import com.aboni.marine.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SettingsCardTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val ble = FakeBle()
    private val rpmOn = Conf().apply { bRPM = true }

    private fun state() = SettingsState(rule.activity, ble)

    private fun connected(services: Conf = rpmOn): SettingsState = state().also {
        ble.status(BLELifecycleState.Connected)
        ble.data(dataWithServices(services))
    }

    //region state
    @Test fun connectingShowsTheDeviceName() {
        val s = connected()
        assertEquals("N2K", s.text[Setting.DeviceName])
        assertEquals("N2K", s.deviceValue[Setting.DeviceName])
    }

    @Test fun firstServicesSetTheSwitchesLaterOnesDont() {
        val s = connected()
        assertTrue(s.isOn(Service.RPM))
        ble.data(dataWithServices(Conf()))
        assertTrue(s.isOn(Service.RPM))
        assertFalse(s.isActive(Service.RPM))
        assertTrue(s.isPending(Service.RPM))
    }

    @Test fun flippingASwitchSendsTheWholeConfiguration() {
        val s = connected()
        s.toggle(Service.Log, true)
        assertEquals(listOf("conf 000010000010"), ble.sent)
        assertTrue(s.isPending(Service.Log))
        ble.data(dataWithServices(Conf().apply { bRPM = true; bLOG = true }))
        assertFalse(s.isPending(Service.Log))
    }

    @Test fun flippingASwitchKeepsTheTableOn() {
        val s = connected(Conf().apply { bRPM = true; bSTW_TABLE = true })
        s.toggle(Service.Log, true)
        assertEquals(listOf("conf 000010000011"), ble.sent)
    }

    @Test fun seaTempOffsetShowsSignedDegrees() {
        val s = connected()
        ble.data(dataWithServices(rpmOn).apply { seaTempOffset.valid = true; seaTempOffset.value = -1.5 })
        assertEquals("-1.50", s.deviceValue[Setting.SeaTempOffset])
        ble.data(dataWithServices(rpmOn).apply { seaTempOffset.valid = true; seaTempOffset.value = 0.25 })
        assertEquals("+0.25", s.deviceValue[Setting.SeaTempOffset])
    }

    /** The keyboard offers a minus key only where the router accepts a negative value. */
    @Test fun onlyTheSeaTempOffsetIsSigned() {
        assertEquals(listOf(Setting.SeaTempOffset), Setting.entries.filter { it.signed })
    }

    @Test fun disconnectingForgetsTheDevice() {
        val s = connected()
        ble.status(BLELifecycleState.Off)
        assertFalse(s.connected)
        assertNull(s.device)
        assertFalse(s.isActive(Service.RPM))
        assertNull(s.deviceValue[Setting.DeviceName])
    }

    @Test fun validValuesAreSent() {
        val s = connected()
        val typed = mapOf(
            Setting.EngineHours to "12:30", Setting.RPMCalibration to "1200", Setting.RPMAdjustment to "1.25",
            Setting.BatteryCapacity to " 200 ", Setting.STWAdjustment to "0.5", Setting.STWAlpha to "0.2",
            Setting.SeaTempOffset to "-1", Setting.SeaTempAlpha to "0.3", Setting.DeviceName to "Boat",
        )
        typed.forEach { (k, v) -> s.text[k] = v; assertNull(s.set(k)) }
        assertEquals(
            listOf("engineHours 12:30", "rpmCal 1200", "rpmAdj 1.25", "battery 200", "stwAdj 0.5", "stwAlpha 0.2",
                "seaTempOffset -1.0", "seaTempAlpha 0.3", "name Boat"),
            ble.sent,
        )
    }

    @Test fun invalidValuesAreRefusedWithTheReason() {
        val s = connected()
        listOf(Setting.EngineHours to "12", Setting.RPMCalibration to "1.5", Setting.BatteryCapacity to "1000",
            Setting.STWAlpha to "abc").forEach { (k, v) ->
            s.text[k] = v
            assertEquals("Invalid value for ${rule.activity.getString(k.label)}", s.set(k))
        }
        assertEquals(emptyList<String>(), ble.sent)
    }

    //region stw table draft
    private val device = listOf(StwPoint(300, 90), StwPoint(960, 200))

    private fun withTable(points: List<StwPoint>? = device): SettingsState = state().also {
        ble.status(BLELifecycleState.Connected)
        ble.data(dataWithTable(points))
    }

    private fun SettingsState.rows(vararg r: Pair<String, String>) =
        r.forEachIndexed { i, (raw, kn) -> editStwRow(i, raw, kn) }

    @Test fun draftIsSeededFromTheDeviceTableOnce() {
        val s = withTable()
        assertTrue(s.stwSupported)
        assertEquals(
            listOf(StwRow("3.00", "0.90"), StwRow("9.60", "2.00"), StwRow(), StwRow(), StwRow()),
            s.stwDraft.toList(),
        )
        s.editStwRow(0, "4", "1")
        ble.data(dataWithTable(listOf(StwPoint(500, 100))))
        assertEquals(StwRow("4", "1"), s.stwDraft[0])
        assertEquals(listOf(StwPoint(500, 100)), s.stwDevice)
    }

    @Test fun aCleanDraftIsReseededAfterReconnect() {
        val s = withTable()
        ble.status(BLELifecycleState.Off)
        assertFalse(s.stwSupported)
        ble.status(BLELifecycleState.Connected)
        ble.data(dataWithTable(listOf(StwPoint(500, 100))))
        assertEquals(StwRow("5.00", "1.00"), s.stwDraft[0])
        assertEquals(StwRow(), s.stwDraft[1])
        assertFalse(s.stwPending)
    }

    @Test fun unappliedEditsSurviveALinkDropMidApply() {
        val s = withTable()
        s.rows("3" to "0.9", "9.6" to "2", "24" to "5.5")
        assertNull(s.applyStwTable())
        ble.status(BLELifecycleState.Off)
        ble.status(BLELifecycleState.Off)
        ble.status(BLELifecycleState.Connected)
        ble.data(dataWithTable(listOf(StwPoint(300, 90))))   // the router only got the first point
        assertEquals(StwRow("9.6", "2"), s.stwDraft[1])
        assertEquals(StwRow("24", "5.5"), s.stwDraft[2])
        assertTrue(s.stwPending)
        assertNull(s.applyStwTable())
        assertEquals("stwTable 300,90;960,200;2400,550", ble.sent.last())
    }

    @Test fun routerWithoutATableIsNotSupported() {
        val s = withTable(null)
        assertFalse(s.stwSupported)
        assertNotNull(s.applyStwTable())
        assertEquals(emptyList<String>(), ble.sent)
    }

    @Test fun applySendsTheParsedDraft() {
        val s = withTable()
        s.rows("9.6" to "2", "3" to "0.9", "24" to "5.5")
        assertNull(s.applyStwTable())
        assertEquals(listOf("stwTable 300,90;960,200;2400,550"), ble.sent)
    }

    private fun reason(error: StwError) = rule.activity.getString(when (error) {
        StwError.Incomplete -> R.string.stw_table_incomplete
        StwError.NotANumber -> R.string.stw_table_not_a_number
        StwError.RawRange -> R.string.stw_table_raw_range
        StwError.KnRange -> R.string.stw_table_kn_range
        StwError.DuplicateRaw -> R.string.stw_table_duplicate_raw
        StwError.NotIncreasing -> R.string.stw_table_not_increasing
        StwError.TooMany -> R.string.stw_table_too_many
    })

    @Test fun applyRefusesAnInvalidDraftWithTheReason() {
        val cases = listOf(
            listOf("1" to "1", "3" to "") to ("Row 2: " + reason(StwError.Incomplete)),
            listOf("1" to "1", "abc" to "1") to ("Row 2: " + reason(StwError.NotANumber)),
            listOf("1" to "1", "0" to "1") to ("Row 2: " + reason(StwError.RawRange)),
            listOf("1" to "1", "3" to "0") to ("Row 2: " + reason(StwError.KnRange)),
            listOf("3" to "1", "3.00" to "2") to reason(StwError.DuplicateRaw),
            listOf("3" to "2", "9" to "1") to reason(StwError.NotIncreasing),
        )
        for ((rows, expected) in cases) {
            val s = withTable(emptyList())
            s.rows(*rows.toTypedArray())
            assertEquals(expected, s.applyStwTable())
        }
        assertEquals(emptyList<String>(), ble.sent)
    }

    @Test fun pendingTracksDifferenceFromTheDevice() {
        val s = withTable()
        assertFalse(s.stwPending)
        s.editStwRow(0, "3", "1.0")
        assertTrue(s.stwPending)
        s.revertStwTable()
        assertFalse(s.stwPending)
        s.editStwRow(0, "3", "1.0")
        ble.data(dataWithTable(listOf(StwPoint(300, 100), StwPoint(960, 200))))
        assertFalse(s.stwPending)
        s.editStwRow(0, "abc", "1")
        assertTrue(s.stwPending)
    }

    @Test fun clearEmptiesTheDraftWithoutSendingThenApplySendsOnlyClear() {
        val s = withTable()
        s.clearStwDraft()
        assertEquals(List(STW_TABLE_MAX_POINTS) { StwRow() }, s.stwDraft.toList())
        assertEquals(emptyList<String>(), ble.sent)
        assertTrue(s.stwPending)
        assertNull(s.applyStwTable())
        assertEquals(listOf("stwTable "), ble.sent)
    }
    //endregion

    @Test fun engineHoursParse() {
        assertEquals(12 to 30, parseEngineHours(" 12:30 "))
        assertNull(parseEngineHours("12"))
        assertNull(parseEngineHours("a:30"))
        assertNull(parseEngineHours("1:2:3"))
    }
    //endregion

    //region card
    private fun show(s: SettingsState) = rule.setContent { MarineTheme(ThemeMode.Dark) { SettingsCard(s) } }

    @Test fun nothingCanBeSentWhileDisconnected() {
        show(state())
        rule.onNodeWithText("RPM").assertIsNotEnabled()
    }

    @Test fun anInactiveServiceDoesNotExpand() {
        show(connected(Conf()))
        rule.onNodeWithContentDescription("Show RPM settings").performScrollTo().assertIsNotEnabled()
    }

    @Test fun anActiveServiceExpandsAndItsRowSends() {
        show(connected())
        rule.onNodeWithText("RPM").assertIsOn()
        rule.onNodeWithContentDescription("Show RPM settings").performScrollTo().performClick()
        rule.onNodeWithContentDescription("RPM Cal.").performScrollTo().performTextReplacement("1300")
        rule.onNodeWithContentDescription("Set RPM Cal.").performScrollTo().performClick()
        assertEquals(listOf("rpmCal 1300"), ble.sent)
    }

    @Test fun aRefusedValueIsShownInTheCard() {
        show(connected())
        rule.onNodeWithContentDescription("Show RPM settings").performScrollTo().performClick()
        rule.onNodeWithContentDescription("RPM Cal.").performScrollTo().performTextReplacement("x")
        rule.onNodeWithContentDescription("Set RPM Cal.").performScrollTo().performClick()
        rule.onNodeWithText("Invalid value for RPM Cal.", substring = true).assertIsDisplayed()
    }

    @Test fun aSwitchTheRouterDoesntRunYetSaysSo() {
        show(connected())
        rule.onNodeWithText("System").performClick()
        rule.onNodeWithText("Log").performScrollTo().performClick()
        rule.onNodeWithText(PENDING_TEXT, substring = true).assertIsDisplayed()
    }

    private fun paddleCard(points: List<StwPoint>? = device, table: Boolean = false): SettingsState {
        val s = state()
        ble.status(BLELifecycleState.Connected)
        ble.data(dataWithTable(points, Conf().apply { bSTW_PADDLE = true; bSTW_TABLE = table }))
        show(s)
        rule.onNodeWithContentDescription("Show STW Paddle settings").performScrollTo().performClick()
        return s
    }

    @Test fun theTableEditorIsInThePaddleSection() {
        paddleCard()
        rule.onNodeWithText("Use calibration table").performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("Log kn 1").performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("True kn 5").performScrollTo().assertIsDisplayed()
        listOf("Apply", "Revert", "Clear").forEach { rule.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
        rule.onNodeWithText("On the device: 3.00\u21920.90  9.60\u21922.00").performScrollTo().assertIsDisplayed()
    }

    @Test fun aRouterWithoutATableShowsNoTableControls() {
        paddleCard(points = null)
        rule.onNodeWithText("Use calibration table").assertDoesNotExist()
        rule.onNodeWithContentDescription("Log kn 1").assertDoesNotExist()
        rule.onNodeWithText("Apply").assertDoesNotExist()
        rule.onNodeWithText("STW Adj.").performScrollTo().assertIsDisplayed()
    }

    @Test fun theTableSwitchSendsTheWholeConfigurationWithBit11() {
        paddleCard()
        rule.onNodeWithText("Use calibration table").performScrollTo().performClick()
        assertEquals(listOf("conf 000000000101"), ble.sent)
    }

    @Test fun theAdjustmentKeepsItsNameWhileTheTableIsOff() {
        paddleCard(table = false)
        rule.onNodeWithText("STW Adj.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("STW Adj. (ignored)").assertDoesNotExist()
    }

    @Test fun theAdjustmentIsMarkedIgnoredWhileTheTableIsOn() {
        paddleCard(table = true)
        rule.onNodeWithText("STW Adj. (ignored)").performScrollTo().assertIsDisplayed()
    }

    @Test fun anInvalidDraftIsRefusedInTheCard() {
        paddleCard()
        rule.onNodeWithContentDescription("Log kn 1").performScrollTo().performTextReplacement("abc")
        rule.onNodeWithText("Apply").performScrollTo().performClick()
        rule.onNodeWithText("Row 1: Not a number", substring = true).performScrollTo().assertIsDisplayed()
        assertEquals(emptyList<String>(), ble.sent)
    }

    @Test fun aValidDraftIsSentByApply() {
        paddleCard()
        rule.onNodeWithContentDescription("Log kn 1").performScrollTo().performTextReplacement("4")
        rule.onNodeWithText("Not applied yet").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Apply").performScrollTo().performClick()
        assertEquals(listOf("stwTable 400,90;960,200"), ble.sent)
    }

    @Test fun revertAndClearActOnTheDraftOnly() {
        paddleCard()
        rule.onNodeWithText("Clear").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Log kn 1").performScrollTo().assertTextEquals("")
        rule.onNodeWithText("Revert").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Log kn 1").performScrollTo().assertTextEquals("3.00")
        assertEquals(emptyList<String>(), ble.sent)
    }
    //endregion
}
