# Development notes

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
