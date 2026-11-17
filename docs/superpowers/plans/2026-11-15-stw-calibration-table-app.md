# STW calibration table in the app - Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Switch the firmware's STW paddle calibration table on/off from the app and edit it (up to 5 Hz -> kn points) as a local draft applied in one go.

**Architecture:** Pure-Kotlin `StwTable.kt` holds the point model, validation (mirrors the firmware) and command generation. `Data` parses the v12 telemetry table, `LinkBleThing` sends `Z` + ascending `U` commands one at a time, `SettingsState` owns the draft, `SettingsCard` shows it through a new marine-kit `PairTable` component.

**Tech Stack:** Kotlin, Jetpack Compose on marine-kit (submodule at 0.6.2, `includeBuild`), JUnit + Robolectric Compose tests, coroutines test.

**Spec:** `docs/superpowers/specs/2026-11-15-stw-calibration-table-app-design.md` (firmware: `~/Documents/PlatformIO/Projects/n2k_router_arduino`, `docs/superpowers/specs/2026-11-15-stw-calibration-table-design.md`).

## Global Constraints

- **Do not commit** (project rule: the user stages and commits). Each task ends with a verification step, not a commit. The marine-kit change (Task 5) is left uncommitted, untagged and unpushed in the submodule; releasing a marine-kit version and bumping the pointer is the user's.
- Firmware contract: services string is 12 chars (bit 11 = `use_stw_table`); `U<hz>,<kn>` (e.g. `U9.60,2.00`), `D<hz>`, `Z`; values in display units with `.` decimal separator; all on the existing CMD characteristic.
- Telemetry layout v12: count `uint8` at offset 93, then 5 fixed slots of (`uint16` hz x100, `uint16` kn x100) from offset 94, little-endian, unused slots zero; total 114 bytes. Legacy and v10/v11 layouts must keep parsing unchanged.
- Table limits (firmware): at most 5 points; Hz in (0, 300]; kn in (0, 50]; resolution 0.01; kn strictly increasing with Hz.
- No hard-coded colours/sizes: `Marine.colors.*` / `Marine.type.*` only. Missing components go in marine-kit, with a test.
- Tests are required for every task; final gate: `./gradlew assembleDebug testDebugUnitTest lintDebug`.

## Review Focus

1. **Old firmware** (v10/v11 payload, or 80-byte payload): `Data.stwTable` is `null`, table UI hidden, no crash. Pinned in Tasks 3 and 7.
2. **Truncated or garbage v12 payload** (fewer than 114 bytes, count > 5): `stwTable` is `null`, not a partial table. Task 3.
3. **Typed values**: `9,6` (comma), surrounding spaces, `abc`, `NaN`, `Infinity`, `-1`, `1e3`: comma/space accepted; the rest give a reason, nothing is sent. Task 2.
4. **Link drops mid-apply**: stops at the first failed command, reports it, sends nothing more; two Apply calls never interleave their commands. Task 4.
5. **Unrelated switch flipped while the table is on**: the sent services string keeps bit 11 set. Task 1.
6. **Reconnect**: the draft is re-seeded from the device on the next connect, but never overwritten while connected and editing. Task 6.

---

### Task 1: Services bit 11 (`bSTW_TABLE`), 12-char configuration

**Files:**
- Modify: `app/src/main/java/com/aboni/n2kRouter/Conf.kt`
- Modify: `app/src/main/java/com/aboni/n2kRouter/SettingsCard.kt` (enum `Service` only)
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/test/java/com/aboni/n2kRouter/FakeBle.kt` (`toBits`), `SettingsCardTest.kt`, `LinkBleThingTest.kt` (expected strings)
- Test: new `app/src/test/java/com/aboni/n2kRouter/ConfTest.kt`

**Interfaces:**
- Produces: `Conf.bSTW_TABLE: Boolean`, `Conf.STW_TABLE_INDEX_CONF = 11`, `Conf.CONF_SIZE = 12`; `Service.STWTable` (label `R.string.stw_table_switch` = "Use calibration table", bit `Conf::bSTW_TABLE`).

- [ ] **Step 1: Write failing tests** in `ConfTest`: `toByteArray()` is 12 long and `Conf().apply{bSTW_TABLE=true}` gives `"000000000001"` (index 11 is the last char); `copyFrom(0x800)` sets only `bSTW_TABLE`; `copyFrom("00000000000".toByteArray())` (11 chars, older firmware) leaves `bSTW_TABLE` false; `copyFrom("000000000001".toByteArray())` sets it; `copyFrom(other Conf)` copies it. Update existing expectations to 12 chars: `"conf 00001000001"` -> `"conf 000010000010"` (SettingsCardTest), `"S10001000000"` -> `"S100010000000"` (LinkBleThingTest). Add to `SettingsCardTest`: with `Conf{bSTW_TABLE=true}` reported by the device, toggling `Service.Log` sends a string whose last char is `1`.
- [ ] **Step 2: Run** `./gradlew testDebugUnitTest --tests '*ConfTest' --tests '*SettingsCardTest' --tests '*LinkBleThingTest'`; expect FAIL (compilation: `bSTW_TABLE`).
- [ ] **Step 3: Implement** `bSTW_TABLE` across all four `Conf` copy/serialise paths, constants as above, `0x800` in `copyFrom(Int)`; add `Service.STWTable` (do not place it in the card yet); add the string; update `toBits` in `FakeBle.kt` with `bSTW_TABLE` as the 12th entry.
- [ ] **Step 4: Run the same command**; expect PASS.

### Task 2: `StwTable.kt` - model, validation, parsing, commands

**Files:**
- Create: `app/src/main/java/com/aboni/n2kRouter/StwTable.kt`
- Test: `app/src/test/java/com/aboni/n2kRouter/StwTableTest.kt` (plain JUnit)

**Interfaces:**
- Produces:
  - `data class StwPoint(val hz100: Int, val kn100: Int)`
  - `const val STW_TABLE_MAX_POINTS = 5`
  - `data class StwRow(val hz: String = "", val kn: String = "")`
  - `enum class StwError { Incomplete, NotANumber, HzRange, KnRange, DuplicateHz, NotIncreasing, TooMany }`
  - `sealed interface StwParse { data class Ok(val points: List<StwPoint>) : StwParse; data class Bad(val error: StwError, val row: Int?) : StwParse }` (`row` is the 0-based draft row, null for table-wide errors)
  - `fun parseStwRows(rows: List<StwRow>): StwParse` - blank rows (both fields blank after trim) are skipped; result sorted by `hz100`; runs `validateStw`.
  - `fun validateStw(points: List<StwPoint>): StwError?` - firmware rules: count <= 5 (`TooMany`), 0 < hz100 <= 30000 (`HzRange`), 0 < kn100 <= 5000 (`KnRange`), unique hz100 (`DuplicateHz`), kn100 strictly increasing once sorted by Hz (`NotIncreasing`).
  - `fun stwCommands(points: List<StwPoint>): List<String>` - `["Z"]` then `"U%.2f,%.2f"` per point, ascending Hz, `Locale.US`.
  - `fun formatStwValue(v100: Int): String` - two decimals, `Locale.US` (`960` -> `"9.60"`).

- [ ] **Step 1: Write failing tests** (names and values):
  - `commandsAreClearThenAscendingUpserts`: points `(2400,550),(300,90),(960,200)` -> `["Z","U3.00,0.90","U9.60,2.00","U24.00,5.50"]`; empty list -> `["Z"]`.
  - `parseAcceptsCommaAndSpaces`: `StwRow(" 9,6 ", "2")` -> `Ok([StwPoint(960,200)])`.
  - `blankRowsAreSkippedAndResultIsSorted`.
  - `halfFilledRowIsIncomplete`: `StwRow("3","")` at index 1 -> `Bad(Incomplete, 1)`.
  - `junkIsNotANumber`: `"abc"`, `"NaN"`, `"Infinity"` -> `Bad(NotANumber, row)`; `"-1"` and `"0"` -> `HzRange` (hz) / `KnRange` (kn); `"1e3"` -> `HzRange`; `"300.01"` -> `HzRange`; kn `"50.01"` -> `KnRange`; `"300"` and `"50"` accepted.
  - `duplicateHzIsRejected` (`"9.6"` and `"9.60"`), `speedMustIncreaseWithFrequency` (`(300,200),(960,200)` and `(300,300),(960,200)` -> `NotIncreasing`), `sixPointsAreTooMany` for `validateStw`.
  - `valuesRoundToHundredths`: `"9.604"` -> 960.
- [ ] **Step 2: Run** `./gradlew testDebugUnitTest --tests '*StwTableTest'`; expect FAIL (unresolved references).
- [ ] **Step 3: Implement** the interfaces above in `StwTable.kt`. Number parsing: trim, replace `,` with `.`, `toDoubleOrNull`, reject non-finite, round to hundredths.
- [ ] **Step 4: Run**; expect PASS.

### Task 3: Parse the table from telemetry (`Data.kt`)

**Files:**
- Modify: `app/src/main/java/com/aboni/n2kRouter/Data.kt` (field, `parse`, layout comment)
- Test: `app/src/test/java/com/aboni/n2kRouter/DataTest.kt`

**Interfaces:**
- Consumes: `StwPoint` (Task 2).
- Produces: `var stwTable: List<StwPoint>? = null` on `Data` (public set, tests assign it). `null` = firmware has no table or the payload is unreadable; empty list = table supported and empty.

- [ ] **Step 1: Write failing tests** using the file's `putLE` helper on a 114-byte array: `version=12`, count 3, points `(300,90),(960,200),(2400,550)` -> `stwTable == [those]`; count 0 -> `emptyList()`; version 11 with a 114-byte array -> `null`; version 12 with 100 bytes -> `null`; version 12 with count 6 -> `null`; a later parse of a v11 payload resets a previously parsed table to `null`. Existing v10 tests must still pass.
- [ ] **Step 2: Run** `./gradlew testDebugUnitTest --tests '*DataTest'`; expect FAIL.
- [ ] **Step 3: Implement**: in `parse`, after existing fields, set `stwTable` to the parsed list when `version >= 12 && data.size >= 114 && count in 0..5`, else `null`. Add the layout rows to the comment table (`_stw_table_count 93`, `_stw_table 94..113`).
- [ ] **Step 4: Run**; expect PASS.

### Task 4: Send the table (`BLEThing.saveSTWTable`, `LinkBleThing`)

**Files:**
- Modify: `BLEThing.kt`, `LinkBleThing.kt` (region `commands`), `app/src/test/.../FakeBle.kt`
- Test: `app/src/test/java/com/aboni/n2kRouter/LinkBleThingTest.kt`

**Interfaces:**
- Consumes: `stwCommands(points)`, `StwPoint` (Task 2).
- Produces: `fun saveSTWTable(points: List<StwPoint>)` on `BLEThing`. `FakeBle` records `sent += "stwTable " + points.joinToString(";") { "${it.hz100},${it.kn100}" }` (empty list -> `"stwTable "`).

- [ ] **Step 1: Write failing tests** in `LinkBleThingTest` (use its `thing()`, `commands()`, `runCurrent()`):
  - `tableIsSentAsClearThenAscendingUpserts`: points out of order -> writes `[CMD to "Z", "U3.00,0.90", ...]` in order; listener gets one result (`Sent`).
  - `tableStopsAtTheFirstFailedCommand`: pipe fails after the first write (add a `failAfter: Int?` to `FakeRouterPipe`, or set `failWith` from a test hook) -> only `Z` written, exactly one non-ok result reported, no `U`.
  - `tableNotConnectedWritesNothing`: `thing(connected=false)` -> no writes, result `NotConnected`.
  - `twoTableSendsDoNotInterleave`: call `saveSTWTable` twice back to back -> writes are `Z,U..,Z,U..` in order.
- [ ] **Step 2: Run** `./gradlew testDebugUnitTest --tests '*LinkBleThingTest'`; expect FAIL.
- [ ] **Step 3: Implement** `saveSTWTable` with one `scope.launch` guarded by a `kotlinx.coroutines.sync.Mutex`; send each command with `link.send(RouterCommand(RouterChannels.CMD, cmd))`, `return@launch`-ing after reporting the first `!ok` result via `report`, otherwise report the last result. Add to `BLEThing` and `FakeBle`.
- [ ] **Step 4: Run**; expect PASS.

### Task 5: marine-kit `PairTable` component

**Files:**
- Create: `marine-kit/ui/src/main/kotlin/com/aboni/marine/ui/settings/PairTable.kt`
- Test: `marine-kit/ui/src/test/kotlin/com/aboni/marine/ui/settings/PairTableTest.kt` (follow `SettingRowTest`)
- Modify: `marine-kit/docs/GUIDELINES.md` (one line listing the component), `marine-kit/README.md` if it lists components.

**Interfaces:**
- Produces:
```kotlin
@Composable
fun PairTable(
    firstLabel: String,            // column caption and field content description prefix, e.g. "Hz"
    secondLabel: String,           // e.g. "kn"
    rows: List<Pair<String, String>>,
    onRowChange: (index: Int, first: String, second: String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Decimal,
)
```
Each row: two `OutlinedTextField`s side by side (`Marine.type.body`, single line), content descriptions `"$firstLabel ${index + 1}"` / `"$secondLabel ${index + 1}"`, a caption row with the two labels above the first row. `enabled=false` disables typing.

- [ ] **Step 1: Write failing tests**: renders `rows.size` rows with the given texts; `performTextReplacement` on `"Hz 2"` calls `onRowChange(1, "new", <unchanged second>)`; `enabled=false` -> fields not enabled.
- [ ] **Step 2: Run** `cd marine-kit && ./gradlew :ui:testDebugUnitTest --tests '*PairTableTest'`; expect FAIL.
- [ ] **Step 3: Implement** `PairTable.kt`.
- [ ] **Step 4: Run** the same command, then `./gradlew :ui:testDebugUnitTest` in `marine-kit`; expect PASS. Do not commit, tag or push.

### Task 6: Draft state in `SettingsState`

**Files:**
- Modify: `app/src/main/java/com/aboni/n2kRouter/SettingsCard.kt` (class `SettingsState`)
- Modify: `app/src/main/res/values/strings.xml` (error strings)
- Test: `app/src/test/java/com/aboni/n2kRouter/SettingsCardTest.kt` (state region)

**Interfaces:**
- Consumes: `StwRow`, `StwPoint`, `StwParse`, `StwError`, `parseStwRows`, `formatStwValue`, `STW_TABLE_MAX_POINTS` (Task 2); `Data.stwTable` (Task 3); `BLEThing.saveSTWTable` (Task 4).
- Produces on `SettingsState`:
  - `val stwSupported: Boolean` (device's `stwTable != null`; false when disconnected)
  - `val stwDevice: List<StwPoint>?` (compose state)
  - `val stwDraft: SnapshotStateList<StwRow>` always `STW_TABLE_MAX_POINTS` rows
  - `fun editStwRow(i: Int, hz: String, kn: String)`
  - `val stwPending: Boolean` (draft differs from device; a draft that does not parse counts as pending)
  - `fun applyStwTable(): String?` - null when sent, else the localized reason (message names the 1-based row when known); empty draft sends `[]` (only `Z`)
  - `fun revertStwTable()` (reload rows from device), `fun clearStwDraft()` (empty rows, sends nothing)
- Strings (English, `strings.xml`): `stw_table_incomplete`, `stw_table_not_a_number`, `stw_table_hz_range` ("Frequency must be above 0 and at most 300 Hz"), `stw_table_kn_range` ("Speed must be above 0 and at most 50 kn"), `stw_table_duplicate_hz`, `stw_table_not_increasing` ("Speed must increase with frequency"), `stw_table_too_many`, plus `stw_table_row` format `"Row %1$d: %2$s"`.

- [ ] **Step 1: Write failing tests** (use `connected()`, `ble`, `dataWithServices`; add a `dataWithTable(points)` helper next to `dataWithServices` setting `stwTable` and services valid):
  - `draftIsSeededFromTheDeviceTableOnce`: first data with table `[(300,90),(960,200)]` -> rows `("3.00","0.90")`, `("9.60","2.00")`, three blank; user edits row 0; a second data with a different table does not change the draft; `stwDevice` follows the new table.
  - `draftIsReseededAfterReconnect`: status Off, then Connected + data -> draft equals the device table again.
  - `noTableSupportMeansNotSupported`: data with `stwTable = null` -> `stwSupported` false; `applyStwTable()` sends nothing.
  - `applySendsTheParsedDraft`: edit rows -> `assertNull(s.applyStwTable())`, `ble.sent == ["stwTable 300,90;960,200"]`.
  - `applyRefusesAnInvalidDraftWithTheReason`: row 2 `"abc"` -> returned text contains "Row 2"; `ble.sent` empty. One case per `StwError`.
  - `pendingTracksDifferenceFromTheDevice`: equal after seeding -> false; after edit -> true; after `revertStwTable()` -> false; after the device reports the applied table -> false.
  - `clearEmptiesTheDraftWithoutSending`, then `applyStwTable()` sends `"stwTable "`.
- [ ] **Step 2: Run** `./gradlew testDebugUnitTest --tests '*SettingsCardTest'`; expect FAIL.
- [ ] **Step 3: Implement** in `SettingsState`: a `resetStw` flag mirroring `resetServices` (set true on disconnect, seeding in `onData` when `data.stwTable != null`), state fields as above, error-to-string mapping.
- [ ] **Step 4: Run**; expect PASS.

### Task 7: Card UI

**Files:**
- Modify: `app/src/main/java/com/aboni/n2kRouter/SettingsCard.kt` (composables)
- Modify: `app/src/main/res/values/strings.xml`
- Test: `app/src/test/java/com/aboni/n2kRouter/SettingsCardTest.kt` (card region)

**Interfaces:**
- Consumes: `PairTable` (Task 5), state API (Task 6), `Service.STWTable` (Task 1).
- Strings: `stw_table_hz_label` "Hz", `stw_table_kn_label` "kn", `stw_table_title` "Calibration table", `stw_table_apply` "Apply", `stw_table_revert` "Revert", `stw_table_clear` "Clear", `stw_table_device` format `"On the device: %1$s"`, `stw_table_device_empty` "On the device: empty", `stw_table_pending` "Not applied yet", `stw_adjustment_ignored_label` "STW Adj. (ignored)".

- [ ] **Step 1: Write failing card tests** (`show(state)`, expanded `Section.STWPaddle`, STW paddle on):
  - supported table: "Use calibration table" switch, `Hz 1` field and the Apply/Revert/Clear buttons exist; unsupported (`stwTable = null`): none of them exist.
  - switch click sends a services string with the last char `1`.
  - with the table switch on, the Adjustment row label is the "(ignored)" one; off, the normal one.
  - typing `abc` in `Hz 1` and `1` in `kn 1`, tapping Apply shows the reason text and `ble.sent` has no `stwTable`.
  - typing valid values and tapping Apply sends `stwTable ...`; the line "On the device: ..." shows the device points as `3.00→0.90  9.60→2.00`.
  - buttons and fields disabled (Apply, Revert, Clear not enabled) while disconnected.
- [ ] **Step 2: Run** `./gradlew testDebugUnitTest --tests '*SettingsCardTest'`; expect FAIL.
- [ ] **Step 3: Implement** inside `Group(... Section.STWPaddle ...)`, after Alpha, only when `state.stwSupported`: the table `Switch(state, Service.STWTable)` placed first in the group, the Adjustment `Row` with an optional label override (the `Row` composable gets `label: String? = null`), then a private `StwTableEditor(state)` composable: title, device line (caption), `PairTable`, "Not applied yet" caption when `stwPending`, Apply/Revert/Clear as `FilledTonalButton`/`TextButton` (min height 48dp), the refusal reason under the buttons in `Marine.colors.error` with `StatusTone.Error.symbol` (as `SettingRow` does), cleared on any edit.
- [ ] **Step 4: Run**; expect PASS.

### Task 8: Docs and full verification

**Files:**
- Modify: `CLAUDE.md` (project): Fast model/Where to change: STW table switch and editor, `StwTable.kt`, layout v12, commands `U`/`D`/`Z`, 12-char services; marine-kit `PairTable` note.

- [ ] **Step 1:** Update `CLAUDE.md` as above (short).
- [ ] **Step 2:** Run `./gradlew assembleDebug testDebugUnitTest lintDebug`; expect BUILD SUCCESSFUL, all tests pass, no new lint errors. Also run `cd marine-kit && ./gradlew build`.
- [ ] **Step 3:** Report: files changed, test counts, and that marine-kit has uncommitted changes needing release + pointer bump by the user.

## Self-review

- Spec coverage: services bit/12 chars (T1), table model/validation/commands (T2), telemetry v12 + null for old firmware (T3), sequential send stopping on failure (T4), marine-kit component (T5), draft state seeding/pending/apply/revert/clear (T6), UI + ignored adjustment + hidden when unsupported (T7), docs (T8).
- Names consistent across tasks: `StwPoint`, `StwRow`, `StwError`, `StwParse`, `parseStwRows`, `validateStw`, `stwCommands`, `formatStwValue`, `Data.stwTable`, `BLEThing.saveSTWTable`, `SettingsState.{stwSupported, stwDevice, stwDraft, editStwRow, stwPending, applyStwTable, revertStwTable, clearStwDraft}`, `Service.STWTable`, `Conf.bSTW_TABLE`.
