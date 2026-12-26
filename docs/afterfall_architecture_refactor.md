# AfterFall V5.2 前的世界生成架构重构规划

**状态**　`afterfall.24` 单独完成 R5 历史路网清理和离线核对，实景验收待做。其余阶段仍是备选方案。原规划依据提交 `66c25062`、`1.20-7.5.13-afterfall.23`、Minecraft 1.20.1、Java 17、Gradle 7.6.4。本地开发类路径为 Forge 47.1.3。生成基线为 [V5.1.1](afterfall_city_planning_v5.md)、[V4.5 路网](afterfall_roads_v4.md)、园区 V2.1 和[建筑放置 V1.2.1](afterfall_building_placement.md)。

## 1. 建议与范围

若后续需要全面重构，原计划分批处理**普通城市影响计算、道路和建筑查询边界、维度缓存归属、建筑选址拆分、历史路网清理**。每批都要能单独构建、验收和撤回。预计需要 **15～26 人日**，包含基线和集成验收。最容易影响实际生成的是跨区块查询、缓存重算和建筑随机序列。

排期与工作量见第 6 节，性能评估见第 7 节，坐标样本和验收条件见第 8 节。建议先完成 R0～R2，确认城市与道路查询可以独立验证，再开始调整缓存。

完成后的判断标准很具体。将来试验河谷扩张时，开发者只需要替换普通城市影响的计算方式。分区、园区避让、建城资格和楼层按既定规则消费同一份结果。高速仍可偏离市中心，支路仍按可用地形生成，住宅和绿地仍按原权重抽签。

- **新世界优先。** 不开发升级前存档的迁移、旧模式回放、旧区块衔接和修补逻辑。重构前后以相同种子分别新建世界。重构后创建的世界仍须支持保存、重启、继续探索和多人使用。
- **保持现有生成。** 本阶段不启用 V5.2 距离成本、区域潜力选点、新道路或建筑规则，不调整中心概率、半径、碎片门槛、道路预算和建筑权重。发现已有缺陷时单列坐标、复现条件和修复批次，避免把生成变化混入搬迁。
- **保留外部使用方式。** 保持当前有效的预设、资源 ID、数据包字段、KubeJS 查询、地图、调试、编辑器和 Forge 事件语义。停用的实验路网配置值单独列出。Java 引擎与 `AfterFall-City` 资源工程继续独立维护。
- **按需计算。** 沿用单模组结构、现有规划器和按区块取值方式。地图查询不构造楼栋，也不一次性为整座城市分配完整的规划对象。

| 路线 | 优点 | 代价与判断 |
| --- | --- | --- |
| 仅整理文件、统一缓存类 | 改动容易拆分 | 普通城市、路网和楼栋之间的回调仍在，V5.2 仍需跨模块改动 |
| 按已有生成顺序逐步提取查询和决策 | 每步能与 V5.1.1 逐坐标比较，可保留现有功能 | 中途会有薄转发方法，需要明确删除时机。推荐 |
| 整体替换规划引擎，同时重写并发与方块生成 | 最终结构可统一设计 | 难以定位随机数、锁等待、事件时序和跨区块写入差异，暂不采用 |

## 2. 现有代码为何需要调整

### 2.1 城市查询会经过同一批类多次

当前一次分区请求可以从 [DistrictPlanner.rawZone](../src/main/java/mcjty/lostcities/worldgen/district/DistrictPlanner.java#L201) 进入 [BuildingInfo.isCityRaw](../src/main/java/mcjty/lostcities/worldgen/lost/BuildingInfo.java#L554)，再经 [City.getCityFactor](../src/main/java/mcjty/lostcities/worldgen/lost/City.java#L379) 回到分区器。启用园区时，[SpecialPlanner.resolve](../src/main/java/mcjty/lostcities/worldgen/district/SpecialPlanner.java#L250) 先读普通城市因子，后者又读取分区器的几何样本。

这条路径目前能结束，因为几何样本只向中心枚举和原始统计取数。若未来用最终分区或道路连通性计算扩张成本，就可能重新进入尚未完成的区块规划。风险来自调用方向，现有源码不足以证明已发生死锁。

更重要的是，当前有三种用途不同的数值。

| 数据 | 当前语义 | 拆分时的约束 |
| --- | --- | --- |
| 单中心贡献与未截断总和 | [LocalCityCenters.collect](../src/main/java/mcjty/lostcities/worldgen/district/LocalCityCenters.java#L155) 按稳定顺序累加正贡献，分区规则还读取主导中心、距离、半径、中心数 | 保留 `float` 累加顺序、等权裁决和边界比较，不能先将总和限制到 1 |
| 普通城市因子 | [City.ordinaryFactor](../src/main/java/mcjty/lostcities/worldgen/lost/City.java#L385) 处理预设建筑、预设街道、特殊模式和高度、群系、出生距离修正，正常路径截断到 0～1 | 园区先用它避让普通城市。不得读取已经合入园区的因子 |
| 含园区的建城因子 | [DistrictPlanner.factor](../src/main/java/mcjty/lostcities/worldgen/district/DistrictPlanner.java#L146) 与特殊园区结果共同决定，建城判定和楼层计算都会读取 | 保留严格大于 `CITY_THRESHOLD` 的资格判断。原始建城资格、最终分区和实际有楼是三件事 |

### 2.2 建筑选址和方块生成承担了不同层次的工作

[BuildingInfo](../src/main/java/mcjty/lostcities/worldgen/lost/BuildingInfo.java) 约 2,446 行，同时提供城市资格、道路预览、单体抽签、楼层、桥梁、走廊和邻居信息。[LostCityTerrainFeature](../src/main/java/mcjty/lostcities/worldgen/LostCityTerrainFeature.java) 约 2,471 行，同时管理基础高度采样、地形修整、方块写入、事件和后处理。优先从前者提取会被多个规划阶段调用的逻辑。后者先隔离高度读取和生成上下文，方块写入部分可独立安排。

[ChunkPlanner](../src/main/java/mcjty/lostcities/worldgen/plan/ChunkPlanner.java) 与 [ChunkPlan](../src/main/java/mcjty/lostcities/worldgen/plan/ChunkPlan.java) 已经按需缓存高速、区块特征和建筑信息，城市等级另存。[ChunkStage](../src/main/java/mcjty/lostcities/worldgen/plan/ChunkStage.java) 目前没有调用方。建议直接利用已有入口和阶段锁，以方法可见性和只读输入限制依赖，最后清理空置枚举。不要再造一套全局调度器。

### 2.3 生命周期分散，清空和淘汰的语义不同

[DefaultDimensionInfo](../src/main/java/mcjty/lostcities/worldgen/DefaultDimensionInfo.java#L62) 已拥有分区、路网、高速规划器。区块计划、风格、群系、铁路、部分建筑决策仍由各类静态持有。[ChunkCoord](../src/main/java/mcjty/lostcities/varia/ChunkCoord.java) 只含维度键和坐标。同名维度跨世界切换时，旧静态数据的隔离依靠清理时机。

[ForgeEventHandlers](../src/main/java/mcjty/lostcities/setup/ForgeEventHandlers.java#L217) 在服务端启动和停止时清理多项静态状态。[LostCityFeature](../src/main/java/mcjty/lostcities/worldgen/LostCityFeature.java#L217) 在另一条生命周期路径关闭维度服务和重置资源。[GUI 预览刷新](../src/main/java/mcjty/lostcities/gui/GuiLCConfig.java#L273) 也调用了多项静态清理。这些入口需要分别核对，不能假定一次清理覆盖所有任务。现阶段只确认了所有权分散及部分表没有容量上限，尚无堆分析证据证明存在内存泄漏。

## 3. 目标调用关系

下图表示数据向下游提供的方向。每次查询只评估所需部分，分区图、高速和支路各有自己的入口。

```mermaid
flowchart TD
    base["维度设置、预设占地、基础地形与群系"]
    base --> centers["原始中心与局部迁移"]
    centers --> influence["普通城市影响与几何分区"]
    influence --> ordinary["普通城市因子"]
    ordinary --> land["园区归属与原始建城资格"]
    influence --> zone["原始分区、碎片处理、风格与特质"]
    land --> zone
    base --> highway["独立高速潜力、城市等级与城际高速"]
    base --> grid["原始道路几何"]
    land --> rail["铁路与可用土地"]
    rail --> roads["土地裁剪、短桥、修复与支路"]
    highway --> roads
    grid --> roads
    zone --> lots["组合楼预留、旋转和临街"]
    roads --> lots
    lots --> choices["结构避让、有效道路、单体选址和特征事件"]
    choices --> building["整栋根区块、楼层、外观和各子块信息"]
    building --> write["地形修整、方块写入、编辑记录和后处理"]
```

### 3.1 V5.2 的接入位置

在 `worldgen/district/` 内保留 [CitySiteSearch](../src/main/java/mcjty/lostcities/worldgen/district/CitySiteSearch.java)、[DistrictRules](../src/main/java/mcjty/lostcities/worldgen/district/DistrictRules.java) 和 [DistrictFragments](../src/main/java/mcjty/lostcities/worldgen/district/DistrictFragments.java) 的纯计算职责。以下名称为建议，实施时可按现有类型合并。

1. **中心提供者**沿用 `LocalCityCenters` 的原址网格、迁移缓存和预设中心。关闭迁移时仍使用原有中心枚举。先把“有哪些中心”与“每个中心对这里贡献多少”拆开。
2. **普通城市影响计算**暂称 `CityInfluence`。先原样实现圆形半径内的 `(半径 − 距离) / 半径`。复用现有累加器和 `Sample`，保留按需遍历单中心贡献的能力，供没有分区风格时的后备抽签复用。避免每次创建贡献列表。将来 V5.2 可在此替换距离计算，并显式给出候选中心搜索上界。本轮保持圆形搜索范围，避免提前增加地形查询。
3. **城市资格查询**暂称 `CityEligibility`。集中处理普通因子、预设优先级、空洞与球形限制、园区合并和原始资格。普通因子和含园区因子分开命名。分区器仅在资格成立后应用用途、气候和碎片规则。允许无分区预设继续使用原有 LC 路径。
4. **边界约束**　扩张成本只可读取稳定的基础地形、群系及中心数据。当前真实距离用于调试和中心保护，未来的有效距离用于影响、主导中心与圈层时要分别定义，不能只改变建城因子却保留全套圆形分区。V5.2 设计阶段再决定有效距离、最大扩张范围和采样预算。

[城际高速](../src/main/java/mcjty/lostcities/worldgen/highway/ApproximateCityPotential.java) 保留独立估计和城市等级读取，禁止触发中心迁移、碎片搜索或 V5.2 扩张精算。高速枢纽和城市中心允许错开。保留当前 `LEGACY` 高速对原始资格的独立需求。

### 3.2 道路、组合楼和单体的先后关系

| 请求方 | 可读取 | 禁止反向读取 |
| --- | --- | --- |
| 原始建城、园区和碎片 | 普通影响、建城筛选、预设占地、降级前住宅邻区 | 最终楼栋、已降级邻区、结构临时结果、裁剪后的路网 |
| [StreetAccess](../src/main/java/mcjty/lostcities/worldgen/street/StreetAccess.java) 与支路 | 原始几何、原始建城、园区、占地。只有入围路线才读等级和地面交通 | 邻街区完整路网、组合楼结果、单体选址 |
| [MultiChunk](../src/main/java/mcjty/lostcities/worldgen/lost/MultiChunk.java) 与组合楼临街 | 分区风格、可用土地、道路预览、受保护路面、铁路和高速 | 单体临街结果、相邻网格最终楼栋 |
| [StreetFrontage](../src/main/java/mcjty/lostcities/worldgen/lost/StreetFrontage.java) 与单体 | 道路预览、城市等级、已决定的相邻组合楼占地 | 相邻单体的最终建筑信息 |
| 建筑实例、桥梁、走廊 | 本块特征、邻居低阶段信息、已有整栋根区块 | 子块向根请求时，根再次请求该子块的最终实例 |

将 [RoadLand 和 resolveRoad](../src/main/java/mcjty/lostcities/worldgen/lost/BuildingInfo.java#L625) 移到 `worldgen/street/` 的查询入口。保留原始道路、选址前道路预览、占地后的有效道路三个明确用途。V4.5 中原始道路为 `NONE` 的地块仍可能产生支路。`BLOCK_ALL`、临街、调试和地图须继续看到修复结果。桥梁回退完成后才生成支路，不扩大土地采样预算，不补足支路比例。

[MultiFrontage](../src/main/java/mcjty/lostcities/worldgen/lost/MultiFrontage.java#L32) 只能读取组合楼选址前可确定的受保护路面。单体临街则需排除被相邻组合楼占用的路面。将二者合并成一个无条件读取最终占地的函数会带来跨网格递归风险。

### 3.3 建筑和写入边界

- 先从 `BuildingInfo.computeChunkCharacteristics` 提取单体选择与朝向，再提取区块特征协调。保留 `BuildingInfo` 原有入口转发，等命令、地图、API 和生成调用点迁完再删除内部转发。不要把同一批静态方法整体搬到另一个大类。
- 保留 [CharacteristicsEvent](../src/main/java/mcjty/lostcities/worldgen/lost/BuildingInfo.java#L503) 的可修改对象、触发位置及事后校验。监听器替换建筑后应清除失效的朝向。允许缓存的结果才经 `Staged` 发布，结构未知时沿用现有重算语义。
- 组合楼的物理西北角用于占地，模板 `(0,0)` 经旋转后的区块负责共享楼层和调色板。保留组合楼预留、重试次数、单体临街抽签、邻居独立性判断顺序及 V5.1.1 的住宅权重与孤立片区禁入规则。
- [LostCityTerrainFeature.generate](../src/main/java/mcjty/lostcities/worldgen/LostCityTerrainFeature.java#L281) 继续持有写入顺序。保留生成上下文、城市前后事件、铁路、火把、爆炸事件、实际写块、驱动器恢复、区块修复和编辑记录的先后关系。暂不引入区块内部并行写入。

## 4. 缓存、并发和世界生命周期

### 4.1 统一归属，按数据性质决定淘汰

建议让每个真实维度的 `DefaultDimensionInfo` 创建并持有自己的规划状态。原来依靠进程静态表的入口逐个改为读取所属实例。GUI 的 `NullDimensionInfo` 使用独立短生命周期状态。仅存常量或纯算法查找表的静态字段可以保留。

| 对象与当前策略 | 处置建议 | 主要风险与验收 |
| --- | --- | --- |
| [中心网格与迁移](../src/main/java/mcjty/lostcities/worldgen/district/LocalCityCenters.java#L40) 各 2,048，几何和降级决定各 16,384，园区网格 4,096、结果 16,384 | 已按维度有界，保持容量和懒计算。只增加按需统计 | 淘汰后原址、新址、等权裁决、碎片结果逐格一致 |
| [原始道路布局](../src/main/java/mcjty/lostcities/worldgen/street/HierarchicalStreetPlanner.java#L40) 4,096 槽、[内街快照](../src/main/java/mcjty/lostcities/worldgen/street/StreetAccess.java#L44) 1,024 槽 | 保留按完整坐标核对和原子发布。槽冲突只会引发重算 | 不改成全局锁或每区块一份道路图。跨街区和桥头复查 |
| `ChunkPlanner`、`City` 风格、`BiomeInfo`、`MultiChunk` 等静态定时缓存 | 按维度迁移，先保持各自键、有效期与使用中保护。清除全局预览重置依赖 | 活跃计划不可被换掉。不要在同一批同时更改键、失效策略和随机数 |
| [基础高度与在途采样](../src/main/java/mcjty/lostcities/worldgen/LostCityTerrainFeature.java#L869) 已属于地形生成器 | 保留同一采样格并发请求合并和异常清理。将规划用原始高度与本次写入用的地形修整结果分开传递 | 某些模式仍会[写回高度](../src/main/java/mcjty/lostcities/worldgen/LostCityTerrainFeature.java#L698)。先保留现行模式行为，V5.2 只读取稳定原始高度 |
| [铁路](../src/main/java/mcjty/lostcities/worldgen/lost/Railway.java#L334) 按区块静态缓存，含无铁路结果 | 优先迁移所有权。在确认无写回的路径上试验限容，先量化命中与保留量 | `BLOCK_RAILWAY` 会由 [建筑碰撞处理](../src/main/java/mcjty/lostcities/worldgen/lost/BuildingInfo.java#L1166) 写回 `NOTHING`。直接淘汰可能让铁路重新出现 |
| [散落建筑](../src/main/java/mcjty/lostcities/worldgen/gen/Scattered.java#L38) 按维度、种子、区域保存计划，包含无效结果 | 先隔离到维度。记录正负命中、区域数和构造开销，确认只依赖稳定输入后再限容 | 计算会读楼栋和高度。部分区域重新抽签可造成跨区块建筑断裂 |
| [结构避让](../src/main/java/mcjty/lostcities/worldgen/lost/StructureAvoidance.java#L71) 按整栋占地共享决定 | 维度内保留整栋一致决定，首轮不增加容量淘汰。单块未知结果继续走 `Staged` | 整栋检查会跳过当前区域中不可读的结构引用，和单块 `UNKNOWN` 处理不同。另一子块重算时可见范围可能不同 |
| [城际高速](../src/main/java/mcjty/lostcities/worldgen/highway/HighwayPlanningService.java) 的在途任务、[规划器](../src/main/java/mcjty/lostcities/worldgen/highway/IntercityHighwayPlanner.java) 的有界结果、[枢纽存档](../src/main/java/mcjty/lostcities/worldgen/LostCityHighwayData.java) | 分开统计。保留任务合并、结果复用、维度签名和空枢纽的持久化 | 在途任务不能当作普通条目移除。持久化数据随探索增长应单独记录，不能用清缓存的方式删除 |
| 传统高速 X/Z 表、球形城市缓存、预设索引 | 只在对应模式或资源使用时评估，核对资源重载及维度生命周期 | `af_city` 使用城际高速，传统高速的缓存变化不能计作它的收益 |

**铁路试点。** 当前实例的 `afterfall:city` 世界风格采用 `railwayavoidance = ignore`。先对照未限容基线，再按实测重复访问范围选择两档容量，观察高速沿线冷探索和折返重访。保留普通铁路计算与建筑阻断两种来源的区别。对于启用 `BLOCK_RAILWAY` 的预设，只有把冲突结论从可淘汰的线路结果中分离，并验证所有读者、淘汰和重启结果后，才允许切换淘汰策略。无法保证等价时保留原策略并单列风险。

**定时清理。** [TimedCache](../src/main/java/mcjty/lostcities/varia/TimedCache.java#L59) 的 `computeIfAbsent` 在 Map 的计算回调中运行构建函数，而 `withPinnedValue` 先登记使用者，再在回调外执行阶段工作。不要把耗时的邻居搜索、事件或高速等待搬进 Map 回调。默认有效期 300 秒，活跃访问约每 150 秒有机会触发一次全表检查。这里可能出现清理尖峰，需从录制中核实。若确为瓶颈，再单独比较分批清理和现状，保留使用中保护、异常释放与过期语义。

### 4.2 线程和退出顺序

1. [生成入口](../src/main/java/mcjty/lostcities/worldgen/LostCityFeature.java#L84) 持生命周期读锁，真实区块生成再对 3×3 邻域的锁条带去重、排序加锁，逆序释放。保留 4,096 条带和阶段锁，先测等待时间。禁止从低阶段回调高阶段或在持锁时等待需要同一把锁的任务。
2. [GenerationContext](../src/main/java/mcjty/lostcities/worldgen/GenerationContext.java) 跟随当前生成调用。`DefaultDimensionInfo.getWorld()` 优先读取当前线程上下文，缺失时回退到可被 `setWorld` 更新的字段。长期规划状态只保留稳定的维度服务、种子和设置。结构检查显式接收本次区域，禁止异步任务捕获临时 `WorldGenRegion`、驱动器或编辑跟踪器。保留无世界的 GUI 回退。
3. 高速服务在 [读取结果前等待 prepare](../src/main/java/mcjty/lostcities/worldgen/highway/HighwayPlanningService.java#L42)，工作线程还会读取城市等级。等级计算不得依赖最终高速或建筑。关闭时先阻止新请求并取消地图任务，允许已进入的生成调用和依赖任务有序结束，再关闭服务、解除维度引用并失效资源。避免在生命周期写锁内等待需要该锁的任务。仅调用线程池 `shutdown()` 不能证明所有任务已结束。
4. 服务端停止、同进程切换世界、维度卸载、配置或资源失效、GUI 刷新分别核对。规范化统一、可重复调用的关闭入口。地图任务继续验证所属维度实例，预览只清自己的状态。资源重载若当前不支持在线切换，继续采用重启生效的约定。
5. 实施期可在调试构建按调用栈记录阶段、维度、区块和允许的根区块依赖。不能仅靠线程局部栈排除跨线程等待，另查线程转储、阶段锁及 Future 依赖。正式运行不为每个地块保留完整调用轨迹。

## 5. 历史模式与外部契约

### 5.1 只保留有明确用途的路网模式

`afterfall.23` 的 [StreetGenerationMode](../src/main/java/mcjty/lostcities/config/StreetGenerationMode.java) 有 13 个枚举值，`afterfall.24` 收敛为 3 个。此次检查的实例中，18 份 `config/lostcities/profiles/*.json` 有 17 份使用 `HIERARCHICAL_GRID_V1`，`af_city` 使用 `ADAPTIVE_GRID_V4_5`。这是本地配置快照，不能推断所有第三方包都没有其他引用。

| 模式 | afterfall.24 处理结果 |
| --- | --- |
| `LEGACY` | 保留可主动选用的原版 LC 生成路径。是否支持旧存档不影响此功能 |
| `HIERARCHICAL_GRID_V1` | 保留新建世界仍在使用的默认预设和预览能力 |
| `ADAPTIVE_GRID_V4_5` | 保留 AfterFall 当前主线、五区块净宽下限、短桥与支路修整、太空与球形例外 |
| V3、V3.2、V4、V4.1、V4.2、V4.2.1、V4.3、V4.4、V4.4.1、V4.4.2 | 清理 10 个实验入口和仅服务这些入口的算法分支。被 V4.5 继承的行为继续保留 |

[LostCityProfile](../src/main/java/mcjty/lostcities/config/LostCityProfile.java#L445) 直接使用枚举生成可选值。预设里的退役值会报出预设名、字段、实际值和三种可选模式。[StreetPlannerSettings](../src/main/java/mcjty/lostcities/worldgen/street/StreetPlannerSettings.java#L78) 统一生成 V1 和 V4.5 的有效参数。预览和新维度沿用现有选择路径，高速仍独立。[已存维度](../src/main/java/mcjty/lostcities/worldgen/LostCityWorldGenData.java#L53) 中无法识别的值沿用原有的报错和 `LEGACY` 回退，不迁移旧布局。

`af_city` 配置净宽 4，经 V4.5 下限处理后为 5。次干道短桥最大长度为 5，组合楼道路冲突策略为 `BLOCK_ALL`。见[路网记录第 19 节](afterfall_roads_v4.md)的同种子离线对照。实景还需关注预览、重启、桥头以及组合楼允许覆盖次要道路时的表现。

### 5.2 独立 API 包与构建复现

对当前 `afterfall.23-api.jar` 执行 `jdeps -apionly -verbose:class`，确认 [apiJar](../build.gradle#L65) 仅包含 `mcjty/lostcities/api/**`，下列公开签名引用了包外的本工程类型。

| 公开入口 | 未随独立包提供的类型 |
| --- | --- |
| [ILostCityBuilding.getLocalPalette](../src/main/java/mcjty/lostcities/api/ILostCityBuilding.java#L10) | `Palette` |
| [ILostSphere.getCenter](../src/main/java/mcjty/lostcities/api/ILostSphere.java#L9) | `ChunkCoord` |
| [LostChunkCharacteristics](../src/main/java/mcjty/lostcities/api/LostChunkCharacteristics.java#L17) 道路字段 | `PlannedRoadType` |

主模组含这些实现类。先核查外部消费者是否仅依赖 API Jar，再决定通过独立只读接口和适配层提供哪些能力。简单复制三个类还可能带出下一层依赖。保留现有公开签名时应核对其传递依赖，涉及签名变更时单列 API 版本和调用方调整。使用只含 API 包及声明的 Forge/Minecraft 依赖的外部编译环境核验。现有 `ZoneAPI` 的服务端查询也要在完整模组下复核。

[构建脚本](../build.gradle#L10) 存在动态插件版本和本地或远端 Gradle 脚本选择。基线先记录实际解析版本、脚本来源、完整 Jar 哈希、资源版本和实例覆盖。固定版本与脚本来源可独立提交，不与生成重构捆绑升级 Forge 或 Gradle。

## 6. 分批实施与工期

以下是熟悉本项目的一名开发者的净工作量估计，含代码审查、文档和常规人工验收。各项按顺序累加，未计无人值守生成等待、外部模组升级、额外功能和难以复现的并发缺陷。人日用于比较规模，实际排期按每批证据修正。编号仅用于任务拆分，不新增存档版本或玩家配置。

| 阶段 | 工作与交付边界 | 难度 / 风险 | 人日 | 可以结束该阶段的条件 |
| --- | --- | --- | ---: | --- |
| R0 固定基线 | 保存构建、预设、资源、坐标和生成顺序清单。采集原版性能分布、导图和建筑样本 | 中 / 低 | 1～2 | 同一基线重复运行，已知变动与稳定字段分开记录 |
| R1 普通城市与资格 | 先分离中心枚举、贡献统计，再提取普通因子和原始资格。园区只向普通因子取值。保留原调用入口转发 | 高 / 高 | 3～5 | 主导中心、半径、未截断总和、建城资格、分区、园区和风格逐格一致。高速仍独立 |
| R2 道路读取边界 | 提取道路预览和地面条件查询，切换组合楼、单体、地图与调试调用。保持 V4.5 算法 | 中 / 高 | 2～4 | 原始和有效路型分别一致，桥头、跨网格临街、原始空地上的支路未丢失 |
| R3 维度与缓存 | 先迁移独立性较好的群系、风格与等级，再迁移区块计划和组合楼，最后隔离铁路并评估限容。逐项复测 | 高 / 高 | 3～5 | 同进程换世界、预览、并发访问和缓存淘汰后结果稳定。受控缓存有数据可查，未证实能重算的决定保留原策略 |
| R4 建筑选址 | 分开提取单体选择、特征协调和整栋根区块访问。维持事件、预设建筑优先级和随机序列 | 高 / 高 | 3～5 | 整栋占地、朝向、层数、地下室、入口、单体 ID、绿地和监听器替换结果一致 |
| R5 清理实验模式 | 已在 afterfall.24 单独完成代码、配置说明和离线对照 | 中 / 中 | 1～2 | 三种保留模式在新世界、预览及重启后正确。已停用的配置有诊断信息 |
| R6 集成验收 | 完整构建、同种子复查、长距离探索、独立服务端与客户端人工验收，记录偏差及性能结论 | 中 / 中 | 2～3 | 第 8 节的稳定字段、实际外观、并发与性能条件通过 |

**原计划合计 15～26 人日。** R0～R2 可形成首个独立评审点，约 6～11 人日。R3 应拆成多个小提交，先验证状态归属，再改变某一个缓存策略。R4 不重写完整构造器。R5 已单独实施。若启动其他阶段，使用清理后的构建重新固定基线。

以下工作纳入整体规划，建议独立排期。若已有第三方模组只依赖 API 包，可提前做 API 项。

| 可独立推进的项目 | 难度 / 风险 | 额外人日 | 何时值得做 |
| --- | --- | ---: | --- |
| 地形生成类进一步分拆 | 高 / 高 | 3～5 | 需要改写地形、建筑写入或废墟生成前，按原调用顺序提取生成器，逐项核对事件和方块 |
| 结构避让、散落建筑及铁路写回的长期决策管理 | 高 / 高 | 3～6 | 长时间录制确认保留量值得治理，或发现重启与加载顺序差异。先证明整栋、整区域可重复求值 |
| 独立 API 依赖修正 | 中 / 中 | 1～3 | 对外发布 API 或其他自研模组接入前。涉及消费者迁移时重新估算 |
| 固定构建输入与补齐配置索引 | 低 / 低 | 1～2 | 多人协作或切换构建机时，检查离线构建与发布包内容 |

若全部纳入同一轮，预计 **23～42 人日**。V5.2 主要依赖城市影响和下游查询边界。将高风险的方块写入重排和长期决策改造分开，更容易定位偏差。

## 7. 性能影响与验证方法

### 7.1 静态评估

下表对比 `afterfall.23`，等级表示可能的影响幅度。当前没有本次重构的游戏内实测。**主要目标是生成结果稳定、长期内存可控，常规生成速度以持平为目标。** 不承诺固定加速比例。

| 改动 | 预估幅度 | 可能收益 | 可能新增的代价与约束 |
| --- | --- | --- | --- |
| R0、R6 观测与验收 | 极低，录制时另计 | 明确真实瓶颈 | 默认关闭详细记录，避免逐区块拼接日志。开关、采样率和录制方式两组一致 |
| R1 影响和资格查询 | 低 | 可复用同一份几何样本，减少重复遍历 | 若每次分配贡献列表或提前算完邻区，首次探索会变慢。核对中心枚举和高度采样次数 |
| R2 道路读取 | 低 | 减少错误的反向查询，保留街区快照复用 | 若预览触发组合楼或每个地块重建道路，代价会放大。记录街区构建、桥梁回退与支路采样量 |
| R3 归属迁移 | 低 | 缩短旧维度引用存活时间，减少预览与服务端互相影响 | 多维度同时活跃时容量会叠加。按维度统计实际条目和保留字节 |
| R3 铁路限容和定时清理策略 | 中等，方向待测 | 长途探索下可能降低峰值堆和全表清理尖峰 | 容量过小会增加折返重算、邻区查询和等待。热点命中下降时优先撤销限容调整 |
| R4 建筑拆分 | 低 | 明确结果复用范围，减少重复构建机会 | 额外中间对象、重复触发特征事件和根区块重复求值。核对每区块分配量和事件次数 |
| R5 模式清理、API 和构建整理 | 极低 | 主要降低维护和发布成本 | 模式判断大多在创建设置时发生，清理旧枚举对常规帧率收益有限 |
| 后续方块生成拆分、跨区块决策改造 | 中等 | 可按采样结果局部降低分配或长期保留 | 避免每体素间接调用和重复结构扫描。若引入并行写入或多次全域搜索需另行评估 |

原始路网和分区已有固定容量。静态表改为维度实例只能改善隔离与释放时机，**不会自动限制一个长期开启维度的增长**。容量试验按实际保留量评估，区分持久化枢纽、活跃任务和可回收缓存。用堆对象保留关系校验，避免把共享的方块、调色板及注册表按每个条目重复计费。

### 7.2 测量设计

沿用 [性能评估计划](../plan_performance.md) 的采样原则。只在后续实施阶段执行，不在项目中增加自动化测试套件。

1. **固定输入。** 记录硬件、JVM 参数、堆大小、游戏 Forge 版本、整合包列表、视距、模拟距离、线程数、移动路线、资源及配置哈希。记录 `AfterFall-City` 源文件和实际部署的 `config`、`kubejs/data`。特别检查 `afterfall_test` 风格覆盖，避免拿不同建筑池比较。开发环境与正式整合包分开记账。
2. **分场景运行。** 采用相同预热，各版本交错运行，建议每个场景至少 3 组配对。首次进入、沿高速连续探索、相隔较远的多人同时扩图、相邻区块争用、回访已生成区块、主菜单切换世界分别统计。重访已保存区块主要验证加载与状态恢复，缓存重算另用相同规划查询验证。地图导出单独计时，避免预热冷启动样本。
3. **覆盖清理窗口。** 当前服务器 `cacheCleanupSeconds = 300`，建议一次连续运行至少 15 分钟，包含持续扩图、停止扩图和间隔后再次查询。独立记录清理发生时的尖峰、已回收条目、活跃条目、各维度堆保留和重算次数。关闭世界后检查旧维度、区域和线程池的引用链。
4. **分层采样。** 记录新区块每秒完成数、单区块生成 P50/P95/P99、服务端 MSPT P95/P99、分配速率、回收后堆占用和 GC 暂停。用 JFR 区分地形采样、锁竞争、高速 Future 等待和缓存清理。统计高度实际采样、中心搜索、分区冷算、道路快照、整栋选址重试、事件触发和失败重算。区分 CPU 耗时、等待时间和总墙钟时间。
5. **建议判据。** 先用相同版本重复运行确定波动范围。若配对中位数显示吞吐下降超过 5%，或生成 P95、MSPT P95 上升超过 5%，且超出基线波动，暂停合并并定位。P99 若反复恶化超过 10% 或出现新的长停顿，单列追查。基线波动大于阈值时增加重复次数，不能直接判定通过。这些数值是初始评审线，没有实测背书。

每批保留一份简表，至少包含提交、运行包哈希、场景、种子、有效样本数、生成耗时分位数、吞吐、MSPT、堆与 GC、首个差异坐标、是否回退以及录制路径。避免只报告平均值。

## 8. 同种子验收、暂停合并条件与回退

### 8.1 先建立真实的 afterfall.23 基线

以 `af_city`、`afterfall:city`、`afterfall:metro`、`ADAPTIVE_GRID_V4_5`、`INTERCITY_NETWORK_V1`、`BLOCK_ALL` 为主线。两版均用相同资源新建世界。V5.1.1 已有的 52,459 个完整区块来自旧版存档对照，25 个低层住宅与 21 个绿地属于离线抽签预测，不能作为新版实景验收的固定数量。R0 先采集真实 `afterfall.23` 的建筑、道路和方块样本，再与重构包比较。

| 种子与区块坐标 | 验收目标 |
| --- | --- |
| `-8354296758644124699`，X 17～20、Z −280～−277 | 孤立片区。对照每格单体 ID、方向、绿地和组合楼禁入 |
| 同种子，X 2～7、Z −49～−44，另看 (21, −72) | 共边住宅接续，保留有效中心所在小片区。对照降级前后的分区及原因 |
| 同种子，X −45～−44、Z −389～−379 | 狭长地带的道路、临街与住宅边界 |
| 同种子，X −98～151、Z −429～73 | 离线规划复核 125,750 个位置。原估算保留核心 8,244、高密度 11,378，降为住宅 353、郊区 361。仅在复用原采样口径时比较这些值 |
| `-8181840417115491982`，(126, 123) 附近，另看 (0, −8) | 山地中心迁移、道路快照和地图。基线记录最终中心落点 |
| 同种子，(−62, 3) 至 (−57, 3)，(−1, −77) 至 (−1, −75) | 两个方向的短桥、引道、护栏、支撑、整跨避让和支路 |
| `6392827767324381402`，(13, 11)、(131, −11) 附近 | 沿岸候选与拒绝迁移样本，复查实际落点和地形筛选 |
| R0 额外记录的实际区块 | 特殊园区边缘与贯通主路、跨网格临街、旋转后的矩形组合楼、结构避让、铁路和高速交叉。已知位置无相应建筑时，以 R0 真实落点固定样本 |

几何边界还应覆盖方块坐标 −17、−16、−1、0、15、16 和负坐标规划网格边界。另用独立新世界抽查关闭分区、关闭迁移、关闭降级、统一住宅降级、短桥关闭、`OVERRIDE_MINOR`、`BLOCK_RAILWAY`、太空或球形回退。按受影响阶段组合，无须穷举全部开关排列。

### 8.2 对比层次和顺序

1. **规划层**　相同种子和坐标分别保存中心原址与新址、半径、主导中心、贡献及总和、普通与含园区因子、资格、分区、特质、道路等级、桥跨、高速和铁路。保持当前浮点运算顺序。用相同坐标集正向、反向、不同玩家并发访问，核查同一版本内及版本之间的差异。
2. **内容层**　逐坐标比较组合楼模板、物理占地、旋转、共享根、单体模板、楼层、地下室、选定部件与有效道路。用固定坐标和稳定字段排序后比较，先检查摘要，再定位第一个差异。不能用“总栋数相近”代替逐格检查。
3. **实景层**　分开执行 `/lostcities districtmap 128`、`/lostcities roadmap 128` 和 `/lostcities debug`。道路图使用预览，桥面和实际建筑必须在游戏里观察。记录同一视角的截图，检查水岸、边界、跨块拼接、窗户朝向、入口、楼梯、桥头和地形接缝。抽查编辑模式记录、事件取消和外部建筑替换。对比方块时固定生成后的时点，排除时间戳、实体 UUID 等易变字段，独立记录会生长的植被。
4. **生命周期**　先冷查询再生成，另建同种子世界先生成后查询。比较高速悬挂任务、地图任务取消、预览刷新、切换同名维度的不同种子世界、重启后继续探索和缓存淘汰后的结果。若基线自己存在顺序差异，先定位最早产生差异的阶段并备案，禁止扩大差异范围。

### 8.3 合并与回退

- 每批单独提交，先运行 `.\gradlew.bat compileJava`，交付候选包再运行 `.\gradlew.bat build`。涉及 API 的批次另查独立包依赖。按 [AGENTS.md](../AGENTS.md) 同批维护开发文档、实际行为说明和需要的更新日志。编译与静态检查不能替代人工游戏验收。
- 任何新增的稳定字段差异、整栋破裂、锁循环、错误日志、旧维度任务继续写入或跨世界污染，都应阻止该批进入下一阶段。收集种子、坐标、查询顺序、缓存状态与线程转储，回到上一个已验收包和对应资源，在新世界重新对照。
- 仅限容策略不达标时，撤回该策略，保留已验证的状态隔离。历史模式清理失败时单独恢复该批配置和分支。回退使用已留存的包及资源，避免用另一版本续写对照世界。不要长期保留多套重构前后的并行实现。
- V5.2 开始前应能独立替换普通城市贡献计算，确认不经道路、组合楼或最终建筑回查。固定半径实现应通过上述对照，且同一结果在缓存失效和重启后可复现。未完成的独立治理项记录影响范围及负责人，涉及正确性或生命周期的未决问题先处理。

## 9. 相关资料

- [V5 选址、碎片治理及既有同种子数据](afterfall_city_planning_v5.md)
- [路网与生成线程约束](development.md#parallel-world-generation) 和 [V4.5 支路及桥梁样本](afterfall_roads_v4.md)
- [单体与组合楼临街、旋转规则](afterfall_building_placement.md) 和 [特殊园区与查询接口](afterfall_custom_zones_v2.md)
- [实际配置与测试资源覆盖](afterfall_user_guide.md) 和 [参数文档](profile_options.md)
