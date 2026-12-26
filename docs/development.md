# Development notes

## Single-building placement

[AfterFall V1 placement](afterfall_building_placement.md) reads building rules after city-style inheritance.
Only eligible, naturally selected single buildings in planned street modes use the filtered pool.
The four-neighbor lookup reads the street preview, multi-building footprint and lower planning stages.
Keep final neighbor characteristics and building information out of this lookup to avoid cyclic dependencies.
The chunk plan holds the decision. All floors share it, and the block-state rotation cache lives for one building chunk.

Since V1.1, `BuildingRotation` supplies the common transform for single-building generation and edit mode.
Use the native result if it changed. Keep fallback rotation limited to standard spatial properties.
Treat palette NBT as shared. Copy it before setting the block entity type and world position.
Rotation applies to placement coordinates and block states. Leave custom NBT fields unchanged
in generation, preview and export. Preserve the original edit snapshot mode when reading older chunks.

## Multi-building rotation

In [V1.2.0](afterfall_building_placement.md), a multi-building can opt into `allowRotation`.
`MultiChunk` draws a starting turn from a separate seeded sequence. Rectangles alternate footprints
within the existing attempt budget. Keep the shared `MultiBuilding.Layout` from the successful attempt
on every occupied cell. Predefined cities use the raw template. Scattered plans supply their existing turn.

`MultiPos` and the public dimensions remain relative to the physical northwest corner. Use those bounds
for roads, terrain, structure avoidance and exterior walls. The layout maps each world offset back to
`buildings[x][z]`. Apply its forward turn to the 16×16 part and its block states.
Only the rotated location of template (0,0) supplies the shared floor counts, ground height and palette.
Other sections can read that root directly. The root must never request a child's final building info.
Reseed a local random source per floor and part list so missing overlays cannot shift later choices.
Matched variant lists require corresponding order and length after condition filtering.

## Multi-building frontage

V1.2.1 reads the optional multi-building `placement` rule from the combination asset.
The nested `entrance` is a zero-based template coordinate on the selected front edge.
Project it with `Layout.worldX/worldZ` before looking one chunk outward. The floor root remains template (0,0).

`MultiChunk` reserves the original successful footprints before processing required and preferred lots.
Release only the current reservation. A changed footprint must pass the original placement checks.
Use the remaining attempt budget, capped at six for preferred lots, with an independent relocation sequence.
An unmatched preferred lot returns to its reservation. A required lot can be lost.

`MultiFrontage` caches protected street surfaces for one planning pass, including a one-chunk border.
It uses the same ground calculation as generation. Keep its road queries below the multi-building planning
stage. Calling the single-building lookup here can recursively start a neighboring grid.
Only the chosen placement stores a road grade. Shared template layouts remain immutable.

## Parallel world generation

Each `HierarchicalStreetPlanner` caches up to 4,096 immutable layouts. Chunks
in the same primary road candidate cell share a layout. The planner checks both
cell coordinates on every lookup, so a collision or concurrent replacement can
only cause a recalculation. The seed, dimension and settings belong to the
planner. The cache expires with it and never enters the world save.

In V4.1, the settings also capture the world style's multi-building grid size.
`StreetSubdivision` builds an immutable tree inside the primary routes. Each
internal node splits its own rectangle and each leaf holds at most one branch.
The temporary junction markers are discarded after planning. Debug axis lists
are projections of partial segments. Query `getRoadType` for actual membership.
Keep the planner independent of `MultiChunk` and `BuildingInfo`, which already
call it during site selection. See [V4.1 planning notes](afterfall_roads_v4.md).

V4.2 keeps the raw field for bridges, special areas and debug output.
`StreetAccess` resolves the clipped interior separately using the owning primary
block, including its displaced edges. Its 1,024 slots belong to the dimension's
planner. A complete snapshot is published atomically and may be recomputed on
collision. Use the same stable city predicate throughout that planner's life.
The callback may query raw city membership, special areas and predefined
occupancy only. Never cache a transient structure verdict or call final building
selection from it. Map export and generation go through `BuildingInfo.resolveRoad`.
`BLOCK_ALL` also consults repaired roads before accepting a multi-building.

V4.2.1 runs the narrow-loop pass after branch cleanup and before publishing the
snapshot. The pass reuses the traversal queue for the perimeter. It only cuts a
secondary arc between distinct protected vertices when the remainder connects
all exits. Keep it inside the mode gate to preserve V4.2 world generation.

V4.3 uses the same snapshot for the optional secondary span and its roads.
Only the shortlisted crossings use `RoadLand.bridgeSite` to check raw city
membership, occupied sites, terrain, city levels and highway levels. The two
banks share a virtual edge before land repairs. Water chunks stay outside
the land graph. A bounded search checks the bypass before and after repairs,
including tertiary streets and the primary frame. A failed final check reruns
land repair once with the remaining sample budget. When enabled, terrain
correction still shapes the shore but leaves the cached original height intact
for all later queries, including nearby terrain consumers. Check both banks
again in `HierarchicalBridgePlanner` only after the snapshot is published.
The normal LC bridge part, orientation and supports are reused. Inspect the
span with `/lostcities debug` on a water chunk in the new dimension.

V4.4 converts the minimum interior width to a centerline distance in
`StreetPlannerSettings`. Apply it before selecting cuts and through streets.
Keep `pastCorner` consistent in raw queries and clipped layouts. Clipping can
only remove edges. Each new unbranched repair may split a face, so check the
two sides before accepting it. `StreetAccess.Work.fitsFace` walks directed
edges in right-hand order and stops as soon as both spans suffice. A reversed
starting edge indicates an open link. The bridge acts as a single edge between
banks. This check makes no terrain calls and must not overwrite the queue
used by branch cleanup. Retain the single-row trimming pass for older modes.

V4.4.1 processes open ends separately from closed faces. After the bridge
flood, `dropTinyIslands` clears two-cell components without a primary or
secondary exit before repairs. After stub pruning, `trimParallelEnds` follows
only unbranched, straight secondary tails. Preserve junctions, branch entrances,
bridges and approaches. Check nearby land roads using the existing sample
budget. Keep highway planning independent of this pass.

V4.4.2 keeps `dropTinyIslands` and skips `trimParallelEnds`. Only V4.4.1
uses the parallel tail scan. Apply the five-chunk floor when building the
settings for the saved dimension mode. Keep the shared profile default at
four so older dimensions retain their layout. Bridge checks, connectivity
repairs, sampling budgets and cache keys are unchanged.

V4.5 records eligible rectangles in `BlockLayout.branchCells`. The raw field
contains only higher-level roads in ordinary planning blocks. Keep the
corner layout and recursive cuts on the same post-repair path. Run
`TertiaryRoadPlanner` once after `StreetAccess.Work.build` has resolved any
bridge rollback and before publishing the immutable plan. Use only raw
geometry across a primary boundary. Never request a neighboring access plan,
final building or multi-building from the branch planner. The bounded land
budget is shared with repairs. Check levels and surface transport through
`RoadLand.branchLevel` only for shortlisted routes. Keep using
`connectedInterior` even at raw NONE sites for preview, frontage and
`BLOCK_ALL`. See [V4.5 planning notes](afterfall_roads_v4.md) for the
geometric fallback and same-seed results.

`GlobalTodo` keeps a separate queue for each chunk, scoped to the level
instance. With `forceSaplingGrowth` enabled, the server checks the sapling's
chunk and its eight neighbors with `getChunkNow` before polling the queue.
This covers flower searches and tree placement across chunk borders. Waiting
chunks keep their work without using the `todoQueueSize` callback budget.
Each tick checks up to the larger of 64 chunks and `todoQueueSize`, resuming
where the last tick stopped.

A full chunk ticket keeps work pending for as long as generation takes.
If the sapling's own chunk goes without a full ticket for 200 ticks, the
queue expires and the sapling can grow naturally. Adding work and removing
queues are atomic per chunk. Growth runs outside the map operations.
