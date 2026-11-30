# Phase 8: Shop floor — cutting lays, sewing lines, stock counts and plan-vs-actual costing

Date: 2026-11-30 · Branch: `feature/dashboard-and-sql-refactor`

## Intent

Orders, planning, quality, shipping and purchasing already have one-step screens. Cutting, Sewing, Inventory &
Warehouses and Costing are still the original form-per-record screens, and cutting is part of the graduation demo.
The user asked to do all of them, and to prepare the demo (docs, demo scenario, push and pull request). The
multi-PC PostgreSQL move is out of scope. The user leaves the design calls to the builder; the goal is still
"easy and pleasant even with many records": grids, Excel paste, one-click actions, live totals.

## Goals

1. **Cutting lays (pastal).** One lay cuts several sizes of one product and colour at once. The user enters the size
   ratio per ply, the number of plies and the marker length; pieces per size, fabric needed, fabric in stock and the
   gap to the recipe update live. "Suggest ratio" finds ratio and plies that cut the most open pieces with at most
   8 garments in a marker. Creating the lay starts planned work orders, creates one cutting batch per size and
   reserves fabric (main fabric from the marker, other materials from the recipe). Completing the lay posts every
   batch in one transaction; the user can enter fabric returned to stock (roll ends). A cutting ticket PDF lists
   sizes, plies, rolls and bundles.
2. **Sewing lines and daily output.** Lines (bant) with operators and working minutes. One screen shows all open
   sewing work. "Receive all cut pieces" moves every completed cutting batch to a chosen line in one click. A daily
   output grid records completed and rejected pieces for many batches at once (keyboard, paste). Line efficiency =
   output × standard minutes ÷ (operators × minutes) per day, with a target per day.
3. **Inventory.** All-warehouse stock per material with value, reserved, available, minimum level and status
   (OK / low / out). Lots and rolls per material with age, and movement history with readable sources. Minimum levels
   edited for all materials in one grid. **Stock count (sayım):** start a count for a warehouse (snapshot of its lots),
   enter counted quantities in a grid (paste from Excel, "counted = expected" fill), post: differences become stock
   adjustments in one transaction.
4. **Costing plan vs actual.** One table for every work order: standard cost (recipe × current material cost +
   labour from standard minutes) or the recorded estimate, actual so far (fabric consumed by cutting, labour for sewn
   pieces, recorded operation and subcontract costs), variance against the plan for the same progress, cost per
   piece and margin against the order price. Totals per order. "Record planned costs" and "Post actual costs" record
   the immutable cost records for every work order that is ready, in one click.
5. **Demo preparation.** Demo workspace seeds a lay, lines and outputs, a stock count and minimum levels; README,
   architecture and desktop guide updated; a Turkish demo script; branch pushed and a pull request to `main`.

## Non-goals

Multi-PC / PostgreSQL. Marker making (CAD nesting), per-operator piece-rate payroll, hourly output, bundle tracking
through sewing, counting rolls that are not in the system, planning capacity from several lines (planning keeps the
single capacity setting), Material Requirements screen redesign.

## Anti-goals

- Breaking existing flows, data or tests: single cutting batches, sewing receive/progress and manual costing keep
  working; existing migrations are not edited.
- Changing cutting's rule that useful consumption equals the recipe exactly. A marker that uses less fabric than the
  recipe is shown as a warning; the recipe quantity is still booked.
- Floating point: lengths in millimetres (= thousandths of a metre), quantities in thousandths, money in minor units,
  rates in basis points.

## Approaches considered

- **Lay as a new kind of cutting record** — rejected: cutting batches belong to one work order (one size) and every
  downstream module (sewing, costing, purchasing needs) reads them. Chosen: a lay groups ordinary cutting batches,
  one per size, and stores the marker data; all existing rules apply to each batch.
- **Stock count adjustments as a new movement kind** — rejected: the movement kind CHECK cannot change without
  rebuilding `stock_movements`. Chosen: RECEIPT / CONSUMPTION movements with `COUNT:` operation keys, labelled
  "Count adjustment" in the history; the count document keeps the reason.
- **Labour as a new cost table** — rejected. Chosen: sewing labour is posted once as an operation cost with key
  `LABOUR:<work order>`, so order totals and existing screens include it.
- **Line on the sewing record (ALTER TABLE)** — rejected to follow the project's side-table pattern:
  `sewing_assignments` and `sewing_output_days`.

## Design

Schema (each a new migration):
- `V016__cutting_lays.sql`: `cutting_lays(lay_number, order, product, colour, fabric material, marker_length_mm,
  plies, end_allowance_mm)`, `cutting_lay_sizes(lay, cutting_record UNIQUE, ratio)`.
- `V017__sewing_lines.sql`: `sewing_lines(code, name, operators, minutes_per_day, active)` seeded with LINE-1 from the
  planning capacity; `sewing_assignments(sewing_record PK, line)`; `sewing_output_days(progress PK, line, work_date)`.
- `V018__stock_counts.sql`: `material_stock_levels(material PK, min_qty)`, `stock_counts(count_number, warehouse,
  status DRAFT/POSTED/CANCELLED, …)`, `stock_count_lines(count, lot, expected_qty, counted_qty NULL)`.
- New document numbers: LAY, CNT.

Services: `CuttingService` gains lays (worklist, preview math in `LayMath`, create, allocate missing, complete with
returns, cancel, list/detail, overview); completion and cancel logic is shared with single batches.
`SewingService` gains lines, board, receive-all, bulk daily output and line efficiency. `StockService` gains the
overview, lots per material, movement history per material, minimum levels and counts. `CostingService` gains the
overview, record planned and post actual. Permissions reused: `MANAGE_PRODUCTION`, `MANAGE_INVENTORY`,
`MANAGE_COSTING`, `READ_OPERATIONS`.

## Left to the builder

Screen layout, wording, KPI choice, PDF design, and the default allowances (3 % for non-main fabrics, 2 cm end
allowance per ply).

## Testing

JUnit characterization tests per feature through the public services (lays: math, start, allocation targets, returns,
rollback, validation; sewing: lines, receive-all, bulk output, efficiency; inventory: overview, levels, count posting
and conflicts; costing: standard vs actual, variance, bulk recording). Desktop checked by running the app on a demo
workspace and reviewing screenshots of each screen and dialog.
