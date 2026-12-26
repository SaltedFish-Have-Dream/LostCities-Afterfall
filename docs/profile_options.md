# Profile options

## AfterFall streets

`lostcity.streetGenerationMode` accepts `LEGACY`, `HIERARCHICAL_GRID_V1` (default), [`ADAPTIVE_GRID_V3`](afterfall_roads_v3.md), `ADAPTIVE_GRID_V3_2`, [`ADAPTIVE_GRID_V4`](afterfall_roads_v4.md), [`ADAPTIVE_GRID_V4_1`](afterfall_roads_v4.md), [`ADAPTIVE_GRID_V4_2`](afterfall_roads_v4.md), [`ADAPTIVE_GRID_V4_2_1`](afterfall_roads_v4.md), [`ADAPTIVE_GRID_V4_3`](afterfall_roads_v4.md), [`ADAPTIVE_GRID_V4_4`](afterfall_roads_v4.md), [`ADAPTIVE_GRID_V4_4_1`](afterfall_roads_v4.md), [`ADAPTIVE_GRID_V4_4_2`](afterfall_roads_v4.md), or [`ADAPTIVE_GRID_V4_5`](afterfall_roads_v4.md). V4 keeps the V3 settings and uses the original spacing as a reference grid. Shared junctions can shift by 2–3 chunks with a 30% selection chance. Short links share a choice. Primary bridges and special area crossings require straight primary continuity. V3.2 uses the same settings and only trims secondary segments between junctions. It protects branch connections and keeps V3 primary axes. The 25% T-junction, 30% corner and 15% internal merge attempts are fixed in this test version. The saved dimension mode takes precedence. In V3, `adaptivePrimarySpacing` (8–128 chunks, default 12) sets both axes. Every second line is forced. `adaptivePrimaryChance` (0–1, default 0.25) controls additional candidates with consecutive optional hits suppressed. `adaptiveBranchChance` (0–1, default 0.55) controls one branch attempt per eligible cell. `adaptiveBranchMaxLength` (1–32 chunks, default 6) caps the entire path. A lower cap than `tertiaryRoadMinLength` disables branches. V3 reuses the existing secondary count bounds, clearance settings and minimum branch length. V1 keeps its original parameters. Use a fresh world for layout comparisons.

V4.1 keeps V4.0 primary roads and scores secondary segments and branches for lot frontage and staggered junctions. It uses the world style's `multisettings.areasize` (default 10 chunks) to locate plot boundaries. Changing this size can shift local roads in new chunks. No new numeric profile fields are required. The existing `secondaryRoadMinCountX/Z` and `secondaryRoadMaxCountX/Z` (0–128, defaults 0 and 2) budget cuts per axis along a cross-section before trimming, subject to space. Distinct segment coordinates across the block can exceed that budget. `minimumRoadSeparation` and `minimumRoadEdgeDistance` (2–32 chunks, defaults 4 and 3) apply between parallel cuts and at primary boundaries respectively. Branch chance applies once per final lot. The conflict policy for actual buildings is unchanged.

V4.2 adds `lostcity.adaptiveThroughMaxLength` (integer, 1–32 chunks, default 10) for straight through branches between higher-level roads. It does not change older modes. The existing `adaptiveBranchMaxLength` still governs bends and initial dead ends. Setting it below `tertiaryRoadMinLength` disables branch attempts. A through limit below that minimum prevents straight crossings. The limits apply inside the planning rectangle, before extension to displaced primary roads. V4.2 rejects bends enclosing less than two lots along either side and prefers connections over dead ends.

V4.2 also repairs interior links after city clipping in ordinary districts. It keeps the old clipping rules for space/sphere profiles, blocks with an outer bounding side above 32 chunks including roads, and blocks above 160 raw interior road chunks. See [V4.2 limits and validation](afterfall_roads_v4.md). Use a new world to compare with V4.1.

V4.2.1 uses the V4.2 settings and limits. After repairs it removes a redundant secondary segment around a single row of 1–8 lots when the other side connects all junctions. Primary roads and secondary segments with branch entrances are protected. The limit is fixed. Select the new mode in a fresh world. Saved V4.2 dimensions keep V4.2.

V4.3 adds `lostcity.plannedSecondaryBridgeMaxLength` (integer, 0–6 water chunks, default 5). Zero disables secondary bridges and retains V4.2.1 interior planning. The saved mode takes precedence over the requested mode. Use a fresh world when changing the length to avoid seams. Primary bridge settings and the legacy `bridgeChance` remain independent.

V4.3 allows one straight secondary bridge per eligible primary block. It requires level-zero city roads and approaches on both banks, a continuous gap below water level, no level-zero highway in the crossing or approaches, and a route to a primary road on at least one bank. The planner reserves space for parallel primary bridges and rejects local cycles of 22 steps or fewer. `OVERRIDE_MINOR` protects the selected bridgeheads and one approach chunk per side. `OVERRIDE_ALL` can still suppress a crossing. Tertiary roads never receive bridges.

V4.4 adds `lostcity.adaptiveMinBlockWidth` (integer, 3–6 chunks, default 4). Both inside dimensions of a closed block must meet this limit. Roads are excluded. At the default, 4×4 is valid and 3×12 is too narrow. For irregular loops the planner checks the overall X and Z spans, which do not guarantee a square building site. Open dead ends are exempt. The minimum takes precedence over requested road counts. A dense primary grid may use smaller offsets or straight sections to keep enough space. The default primary spacing of 12 and minimum width of 4 preserve V4.3 primary geometry.

V4.4 retains V4.3 secondary bridge settings. Setting `plannedSecondaryBridgeMaxLength` to zero in V4.4 disables secondary bridges while keeping the minimum block width. Older saved modes ignore the new width setting. Use a fresh world when changing it.

V4.4.1 keeps the V4.4 defaults. It skips detours for isolated pairs of secondary road chunks after bridge selection and trims short straight dead ends parallel to a nearby primary or secondary road on the same cross street. `adaptiveMinBlockWidth` sets the minimum separation in lots and twice its value caps the length of the dead end considered. Intercity highways do not participate. Select the new mode in a fresh world.

V4.4.2 applies a mode-specific floor to `adaptiveMinBlockWidth`. Configured values 3–5 give a 5×5 minimum including the default setting of 4. A value of 6 gives 6×6. Existing dimensions keep their saved mode. V4.4.2 retains isolated-pair cleanup and bridge checks and allows parallel dead ends.

V4.5 combines branch placement and junction scoring in `ADAPTIVE_GRID_V4_5`. The mod default remains `HIERARCHICAL_GRID_V1`. Choose the mode in a new dimension. V4.5 uses the V4.4.2 width floor of 5 and plans branches after secondary roads and bridges in ordinary blocks. One `adaptiveBranchChance` roll (0–1, default 0.55) admits a final cell for consideration. Even 1 allows the planner to leave land open. All lengths below count new road chunks including extensions to the actual primary road. Endpoints on existing streets are excluded.

* `lostcity.adaptiveBendMaxLength` is an integer from 1 to 32, default 14. It caps both arms of a single L-shaped branch together, counting its corner once. With width 5 a bend needs at least 11 chunks, with width 6 at least 13. Lower caps exclude bends.
* `adaptiveThroughMaxLength` (1–32, default 10) caps straight crossings. `adaptiveBranchMaxLength` (1–32, default 6) caps short dead ends, which can only be 3 or 4 chunks long. `tertiaryRoadMinLength` (1–16, default 2) applies to all three shapes. A branch cap below that minimum disables all attempts.
* Space and sphere profiles and blocks outside the V4.2 work limits retain the geometric branch rules. The separate bend limit does not apply there. See [V4.5 planning and comparison](afterfall_roads_v4.md).

## AfterFall districts

The district data pack can optionally set [`suburbRedistribution`](afterfall_custom_zones_v2.md#c2) at the top level of its district profile. This number ranges from 0 to 1 and defaults to 0. AfterFall uses 0.85 in both the release and test packs. It redistributes the residential and suburban bands within the existing city footprint.

`cities.districtProfile` defaults to an empty string. A nonempty value must be a resource ID such as `afterfall:metro` pointing to a [district profile](afterfall_districts.md). Only the configured dimension uses this override. It requires radius-based city generation outside sphere and space modes. Missing references fall back to the original style selection. Reopen the world to reload registries.

The referenced district data pack may specify `relocateCenters`, `reduceFragments` and `suburbanFragments` at the top level. Each accepts `true` or `false` and defaults to true for `afterfall:metro` in `afterfall:city` and false elsewhere. These [V5 options](afterfall_city_planning_v5.md) are independent of the LC profile JSON fields. Relocation preserves the initial chance and radius draw and permits an eight-chunk local shift on supported terrain. Fragment reduction preserves substantial inner districts and converts small unprotected groups to residential use. When reduction is enabled, `suburbanFragments` gives a group suburban single lots if it shares no edge with buildable residential land. This requires a registered `styles.default.suburb` and otherwise falls back to residential use.

In the referenced district profile, omit `specialZones` for V1 industrial sectors. Set it to an empty array for four ordinary districts or list resources from `data/<namespace>/lostcities/specialzones/` for [V2.1 standalone zones](afterfall_custom_zones_v2.md). Ordinary cities always take priority. Zone spacing uses chunks and radius uses blocks.

Omit `specialZoneSettings` to retain V2 independent grids with per-zone `spacing` and `chance`. For a shared grid, set `"specialZoneSettings": {"spacing": 40, "chance": 1.0}` alongside `specialZones` in the district profile. Both fields are required in this object. Spacing ranges from 1 to 65536 chunks and chance ranges from 0 to 1 per cell. Replace each zone's independent settings with a positive integer `weight` (1–2147483647). Disabled zones are excluded. A zone's maximum radius must be at most eight times the spacing in blocks. The generator draws one type per accepted cell and tries up to 16 positions without changing type. Weights affect selection before terrain filtering. Reordering IDs is safe. Changing mode, weights, or types may change the layout. Unbuilt lots retain terrain. Ordinary districts can expose string tags through `districtTraits`. These fields are data pack settings, separate from the LC profile.

## Cavern spawn

`cavern` and `cavernspheres` landscapes place new players and players who respawn at world spawn at the saved underground position. A safe position has solid ground other than bedrock or magma and two air blocks for the player. Saved player positions and valid bed and respawn anchor positions still apply.

`spawnCheckAttempts` defaults to 20,000 chunks and accepts values from 1 to 1,000,000. The initial search honors profile rules such as `spawnSphere` and forced building spawns. If that search runs out of attempts, cavern landscapes search nearby columns for safe ground without those restrictions. A world spawn that becomes unsafe also uses this nearby search.

If no natural location works, Lost Cities builds a small cobblestone shelter underground. The shelter search skips bedrock and blocks with stored data. The chosen position becomes world spawn for later players. If the surrounding terrain or world border prevents placing a shelter, Lost Cities reports a spawn error.

## Sphere spawn

For `spheres` and `space` landscapes, `spawnSphere: "<in>"` requires dry, solid ground and two blocks of air inside the glass shell. New players and players who respawn at world spawn use that exact position. Saved player positions and valid beds or respawn anchors still apply.

## Minimum city height

`cities.cityMinHeight` sets the lowest terrain height that can qualify for city generation. It accepts values from -1024 to 2048 and defaults to 50. The built-in `cavern` profile uses 40, which matches its fallback ground level when the height check encounters the cave roof.

## Flooded cities

When the sea is above `groundLevel`, lowering terrain inside a city or along its edge fills the cleared space with `liquidBlock` up to the water surface unless `avoidWater` is enabled. Clearing terrain above roofs and generating ruins also preserve the waterline. The `atlantis` profile sets `seaLevel` to 89, so water reaches Y=89. The default `seaLevel` of -1 uses the world generator's water surface.

In newly generated flooded cities, clearing space for an elevated building starts at its lowest floor. The foundation between the waterline and that floor stays in place. In normal terrain the exterior border extends at least to the waterline even along a steep shore. Existing chunks keep their saved blocks.
