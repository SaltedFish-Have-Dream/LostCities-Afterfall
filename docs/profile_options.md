# Profile options

## AfterFall streets

`lostcity.streetGenerationMode` accepts `LEGACY`, `HIERARCHICAL_GRID_V1` (default), [`ADAPTIVE_GRID_V3`](afterfall_roads_v3.md), `ADAPTIVE_GRID_V3_2`, [`ADAPTIVE_GRID_V4`](afterfall_roads_v4.md), or [`ADAPTIVE_GRID_V4_1`](afterfall_roads_v4.md). V4 keeps the V3 settings and uses the original spacing as a reference grid. Shared junctions can shift by 2–3 chunks with a 30% selection chance. Short links share a choice. Bridges and special areas require straight primary continuity. V3.2 uses the same settings and only trims secondary segments between junctions. It protects branch connections and keeps V3 primary axes. The 25% T-junction, 30% corner and 15% internal merge attempts are fixed in this test version. The saved dimension mode takes precedence. In V3, `adaptivePrimarySpacing` (8–128 chunks, default 12) sets both axes. Every second line is forced. `adaptivePrimaryChance` (0–1, default 0.25) controls additional candidates with consecutive optional hits suppressed. `adaptiveBranchChance` (0–1, default 0.55) controls one branch attempt per eligible cell. `adaptiveBranchMaxLength` (1–32 chunks, default 6) caps the entire path. A lower cap than `tertiaryRoadMinLength` disables branches. V3 reuses the existing secondary count bounds, clearance settings and minimum branch length. V1 keeps its original parameters. Use a fresh world for layout comparisons.

V4.1 keeps V4.0 primary roads and scores secondary segments and branches for lot frontage and staggered junctions. It uses the world style's `multisettings.areasize` (default 10 chunks) to locate plot boundaries. Changing this size can shift local roads in new chunks. No new numeric profile fields are required. The existing `secondaryRoadMinCountX/Z` and `secondaryRoadMaxCountX/Z` (0–128, defaults 0 and 2) budget cuts per axis along a cross-section before trimming, subject to space. Distinct segment coordinates across the block can exceed that budget. `minimumRoadSeparation` and `minimumRoadEdgeDistance` (2–32 chunks, defaults 4 and 3) apply between parallel cuts and at primary boundaries respectively. Branch chance applies once per final lot. The conflict policy for actual buildings is unchanged.

## AfterFall districts

`cities.districtProfile` defaults to an empty string. A nonempty value must be a resource ID such as `afterfall:metro` pointing to a [district profile](afterfall_districts.md). Only the configured dimension uses this override. It requires radius-based city generation outside sphere and space modes. Missing references fall back to the original style selection. Reopen the world to reload registries.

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
