# AfterFall 定版后的性能优化计划

**状态**　原始基线为 `afterfall.25`。`afterfall.26` 已先行完成 P2，适用于所有预设。尚无完整游戏的分阶段耗时、锁等待或 GC 基线，以下优先级可随实测调整。

**下一批建议**　基于 `.26` 测量新区块首次生成，再单独处理写入缓冲的重复分配。随后用录制结果决定是否优化边界修复、调色板或缓存。现有生成顺序可以容纳这些改动，无需先完成[整套架构重构](afterfall_architecture_refactor.md)。

## 1. 定版基线（afterfall.25）

| 项目 | 本次核对到的值 |
| --- | --- |
| 工程与实例 | Forge 1.20.1、Java 17，工程提交 `e2b0ebef`，实例 Jar 的 SHA-256 为 `711F1F18F7E9EE785BEA9C10C4CDA79BB217F27D743BE6A06E57D0D79F960CA7` |
| 主场景 | 种子 `-8354296758644124699`，`afterfall:city`，`af_city`，`afterfall:metro`，自适应路网 V4.5，城际高速 V1，铁路启用 |
| 地形 | 实例维度类型为 `minecraft:overworld`，噪声设置高度 384，最低 Y 为 −64。城市筛选高度为 67，地坪基准为 66。高度采样间距 1，`optimizedHeightmap=false` |
| 建筑 | 郊区 8 种住宅各有普通权重 2 和强制临街权重 4，12 种绿地各 2。组合住宅各 3，每 10×10 区块抽 1～5 个候选，每个有效候选最多尝试 64 次，风格覆盖率 0.8，`BLOCK_ALL` |
| 其他开关 | 大小爆炸、藤蔓生成、废墟概率均为 0。编辑模式关闭。样本世界服务端配置为 `cacheCleanupSeconds=300`、`todoQueueSize=20`。每次建世界要复核生效值 |

对照组使用相同的实例资源。实例的 `kubejs/data` 与 `AfterFall-City` 正式工程有差异，特别是测试城区风格和郊区建筑池。记录生效的 profile、两类风格、建筑资源、其他模组与 JVM 参数。实例装有 C2ME 与 ModernFix，应记录实际启用项和工作线程数。旧的 50 次选址配置和早期路网版本只作历史参考。

## 2. 先定位玩家感受到的慢

| 场景 | 优先观察 | 排查入口 |
| --- | --- | --- |
| 第一次进城市、快速探索新区块 | 新完成区块数/秒、首批可见时间、生成 P95/P99、每块分配 | 生成入口排队、地形采样、组合楼、写入和收尾 |
| 多人并发探索 | 按相邻和远距离分组，比较等待时间与 CPU 时间 | 邻域锁、维度锁、阶段锁、高度与高速规划在途任务 |
| 已生成区块回访、原地停留 | 服务端 MSPT、任务积压、客户端帧时间分别看 | 区块载入、方块实体、延迟任务、其他模组和渲染。核实此时有多少新生成调用 |
| 长时间探索后周期性卡顿或堆增长 | 每轮清理耗时、每万区块新增条目、GC 后存活堆、退服后引用 | 定时缓存、静态规划表、持久化枢纽、工作线程保留对象 |
| 启动、资源重载、地图导出 | 单独计时，区分首次和重复 | [注册表加载](../src/main/java/mcjty/lostcities/worldgen/lost/cityassets/AssetRegistries.java#L53)、[地图任务](../src/main/java/mcjty/lostcities/commands/CommandDistrictMap.java#L123)。不要在冷生成基线前导图 |

### 关键调用关系

1. [LostCityFeature](../src/main/java/mcjty/lostcities/worldgen/LostCityFeature.java#L84) 获取生命周期读锁，再按固定顺序锁住当前区块及周围八块对应的条带。锁内包括规划、写入和收尾。跨区块形状更新与边界清理依赖这个保护。
2. [LostCityTerrainFeature.generate](../src/main/java/mcjty/lostcities/worldgen/LostCityTerrainFeature.java#L210) 开启生成上下文，初始化写入缓冲，请求高度和楼栋信息。[ChunkPlanner](../src/main/java/mcjty/lostcities/worldgen/plan/ChunkPlanner.java#L40) 将高速、区块特征、楼栋结果分阶段按需计算。未知结构避让结果可能被重新计算。
3. 城区内先确定组合楼和道路，再抽取单栋与朝向。普通地块仍可能做坡面衔接、桥梁、高速和散布建筑。城市外区块同样进入主生成与收尾流程。
4. [部件铺设](../src/main/java/mcjty/lostcities/worldgen/LostCityTerrainFeature.java#L1402) 逐列处理调色板、旋转、家具和待办，经 [ChunkDriver](../src/main/java/mcjty/lostcities/worldgen/ChunkDriver.java#L243) 更新邻接形状并批量提交。末尾修正火把、提交写入并执行 [ChunkFixer](../src/main/java/mcjty/lostcities/worldgen/ChunkFixer.java#L56)。另有 [GlobalTodo](../src/main/java/mcjty/lostcities/worldgen/GlobalTodo.java#L49) 在服务端世界 tick 末尾执行。

## 3. 首批工作

### P0　建立可比较的测量基线

[现有统计](../src/main/java/mcjty/lostcities/varia/Statistics.java#L16) 记录最近 100 次毫秒耗时。未满 100 次也除以 100，且先执行整数除法。最小值和最大值累计整个统计对象的生命周期。计时从进入 `generate` 开始，漏掉前面的锁等待，也不包含之后的世界 tick 任务。现有 `/lostcities stats` 可以辅助诊断，无法直接提供验收所需的分位数。

- 先用未修改的发行包录制 JFR，关注执行采样、分配样本、GC、监视器阻塞与线程停放。用调用栈区分邻域排队、计算和等待其他任务。独立记录服务端 MSPT、区块完成量和客户端帧时间。
- 如果采样不能解释长尾，再做默认关闭的轻量统计。分别在锁前、锁后、释放前计时，记录高度、规划、地形、建筑铺设、缓冲提交、边界修复。入口墙钟耗时和各层子调用分别展示，避免重复相加。
- 采用纳秒差值、有效样本数、固定桶直方图及线程局部聚合。按维度和少数场景分组，区分实生成、预览、导图和编辑。汇总失败、重算、区段分配和候选尝试次数。避免逐方块计时或逐区块打印日志。单独比较统计开关开销。

**统一计量口径**　整包吞吐按固定区域内首次达到 `FULL` 的唯一区块数除以耗时，剔除预生成和从磁盘重载的区块。模组内另计成功的 `generate` 调用次数和每次分配量。[入口](../src/main/java/mcjty/lostcities/worldgen/LostCityFeature.java#L49) 捕获生成异常后仍可能返回成功，需单列异常并判定该轮无效。JFR 分配采样用于定位来源，精确核算数组批次时用分配计数器。若卡顿能在无新生成的回访中复现，优先排查第 4 节的世界 tick、实体及渲染。

### P1　减少方块写入缓冲分配

**证据最强，建议第一个独立优化。** [绑定区块](../src/main/java/mcjty/lostcities/worldgen/ChunkDriver.java#L33) 时新建 `SectionCache`，构造时调用 [clear](../src/main/java/mcjty/lostcities/worldgen/ChunkDriver.java#L562) 为每个区段创建一个 `S` 和 4,096 槽的引用数组。[每次提交](../src/main/java/mcjty/lostcities/worldgen/ChunkDriver.java#L43) 后再次整批创建。线程虽会复用 [driver](../src/main/java/mcjty/lostcities/worldgen/GenerationContext.java#L142)，下次绑定仍会重建区段缓存。

本机 JDK 17.0.12、压缩对象指针开启，直接调用发行包 `ChunkDriver$S` 构造器。用方法句柄连续填充预分配的 24 槽容器，保留结果引用，预热 120 批后，每轮用 `ThreadMXBean.getThreadAllocatedBytes` 统计 128 批的线程分配增量，5 轮均为 **394,176 字节/批**。常规 384 格高、仅最终提交一次的路径按两批推算约 **770 KiB/区块**。其中末次提交后的一批约 385 KiB。这是分配量估计，未计其他对象，不代表常驻内存、GC 暂停或生成提速。

1. 先区分中间提交和最后提交。[主流程](../src/main/java/mcjty/lostcities/worldgen/LostCityTerrainFeature.java#L285) 最后提交后立即恢复上层驱动状态。通常这里解绑时只清空世界和区块引用，空缓冲仍留在线程上，直到下一次绑定。建议在最后提交后直接释放缓存引用，避免再造整套空缓冲。保留 [parts2 中间提交](../src/main/java/mcjty/lostcities/worldgen/LostCityTerrainFeature.java#L1838) 后重新读取已写入世界的语义。检查球形世界、编辑驱动、异常退出和嵌套上下文。区段访问资源在异常时也要释放。
2. 若分配仍明显，按首次访问延迟创建区段，只复位用过的区段。保留空槽、显式写空气、读取后缓存、条件范围填充和高度回扫的区别。先保持原有提交顺序及 `isEmpty` 行为。
3. 只有进一步测量支持时，才试每线程限额复用。评估工作线程数乘以单线程高水位的驻留成本。禁止复用世界、区块、方块实体或未清零状态。

**验收**　常规单次提交路径从两批变为一批，单独核对区段数组分配、GC 和 P95。比较四种高度图、地下室、跨区块拼装、家具 NBT、附加部件和编辑回退。

### P2 退役原生做旧与爆炸

**已在 `afterfall.26` 实施。** 所有预设都移除了原生损毁、碎片、截楼、碎石、随机街边树叶和墙面藤蔓。今后用[加权调色板、建筑和部件变体](afterfall_building_placement.md#建筑做旧)表达做旧。已生成区块不会修复。退役参数、事件和 API 行为见[预设说明](profile_options.md#retired-profile-fields)。

- 原先 `af_city` 的两种爆炸概率均为零，伤害区域首次构建仍遍历 7×7 共 49 个位置。碎片阶段另查八邻。现在两条调用路径均已删除。生成器不再处理临街树叶的逐列探地，也不再编译、复制调色板损毁映射。
- [建筑抽签](../src/main/java/mcjty/lostcities/worldgen/lost/BuildingInfo.java#L1129)保留截断高度和概率原本占用的两次抽取，子楼继承路径不增加抽取。[浮岛地基](../src/main/java/mcjty/lostcities/worldgen/LostCityTerrainFeature.java#L107)保留旧噪声序列位置。普通维度不再构造这几组噪声。每套生成缓冲减少三份 256 格 `double` 数组，共 6 KiB 元素空间。
- [提交后修复](../src/main/java/mcjty/lostcities/worldgen/ChunkFixer.java#L56)仍执行原来的区块回调及邻接藤蔓检查。保留公园、模板内植物、结构避让、照明和战利品处理。游戏过程中的爆炸不受影响。

**同种子离线核验**　使用第 1 节种子及第 5 节窗口，在内存中按工程映射加载两版发行包。18 份实例预设去除 21 个退役字段后，导出内容逐项一致。旧 `setRuinChance` 调用不会改变新预设。 两版发行包内的 362 份资源、路网、分区与城际高速包的类文件分别一致。公开损毁查询、事件与预设接口的签名未变。

对 125,750 个区块坐标，旧版正序、新版逆序，调用各自的建筑随机源。按坐标序号模拟 0～42 次前置抽取，按构造器字节码核对调色板创建后的三次抽取，再比较后续 16 次抽取和 128 个调色板索引的逐区块摘要，未发现差异。额外每隔 10 个区块抽取浮岛样本，1,275 个区块的 326,400 个地基噪声值逐一一致。此检查覆盖随机序列和地基噪声，未运行完整 Forge 世界或测量实际生成提速。

**实机验收**　在 `af_city` 新区块核对楼层、门洞、街边绿地、跨区块拼装和临街朝向。再用旧 `ancient` 或 `biosphere` 配置核查停止截楼、损毁和藤蔓附着的预期变化。移除邻居查询可能改变首次规划和事件触发时机，需要按相反探索顺序复查地块边界。

### P3　仅在必要区段检查边界藤蔓

[边界修复](../src/main/java/mcjty/lostcities/worldgen/ChunkFixer.java#L23) 扫描 18×4 + 14×4 共 128 列，每列从表面向下扫至世界底部。若所有起点均为 Y=67 且下界为 −64，一次会查询 16,896 个方块。该数字只是示例。移除主动生成藤蔓后，原版或其他模组的藤蔓仍可能失去支撑。

先统计实际列数、访问格数、含藤蔓区段与清除数。若占用明显，尝试用 `LevelChunkSection.maybeHas` 和原有 `instanceof VineBlock` 规则排除确定无藤蔓的区段。仅在本次修复内复用可靠的否定结果。保留原列顺序、自上而下的生存检查、边界两侧、既有区块可见范围及变更后重新核查。无法保证结果时走原路径，避免强制加载相邻区块。

## 4. 按测量结果排队的工作

| 候选 | 重点证据与触发条件 | 首选动作与风险 |
| --- | --- | --- |
| 调色板与精装部件 | [computePalette](../src/main/java/mcjty/lostcities/worldgen/LostCityTerrainFeature.java#L1517) 合并局部调色板会复制两张映射。[CompiledPalette](../src/main/java/mcjty/lostcities/worldgen/lost/cityassets/CompiledPalette.java#L42) 为每个随机条目展开 128 槽。实例 afterfall 命名空间的 500 份部件文件共含 3,891 条随机表，数量仅表示资源规模 | 先量实际重复编译次数。尝试按资源生命周期复用不可变权重表，保留局部覆盖、别名、特殊信息和逐格随机抽取。已有竖切片和单栋旋转缓存，避免再存全部最终结果 |
| 形状更新和家具 | `ChunkDriver.correct` 对单次写入查询当前区块并处理四邻。记录区域查找、形状回调、方块实体和待办分布 | 优先复用已确认属于当前坐标的区块引用。保留邻块自身的更新，即使放置普通方块也可能改变隔壁围墙、楼梯或模组家具 |
| 组合楼与路网 | [MultiChunk](../src/main/java/mcjty/lostcities/worldgen/lost/MultiChunk.java#L83) 在网格首次计算时统计 100 格风格，候选和重试可能反复检查相同位置。[道路预览](../src/main/java/mcjty/lostcities/worldgen/lost/MultiFrontage.java#L32) 已在网格内复用 | 记录每栋实际尝试次数、失败原因和重复查格数。若高，按需复用稳定的单格信息。占地、地坪、入口、地下室和临时结构判断仍按候选处理，保持随机数顺序与 64 次预算 |
| 高度与选址 | [高度查询](../src/main/java/mcjty/lostcities/worldgen/LostCityTerrainFeature.java#L702) 已合并在途采样。[中心](../src/main/java/mcjty/lostcities/worldgen/district/LocalCityCenters.java#L40)、分区、园区、道路均已有缓存 | 分开记录真实采样次数、命中率、等待和淘汰。先减少同输入重复访问，不放大采样步长，不改变山水过滤、局部迁移和孤岛判定 |
| 长时间内存与尖峰 | [TimedCache](../src/main/java/mcjty/lostcities/varia/TimedCache.java#L118) 由访问者触发全表清理。300 秒有效期下，检查间隔约 150 秒，取决于访问。铁路、散布建筑、组合楼结构决定另有静态表 | 先记录清理耗时、活跃条目和每万区块增长。若尖峰重合，试有预算的分批扫描，保持过期检查和使用中保护。铁路禁用回写、结构决定、跨区块散布计划均需证明可重算后再限容 |
| 并发和城际高速 | [邻域锁](../src/main/java/mcjty/lostcities/worldgen/LostCityFeature.java#L106)、[维度共享锁](../src/main/java/mcjty/lostcities/worldgen/lost/BuildingInfo.java#L800)、[阶段锁](../src/main/java/mcjty/lostcities/worldgen/plan/ChunkPlan.java#L12) 与 [高速等待](../src/main/java/mcjty/lostcities/worldgen/highway/HighwayPlanningService.java#L42) 分开采样 | 同维度偏移 (1, −31) 的两个 3×3 邻域会命中完全相同的锁条带，因为[散列](../src/main/java/mcjty/lostcities/worldgen/LostCityFeature.java#L137)的坐标项相差 31×1−31=0。可与偏移 (5, −30) 的一组对照，先核实对照组条带无交集。只有实测等待明显才改善散列。保留排序加锁与邻区写保护，城际高速只测等待和缓存 |
| 服务端与客户端 | [世界 tick](../src/main/java/mcjty/lostcities/setup/ForgeEventHandlers.java#L179) 处理延迟任务，注册表有已加载判断。地图分批执行。已建城区若仍掉帧，分别采样客户端渲染和服务端实体、方块实体、队列年龄 | 只有确认任务积压或某类回调占时才处理。不要直接提高每 tick 上限或把客户端渲染成本算进路网规划 |

## 5. 批次安排与交付门槛

| 批次 | 静态预估收益 / 风险 | 开发估计 |
| --- | --- | ---: |
| P0 测量 | 直接收益极低，定位价值高 / 低 | 0.5～1.5 人日 |
| P1 最终提交释放，按需分配另验 | 分配量收益高，端到端待测 / 中 | 1～2 人日 |
| P2 原生做旧与爆炸退役 | 预计中等，依赖生成范围与缓存命中 / 全局行为变化见上文 | `.26` 已完成 |
| P3 边界扫描 | 若无藤蔓区段占比高，预计中等 / 中 | 1～2 人日 |

剩余首轮工作为 P0 和 P1，约 1.5～3.5 人日，另计整合包实机验收。每批单独提交、单独回退。P3 及后续按瓶颈决定，避免同时更改锁、缓存生命周期与规划规则。

1. **固定环境。** 相同 JVM、堆、工作线程、视距、模拟距离和资源，先重复基线确认波动。每版用独立新世界或同一份未探索区域的副本。先测冷启动，再测等量预热后的持续探索。每场景至少 3 组交错配对，样本过少时标记 P99 不稳定。
2. **分场景。** 复用原种子区块 X −98～151、Z −429～73 的规划窗口，仅作坐标回归。实景另按荒野过渡、核心高楼、精装郊区、园区、河岸桥梁分组，覆盖单人直线探索、相邻与远距离并发、回访、重登、切换世界。长测至少 15 分钟，含扩图、停留、再次扩图。记录总完成数和各类区块占比。
3. **生成等价。** 同种子比较城市中心、分区、道路与桥梁、模板 ID、入口、旋转、楼层、临街与重复、绿地、方块状态、方块实体 NBT、四种高度图及延迟任务收尾。检查负坐标、反向探索、组合楼接缝和边界藤蔓。先记录基线本身的顺序差异。除已明确退役的原生做旧效果外，新增差异定位到首个坐标，未解释前暂停合并。最终在游戏内人工目测。
4. **收益门槛。** 主要指标的改善须超过同版波动。内存优化可按每块分配下降验收，同时保证吞吐和长尾稳定。沿用[已有评审建议](afterfall_architecture_refactor.md#72-测量设计)，吞吐下降或生成、MSPT P95 恶化超过 5% 且超出波动时暂停，P99 反复恶化超过 10% 时追查。阈值是评审起点，不是已达成的结果。

每批保留版本、资源哈希、路线和顺序、样本数、完成区块/秒、入口与生成体 P50/P95/P99、MSPT、每块分配、GC 暂停、缓存清理、首个差异坐标、录制路径和合并决定。若某场景没有目标瓶颈，停止该方向开发。
