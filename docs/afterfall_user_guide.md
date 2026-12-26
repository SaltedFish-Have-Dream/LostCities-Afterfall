# Lost Cities · AfterFall 新增功能使用说明

适用版本为 Minecraft 1.20.1、Forge、Java 17，LC 分支版本为 `1.20-7.5.13-afterfall.25`。下文数值取自 AfterFall 城市维度配置，其他整合包可自行调整。城市规划 V5.1.1、路网 V4.5、特殊园区 V2.1 和建筑放置 V1.2.1 分别独立编号。

| 想做什么 | 从哪里开始 |
| --- | --- |
| 进游戏看分区、路网和建筑入口 | [快速检查](#快速检查) |
| 找到配置，区分正式资源与测试覆盖 | [配置入口](#配置入口) |
| 调整城市规模、分区和郊区形状 | [城市与城区](#城市与城区) |
| 增加工业区、军事区一类的园区，或让脚本识别区域 | [特殊园区与脚本](#特殊园区与脚本) |
| 调整街区、桥梁和道路保护 | [路网与桥梁](#路网与桥梁) |
| 配置权重、建筑旋转和指定入口 | [建筑放置](#建筑放置) |
| 发布修改并排查问题 | [部署与验收](#部署与验收) |

## 快速检查

使用已加载 AfterFall 资源的实例，新建允许命令的测试世界，进入 `afterfall:city`。站在建筑占地内执行第一条命令，再按需依次导出两张图。

| 命令 | 用途 | 权限与结果 |
| --- | --- | --- |
| `/lostcities debug` | 查看脚下区块的分区、道路和建筑信息。检查组合楼时关注旋转、子块映射、临街结果和入口坐标 | 权限等级 0，在游戏内查看 |
| `/lostcities districtmap 128` | 以玩家为中心导出分区规划图 | 权限等级 2，服务端游戏目录 `lostcities/districtmaps/` |
| `/lostcities roadmap 128` | 导出同一范围的道路规划图 | 权限等级 2，服务端游戏目录 `lostcities/roadmaps/` |

导出半径单位为区块，可填 1～128。一次等待一个任务完成，保持位置不变方便对照。单人游戏在实例目录找 PNG，联机时到服务端查找。道路图不绘制实际跨水桥面，桥梁需要到河岸检查。

**彩色测试包图例**仅用于当前测试资源。青、黄、白、棕红分别代表核心区、高密度区、住宅区、郊区。住宅区还混入了精装住宅。导出图的配色独立，不能直接套用屋顶颜色。

| 屋顶箭头 | 含义 | 应该看到什么 |
| --- | --- | --- |
| 黑色 | 单区块，优先临街 | 有合格道路时朝向道路，内街深处可朝其他方向 |
| 紫红色 | 单区块，强制临街 | 箭头正前方紧邻合格道路 |
| 蓝色 | 多区块，优先临街 | 检查整条正面，允许未匹配后保留原址 |
| 橙色 | 多区块，强制指定入口临街 | 箭头所在子块的正前方必须有合格道路 |

## 配置入口

`afterfall.25` 已移除闲置的预设同步通道与玩家出生标记。联机时请同步更新客户端和服务端。原有雾色、地平线及三项未生效的球体设置已从[预设选项](profile_options.md#retired-profile-fields)移除。编辑模式使用新生成的区块，旧旋转记录不再支持。

以下路径相对于游戏实例目录。先检查 `config/lostcities/common.toml` 的 `dimensionsWithProfiles` 列表中是否包含 `"afterfall:city=af_city"`，保留其他维度的条目。再打开 `config/lostcities/profiles/af_city.json` 核对下表。点号表示 JSON 层级。

| 字段 | 当前值 | 用途 |
| --- | --- | --- |
| `cities.districtProfile` | `afterfall:metro` | 选择分区方案 |
| `lostcity.worldStyle` | `afterfall:city` | 选择世界风格和组合楼选址参数 |
| `lostcity.streetGenerationMode` | `ADAPTIVE_GRID_V4_5` | 城内自适应路网，新维度生效 |
| `lostcity.highwayGenerationMode` | `INTERCITY_NETWORK_V1` | 独立的城际高速网络 |
| `lostcity.multiBuildingStreetConflict` | `BLOCK_ALL` | 保护城内各级道路 |

从 `afterfall.24` 起，`lostcity.streetGenerationMode` 只接受 `LEGACY`（原版 LC 街道）、`HIERARCHICAL_GRID_V1`（模组默认）和 `ADAPTIVE_GRID_V4_5`（AfterFall）。引用 V3 至 V4.4.2 的预设会报错。请在资源工程的源预设中选用现行模式，重新构建并部署。旧维度若保存了已移除的模式，会记录错误并回退到 `LEGACY`，新区块可能出现接缝。建议使用新世界。

资源 ID 中冒号前为命名空间。例如 `afterfall:metro` 对应 `kubejs/data/afterfall/lostcities/districtprofiles/metro.json`。下文资源短路径均相对于 `kubejs/data/<命名空间>/lostcities/`。

- **正式源文件**位于独立资源工程 `AfterFall-City/`。`03-CityGeneration/` 管理配置和分区，`04-Roads/` 管理道路资源，`05-Buildings/<类别>/<编号>/` 放已验收的建筑资源。编辑对应模块里的 `config/` 或 `data/`。
- **运行目录**使用实例的 `config/` 和 `kubejs/data/`。手改这里的内容可能在下次部署时被覆盖。
- **测试覆盖**使用 `afterfall_test` 命名空间。即使 `districtProfile` 仍为 `afterfall:metro`，只要 `metro.json` 的 `styles` 指向 `afterfall_test:*`，普通城区就会使用测试风格。切回正式资源时同时核对风格引用和资源文件。

### 桥面标线朝向

从 afterfall.20 起，普通桥、廊桥和主干道桥沿东西向使用原模板，沿南北向交换 X、Z 坐标时同步交换 lostcities:rotatable 标签内方块的水平 facing（南与东互换，北与西互换）。新区块中检查双黄线和白边线是否顺桥连续。已生成的桥面保持原状。

## 城市与城区

### 调整城市规模

`af_city.json` 的 `cities` 控制普通城市。`cityChance = 0.0015` 控制候选中心出现的概率，`cityMinRadius = 320`、`cityMaxRadius = 448` 对应 320～447 **方块**的基础半径。多个中心的影响随距离衰减并叠加，结合高度和群系条件，城市因子超过 `cityThreshold = 0.1` 的位置可进入城区。相邻城市因此可以融合。

当前 `cityMinHeight` 和 `cityMaxHeight` 都是 67，使用 LC 的地形采样高度。`lostcity.groundLevel = 66` 控制城市基准地面。不要拿玩家当前位置的 Y 值直接判断区块能否生成。

`worldstyles/city.json` 的 `citybiomemultipliers` 将 `#afterfall:city_excluded` 的倍率设为 0。名单在 `kubejs/data/afterfall/tags/worldgen/biome/city_excluded.json`。迁移后的落点仍需满足高度和群系条件。

### 局部迁移与小片区降级

城市维度的 `afterfall:metro` 默认启用 [V5.0 局部迁移和 V5.1.1 分级降密](afterfall_city_planning_v5.md)。普通中心最多移动 8 区块，保留原半径。附近没有合格地形时仍沿用原址。

核心区与高密度区合并判断连通性。只有不足 16 区块、没有完整 3×3 地块且没有有效中心的小片区才降级。整片只要有一边接着可建的普通住宅区，就沿用公寓。其余孤立片区使用郊区的低层住宅和绿地，组合楼不能跨入。斜角相接不算连通，山地水域不会补楼。用 `/lostcities debug` 查看主导中心原址、新址和降级原因。

三个布尔开关均位于分区数据包 `districtprofiles/metro.json` 顶层。将 `relocateCenters` 设为 `false` 保留原址，将 `reduceFragments` 设为 `false` 关闭全部降级。只关闭 `suburbanFragments` 则恢复 V5.1 的统一住宅降级。修改后重启，使用同种子的新世界验收。旧建筑不会重建，原世界边缘可能出现接缝。

### 调整分区和郊区形状

在 `districtprofiles/metro.json` 中保持 `enabled = true`，确认 `dimension` 与目标维度一致。普通分区按单独影响最强的中心计算相对距离。当前 `radiusBreaks` 为 `[0.25, 0.45, 0.75]`，下表为重分配前的大致范围。

| 分区 | 风格键 | 距中心占半径比例 | 当前特质 |
| --- | --- | --- | --- |
| 核心区 | `core` | 0～25% | `commercial`、`high_danger` |
| 高密度区 | `dense` | 25～45% | `crowded` |
| 住宅区 | `residential` | 45～75% | `residential` |
| 郊区 | `suburb` | 外侧 25% | `suburban` |

- **调整城区宽度**时保持三个分界值递增。它们表示距离比例，不能当作面积占比。`styles` 可按 `biomeTag` 指定气候风格，缺项回退到 `default`，再由 LC 原有风格兜底。
- **让郊区成片**时调整 `suburbRedistribution`，范围 0～1，0 关闭，当前定型值为 **0.85**。它在住宅区与郊区之间局部重分配，尽量维持总体面积。0.85 表示调整强度，无法保证每座城市面积完全相同。
- **避免融合处夹一圈郊区**时查看 `suburbSuppression`。当前至少 2 个中心参与且总影响达到 0.5 时，符合条件的郊区会转为住宅区。

## 特殊园区与脚本

工业区和军事区独立选址，避开普通城市。园区允许自然留白，主干道可穿过，组合楼不能跨越园区实例边界。 从 `afterfall.25` 起只支持共享权重网格。分区配置必填 `specialZones`，用 `[]` 关闭园区。非空列表还需设置 `specialZoneSettings`。

| 资源 ID | 权重 | 基础半径（方块） | 特质 |
| --- | ---: | --- | --- |
| `afterfall:industrial` | 60 | 96～191 | `pollution` |
| `afterfall:military` | 40 | 80～143 | `military`、`high_danger` |

`metro.json` 中的 `specialZoneSettings.spacing = 40` 表示共享网格边长为 40 区块。`chance = 1.0` 表示每格都尝试。每格先按权重选一种园区，再尝试最多 16 个候选位置。全部失败时该格留空，不改抽其他类型。因此 60∶40 只决定抽取机会。

**新增园区**时复制 `specialzones/industrial.json`，修改文件名、`cityStyle`、正整数 `weight`、`minRadius`、`maxRadius`、`color` 和 `traits`，确认 `enabled` 已开启。半径上限不含端点，`maxRadius` 不得超过 `spacing × 8`。在 `metro.json` 的 `specialZones` 数组追加新 ID，保留已有条目，并确认对应 `citystyles/` 资源存在。

**KubeJS 查询示例**可放进已有服务端主线程回调，传入 `ServerLevel` 和方块坐标 `BlockPos`。

```js
const ZoneAPI = Java.loadClass('mcjty.lostcities.api.ZoneAPI')

function inspectArea(level, pos) {
  return {
    id: ZoneAPI.getZoneId(level, pos),
    traits: ZoneAPI.getTraits(level, pos),
    military: ZoneAPI.hasTrait(level, pos, 'military')
  }
}
```

查询读取规划归属，不请求加载区块。无分区维度返回空 ID 和空特质集合。特质区分大小写，污染、危险度等玩法效果需要由脚本或其他模组实现。

## 路网与桥梁

以下字段均位于 `af_city.json` 的 `lostcity` 对象。道路先规划，再给建筑分配可用地块。

| 字段 | 当前值 | 调整效果 |
| --- | ---: | --- |
| `adaptivePrimarySpacing` | 12 | 主干道基准间距，单位为区块 |
| `adaptiveMinBlockWidth` | 4 | V4.5 按 `max(5, 配置值)` 执行，当前有效下限为 5 |
| `adaptiveBranchChance` | 0.55 | 每个末级地块尝试规划一次支路的概率，允许留空 |
| `adaptiveBranchMaxLength` | 6 | 尽头路只选 3～4 格。设为小于 `tertiaryRoadMinLength` 时关闭所有支路 |
| `adaptiveThroughMaxLength` | 10 | 直穿支路上限，单位为区块 |
| `adaptiveBendMaxLength` | 14 | L 形支路两臂合计上限，拐角只计一次。净宽 5 时至少需要 11 格 |
| `plannedPrimaryBridgeChance` | 1.0 | 合格主干道桥位的尝试概率 |
| `plannedPrimaryBridgeMaxLength` | 12 | 主干道桥最大跨水区块数 |
| `plannedSecondaryBridgeMaxLength` | 5 | 次干道桥最大跨水区块数，范围 0～6，0 关闭 |

**5×5 指围合街区内部的净宽和净深**，道路本身不计入。地形边缘、局部不规则弯折、断头路和城际高速仍可能留下窄地块。该规则也不保证能放下任意 5×5 建筑。

次干道优先补短桥，每个主干道街区最多规划一座，避开邻近主桥和容易形成小环路的位置。遇水未搭桥时先看跨度、两岸接入条件和附近已有桥梁。

[V4.5 支路](afterfall_roads_v4.md)在普通城区的主次路和桥梁定案后选址。支路优先接入次干道直段，至少服务两处原本不临街的同层地块。站在内街执行 `/lostcities debug`，检查日志中的 `effectivePlannedRoadType` 和 `tertiaryPlanning`。原始几何的 `tertiarySegment` 为空是正常现象。维度已保存的路网模式优先，比较新旧布局请新建世界。

`multiBuildingStreetConflict` 当前选用 `BLOCK_ALL`，组合楼不能覆盖主干道、次干道或支路。`OVERRIDE_MINOR` 允许覆盖次干道和支路，`OVERRIDE_ALL` 还允许覆盖主干道。希望增加大型建筑时建议先检查选址预算和临街要求，保留道路保护。

## 建筑放置

### 配置候选池和权重

在 `citystyles/<风格>.json` 中，单栋使用 `selectors.buildings`，组合楼使用 `selectors.multibuildings`。`factor` 是同一池内的相对权重。两个合格候选权重为 3 和 1 时，抽取机会约为 3∶1。继承风格会追加候选，排查时也要看父风格。

组合楼还有独立的选址预算。当前 `worldstyles/city.json` 的 `multisettings` 使用 `areasize = 10`、`minimum = 1`、`maximum = 5`、`attempts = 50`、`correctstylefactor = 0.8`。实际落地数量还受连续空地、风格匹配、道路和入口限制。单纯提高 `buildingchance` 主要影响单栋。

### 单区块建筑

把以下字段合并到 `buildings/<建筑名>.json` 顶层，保留原有楼层、部件和材料配置。示例适用于自带北侧大门、必须紧邻次干道或主干道的商店。

```json
{
  "allowDoors": false,
  "placement": {
    "front": "north",
    "street": "required",
    "minRoadType": "secondary"
  }
}
```

| 字段 | 可选值与默认行为 |
| --- | --- |
| `front` | 母版正面，默认 `north`（−Z），另有 `east`（+X）、`south`（+Z）、`west`（−X） |
| `street` | 默认 `none` 无要求，`preferred` 优先临街，`required` 必须临街 |
| `minRoadType` | 最低道路等级，从低到高为 `tertiary`（默认，支路）、`secondary`（次干道）、`primary`（主干道） |

临街检查同层共边道路，斜角接触无效。有多个合格方向时优先较高等级。单栋使用 `preferred` 且无路时按种子确定朝向。`required` 无路时排除该候选，建议同一风格保留可在街区内部生成的普通住宅。

### 多区块建筑与指定入口

整栋规则写在 `multibuildings/<组合名>.json` 顶层。自然选址时忽略子楼各自的 `placement`，整栋共用一个转角。预设城市保留原方向，散布建筑沿用原有规则。

以下为 2×3 母版，请把六个示例 ID 换成实际子楼 ID，并把组合名加入对应风格的组合楼候选池。

```json
{
  "dimx": 2,
  "dimz": 3,
  "buildings": [
    ["example:nw", "example:w", "example:sw"],
    ["example:ne", "example:e", "example:se"]
  ],
  "allowRotation": true,
  "placement": {
    "front": "north",
    "street": "required",
    "minRoadType": "secondary",
    "entrance": { "x": 1, "z": 0 }
  }
}
```

`buildings[x][z]` 的外层沿 X，内层沿 Z。西北角为 `(0,0)`，每格代表一个区块。示例入口在东北角，朝北。

```text
           北 ↑
          x=0   x=1
z=0        nw    ne ↑ 入口
z=1         w     e
z=2        sw    se
```

- `allowRotation` 默认关闭，此时只能按母版方向寻找位置。开启后整栋一起转，顺时针旋转 90° 后占地为 3×2，入口位于新占地的 `(2,1)`，检查东侧 `(3,1)`。只有 `(3,0)` 有路仍不合格。
- `entrance` 使用母版内的零基整数坐标，必须落在 `front` 所指边界。省略时，正面任一子块临街即可。普通公寓建议用 `preferred`，必须从道路进入的车库可用 `required` 加指定入口。
- 选址先保留合法占地，再先处理强制临街、后处理优先临街。优先在原地转向，必要时有限换址。仍未匹配时，`preferred` 保留原址，`required` 释放占地。
- 母版 `(0,0)` 子楼统筹楼层、地下室和调色板。各子楼的对应楼层变体应保持数量和顺序一致。检查 16×16 部件接缝、楼梯、屋顶和家具方向。自定义方块实体 NBT 保持原值，灯具和电线连接数据不作专门重写。

## 部署与验收

1. 保存并退出游戏，备份存档和需要保留的测试覆盖。在 `AfterFall-City` 目录运行 `.\city.ps1 verify`，先看运行文件与正式源的差异。若要保留彩色测试环境，先做好隔离，避免正式部署覆盖测试引用。
2. 修改正式源文件后，按下列顺序执行。`build` 可用于预览产物，`deploy` 自带构建。验证失败时先处理报错。不要同时加载 `dist/AfterFall-City.zip` 和同一套散装资源。

```powershell
.\city.ps1 validate
.\city.ps1 build
.\city.ps1 deploy
.\city.ps1 verify
```

3. 重启实例，用相同种子新建对照世界，进入 `afterfall:city`。已有区块不会自动重建，存档还会记录道路和高速模式。可用种子 `-8181840417115491982`、区块 `(0,-8)` 作为对照起点。
4. 在相同位置导出分区图和路网图。先看多中心交界、郊区和独立园区，再到河岸检查桥头，最后用 `/lostcities debug` 对照入口的**世界区块坐标**和实际门前道路。长方形组合楼至少检查一次宽深互换后的拼接。

| 常见现象 | 优先检查 |
| --- | --- |
| 改了风格但仍显示箭头 | 检查运行时 `metro.json` 的 `styles`、测试命名空间和已生成区块 |
| 多区块建筑偏少 | 依次检查候选池、连续空地、旋转开关、强制入口、选址预算 |
| 蓝色箭头指向其他楼 | 查看整条正面及调试结果，确认是否触发优先临街回退 |
| 橙色箭头前没有路 | 核对母版正面、入口坐标、旋转后的共边道路和道路等级 |
| 园区出现率低 | 检查共享网格、园区半径、普通城市占地和候选位置是否足够 |
| 地图没有桥 | 到两岸查看实际桥面，分开判断规划图显示范围和桥位条件 |

## 详细参考

[多中心分区与地图导出](afterfall_districts.md) · [特殊园区与 ZoneAPI](afterfall_custom_zones_v2.md) · [V3 路网历史记录](afterfall_roads_v3.md) · [自适应路网与桥梁](afterfall_roads_v4.md) · [建筑朝向与组合楼](afterfall_building_placement.md) · [配置项参考](profile_options.md) · [建筑编辑模式](edit_mode.md)
