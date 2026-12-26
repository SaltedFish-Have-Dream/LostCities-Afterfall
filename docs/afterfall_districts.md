# AfterFall V1 districts

This page describes legacy profiles without `specialZones`. See [AfterFall V2.1](afterfall_custom_zones_v2.md) for standalone industrial parks, military areas, and the server-side zone API.

Set `cities.districtProfile` in the LC profile to `afterfall:metro` and provide `data/afterfall/lostcities/districtprofiles/metro.json` in the server data pack. Empty references and disabled configurations keep the original generator. Restart after changing registries or profiles. Test with fresh chunks. Existing terrain will keep its buildings.

```json
{
  "enabled": true,
  "dimension": "afterfall:city",
  "radiusBreaks": [
    0.2,
    0.45,
    0.75
  ],
  "suburbSuppression": {
    "minCenters": 2,
    "minTotalInfluence": 0.5
  },
  "industrial": {
    "chance": 0.35,
    "radiusRange": [
      0.55,
      0.9
    ],
    "angleDegrees": [
      60,
      100
    ]
  },
  "styles": {
    "default": {
      "core": "afterfall:metro_core",
      "dense": "afterfall:metro_dense",
      "residential": "afterfall:metro_residential",
      "suburb": "afterfall:metro_suburb",
      "industrial": "afterfall:metro_industrial"
    },
    "arid": {
      "biomeTag": "afterfall:district_arid",
      "core": "afterfall:arid_core",
      "dense": "afterfall:arid_dense",
      "residential": "afterfall:arid_residential",
      "suburb": "afterfall:arid_suburb",
      "industrial": "afterfall:arid_industrial"
    },
    "cold": {
      "biomeTag": "afterfall:district_cold",
      "industrial": "afterfall:cold_industrial"
    }
  }
}
```

The example references assets supplied separately by AfterFall-City. Use fully qualified IDs. The default style map may be partial. Each other group requires a biome tag ID without a leading hash. Overlapping groups use the first match in ascending key order and log one warning per dimension. Resolution tries the matching group, the default group, then the original LC selector. A missing style reference is skipped with a warning. Give industrial pools distinct style IDs so footprint protection only affects those pools.

## Placement

* The original radius scan preserves LC's addition order. With local relocation, each dimension indexes the original centres in 16×16 chunk cells and sums contributions in deterministic cell and origin order. Both paths use LC's terrain filters, biome multipliers and threshold. A bounded per-dimension cache holds up to 16,384 geometric samples. The server owns all generation and command state.
* The optional district JSON booleans `relocateCenters`, `reduceFragments` and `suburbanFragments` default to true for `afterfall:metro` in `afterfall:city` and false elsewhere. Relocation requires AfterFall's city noise settings, a fixed eligible height of 67 and supported radii. A regular centre may shift up to eight chunks without changing its radius. Cleanup preserves any four-connected group of core and dense chunks with a valid centre, a 3×3 square or at least 16 chunks.
* As of afterfall.23, smaller groups eligible for reduction become residential if any member shares an edge with a buildable residential district before cleanup. The rest use suburban single lots. Multi-buildings cannot overlap these lots, even after rotation. Ordinary suburbs still allow multi-buildings. Turning off `suburbanFragments` or omitting a valid `styles.default.suburb` restores residential-only reduction. Turning off `reduceFragments` bypasses both rules. See [V5 limits and comparison](afterfall_city_planning_v5.md).
* The centre with the greatest individual contribution wins. Equal weights use a stable seed and coordinate rank. Three strictly increasing fractions between zero and one divide the radius into core, dense, residential and suburban bands. Equality belongs to the outer band. Optional [C2 redistribution](afterfall_custom_zones_v2.md#c2) varies only the last boundary by direction before suppression. Omitting `suburbRedistribution` preserves the fixed bands.
* Only suburbs can become residential through suppression. Both the positive centre count and the nonnegative **unclamped** sum must meet their minimums.
* The winning centre supplies a deterministic sector. Chance is in [0, 1]. Radius bounds are increasing fractions in [0, 1] with the outer endpoint excluded. The full angular width ranges from above zero to 360 degrees. A sector can replace residential and suburban land only. Industrial multi-buildings must avoid the two inner bands across their whole footprint.
* Fixed locations and excluded terrain retain LC behavior. Streets may still use the existing neighbourhood vote. The map shows planning eligibility before structure avoidance, roads and final building placement.

## Inspection

Run `/lostcities debug` at the queried chunk. The district report includes centre coordinates in chunks, radius and distance in blocks, relative distance u, maximum contribution M, raw total S, count N and final LC factor F.

A player with permission level 2 may run `/lostcities districtmap 128`. The radius accepts 1–128 chunks inclusive. A 128-radius export is 257 by 257 chunks or 771 by 771 pixels. North is up. Black indicates no district, white marks a qualifying centre, red is core, purple is dense, yellow is residential, green is suburban and brown is industrial.

The server samples at most 128 cells per tick with a soft two-millisecond budget. Sampling uses the LC height and biome queries and never requests chunk generation. Only the completed raster goes to the IO pool. The output directory is `lostcities/districtmaps` under the server game directory. Only one job runs at a time. Disconnecting, changing dimension or stopping the server cancels pending sampling. An active file write may finish.
