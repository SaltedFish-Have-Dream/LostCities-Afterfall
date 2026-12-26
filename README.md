# LostCities

**[AfterFall 新增功能使用说明（中文）](docs/afterfall_user_guide.md)** · 分区与园区、路网与桥梁、建筑旋转与临街、地图导出和资源部署

AfterFall fork · [Multi-centre districts and map export](docs/afterfall_districts.md) · [V2.1 共享网格、区域权重与查询 API](docs/afterfall_custom_zones_v2.md) · [V3 路网历史记录](docs/afterfall_roads_v3.md) · [V4.5 自适应路网、次干道桥梁与支路选址](docs/afterfall_roads_v4.md)

Developer documentation:

- [Asset system and custom expansions](https://mcjty.eu/docs/mods/lost-cities/asset_structure)
- [City generation](https://mcjty.eu/docs/mods/lost-cities/city_generation)
- [AfterFall V5 局部迁移、V5.1.1 小片区分级降密与同种子对照](docs/afterfall_city_planning_v5.md)
- [AfterFall V5.2 前的世界生成架构重构规划与验收方案](docs/afterfall_architecture_refactor.md)
- [AfterFall 定版后的性能优化计划与测量基线](docs/afterfall_performance_plan.md)
- [AfterFall V1.2.1 建筑临街、主入口定位与多区块旋转](docs/afterfall_building_placement.md)
- [郊区住宅方向性间距与社区绿地规划（设计草案）](docs/afterfall_residential_spacing_plan.md)
- [郊区住宅原生独立性与社区绿地（试验方案）](docs/afterfall_residential_loneliness.md)
- [Profile options](https://mcjty.eu/docs/mods/lost-cities/profile_options)
- [Exporting edits to generated parts](docs/edit_mode.md)
- [Cavern spawn behavior](docs/profile_options.md#cavern-spawn)
- [Street layouts and deferred generation work](docs/development.md#parallel-world-generation)
- [World-generation thread safety](https://mcjty.eu/docs/mods/lost-cities/thread_safety)
- [Changelog](changelog.txt)

### Decoration palette warnings

Every character in a `stuff` asset's `column` must resolve in the chunk palette, including when a style randomly chooses between palette variants. To resolve a skipped-decoration warning in `latest.log`, use the asset ID and city style in the message to find the affected `stuff` definition and supply the missing mapping in the palettes used by that decoration. A part's local palette applies to the part itself.
