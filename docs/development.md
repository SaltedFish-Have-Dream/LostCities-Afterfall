# Development notes

## World lifetime and memory measurements

Since `afterfall.30`, `DefaultDimensionInfo` retains the server level for the
current world. Read the generation region inside `GenerationContext.open` or
the `LostCityFeature.runWithDimensionInfo` callback. The callback restores
the previous binding on return and on exceptions. Keep regions, drivers,
trackers and their chunks out of long-lived tasks and caches.

`ServerStoppingEvent` cancels pending map work. Chunk saves can still run
at this point. `ServerStoppedEvent` releases the dimension services and
shared generation state through the feature's lifecycle write lock, then
drops the deferred work and editor indexes. The same boundary runs before
server startup, preserving the new profile selection. Ordinary refreshes
leave live chunk data and deferred work in place.

Operators can run `/lostcities stats cache` twice in the same dimension to
compare cache sizes and JVM heap usage. Shared rows include other dimensions.
Since `afterfall.31`, the row `当前·铁路（上限 32768）` appears only when
[`RailwayCache.create`](../src/main/java/mcjty/lostcities/worldgen/lost/RailwayCache.java)
accepts the dimension's terrain, grid, station settings, road mode, highway
mode and avoidance policy. Each eligible dimension owns its cache and clears
it on shutdown. Keep recursive station lookups outside cache locks.
`共享·铁路回退及禁轨` counts fallback results and explicit railway exclusions.
Profiles with `BLOCK_RAILWAY` retain the shared table for all railway queries.
See the [performance notes](afterfall_performance_plan.md) for scope, sampling
and the same-seed comparison.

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
in generation, preview and export. Revert uses captured block states and
entity data. The native-only rotation mode and template reconstruction for
older snapshots were removed in `afterfall.25`.

## Multi-building rotation

Keep the template and source style together through the stable descending
width-plus-depth sort. Empty selections consume their original draw without
a retry. This applies to all profiles. The predefined occupancy index expands
each template's real dimensions and supplies both city qualification and
building checks. All predefined street checks use the same index.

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

Use `StreetGenerationMode.names()` for profile choices. The three supported
paths are original LC streets (`LEGACY`), the default regular grid
(`HIERARCHICAL_GRID_V1`) and the AfterFall grid (`ADAPTIVE_GRID_V4_5`).
The saved mode is selected per dimension. Preview uses the profile when no
save is available. Keep the highway mode independent. A retired profile value
is an error. See [profile options](profile_options.md) for saved-mode handling.

`StreetPlannerSettings.fromProfile` captures the V4.5 adaptive flag and the
world style's multi-building grid size. It applies the five-chunk floor to
the interior width and raises both minimum centerline distances accordingly.
The two road axes, junctions and branch rolls depend on their existing seed
salts. Leave V1 candidate ordering intact. For V4.5, `StreetSubdivision`
splits rectangles recursively except for selected single-junction corners.
The debug axes project partial segments. Use `getRoadType` for raw membership.
The planner must remain independent of `MultiChunk` and `BuildingInfo`,
which already call it during site selection.

In ordinary V4.5 blocks the raw layout contains primary and secondary roads
and `BlockLayout.branchCells` holds the admitted rectangles. Space, spheres
and blocks above the side or road budget choose geometric branches directly.
`StreetAccess` is allocated only for ordinary V4.5 planning. Its 1,024 slots
belong to the dimension planner. A lookup uses the actual primary block,
including displaced edges. Collisions can cause a recomputation. A complete
immutable snapshot is published atomically.

Keep the same raw city predicate throughout a planner's life. It may check
special areas and predefined occupancy. Never cache transient structure
checks or call final building selection from this callback. Only shortlisted
crossings use `RoadLand.bridgeSite` to check terrain, occupancy, road and
highway levels. A bridge is one virtual edge between banks. Water remains
outside the land graph. After flooding from the primary roads, discard
disconnected two-cell secondary fragments before attempting repairs.
Check the bypass before and after repairs. A failed crossing rolls back and
retries land repair once with the remaining sample budget. Keep the original
heightmap intact during terrain correction. Recheck both banks in
`HierarchicalBridgePlanner` after publication. Use `/lostcities debug` on
the water to inspect a span.

Keep `pastCorner` consistent between raw and clipped layouts. Each new repair
can split a face. `StreetAccess.Work.fitsFace` walks both sides in right-hand
order until both spans suffice or the starting edge is reversed on an open
link. The check uses no terrain calls. Do not reintroduce single-row loop
cuts or parallel-end trimming from retired modes.

Once `StreetAccess.Work.build` resolves any bridge rollback, run
`TertiaryRoadPlanner` once for both corner and recursive layouts before
publishing the plan. Use only raw geometry across a primary boundary.
Never query a neighboring access plan or a final building from the branch
planner. Share the bounded land budget with repairs and use
`RoadLand.branchLevel` only for shortlisted routes. Map export and generation
use `BuildingInfo.resolveRoad`. Consult `connectedInterior` even at raw
`NONE` sites for preview, frontage and `BLOCK_ALL` multi-building checks.
See [V4.5 planning and comparisons](afterfall_roads_v4.md).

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
