# Profile options

## AfterFall streets

The `lostcity.streetGenerationMode` choices since `afterfall.24` are `LEGACY` (original Lost Cities streets), `HIERARCHICAL_GRID_V1` (default grid) and [`ADAPTIVE_GRID_V4_5`](afterfall_roads_v4.md) (AfterFall's `af_city`). A supported mode saved for a dimension takes precedence over the profile. Use a fresh world for comparisons. Profiles naming a retired V3–V4.4.2 mode fail validation. Update the source profile before deployment. There is no save migration. An unknown stored mode logs an error and falls back to `LEGACY`, which can cause seams at old chunk boundaries.

All keys below belong to `lostcity`. Counts and lengths are integers in chunks unless marked as probabilities. The two grid modes share these settings.

| Key | Default | Range | Effect |
| --- | --- | --- | --- |
| `secondaryRoadMinCountX`, `secondaryRoadMinCountZ` | 0 | 0–128 | Requested lower bounds per axis, subject to space |
| `secondaryRoadMaxCountX`, `secondaryRoadMaxCountZ` | 2 | 0–128 | Upper bounds, each at least its corresponding minimum |
| `minimumRoadSeparation`, `minimumRoadEdgeDistance` | 4, 3 | 2–32 | Centerline distances between parallel secondary roads and to the bounding primary road, respectively |
| `tertiaryRoadMinLength` | 2 | 1–16 | Minimum length for a branch |
| `plannedPrimaryBridgeChance`, `plannedPrimaryBridgeMaxLength` | 1, 12 | 0–1 probability, 1–64 | Chance per eligible primary crossing and maximum water gap |
| `multiBuildingStreetConflict` | `OVERRIDE_MINOR` | `BLOCK_ALL`, `OVERRIDE_MINOR`, `OVERRIDE_ALL` | Street protection for random multi-buildings. AfterFall uses `BLOCK_ALL` |

**V1** uses `primaryRoadSpacingX` and `primaryRoadSpacingZ` (8–128, default 8 each), `primaryRoadOptionalChance` (0–1, default 0.45), `primaryRoadForceEvery` (1–16, default 4), `tertiaryRoadChance` (0–1, default 0.40) and `tertiaryRoadMaxLength` (1–32, default 5). The profile checks that `tertiaryRoadMaxLength` is at least `tertiaryRoadMinLength` in all modes.

**V4.5** uses the world style's `multisettings.areasize` (default 10) for lot boundaries. It selects branches after secondary roads and bridges in ordinary districts. Each eligible cell gets one chance. Even a probability of 1 can leave unsuitable land open.

| Key | Default | Range | Effect |
| --- | --- | --- | --- |
| `adaptivePrimarySpacing` | 12 | 8–128 | Candidate spacing on both axes. Every second line is forced |
| `adaptivePrimaryChance` | 0.25 | 0–1 probability | Chance for optional lines before suppressing consecutive hits |
| `adaptiveMinBlockWidth` | 4 | 3–6 | Values 3–5 give a minimum interior of 5×5, 6 gives 6×6. Both road distance settings are raised to at least the effective width plus one |
| `plannedSecondaryBridgeMaxLength` | 5 | 0–6 | Maximum water gap. Zero disables secondary bridges while keeping land repairs |
| `adaptiveBranchChance` | 0.55 | 0–1 probability | Chance to consider a branch in a final cell |
| `adaptiveBranchMaxLength` | 6 | 1–32 | Caps short dead ends (3 or 4 chunks). A value below `tertiaryRoadMinLength` disables all branch attempts |
| `adaptiveThroughMaxLength` | 10 | 1–32 | Caps straight through branches |
| `adaptiveBendMaxLength` | 14 | 1–32 | Caps both arms of an L-shaped branch together, counting the corner once. Width 5 needs at least 11 chunks and width 6 needs at least 13 |

Closed blocks must meet the interior width on both axes, excluding roads. For irregular loops, the two spans do not guarantee a square building site. Open ends are exempt. Branch lengths count new road chunks including extensions to the primary road and exclude existing endpoints. Space and sphere profiles, blocks with an outer side above 32 chunks including roads, and blocks above 160 raw interior road chunks use geometric branches without the separate bend limit.

A primary block can have one straight secondary bridge. Both banks need level-zero roads and approaches, a continuous submerged gap, no level-zero highway in the crossing or approaches, and primary access on at least one bank. The planner reserves space for parallel primary bridges and rejects local cycles of 22 steps or fewer. `OVERRIDE_MINOR` protects the selected bridgeheads and one approach chunk per side. `OVERRIDE_ALL` can suppress a crossing. Tertiary roads never receive bridges.

## Retired profile fields

As of `afterfall.25`, profiles no longer expose or export `client.horizon`, `client.fogRed`, `client.fogGreen`, `client.fogBlue`, `client.fogDensity`, `cityspheres.sphereSurfaceVariation`, `cityspheres.outsideSurfaceVariation` or `cityspheres.outsideGroundLevel`. Existing JSON files can contain these unused keys. They have no effect. Configure the outside profile's ground level through its own `lostcity.groundLevel`.

As of `afterfall.26`, generation-time weathering is disabled for **all profiles**. There is no profile switch to enable it. The following 21 options have no default, range or effect now. Existing JSON can contain them. The editor and new profile exports omit them.

| Retired group | Removed keys |
| --- | --- |
| `lostcity` | `vineChance`, `randomLeafBlockChance`, `randomLeafBlockThickness`, `rubbleLayer`, `rubbleDirtScale`, `rubbleLeaveScale`, `ruinChance`, `ruinMinlevelPercent`, `ruinMaxlevelPercent` |
| Entire `explosions` category | `debrisToNearbyChunkFactor`, `explosionsInCitiesOnly`, `explosionChance`, `explosionMinRadius`, `explosionMaxRadius`, `explosionMinHeight`, `explosionMaxHeight`, `miniExplosionChance`, `miniExplosionMinRadius`, `miniExplosionMaxRadius`, `miniExplosionMinHeight`, `miniExplosionMaxHeight` |

The `Damage` page is gone. The built-in `ancient` and `nodamage` names remain selectable with standard city generation. Other presets, including `biosphere` and its outside profile, also keep buildings intact unless the assets themselves specify damage. New chunks no longer receive random blast holes, debris, truncated roofs, rubble, roadside leaf piles or wall vines. Existing blocks and gameplay explosions are unaffected. `avoidFoliage`, park decorations, vegetation placed by parts and cleanup of unsupported boundary vines are independent.

For [asset-based weathering](afterfall_building_placement.md#建筑做旧), use weighted palettes or distinct building and part variants. Existing data-pack fields such as `damaged`, `rubble`, `explosionchance`, `preventruins` and directional vine settings can still be read as metadata. They trigger no generation pass. `ILostChunkInfo` reports zero damage, a ruin level of -1 and an empty explosion collection. `ILostCityProfile.setRuinChance` has no effect. The `PreExplosionEvent` type remains available for linking, but generation no longer posts it. City and outside generation events remain active.

## AfterFall districts

The district data pack can optionally set [`suburbRedistribution`](afterfall_custom_zones_v2.md#c2) at the top level of its district profile. This number ranges from 0 to 1 and defaults to 0. AfterFall uses 0.85 in both the release and test packs. It redistributes the residential and suburban bands within the existing city footprint.

`cities.districtProfile` defaults to an empty string. A nonempty value must be a resource ID such as `afterfall:metro` pointing to a [district profile](afterfall_districts.md). Only the configured dimension uses this override. It requires radius-based city generation outside sphere and space modes. Missing references fall back to the original style selection. Reopen the world to reload registries.

The referenced district data pack may specify `relocateCenters`, `reduceFragments` and `suburbanFragments` at the top level. Each accepts `true` or `false` and defaults to true for `afterfall:metro` in `afterfall:city` and false elsewhere. These [V5 options](afterfall_city_planning_v5.md) are independent of the LC profile JSON fields. Relocation preserves the initial chance and radius draw and permits an eight-chunk local shift on supported terrain. Fragment reduction preserves substantial inner districts and converts small unprotected groups to residential use. When reduction is enabled, `suburbanFragments` gives a group suburban single lots if it shares no edge with buildable residential land. This requires a registered `styles.default.suburb` and otherwise falls back to residential use.

The district profile must include `specialZones`. Use `[]` for four ordinary districts alone or list resources from `data/<namespace>/lostcities/specialzones/` for [shared special zones](afterfall_custom_zones_v2.md). Ordinary cities always take priority. The old industrial sector and independent grids were removed in `afterfall.25`.

For a non-empty list, set `"specialZoneSettings": {"spacing": 40, "chance": 1.0}` alongside `specialZones` in the district profile. Both fields are required in this object. Spacing ranges from 1 to 65536 chunks and chance ranges from 0 to 1 per cell. Replace each zone's independent settings with a positive integer `weight` (1–2147483647). Disabled zones are excluded. A zone's maximum radius must be at most eight times the spacing in blocks. The generator draws one type per accepted cell and tries up to 16 positions without changing type. Weights affect selection before terrain filtering. Reordering IDs is safe. Changing grid parameters, weights or types may change the layout. Unbuilt lots retain terrain. Ordinary districts can expose string tags through `districtTraits`. These fields are data pack settings, separate from the LC profile.

## Cavern spawn

`cavern` and `cavernspheres` landscapes place new players and players who respawn at world spawn at the saved underground position. A safe position has solid ground other than bedrock or magma and two air blocks for the player. Saved player positions and valid bed and respawn anchor positions still apply.

`spawnCheckAttempts` defaults to 20,000 chunks and accepts values from 1 to 1,000,000. The initial search honors profile rules such as `spawnSphere` and forced building spawns. If that search runs out of attempts, cavern landscapes search nearby columns for safe ground without those restrictions. A world spawn that becomes unsafe also uses this nearby search.

If no natural location works, Lost Cities builds a small cobblestone shelter underground. The shelter search skips bedrock and blocks with stored data. The chosen position becomes world spawn for later players. If the surrounding terrain or world border prevents placing a shelter, Lost Cities reports a spawn error.

## Sphere spawn

For `spheres` and `space` landscapes, `spawnSphere: "<in>"` requires dry, solid ground and two blocks of air inside the glass shell. New players and players who respawn at world spawn use that exact position. Saved player positions and valid beds or respawn anchors still apply.

## Minimum city height

`cities.cityMinHeight` sets the lowest terrain height that can qualify for city generation. It accepts values from -1024 to 2048 and defaults to 50. The built-in `cavern` profile uses 40, which matches its fallback ground level when the height check encounters the cave roof.

## Flooded cities

When the sea is above `groundLevel`, lowering terrain inside a city or along its edge fills the cleared space with `liquidBlock` up to the water surface unless `avoidWater` is enabled. Clearing terrain above roofs also preserves the waterline. The `atlantis` profile sets `seaLevel` to 89, so water reaches Y=89. The default `seaLevel` of -1 uses the world generator's water surface.

In newly generated flooded cities, clearing space for an elevated building starts at its lowest floor. The foundation between the waterline and that floor stays in place. In normal terrain the exterior border extends at least to the waterline even along a steep shore. Existing chunks keep their saved blocks.
