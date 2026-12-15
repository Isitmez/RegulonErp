# Shop-floor tracking: line TV screen, QR bundles with piece-rate pay, line balancing

Date: 2026-12-01 · Status: implemented (backend 242 tests, desktop 14 tests) · Migrations: V022

Three features that turn the sewing floor from end-of-day totals into live, per-operator data. They build on what
exists: sewing lines and daily output (V017), product routings with standard minutes (V011), cutting lays (V016) and
the sewing board (`SewingService.board`). Nothing here changes existing tables; every new rule is enforced in the
service and, where cheap, by a trigger.

## 1. Line TV screen (andon) — item 3

A full-screen, read-only window to show on a TV next to a sewing line.

* Opened from **Sewing → TV screen**; the user picks one line or "All lines" (the screen then rotates every 15 s).
* Refreshes its data every 30 s; a clock and "updated hh:mm:ss" are always visible. Esc or a click on × closes it.
* Per line, large and readable from 5 m: line name, the style/order currently on the line (open work with the most
  pieces), **output today vs target** (pieces, big), efficiency % today (colour: green ≥ 85 % of the target pace, amber
  ≥ 60 %, red below), rejected pieces today, WIP pieces, and an **hourly bar chart** of today's output against the hourly
  target pace (target ÷ working hours).
* Data: `AndonService.line(Session, lineId, LocalDate)` / `lines(...)` return a `LineAndon` record built from
  `SewingService.board(day)` (target, output, efficiency, WIP) plus a new query: today's completed and rejected pieces
  per local hour for the line (`sewing_progress` joined with `sewing_output_days`, `strftime('%H', occurred_at, 'localtime')`).
* No migration. Package `com.regulon.sewing` (new `AndonService`, `AndonRepository`, `LineAndon`); desktop `AndonWindow`.

## 2. QR bundles, scanning station and piece-rate pay — item 1

### Data (V022__shop_floor_bundles.sql)

| Table | Purpose |
| --- | --- |
| `operators` | id, `code` (badge, unique, 1–32, case-insensitive), `name` (1–80), `line_id` (nullable → sewing_lines), `active` (0/1), created_at |
| `piece_rate_settings` | single row (id=1): `minute_rate_minor` — pay per standard minute in kuruş; seeded from `costing_settings.minute_cost_minor` |
| `cutting_bundles` | id, `bundle_code` (unique, `BND-000001` from Numbering), `cutting_record_id`, `sequence` (1..n within the batch), `quantity` (1–10000), `shade` (nullable: the shade of the batch's allocated fabric when it has exactly one), created_by, created_at; UNIQUE(cutting_record_id, sequence); no UPDATE |
| `bundle_scans` | id, `operation_key` (unique), `bundle_id`, `operator_id`, `position` (routing position), snapshot of `operation_name`, `machine`, `sam_milli`, `quantity` (pieces worked = bundle quantity), `rejected` (0..quantity) + `reject_reason`, `pay_minor` (= quantity × sam_milli × minute_rate / 1000, HALF_UP), `line_id` (nullable), `work_date`, `scanned_at`, `scanned_by` (user); UNIQUE(bundle_id, position); no UPDATE |

### Rules

* **Bundling.** `BundleService.createBundles(session, cuttingId, bundleSize)` splits a *completed* cutting batch's
  completed pieces into bundles of `bundleSize` (2–100, last one smaller). Once per batch; the sum always equals the
  batch's completed quantity. MANAGE_PRODUCTION.
* **Scanning.** `scan(session, operationKey, operatorCode, bundleCode, position, rejected, reason)`: the operator must be
  active; the bundle's product must have a routing and `position` must be one of its operations; each operation is
  scanned once per bundle. Pay is fixed at scan time from the snapshot SAM and the current minute rate.
* **Completion feeds sewing output.** When the last missing routing operation of a bundle is scanned, the bundle's good
  pieces (quantity − all rejects on that bundle) and its rejects are posted as sewing progress — in the same
  transaction, through `SewingService`'s own progress logic (no second implementation) — on the earliest open sewing
  record of that cutting batch with enough pending pieces, with work date = scan date and line = that record's line. If
  the batch has not been received into sewing, the final scan is refused ("Receive this batch into sewing first").
* **Single source of truth.** For a sewing record whose cutting batch has bundles, manual output entry
  (`recordProgress` / `recordOutputs`) is refused: "This batch is tracked by bundle scans".
* **Undo.** A supervisor (MANAGE_PRODUCTION) may undo a scan the same day if it did not complete its bundle.
* **Pay report.** `payroll(session, from, to)`: per operator — pieces, earned standard minutes, pay; and per operator ×
  operation detail. `operatorDay(session, operatorCode, day)`: today's tally for the scanning screen.
* Activity history entries for bundling, completion and undo (not for every scan).

### Desktop

New menu item **Shop Floor** (PRODUCTION group) with tabs **Scan · Bundles · Operators · Piece-rate pay**:

* **Scan**: big, keyboard-wedge friendly station. Field 1 operator badge → Enter → field 2 bundle code → Enter → the
  bundle card (style, size, colour, shade, quantity, done/remaining operations) and the remaining operations as large
  buttons; one click (or Enter on the first remaining) records it. Optional "Rejected pieces" + reason. Shows the
  operator's tally today (pieces, standard minutes, pay). Works without a scanner by typing the codes.
* **Bundles**: completed cutting batches without bundles → "Create bundles" (size, default 20) → **Print labels**
  (PDF, one label per bundle with a QR code of the bundle code, order, style, size, colour, shade, quantity, batch).
  QR encoding uses `com.google.zxing:core` (desktop only).
* **Operators**: add/edit badge code, name, line, active.
* **Piece-rate pay**: period picker, totals per operator, detail, PDF/Excel export; minute rate setting.

## 3. Operator-based line balancing — item 4

* `LineBalancer` (pure domain, unit-tested): input = the product's routing operations in order (name, machine, SAM),
  the line's active operators with a skill weight per machine type, line efficiency.
  * N operators ≤ K operations: split the ordered operations into N contiguous stations minimising the largest
    station SAM (linear partition, dynamic programming).
  * N > K: one station per operation, then repeatedly give an extra operator to the station with the largest SAM ÷
    operators.
  * Operators are assigned to stations heaviest-first by their experience on the station's machine type (earned
    standard minutes on that machine in the last 30 days from `bundle_scans`; no history = 0).
  * Output: stations (operations, machines, SAM, operators, cycle time), bottleneck cycle time, expected pieces/hour
    (60 ÷ bottleneck × efficiency), balance efficiency (total SAM ÷ (N × bottleneck)), and per operator their
    measured efficiency (earned minutes ÷ line minutes, last 7 working days with scans).
* `BalanceService.balance(session, lineId, productId)`; desktop tab **Line balance** in Shop Floor (line + style
  pickers, defaulting to the style with most WIP on the line), export.
* No migration (computed on demand).

## Testing and demo

Backend JUnit tests per feature (rules, refusals, the completion → sewing progress link, the guard on manual output,
pay arithmetic, balancer cases), desktop compile + existing tests. The demo seed creates operators on LINE-1, bundles
for one cut batch, a day of scans (one bundle completed) so every screen has data in **Explore the demo**.

## Implementation notes (decisions made while building)

* `bundle_completions` (V022) links a finished bundle to the sewing record and progress entry it posted, so output is
  posted exactly once; a trigger then forbids deleting scans of a finished bundle (undo works only on open bundles).
* A batch that already has hand-entered sewing output cannot be bundled (its bundles could exceed the pending pieces).
* A scan takes the operator's line; rejects per bundle never exceed its quantity; at most 1000 bundles per batch and
  a one-year pay period.
* While a bundle of a style is half scanned, the style's routing cannot change (`RoutingService.saveRouting`),
  because scans refer to routing positions.
* The TV screen reloads on its own background thread (not `app.run`, which locks the main window and drops results
  when the user navigates away); the pace before the first output of the day is shown blank, not red.
