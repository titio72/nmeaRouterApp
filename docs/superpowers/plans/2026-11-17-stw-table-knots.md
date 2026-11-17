# STW table knots -> knots Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Move the app's STW calibration table from Hz -> kn points to raw speed (kn) -> true speed (kn), matching firmware layout 13.

**Architecture:** Same design as the existing table feature (local draft, one Apply, `Z` + ascending `U`). Rename the point's first field from Hz to raw speed, change its range to the same (0, 50] kn as the true speed, accept the table only from layout 13, and reword the UI.

**Tech Stack:** Kotlin, Jetpack Compose on marine-kit (`PairTable`), JUnit / Compose test rules.

**Spec:** `docs/superpowers/specs/2026-11-15-stw-calibration-table-app-design.md` (section "Revision 2026-11-17"). Firmware reference: `~/Documents/PlatformIO/Projects/n2k_router_arduino`, commit `2db4e41`.

## Global Constraints

- Point = `raw_kn -> kn`; raw speed = Hz / 4.8. Both columns in (0, 50] kn, x100 resolution (0.01).
- At most 5 points; raw speeds unique; true speed strictly increasing with raw speed once sorted.
- Commands: `Z`, then `U<raw>,<kn>` ascending by raw, two decimals, `.` separator (unchanged format).
- Blob: layout 13, count at offset 93, slots at 94..113, each `uint16 raw100, uint16 kn100` (same offsets as 12). Layout 12 holds Hz points: read as `null` (table UI hidden). No Hz conversion.
- Services string stays 12 chars; Conf code is untouched.
- Do not commit: the user stages and commits. Existing uncommitted STW work in the tree is the baseline.
- Verify: `./gradlew assembleDebug`, `./gradlew testDebugUnitTest`, `./gradlew lintDebug`.

## Review Focus

- Raw speed exactly 50 accepted, 50.01 rejected (the old 300 Hz limit must be gone): `StwTableTest.rangesAreChecked`.
- A raw speed of 60 or 100 (valid as Hz before) is now refused: same test.
- A layout-12 payload with a plausible table must not show a table: `DataStwTableTest.v12PayloadHasNoTable`.
- Layout above 13 still parses the table: `DataStwTableTest.laterLayoutsStillCarryTheTable`.
- A point where raw equals true (identity) is valid, and a table whose true speed drops below the raw speed is valid as long as it increases: `StwTableTest.identityAndShrinkingPointsAreValid`.

## File Structure

- `app/src/main/java/com/aboni/n2kRouter/StwTable.kt` - point model, parsing, validation, commands.
- `app/src/main/java/com/aboni/n2kRouter/Data.kt` - layout gate and slot decoding.
- `app/src/main/java/com/aboni/n2kRouter/SettingsCard.kt` - draft state and `StwTableEditor`.
- `app/src/main/res/values/strings.xml` - table texts.
- Tests in `app/src/test/java/com/aboni/n2kRouter/`: `StwTableTest`, `DataTest` (`DataStwTableTest`), `SettingsCardTest`, `FakeBle`, `LinkBleThingTest`.

---

### Task 1: Raw-speed model and layout 13 (symbols and rules)

One compile unit: renaming `StwPoint.hz100` breaks every user, so all symbol-level changes land together. User-visible wording is Task 2.

**Files:**
- Modify: `StwTable.kt`, `Data.kt`, `SettingsCard.kt` (symbols only), `strings.xml` (resource key names only, texts unchanged)
- Test: `StwTableTest.kt`, `DataTest.kt`, `SettingsCardTest.kt`, `FakeBle.kt`, `LinkBleThingTest.kt`

**Interfaces:**
- Produces:
  - `data class StwPoint(val raw100: Int, val kn100: Int)`
  - `data class StwRow(val raw: String = "", val kn: String = "")`
  - `enum class StwError { Incomplete, NotANumber, RawRange, KnRange, DuplicateRaw, NotIncreasing, TooMany }`
  - `SettingsState.editStwRow(i: Int, raw: String, kn: String)`
  - string keys `stw_table_raw_range`, `stw_table_duplicate_raw`, `stw_table_raw_label` (replace `..._hz_range`, `..._duplicate_hz`, `..._hz_label`)
  - `parseStwRows`, `validateStw`, `stwCommands`, `formatStwValue` keep their signatures.

- [ ] **Step 1: Update the tests to the new rules (they fail to compile or fail)**
  - `StwTableTest`: use `StwPoint(raw100, kn100)`, `StwRow(raw, kn)`, `StwError.RawRange`/`DuplicateRaw`; rename `duplicateHzIsRejected` -> `duplicateRawIsRejected`, `speedMustIncreaseWithFrequency` -> `trueSpeedMustIncreaseWithRawSpeed`.
  - `rangesAreChecked`: replace the Hz lines with `RawRange` for `StwRow("-1","1")`, `("0","1")`, `("1e3","1")`, `("50.01","1")`, `("100","1")`, `("60","1")`; keep the `KnRange` lines; accept `StwRow("50","50")` -> `StwPoint(5000, 5000)`.
  - `validateEnforcesTheFirmwareRules`: `RawRange` for `StwPoint(0, 10)` and `StwPoint(5001, 10)`; `DuplicateRaw` for duplicates.
  - New `identityAndShrinkingPointsAreValid`: `ok(StwRow("1","1"), StwRow("5","4.5"))` has 2 points.
  - `DataStwTableTest`: payload pairs are now `(raw100, kn100)`; rename `v12PayloadCarriesTheTable` -> `v13PayloadCarriesTheTable` using `payload(13, ...)`; every other `payload(12, ...)` becomes `payload(13, ...)`; `olderLayoutsHaveNoTable` also asserts `null` for `payload(12, points = listOf(300 to 90))`; add `v12PayloadHasNoTable` (same assertion, named for the Review Focus) and `laterLayoutsStillCarryTheTable` (`payload(14, points = listOf(300 to 90))` gives that table); `aLaterOlderPayloadForgetsTheTable` parses 13 then 12.
  - `SettingsCardTest`: `StwError.HzRange` -> `RawRange`, `DuplicateHz` -> `DuplicateRaw`, `R.string.stw_table_hz_range` -> `stw_table_raw_range`, `stw_table_duplicate_hz` -> `stw_table_duplicate_raw`; any `dataWithTable(...)` fixture that builds a version-12 payload moves to 13 (check `FakeBle.kt` `dataWithServices`/`dataWithTable` for a hard-coded `version = 12`).
  - `FakeBle.kt`: `"${it.raw100},${it.kn100}"`.
  - `LinkBleThingTest`: only the `StwPoint(...)` constructor positions are used; no change expected beyond compiling.

- [ ] **Step 2: Run `./gradlew testDebugUnitTest --tests '*StwTableTest' --tests '*DataStwTableTest'`**
  Expected: compile errors / FAIL (symbols not renamed yet).

- [ ] **Step 3: Implement in `StwTable.kt`**
  Rename `hz100` -> `raw100`, `StwRow.hz` -> `raw`, `MAX_HZ100` -> `MAX_RAW100 = 5000`, errors `HzRange` -> `RawRange`, `DuplicateHz` -> `DuplicateRaw`; sort and format by `raw100`; update KDoc ("raw speed and true speed, both x100"; "same limits as the firmware: both columns (0, 50] kn").

- [ ] **Step 4: Implement in `Data.kt`**
  `STW_TABLE_VERSION = 13`; slot decode builds `StwPoint(raw100, kn100)`; update the layout comment block (`layout v13+`, `5 x (uint16_t raw speed x100, uint16_t kn x100)`) and the `stwTable` KDoc (`layout < 13`).

- [ ] **Step 5: Implement in `SettingsCard.kt` and `strings.xml`**
  `editStwRow(i, raw, kn)`, `fillDraft` uses `it.raw100`, `applyStwTable` maps `RawRange`/`DuplicateRaw` to the renamed string keys, `StwTableEditor` uses `it.raw100`, `it.raw`, `stw_table_raw_label`. In `strings.xml` rename the three keys; leave the texts for Task 2.

- [ ] **Step 6: Run `./gradlew testDebugUnitTest`**
  Expected: all PASS (the `SettingsCardTest` content-description lookups for "Hz N" still match because the label text is unchanged until Task 2).

---

### Task 2: User-visible wording, comments and docs

**Files:**
- Modify: `strings.xml`, `BLEThing.kt:33`, `CLAUDE.md` (STW table bullet), `SettingsCardTest.kt`

**Interfaces:**
- Consumes: the string keys from Task 1.

- [ ] **Step 1: Update `SettingsCardTest` content-description lookups**
  Replace `"Hz 1"` with `"Log kn 1"` (all occurrences). Run `./gradlew testDebugUnitTest --tests '*SettingsCardTest'`; Expected: FAIL (label still "Hz").

- [ ] **Step 2: Change the texts in `strings.xml`**
  - `stw_table_incomplete`: "Enter both log speed and true speed, or leave the row empty"
  - `stw_table_raw_range`: "Log speed must be above 0 and at most 50 kn"
  - `stw_table_kn_range`: "True speed must be above 0 and at most 50 kn"
  - `stw_table_duplicate_raw`: "Two rows have the same log speed"
  - `stw_table_not_increasing`: "True speed must increase with log speed"
  - `stw_table_raw_label`: "Log kn"; `stw_table_kn_label`: "True kn"

- [ ] **Step 3: Update comments and docs**
  `BLEThing.kt` KDoc: "sends each point by ascending raw speed". `CLAUDE.md` STW bullet: "firmware layout v13", `Z` + ascending `U raw,kn`, offsets "5 x raw100/kn100", "`null` = older firmware (layout < 13), UI hidden", and one sentence that the table maps the log's raw speed (Hz / 4.8) to true speed.

- [ ] **Step 4: Run the full verification**
  `./gradlew assembleDebug testDebugUnitTest lintDebug`. Expected: BUILD SUCCESSFUL, all tests pass, no new lint errors. If a `SettingsCardTest` node lookup fails on the new label, check how `PairTable` builds its content description and adjust the test string only.
