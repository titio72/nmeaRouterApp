# STW calibration table in the app - design

Status: awaiting approval. Size: small change (short design).
**Superseded in part by "Revision 2026-11-17" at the end: points are now raw speed (kn) -> true speed (kn), layout 13. Where the body below says Hz, `hz100` or `U hz,kn`, read raw speed, `raw100` and `U raw,kn`.**
Firmware side: `n2k_router_arduino` commit `b5b1a16`, spec `docs/superpowers/specs/2026-11-15-stw-calibration-table-design.md`.

## Intent

The paddle wheel is not linear. The firmware can convert Hz to knots through a user table (up to 5 points, linear
interpolation). The skipper wants to switch the table on/off and edit it from the app.

## Goals / non-goals / anti-goals

- Goals: on/off switch for the table; see the table the device holds; edit a local draft and apply it; tell the user
  why a draft can't be applied before anything is sent.
- Non-goals: auto-calibration from GPS, charting the curve, import/export, any firmware change.
- Anti-goal: the app must never send an edit the firmware would reject, and a flipped unrelated switch must never turn
  the table off (the `S` command rewrites the whole services word).

## Approaches (chosen: B)

- A. Per-point edit (list + delete + add/replace form, one `U`/`D` each). Simple, but reshaping a curve means ordered
  edits and the firmware only logs refusals.
- **B. Local draft table, one Apply** (chosen): edit up to 5 rows, validate the whole table in the app, then send `Z`
  followed by `U hz,kn` in ascending Hz, one at a time, awaiting each. Cost: a link drop mid-send leaves a partial table
  on the device; the data stream shows it and Apply can be repeated.

## Design

**Services (`Conf.kt`)**: add `STW_TABLE_INDEX_CONF = 11`, `CONF_SIZE = 12`, `bSTW_TABLE`, bit `0x0800` in
`copyFrom(Int)`, copy, and the byte array. `toByteArray()` becomes 12 chars (an 11-char string would clear the bit
on the device). `Service.STWTable` is the switch, in the STW Paddle section.

**Telemetry (`Data.kt`)**: `stwTable: List<StwPoint>` parsed from offset 93 (count) and 94.. (5 x uint16 hz100,
uint16 kn100), only for `version >= 12` and a payload of at least 114 bytes; otherwise `null` ("firmware without
table"), and the table UI is hidden/disabled. Legacy + v10/v11 layouts stay unchanged.

**Table logic (new `StwTable.kt`, pure Kotlin, no Android)**: `StwPoint(hz100, kn100)`; `validate(points)` mirroring the
firmware: at most 5 points, Hz in (0, 300], kn in (0, 50], unique Hz at 0.01 resolution, kn strictly increasing with
Hz once sorted. Returns the reason (a string resource id) or ok. `commands(points)` returns `["Z", "U9.60,2.00", ...]`
sorted ascending, values with `.` decimal separator and two decimals. Text parsing of the typed fields lives here too.

**Sending (`LinkBleThing`/`BLEThing`)**: `saveSTWTable(points)` launches one coroutine that sends the commands in order,
awaiting each `CommandResult` and stopping at the first failure. Reports through the existing `onCommandResult`. The
firmware command queue holds 8, so 6 commands fit, but we still send them one by one.

**State (`SettingsState`)**: `stwDevice` (the table reported by the device, or null), `stwDraft` (5 editable rows of two
text fields), `stwError`. The draft is seeded from the device table when it first arrives after connecting and is not
overwritten while the user edits (same rule as `resetServices`). After a reconnect it is reseeded only if it matched the router's table when the link dropped; unapplied edits (e.g. a drop mid-Apply) are kept and show as pending. Actions: `applyStwTable()` validates then sends,
`resetStwDraft()` reloads from the device, `clearStwDraft()` empties the rows. "Pending" = draft differs from the device
table.

**UI (`SettingsCard.kt`, marine-kit components only)**: in the STW Paddle section: the existing switch, then
"Use calibration table" `SettingSwitch`, the existing Adjustment row (shown as ignored while the table is on), Alpha, and
a table block: 5 rows of `Hz` / `kn` fields (marine-kit text field style, as `SettingRow` uses), a line with the table
the device runs, and `Apply` / `Revert` / `Clear` actions with the validation reason shown under the rows. If marine-kit has
no suitable multi-field row, the missing component goes into marine-kit with a test (project rule), not into the app.

```
STW Paddle                     [on]
  Use calibration table        [on]
  Adjustment (ignored)         1.00
  Alpha                        0.20
  Calibration  device: 3.0→0.9  9.6→2.0  24→5.5
   Hz [ 3.00 ]  kn [ 0.90 ]
   Hz [ 9.60 ]  kn [ 2.00 ]
   Hz [24.00 ]  kn [ 5.50 ]
   Hz [      ]  kn [      ]
   Hz [      ]  kn [      ]
   [Apply]  [Revert]  [Clear]
```

## Tests

- `StwTableTest` (plain JUnit): validation (monotonic, full, duplicates, ranges, empty draft = clear only), command
  generation order and formatting, text parsing.
- `DataTest`: v12 payload with table, v11 payload gives null, short payload gives null.
- `SettingsCardTest`/state: switch sends 12 chars and keeps the other bits; table switch toggles bit 11; draft seeded and
  not overwritten while editing; Apply sends `Z` + `U`s in order; invalid draft sends nothing and shows the reason.
- `LinkBleThingTest`: the table commands go out in order and stop at a failure.
- `Conf` round trip with 11- and 12-char strings (older firmware reports 11).

## Left to the builder

Exact strings and layout spacing, how "ignored adjustment" is shown, whether `Clear` empties the rows or applies
immediately (proposal: empties the rows, Apply sends the lone `Z`).

## Revision 2026-11-17: table is knots -> knots (firmware layout 13)

Firmware commit `2db4e41`: points are `raw_kn -> kn`, raw speed = Hz / 4.8, so the table reads "when the log shows X,
the true speed is Y". Both columns are in (0, 50] kn. Commands stay `Z`, `U raw,kn`, `D raw`; `U` is sent in ascending raw
speed. BLE layout 13 (same size and offsets as 12, slot = `uint16 raw100, uint16 kn100`).

App changes (approach unchanged: local draft, one Apply):
- `StwPoint(raw100, kn100)`; raw range (0, 50] kn like the true speed; `HzRange`/`DuplicateHz` become `RawRange`/`DuplicateRaw`;
  "frequency" wording becomes "speed"; columns "Log kn" / "True kn".
- `Data.stwTable` only from layout >= 13. Layout 12 still holds Hz points and expects Hz in `U`, so it reads `null`
  (table UI hidden). Decision: the user has flashed 13 everywhere; no Hz -> kn conversion.
- Tests follow: v13 payload, 50 kn limit, v12 payload gives no table.
