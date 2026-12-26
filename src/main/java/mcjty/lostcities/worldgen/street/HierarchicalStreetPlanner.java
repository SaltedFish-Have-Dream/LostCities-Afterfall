package mcjty.lostcities.worldgen.street;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * 按世界坐标确定的 V1、V3 和 V4 路网。
 *
 * This class deliberately knows nothing about cities or buildings. Callers clip
 * the mathematical field to the city mask. A future bridge planner can therefore
 * inspect primary continuation through wilderness or water.
 */
public final class HierarchicalStreetPlanner {

    private static final long VERSION_SALT = 0x4847524944563101L; // "HGRIDV1" + version byte
    private static final long PRIMARY_X_SALT = 0x5f6c1d8a29e34b71L;
    private static final long PRIMARY_Z_SALT = 0x731ab9654ce20f8dL;
    private static final long PRIMARY_X_ACTIVATION_SALT = 0x2c64f8a10d735be9L;
    private static final long PRIMARY_Z_ACTIVATION_SALT = 0x58e307c4b92a6df1L;
    private static final long DENSITY_SALT = 0x26f40b9157acde31L;
    private static final long SECONDARY_X_COUNT_SALT = 0x18d2ca7645bf903eL;
    private static final long SECONDARY_Z_COUNT_SALT = 0x47a90edb1c6352f8L;
    private static final long SECONDARY_X_POSITION_SALT = 0x60b54df1298cae37L;
    private static final long SECONDARY_Z_POSITION_SALT = 0x39e71ac405d82bf6L;
    private static final long TERTIARY_CHANCE_SALT = 0x7b21c0e49fa3568dL;
    private static final long TERTIARY_SIDE_SALT = 0x14d8f72ca963be50L;
    private static final long TERTIARY_ORIGIN_SALT = 0x52ae901bd4763cf8L;
    private static final long TERTIARY_LENGTH_SALT = 0x6c03f1a984d27be5L;

    // V3 的形状抽签不消耗 V1 点位随机流。
    private static final long SHAPE_SALT = 0x291c467d91a78053L;
    // V3.2 专用随机流，保持主路和支路原有种子。
    private static final long MERGE_SALT = 0x37b892a3b9a64117L;
    private static final long JUNCTION_SALT = 0x18523a9dc7f81061L;
    // V4 专用的街口、幅度和路径随机流，旧版本的随机值不变。
    private static final long PORT_SALT = 0x35cbf2481a79d062L;
    private static final long OFFSET_SALT = 0x295fee8b02a4ca35L;
    private static final long ROUTE_SALT = 0x73a9045c81bddef2L;
    private static final int LAYOUT_CACHE_SIZE = 4096;

    private final AtomicReferenceArray<CachedLayout> layoutCache = new AtomicReferenceArray<>(LAYOUT_CACHE_SIZE);
    private final long seed;
    private final long dimensionSalt;
    private final StreetPlannerSettings settings;
    private final StreetAccess access;
    private final int primaryOffsetX;
    private final int primaryOffsetZ;

    /** 规划缓存随维度实例销毁，旧版不分配裁剪后的路网缓存。 */
    public HierarchicalStreetPlanner(long seed, String dimensionId, StreetPlannerSettings settings) {
        this.seed = seed;
        this.dimensionSalt = stableStringHash(dimensionId);
        this.settings = settings;
        this.access = settings.throughMaxLength() > 0 ? new StreetAccess(this) : null;
        this.primaryOffsetX = floorModHash(hash(PRIMARY_X_SALT, 0, 0, 0), settings.primarySpacingX());
        this.primaryOffsetZ = floorModHash(hash(PRIMARY_Z_SALT, 0, 0, 0), settings.primarySpacingZ());
    }

    public int primaryOffsetX() {
        return primaryOffsetX;
    }

    public int primaryOffsetZ() {
        return primaryOffsetZ;
    }

    public StreetPlannerSettings settings() {
        return settings;
    }

    public PlannedRoadType getRoadType(int chunkX, int chunkZ) {
        return rawAt(chunkX, chunkZ).roadType;
    }

    /** 仅普通城区使用。返回 null 时继续执行原来的相邻裁剪，始终保留主路的桥梁和园区判定。 */
    public PlannedRoadType connectedInterior(int x, int z, StreetAccess.Land land) {
        if (access == null) return null;
        RawRoad raw = rawAt(x, z);
        if (raw.roadType == PlannedRoadType.PRIMARY) return null;
        StreetAccess.Plan plan = access.plan(raw.block, land);
        return plan == null ? null : plan.at(x, z);
    }

    /** 调试命令复用实际归属街区的修整快照。主路、旧模式和超预算的街区不提供支路统计。 */
    public String branchDebug(int x, int z, StreetAccess.Land land) {
        if (access == null || !settings.naturalBranches()) return null;
        // 通过实际折线查找归属，不能把错位带上的道路误报到相邻规划格。
        RawRoad raw = rawAt(x, z);
        if (raw.roadType == PlannedRoadType.PRIMARY || !raw.block.naturalBranches) return null;
        // 与正式生成共用缓存和地块条件，不再独立抽取一次支路。
        StreetAccess.Plan plan = access.plan(raw.block, land);
        return plan == null ? null : plan.branchDebug();
    }

    /** 桥头保护和水面生成只查所属街区的同一份快照，不跨主路寻找对岸。 */
    public StreetAccess.Span secondarySpan(int x, int z, StreetAccess.Land land) {
        if (access == null || settings.secondaryBridgeMaxLength() == 0) return null;
        RawRoad raw = rawAt(x, z);
        if (raw.roadType != PlannedRoadType.SECONDARY) return null;
        StreetAccess.Plan plan = access.plan(raw.block, land);
        return plan == null ? null : plan.span();
    }

    /** 复用内街及错位接长的查询规则，调用者已排除主路及相邻街区。 */
    PlannedRoadType inside(BlockLayout block, int x, int z) {
        if (pastCorner(block, x, z)) return PlannedRoadType.NONE;
        return interior(block, Math.max(block.westX + 1, Math.min(x, block.eastX - 1)),
                Math.max(block.northZ + 1, Math.min(z, block.southZ - 1))).roadType;
    }

    /** 内街在内包矩形边上已侧接主路弯角时，取消边界外的平行接长段，避免两排路面紧贴。 */
    private boolean pastCorner(BlockLayout block, int x, int z) {
        if (settings.minBlockWidth() == 0) return false;
        PrimaryRoutes frame = block.routes;
        if (x < block.westX || x > block.eastX) {
            return frame.contains(x, z - 1) || frame.contains(x, z + 1);
        }
        if (z < block.northZ || z > block.southZ) {
            return frame.contains(x - 1, z) || frame.contains(x + 1, z);
        }
        return false;
    }

    public PlannedStreetInfo getStreetInfo(int chunkX, int chunkZ) {
        RawRoad raw = rawAt(chunkX, chunkZ);
        BlockLayout block = raw.block;
        boolean north = raw.roadType != PlannedRoadType.NONE && getRoadType(chunkX, chunkZ - 1) != PlannedRoadType.NONE;
        boolean south = raw.roadType != PlannedRoadType.NONE && getRoadType(chunkX, chunkZ + 1) != PlannedRoadType.NONE;
        boolean west = raw.roadType != PlannedRoadType.NONE && getRoadType(chunkX - 1, chunkZ) != PlannedRoadType.NONE;
        boolean east = raw.roadType != PlannedRoadType.NONE && getRoadType(chunkX + 1, chunkZ) != PlannedRoadType.NONE;
        return new PlannedStreetInfo(raw.roadType, north, south, west, east,
                block.blockX, block.blockZ, block.westX, block.northZ, block.eastX, block.southZ, block.density,
                block.secondaryX, block.secondaryZ, raw.tertiary);
    }

    /** 按实际主路确定街区归属。只查询原始几何，后置支路留给 connectedInterior。 */
    private RawRoad rawAt(int chunkX, int chunkZ) {
        BlockLayout block = getBlockLayout(chunkX, chunkZ);
        if (block.routes != null) {
            PrimaryRoutes frame = block.routes;
            if (frame.contains(chunkX, chunkZ)) return new RawRoad(PlannedRoadType.PRIMARY, block, null);
            // 偏移后地块可能属于原网格另一侧。越过最大偏移 3 格，直接查询正确的缓存条目。
            int ownerX = chunkX < frame.west().at(chunkZ) ? block.westX - 4
                    : chunkX > frame.east().at(chunkZ) ? block.eastX + 4 : chunkX;
            int ownerZ = chunkZ < frame.north().at(chunkX) ? block.northZ - 4
                    : chunkZ > frame.south().at(chunkX) ? block.southZ + 4 : chunkZ;
            if (ownerX != chunkX || ownerZ != chunkZ) block = getBlockLayout(ownerX, ownerZ);
            if (pastCorner(block, chunkX, chunkZ)) return new RawRoad(PlannedRoadType.NONE, block, null);
            // 缩进带沿法向延长接边的次干道和支路。最外一排不含平行道路，角部留给建筑。
            int x = Math.max(block.westX + 1, Math.min(chunkX, block.eastX - 1));
            int z = Math.max(block.northZ + 1, Math.min(chunkZ, block.southZ - 1));
            RawRoad road = interior(block, x, z);
            if ((x == chunkX && z == chunkZ) || road.roadType != PlannedRoadType.TERTIARY) return road;
            // 支路延长段沿原路编号指向内部，确保调试输出中的线段包含当前区块。
            int dx = Integer.compare(x, chunkX);
            int dz = Integer.compare(z, chunkZ);
            RoadDirection direction = dx > 0 ? RoadDirection.EAST : dx < 0 ? RoadDirection.WEST
                    : dz > 0 ? RoadDirection.SOUTH : RoadDirection.NORTH;
            int distance = 1;
            while (distance < 4 && !block.routes.contains(chunkX - dx * distance, chunkZ - dz * distance)
                    && !pastCorner(block, chunkX - dx * distance, chunkZ - dz * distance)) distance++;
            return new RawRoad(road.roadType, block, new TertiaryRoadSegment(road.tertiary.id(),
                    chunkX - dx * distance, chunkZ - dz * distance, direction,
                    distance + Math.abs(chunkX - x) + Math.abs(chunkZ - z) - 1));
        }
        if (isVerticalPrimary(chunkX) || isHorizontalPrimary(chunkZ)) {
            return new RawRoad(PlannedRoadType.PRIMARY, block, null);
        }
        return interior(block, chunkX, chunkZ);
    }

    /** 读取原始路网。后置支路的街区仅返回次干道骨架，实际支路由修整快照提供。 */
    private RawRoad interior(BlockLayout block, int chunkX, int chunkZ) {
        if (block.subdivision != null) {
            // 分隔线上返回内部节点，其他位置只需查询所属叶子中的一条支路。
            StreetSubdivision.Node node = block.subdivision.locate(chunkX, chunkZ);
            if (node.split()) return new RawRoad(PlannedRoadType.SECONDARY, block, null);
            TertiaryRoadSegment segment = node.segmentAt(chunkX, chunkZ);
            return new RawRoad(segment == null ? PlannedRoadType.NONE : PlannedRoadType.TERTIARY, block, segment);
        }
        if (block.secondaryX.contains(chunkX) || block.secondaryZ.contains(chunkZ)) {
            // 释放的次干道地块交还建筑生成，不在原分隔线上重新抽取支路。
            for (SecondaryGap gap : block.gaps) {
                if (gap.removes(chunkX, chunkZ)) return new RawRoad(PlannedRoadType.NONE, block, null);
            }
            return new RawRoad(PlannedRoadType.SECONDARY, block, null);
        }
        // 直角街区没有分割树，后置规划时也不能在逐格查询中重抽旧支路。
        if (block.naturalBranches) return new RawRoad(PlannedRoadType.NONE, block, null);
        TertiaryRoadSegment tertiary = getTertiarySegment(block, chunkX, chunkZ);
        if (tertiary != null && tertiary.contains(chunkX, chunkZ)) {
            return new RawRoad(PlannedRoadType.TERTIARY, block, tertiary);
        }
        return new RawRoad(PlannedRoadType.NONE, block, tertiary);
    }

    public BlockLayout getBlockLayout(int chunkX, int chunkZ) {
        // floorDiv is essential here: truncating division would create a seam at
        // negative coordinates. Candidate indices identify blocks even though
        // optional candidates may be absent. The active west/north line is the
        // inclusive bound; forced candidates cap each search at primaryForceEvery.
        int candidateX = Math.toIntExact(Math.floorDiv((long) chunkX - primaryOffsetX, settings.primarySpacingX()));
        int candidateZ = Math.toIntExact(Math.floorDiv((long) chunkZ - primaryOffsetZ, settings.primarySpacingZ()));
        long key = ((long) candidateX << 32) | Integer.toUnsignedLong(candidateZ);
        int slot = (int) mix64(key) & (LAYOUT_CACHE_SIZE - 1);
        CachedLayout cached = layoutCache.get(slot);
        if (cached != null && cached.key == key) {
            return cached.layout;
        }

        // Publish the key and immutable layout together. Racing misses or collisions only cost a recomputation.
        BlockLayout layout = computeBlockLayout(candidateX, candidateZ);
        layoutCache.set(slot, new CachedLayout(key, layout));
        return layout;
    }

    /** 使用相邻已激活轴线的实际距离分割街区。 */
    private BlockLayout computeBlockLayout(int candidateX, int candidateZ) {
        int blockX = findActiveAtOrBefore(candidateX, true);
        int blockZ = findActiveAtOrBefore(candidateZ, false);
        int nextBlockX = findActiveAfter(blockX, true);
        int nextBlockZ = findActiveAfter(blockZ, false);
        int westX = candidateCoordinate(primaryOffsetX, blockX, settings.primarySpacingX());
        int northZ = candidateCoordinate(primaryOffsetZ, blockZ, settings.primarySpacingZ());
        int eastX = candidateCoordinate(primaryOffsetX, nextBlockX, settings.primarySpacingX());
        int southZ = candidateCoordinate(primaryOffsetZ, nextBlockZ, settings.primarySpacingZ());
        // V4 取四条共边的内包矩形，避免折线压过内街。边缘通路在逐地块查询时接长。
        PrimaryRoutes routes = null;
        if (settings.routedPrimary()) {
            routes = routes(blockX, blockZ, nextBlockX, nextBlockZ, westX, northZ, eastX, southZ);
            westX = routes.west().max();
            northZ = routes.north().max();
            eastX = routes.east().min();
            southZ = routes.south().min();
        }
        int spacingX = eastX - westX;
        int spacingZ = southZ - northZ;
        double density = unitDouble(hash(DENSITY_SALT, blockX, blockZ, 0));
        int countX = selectCount(spacingX, settings.secondaryMinCountX(), settings.secondaryMaxCountX(), density,
                hash(SECONDARY_X_COUNT_SALT, blockX, blockZ, 0));
        int countZ = selectCount(spacingZ, settings.secondaryMinCountZ(), settings.secondaryMaxCountZ(), density,
                hash(SECONDARY_Z_COUNT_SALT, blockX, blockZ, 0));
        // 每向仅一条线时保留 V4 的直角弯候选，避免所有街区都必须有一条贯穿的直路。
        boolean corner = settings.lotGridSize() > 0 && countX == 1 && countZ == 1
                && unitDouble(hash(JUNCTION_SALT, blockX, blockZ, 0)) < 0.30;
        // 超大街区不进 StreetAccess，在这里保留原有几何支路，避免相邻裁剪时丢掉整类道路。
        boolean natural = settings.naturalBranches() && access != null && routes != null && settings.lotGridSize() > 0
                && routes.east().max() - routes.west().min() + 1 <= StreetAccess.MAX_SIDE
                && routes.south().max() - routes.north().min() + 1 <= StreetAccess.MAX_SIDE;
        if (settings.lotGridSize() > 0 && !corner) {
            BlockLayout block = subdivide(blockX, blockZ, density, routes, countX, countZ, natural);
            // 仅极密配置可能超过内街预算。回退时使用相同种子，不读取其他布局或地形。
            if (natural && exceedsRoadBudget(block, countX, countZ)) {
                return subdivide(blockX, blockZ, density, routes, countX, countZ, false);
            }
            return block;
        }
        List<Integer> secondaryX = selectSecondaryPositions(blockX, blockZ, westX, spacingX, countX,
                SECONDARY_X_POSITION_SALT);
        List<Integer> secondaryZ = selectSecondaryPositions(blockX, blockZ, northZ, spacingZ, countZ,
                SECONDARY_Z_POSITION_SALT);
        // 直角布局只有两条分隔线，外框合规时不会达到内街预算。四个逻辑子格仍独立抽签。
        List<BranchCell> cells = natural ? new ArrayList<>(4) : null;
        List<SecondaryGap> gaps = settings.irregularSecondary()
                ? secondaryGaps(blockX, blockZ, westX, northZ, eastX, southZ, secondaryX, secondaryZ, cells) : List.of();
        // 发布前冻结临时列表，保证不同查询线程只能看到完整的候选集合。
        return new BlockLayout(blockX, blockZ, westX, northZ, eastX, southZ, density, secondaryX, secondaryZ,
                gaps, routes, null, natural, natural ? List.copyOf(cells) : List.of());
    }

    /** 在主路安全内矩形中划分次干道。后置模式按西北优先顺序收集通过概率判定的叶子。 */
    private BlockLayout subdivide(int blockX, int blockZ, double density, PrimaryRoutes routes,
                                  int countX, int countZ, boolean natural) {
        // 两侧主路向内偏移时取最靠内的路面坐标，矩形边界本身不算用地。
        int west = routes.west().max(), north = routes.north().max();
        int east = routes.east().min(), south = routes.south().min();
        // 空列表表示本次仍待修整，null 表示旧版在叶子内立即选路。
        List<BranchCell> cells = natural ? new ArrayList<>() : null;
        StreetSubdivision subdivision = new StreetSubdivision(this, routes, west, north, east, south, cells);
        // 以实际街区为种子，跨候选格重算得到同一棵树。
        StreetSubdivision.Node root = subdivision.plan(countX, countZ, hash(0x5355424449563431L, blockX, blockZ, 0));
        return new BlockLayout(blockX, blockZ, west, north, east, south, density, subdivision.axesX(),
                subdivision.axesZ(), List.of(), routes, root, natural, natural ? List.copyOf(cells) : List.of());
    }

    /** 与修整器按同一实际主路边界核对次干道预算，默认条数上限只需检查跨度。 */
    private boolean exceedsRoadBudget(BlockLayout block, int countX, int countZ) {
        PrimaryRoutes frame = block.routes;
        // 两侧主路不计入内街，粗略上界按每一条分隔线贯穿整个外框计算。
        int width = frame.east().max() - frame.west().min() - 1;
        int height = frame.south().max() - frame.north().min() - 1;
        if (countX * height + countZ * width <= StreetAccess.MAX_ROADS) return false;
        // 只有外框和路数同时接近上限时才逐格核算，最多检查 30×30 个区块。
        int count = 0;
        // 用实际外框枚举可能延伸到安全矩形以外的次干道。
        for (int z = frame.north().min() + 1; z < frame.south().max(); z++) {
            for (int x = frame.west().at(z) + 1; x < frame.east().at(z); x++) {
                // 排除主路折角和外侧地块，与 StreetAccess.Work.build 的归属判断一致。
                if (z <= frame.north().at(x) || z >= frame.south().at(x) || frame.contains(x, z)) continue;
                // 只查本次分割树，超过预算即可结束，不触发相邻布局查询。
                if (inside(block, x, z) == PlannedRoadType.SECONDARY && ++count > StreetAccess.MAX_ROADS) return true;
            }
        }
        return false;
    }

    /** 仅两个相邻街区的公共节点决定共边，局部缓存冲突不会影响路径。 */
    private PrimaryRoutes routes(int bx, int bz, int nx, int nz, int west, int north, int east, int south) {
        // 对同一交点，横轴的偏移修改 Z，纵轴的偏移修改 X。
        int x00 = west + displacement(bx, bz, true);
        int x01 = west + displacement(bx, nz, true);
        int x10 = east + displacement(nx, bz, true);
        int x11 = east + displacement(nx, nz, true);
        int z00 = north + displacement(bz, bx, false);
        int z10 = north + displacement(bz, nx, false);
        int z01 = south + displacement(nz, bx, false);
        int z11 = south + displacement(nz, nx, false);
        // 相邻街区用相同起点、终点和方向盐。路口间的每条边只依赖两个端点。
        return new PrimaryRoutes(
                PrimaryRoutes.route(z00, z01, x00, x01, north, south, hash(ROUTE_SALT, bx, bz, 0)),
                PrimaryRoutes.route(x00, x10, z00, z10, west, east, hash(ROUTE_SALT, bx, bz, 1)),
                PrimaryRoutes.route(z10, z11, x10, x11, north, south, hash(ROUTE_SALT, nx, bz, 0)),
                PrimaryRoutes.route(x01, x11, z01, z11, west, east, hash(ROUTE_SALT, bx, nz, 1)));
    }

    /** 短路两端共用偏移。连续可选线已经受 V3 限制，每一组至多三个节点。 */
    private int displacement(int line, int along, boolean vertical) {
        int step = vertical ? settings.primarySpacingZ() : settings.primarySpacingX();
        int across = vertical ? settings.primarySpacingX() : settings.primarySpacingZ();
        // 长度小于 18 时，两端各留 6 区块再加两个最大偏移可能放不下转弯。
        if (step < 18) {
            // 奇数是可选线。若强制线的上一个可选点已激活，就回到同组首个强制点。
            if (Math.floorMod(along, 2) != 0) along--;
            else if (isActivePrimaryCandidate(along - 1, !vertical)) along -= 2;
        }
        int axis = vertical ? 1 : 0;
        if (unitDouble(hash(PORT_SALT, line, along, axis)) >= 0.30) return 0;
        // 每条线只选一个方向和幅度，防止跨段正负反转产生 6 区块横移。
        long roll = hash(OFFSET_SALT, line, 0, axis);
        // 极小间距取 2，保证两条相邻路之间有净空，并为转向预留直行段。
        int width = across < 11 || (roll & 1) == 0 ? 2 : 3;
        // 自定义密集网格中，两条主路向内偏移也要容得下一个街区。默认间距 12、净宽 4 不受影响。
        if (settings.minBlockWidth() > 0) {
            width = Math.min(width, (across - settings.minBlockWidth() - 1) / 2);
            // 单格横移会使弯角的两排道路紧贴，空间不足时保持直线。
            if (width < 2) return 0;
        }
        return (roll & 2) == 0 ? width : -width;
    }

    /** 查询真实主路，避免把历史网格轴线当成桥梁或园区的直行路。 */
    public boolean primaryAt(int x, int z) {
        if (!settings.routedPrimary()) return isVerticalPrimary(x) || isHorizontalPrimary(z);
        return getBlockLayout(x, z).routes.contains(x, z);
    }

    /** 桥面及园区内需沿指定轴双向接通，直角弯不能用直桥连接。 */
    public boolean straightPrimary(int x, int z, boolean horizontal) {
        if (!settings.routedPrimary()) return horizontal ? isHorizontalPrimary(z) : isVerticalPrimary(x);
        int dx = horizontal ? 1 : 0;
        int dz = horizontal ? 0 : 1;
        return primaryAt(x, z) && primaryAt(x - dx, z - dz) && primaryAt(x + dx, z + dz);
    }

    /** 在布局缓存未命中时裁剪次干道，后置模式同时记录候选子格。坐标均为世界区块。 */
    private List<SecondaryGap> secondaryGaps(int bx, int bz, int west, int north, int east, int south,
                                              List<Integer> xs, List<Integer> zs, List<BranchCell> cells) {
        // 单轴路网没有可供转向的交点，保留原来唯一的穿行方向。
        if (xs.isEmpty() || zs.isEmpty()) return List.of();
        List<SecondaryGap> gaps = new ArrayList<>();
        // 旧支路需要锁定接入段，后置支路则服从裁剪后仍存在的实际路口。
        List<Contact> contacts = branchContacts(bx, bz, west, north, east, south, xs, zs, cells);
        long choice = hash(MERGE_SALT, bx, bz, 0);
        // 两轴各有至少两条次干道才有内部环路。移除至多一条内部边，保留绕行路径。
        SecondaryGap merge = null;
        if (xs.size() >= 2 && zs.size() >= 2 && unitDouble(choice) < 0.15) {
            // 从两个方向中抽取一条完整的内部分隔线段，不截断中间的支路。
            boolean across = (choice & 1) == 0;
            int i = floorModHash(mix64(choice), xs.size() - (across ? 1 : 0));
            int j = floorModHash(mix64(~choice), zs.size() - (across ? 0 : 1));
            SecondaryGap divider = across ? new SecondaryGap(xs.get(i), zs.get(j), xs.get(i + 1), zs.get(j))
                    : new SecondaryGap(xs.get(i), zs.get(j), xs.get(i), zs.get(j + 1));
            if (divider.clear(contacts)) {
                gaps.add(divider);
                merge = divider;
            }
        }
        // 随机选一个角，保留至少一条接主干道的通路，避免内部形成孤环。
        int anchorX = (choice & 2) == 0 ? 0 : xs.size() - 1;
        int anchorZ = (choice & 4) == 0 ? 0 : zs.size() - 1;
        for (int i = 0; i < xs.size(); i++) {
            int x = xs.get(i);
            for (int j = 0; j < zs.size(); j++) {
                int z = zs.get(j);
                // 合并线段的两个端点已经是丁字路口，禁止重复裁剪。
                if (merge != null && merge.covers(x, z)) continue;
                long roll = hash(JUNCTION_SALT, bx, bz, i * 257 + j);
                double chance = unitDouble(roll);
                if (chance >= 0.55) continue;
                // 只裁外侧末段。单行或单列时两个方向均可选，优先保留有支路的方向。
                SecondaryGap horizontal = outerGap(x, z, i, xs.size(), west, east, true, (roll & 1) == 0, contacts);
                SecondaryGap vertical = outerGap(x, z, j, zs.size(), north, south, false, (roll & 2) == 0, contacts);
                // 两条相邻外臂同时可裁时形成直角弯，保底角在双轴多线时至少保留一臂。
                boolean anchor = i == anchorX && j == anchorZ && xs.size() > 1 && zs.size() > 1;
                if (chance < 0.30 && !anchor && horizontal != null && vertical != null) {
                    gaps.add(horizontal);
                    gaps.add(vertical);
                } else {
                    // 转弯受限则尝试提前结束一条次干道，让另一条直行。
                    SecondaryGap stop = vertical == null || (horizontal != null && (roll & 4) == 0) ? horizontal : vertical;
                    if (stop != null) gaps.add(stop);
                }
            }
        }
        return List.copyOf(gaps);
    }

    /** 按随机顺序检查通往两侧主路的末段，绝不跨过另一个次干道交点。 */
    private static SecondaryGap outerGap(int x, int z, int index, int count, int low, int high,
                                         boolean horizontal, boolean lowFirst, List<Contact> contacts) {
        for (int attempt = 0; attempt < 2; attempt++) {
            boolean before = attempt == 0 ? lowFirst : !lowFirst;
            if (index != (before ? 0 : count - 1)) continue;
            int line = before ? low : high;
            SecondaryGap gap = horizontal ? new SecondaryGap(Math.min(line, x), z, Math.max(line, x), z)
                    : new SecondaryGap(x, Math.min(line, z), x, Math.max(line, z));
            if (gap.clear(contacts)) return gap;
        }
        return null;
    }

    /** 沿用子格抽签。提供收集列表时只记边界，不用尚未选定的支路预锁次干道。 */
    private List<Contact> branchContacts(int bx, int bz, int west, int north, int east, int south,
                                          List<Integer> xs, List<Integer> zs, List<BranchCell> cells) {
        List<Contact> contacts = cells == null ? new ArrayList<>() : List.of();
        for (int i = 0; i <= xs.size(); i++) {
            int x0 = i == 0 ? west : xs.get(i - 1);
            int x1 = i == xs.size() ? east : xs.get(i);
            for (int j = 0; j <= zs.size(); j++) {
                int z0 = j == 0 ? north : zs.get(j - 1);
                int z1 = j == zs.size() ? south : zs.get(j);
                long id = hash(TERTIARY_CHANCE_SALT, bx, bz, i * 257 + j);
                if (unitDouble(id) >= settings.tertiaryChance()) continue;
                if (cells != null) {
                    // 沿用支路上限低于下限时禁用全部支路的约定，另混合一次以分离形状与抽签。
                    if (settings.tertiaryMaxLength() >= settings.tertiaryMinLength()) {
                        cells.add(new BranchCell(x0, z0, x1, z1, mix64(id)));
                    }
                    continue;
                }
                Branch path = localBranch(id, x0, x1, z0, z1);
                if (path == null) continue;
                TertiaryRoadSegment first = path.first;
                contacts.add(new Contact(first.originX(), first.originZ()));
                // 末格再向前一步才是相接道路。尽头路的这个位置仍在地块内，不会命中分隔线。
                TertiaryRoadSegment last = path.exit == null ? first : path.exit;
                contacts.add(new Contact(last.originX() + last.direction().stepX() * (last.length() + 1),
                        last.originZ() + last.direction().stepZ() * (last.length() + 1)));
            }
        }
        return contacts;
    }

    /** 同一路径的两段共享原有支路编号，直路没有第二段。 */
    record Branch(TertiaryRoadSegment first, TertiaryRoadSegment exit) { }

    /** 支路与上级道路的接点。 */
    private record Contact(int x, int z) { }

    /** 待移除的横向或纵向线段。端点保留为原有路口。 */
    public record SecondaryGap(int x0, int z0, int x1, int z1) {
        /** 含端点的范围供布局阶段排除重复裁剪和支路接点。 */
        private boolean covers(int x, int z) {
            return x >= x0 && x <= x1 && z >= z0 && z <= z1;
        }

        /** 仅无支路接入的路段可以合并。 */
        private boolean clear(List<Contact> contacts) {
            for (Contact c : contacts) {
                if (covers(c.x, c.z)) return false;
            }
            return true;
        }

        /** 查询时只移除两个路口间的地块，不改动端点。 */
        private boolean removes(int x, int z) {
            return covers(x, z) && (x != x0 || z != z0) && (x != x1 || z != z1);
        }
    }

    /** 判断坐标是否落在纵向主干道上。 */
    public boolean isVerticalPrimary(int chunkX) {
        long relative = (long) chunkX - primaryOffsetX;
        if (Math.floorMod(relative, settings.primarySpacingX()) != 0) {
            return false;
        }
        int candidate = Math.toIntExact(Math.floorDiv(relative, settings.primarySpacingX()));
        return isActivePrimaryCandidate(candidate, true);
    }

    public boolean isHorizontalPrimary(int chunkZ) {
        long relative = (long) chunkZ - primaryOffsetZ;
        if (Math.floorMod(relative, settings.primarySpacingZ()) != 0) {
            return false;
        }
        int candidate = Math.toIntExact(Math.floorDiv(relative, settings.primarySpacingZ()));
        return isActivePrimaryCandidate(candidate, false);
    }

    /** V3 两条强制轴之间最多一个可选轴，相邻候选仅保留局部低点。 */
    private boolean isActivePrimaryCandidate(int candidate, boolean xAxis) {
        if (Math.floorMod(candidate, settings.primaryForceEvery()) == 0) {
            return true;
        }
        long salt = xAxis ? PRIMARY_X_ACTIVATION_SALT : PRIMARY_Z_ACTIVATION_SALT;
        double roll = primaryRoll(salt, xAxis, candidate);
        if (roll >= settings.primaryOptionalChance()) return false;
        // V1 原样接受。V3 只比较两侧可选线，平局取坐标较小的轴，无递归。
        return !settings.adaptive() || (roll < primaryRoll(salt, xAxis, candidate + 2)
                && roll <= primaryRoll(salt, xAxis, candidate - 2));
    }

    /** 按全轴坐标取样，保证同一主干道在街区交界处连续。 */
    private double primaryRoll(long salt, boolean xAxis, int candidate) {
        return unitDouble(hash(salt, xAxis ? candidate : 0, xAxis ? 0 : candidate, 0));
    }

    private int findActiveAtOrBefore(int candidate, boolean xAxis) {
        for (int distance = 0; distance < settings.primaryForceEvery(); distance++) {
            int current = Math.subtractExact(candidate, distance);
            if (isActivePrimaryCandidate(current, xAxis)) {
                return current;
            }
        }
        throw new IllegalStateException("No forced primary candidate found");
    }

    private int findActiveAfter(int candidate, boolean xAxis) {
        for (int distance = 1; distance <= settings.primaryForceEvery(); distance++) {
            int current = Math.addExact(candidate, distance);
            if (isActivePrimaryCandidate(current, xAxis)) {
                return current;
            }
        }
        throw new IllegalStateException("No forced primary candidate found");
    }

    private static int candidateCoordinate(int offset, int candidate, int spacing) {
        return Math.toIntExact((long) offset + (long) candidate * spacing);
    }

    /** V3 按街区和方向选择 8～12 区块的目标跨度，实际条数还受可用空间和配置限制。 */
    private int selectCount(int span, int minimum, int maximum, double density, long variationHash) {
        if (settings.adaptive()) {
            // 横纵独立选目标跨度，避免每个 24 区块街区都切成完全相同的九宫格。
            int target = 8 + floorModHash(variationHash, 5);
            // 段数按最接近的整数取值。跨度达到 12 时至少分一次，再服从用户上限。
            int splits = Math.max(span >= 12 ? 1 : 0, (span + target / 2) / target - 1);
            int desired = Math.max(minimum, Math.min(maximum, splits));
            // 先扣除两侧主路的安全距离，再算能放下多少条线。
            int space = span - 2 * settings.minimumEdgeDistance();
            return space < 0 ? 0 : Math.min(desired, 1 + space / settings.minimumRoadSeparation());
        }
        if (minimum == maximum) {
            return minimum;
        }
        // Density is shared by both axes; a smaller dedicated component prevents
        // every block from receiving identical X/Z counts.
        double variedDensity = density * .75 + unitDouble(variationHash) * .25;
        int count = minimum + (int) Math.floor(variedDensity * (maximum - minimum + 1));
        return Math.min(maximum, count);
    }

    /** V3 在等分点附近错位，V1 保留原候选排序。 */
    private List<Integer> selectSecondaryPositions(int blockX, int blockZ, int start, int spacing, int desired, long salt) {
        if (desired == 0) {
            return List.of();
        }
        int first = settings.minimumEdgeDistance();
        int last = spacing - settings.minimumEdgeDistance();
        if (first > last) {
            return List.of();
        }
        if (settings.adaptive()) {
            List<Integer> positions = new ArrayList<>(desired);
            int separation = settings.minimumRoadSeparation();
            for (int i = 1; i <= desired; i++) {
                // 取最接近等分点的整数，再根据街区与方向偏移一格。
                int center = Math.round((float) i * spacing / (desired + 1));
                int offset = floorModHash(hash(salt, blockX, blockZ, i), 3) - 1;
                // 给后续线预留最小间距，防止挤到同一侧。
                int latest = last - (desired - i) * separation;
                int local = Math.max(first, Math.min(latest, center + offset));
                positions.add(start + local);
                first = local + separation;
            }
            return List.copyOf(positions);
        }
        List<Integer> candidates = new ArrayList<>();
        for (int local = first; local <= last; local++) {
            candidates.add(local);
        }
        // 旧版按无符号随机值排序，相同时按坐标排序。
        candidates.sort((a, b) -> {
            int comparison = Long.compareUnsigned(hash(salt, blockX, blockZ, a), hash(salt, blockX, blockZ, b));
            return comparison != 0 ? comparison : Integer.compare(a, b);
        });
        List<Integer> selected = new ArrayList<>();
        for (int local : candidates) {
            boolean separated = true;
            for (int existing : selected) {
                if (Math.abs(existing - local) < settings.minimumRoadSeparation()) {
                    separated = false;
                    break;
                }
            }
            if (separated) {
                selected.add(local);
                if (selected.size() == desired) {
                    break;
                }
            }
        }
        selected.sort(Comparator.naturalOrder());
        // 将相对位置转换为世界区块坐标。
        return selected.stream().map(local -> start + local).toList();
    }

    /** 子街区共享同一个形状与入口，查询顺序不改变路径。 */
    private TertiaryRoadSegment getTertiarySegment(BlockLayout block, int chunkX, int chunkZ) {
        List<Integer> xRoads = new ArrayList<>(block.secondaryX.size() + 2);
        xRoads.add(block.westX);
        xRoads.addAll(block.secondaryX);
        xRoads.add(block.eastX);
        List<Integer> zRoads = new ArrayList<>(block.secondaryZ.size() + 2);
        zRoads.add(block.northZ);
        zRoads.addAll(block.secondaryZ);
        zRoads.add(block.southZ);

        int cellX = findCell(xRoads, chunkX);
        int cellZ = findCell(zRoads, chunkZ);
        if (cellX < 0 || cellZ < 0) {
            return null;
        }
        int x0 = xRoads.get(cellX);
        int x1 = xRoads.get(cellX + 1);
        int z0 = zRoads.get(cellZ);
        int z1 = zRoads.get(cellZ + 1);
        long identity = hash(TERTIARY_CHANCE_SALT, block.blockX, block.blockZ, cellX * 257 + cellZ);
        if (unitDouble(identity) >= settings.tertiaryChance()) {
            return null;
        }

        if (settings.adaptive()) {
            Branch path = localBranch(identity, x0, x1, z0, z1);
            // V4.1 直角候选沿用既有接点锁定，只允许淘汰低价值支路，避免新支路接到已删除的路段。
            if (path == null || (access != null && !useful(path, x0, x1, z0, z1))) return null;
            // 保留原有按当前区块选择转弯段的语义。
            return path.exit != null && path.exit.contains(chunkX, chunkZ) ? path.exit : path.first;
        }
        RoadDirection direction = selectTertiaryDirection(block, cellX, cellZ, x0, x1, z0, z1);
        if (direction == null) {
            return null;
        }
        boolean vertical = direction == RoadDirection.NORTH || direction == RoadDirection.SOUTH;
        int interiorLength = vertical ? z1 - z0 - 1 : x1 - x0 - 1;
        int maxLength = Math.min(settings.tertiaryMaxLength(), interiorLength - 1);
        if (maxLength < settings.tertiaryMinLength()) {
            return null;
        }
        int lengthRange = maxLength - settings.tertiaryMinLength() + 1;
        int length = settings.tertiaryMinLength() + floorModHash(hash(TERTIARY_LENGTH_SALT,
                block.blockX, block.blockZ, cellX * 257 + cellZ), lengthRange);

        int originX;
        int originZ;
        if (vertical) {
            int originMin = x0 + 2;
            int originMax = x1 - 2;
            if (originMin > originMax) {
                return null;
            }
            originX = originMin + floorModHash(hash(TERTIARY_ORIGIN_SALT,
                    block.blockX, block.blockZ, cellX * 257 + cellZ), originMax - originMin + 1);
            originZ = direction == RoadDirection.SOUTH ? z0 : z1;
        } else {
            int originMin = z0 + 2;
            int originMax = z1 - 2;
            if (originMin > originMax) {
                return null;
            }
            originX = direction == RoadDirection.EAST ? x0 : x1;
            originZ = originMin + floorModHash(hash(TERTIARY_ORIGIN_SALT,
                    block.blockX, block.blockZ, cellX * 257 + cellZ), originMax - originMin + 1);
        }
        return new TertiaryRoadSegment(identity, originX, originZ, direction, length);
    }

    /** V3 每个子街区至多一条支路。以入口为局部原点，长轴朝内，横轴沿路边。 */
    Branch localBranch(long id, int x0, int x1, int z0, int z1) {
        return localBranch(id, x0, x1, z0, z1, settings.tertiaryMaxLength());
    }

    /** 转弯按围住的内角净尺寸判断，直穿检查两侧。开口的短尽头路沿用原有约束。 */
    boolean useful(Branch path, int x0, int x1, int z0, int z1) {
        TertiaryRoadSegment first = path.first;
        int minimum = Math.max(2, settings.minBlockWidth());
        // 转角只计入第一段，第二段的长度已经扣除了转角。
        if (path.exit != null) return first.length() > minimum && path.exit.length() >= minimum;
        boolean vertical = first.direction().stepX() == 0;
        int span = vertical ? z1 - z0 : x1 - x0;
        int margin = vertical ? Math.min(first.originX() - x0, x1 - first.originX())
                : Math.min(first.originZ() - z0, z1 - first.originZ());
        if (margin < 3) return false;
        // 直穿优先。尽头只服务较深地块，末端不紧贴对街。
        if (first.length() == span - 1) return first.length() >= minimum && margin > minimum
                && first.length() <= settings.throughMaxLength();
        return span >= 8 && first.length() >= 3 && first.length() <= 4;
    }

    /** V4.2 只放宽直穿长度。转弯与尽头仍使用既有支路上限。 */
    Branch localBranch(long id, int x0, int x1, int z0, int z1, int throughMax) {
        TertiaryRoadSegment exit = null;
        int min = settings.tertiaryMinLength();
        int max = settings.tertiaryMaxLength();
        // 两侧各留一排建筑，小巷不挤在已有道路旁。
        if (max < min || x1 - x0 < 4 || z1 - z0 < 4
                || Math.min(x1 - x0, z1 - z0) <= settings.minBlockWidth()) return null;
        // 三类路径独立于原有街区概率。优先在可放下的方向尝试贯通。
        int shape = floorModHash(mix64(id ^ SHAPE_SALT), 3);
        long side = mix64(id ^ TERTIARY_SIDE_SALT);
        boolean vertical = (side & 1) == 0;
        int width = x1 - x0, depth = z1 - z0;
        // 贯通时只计两条已有道路之间的区块。先尝试随机方向，再尝试另一轴。
        if (shape == 0) {
            boolean acrossX = width - 1 >= min && width - 1 <= throughMax;
            boolean acrossZ = depth - 1 >= min && depth - 1 <= throughMax;
            if (settings.minBlockWidth() > 0) {
                // 先尝试可容纳两块完整用地的轴向，再决定是否改用尽头路。
                acrossX &= depth >= 2 * (settings.minBlockWidth() + 1);
                acrossZ &= width >= 2 * (settings.minBlockWidth() + 1);
                if (!acrossX && !acrossZ) return null;
            }
            if (acrossX || acrossZ) {
                vertical = acrossZ && (!acrossX || vertical);
            } else {
                shape = 2;
            }
        }
        // 尽头路不能意外接上对街。当前轴太短时换另一个方向。
        if (shape == 2 && (vertical ? depth : width) - 2 < min) vertical = !vertical;
        int along = vertical ? depth : width;
        int across = vertical ? width : depth;
        boolean forward = (side & 2) == 0;
        // 先按入口所在边决定前进方向，两个轴的随机选择沿用同一形状种子。
        RoadDirection inward = vertical ? (forward ? RoadDirection.SOUTH : RoadDirection.NORTH)
                : (forward ? RoadDirection.EAST : RoadDirection.WEST);
        int start = vertical ? (forward ? z0 : z1) : (forward ? x0 : x1);
        int low = vertical ? x0 : z0;
        long position = mix64(id ^ TERTIARY_ORIGIN_SALT);
        long lengthRoll = mix64(id ^ TERTIARY_LENGTH_SALT);
        int offset = 2 + floorModHash(position, across - 3);
        if (shape == 0 && settings.minBlockWidth() > 0) {
            // 原抽样点合法时保持原位，越界才向内移动至最近的合法分隔线。
            int setback = settings.minBlockWidth() + 1;
            offset = Math.max(setback, Math.min(across - setback, offset));
        }
        int length = along - 1;
        if (shape == 1 && max >= 3 && min <= along + across - 5) {
            // 入口到转角至少两格，转角到侧边至少两格，转角只计一次。
            int shortest = Math.max(3, min);
            int longest = Math.min(max, along + across - 5);
            int total = shortest + floorModHash(lengthRoll, longest - shortest + 1);
            // 两段共同满足预留边距，避免折返到原路或截断在空地。
            int firstMin = Math.max(2, total + 1 - (across - 2));
            int firstMax = Math.min(along - 2, total - 1);
            length = firstMin + floorModHash(position, firstMax - firstMin + 1);
            int second = total - length;
            boolean positive = (side & 4) == 0;
            offset = positive ? across - second - 1 : second + 1;
            // 第二段从转角后第一格开始，仅对命中该段的区块返回横向信息。
            int bend = start + (forward ? length : -length);
            RoadDirection turn = vertical ? (positive ? RoadDirection.EAST : RoadDirection.WEST)
                    : (positive ? RoadDirection.SOUTH : RoadDirection.NORTH);
            exit = new TertiaryRoadSegment(id, vertical ? low + offset : bend,
                    vertical ? bend : low + offset, turn, second);
        } else if (shape != 0) {
            // 无法贯通或转弯时保留短尽头路，最末一格留给建筑。
            int limit = Math.min(max, along - 2);
            if (limit < min) return null;
            length = min + floorModHash(lengthRoll, limit - min + 1);
        }
        return new Branch(new TertiaryRoadSegment(id, vertical ? low + offset : start,
                vertical ? start : low + offset, inward, length), exit);
    }

    private RoadDirection selectTertiaryDirection(BlockLayout block, int cellX, int cellZ,
                                                   int x0, int x1, int z0, int z1) {
        RoadDirection[] directions = RoadDirection.values();
        int first = floorModHash(hash(TERTIARY_SIDE_SALT,
                block.blockX, block.blockZ, cellX * 257 + cellZ), directions.length);
        // Keep the hashed side as the first choice, but do not discard the entire
        // cell merely because that side cannot fit an origin or the minimum
        // length. Walking the remaining sides is deterministic and is especially
        // useful for narrow rectangular city blocks.
        for (int offset = 0; offset < directions.length; offset++) {
            RoadDirection direction = directions[(first + offset) % directions.length];
            boolean vertical = direction == RoadDirection.NORTH || direction == RoadDirection.SOUTH;
            int transverseSpan = vertical ? x1 - x0 : z1 - z0;
            int inwardSpan = vertical ? z1 - z0 : x1 - x0;
            if (transverseSpan >= 4 && inwardSpan - 2 >= settings.tertiaryMinLength()) {
                return direction;
            }
        }
        return null;
    }

    private static int findCell(List<Integer> roads, int coordinate) {
        for (int i = 0; i < roads.size() - 1; i++) {
            if (coordinate > roads.get(i) && coordinate < roads.get(i + 1)) {
                return i;
            }
        }
        return -1;
    }

    private long hash(long streamSalt, int x, int z, int extra) {
        long value = seed ^ dimensionSalt ^ VERSION_SALT ^ streamSalt;
        value ^= mix64(Integer.toUnsignedLong(x) + 0x9e3779b97f4a7c15L);
        value ^= mix64(Integer.toUnsignedLong(z) + 0xc2b2ae3d27d4eb4fL);
        value ^= mix64(Integer.toUnsignedLong(extra) + 0x165667b19e3779f9L);
        return mix64(value);
    }

    private static int floorModHash(long hash, int modulus) {
        return (int) Math.floorMod(hash, (long) modulus);
    }

    /** 取高 53 位映射到半开单位区间。 */
    static double unitDouble(long hash) {
        return (hash >>> 11) * 0x1.0p-53;
    }

    private static long stableStringHash(String value) {
        long hash = 0xcbf29ce484222325L;
        for (int i = 0; i < value.length(); i++) {
            hash ^= value.charAt(i);
            hash *= 0x100000001b3L;
        }
        return mix64(hash);
    }

    /** 将坐标或路径种子混合，不依赖随机调用顺序。 */
    static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    private record CachedLayout(long key, BlockLayout layout) { }

    private record RawRoad(PlannedRoadType roadType, BlockLayout block, TertiaryRoadSegment tertiary) { }

    /** 后置支路候选的世界区块边界，内部不含边界。直角布局的部分边可能已裁掉，仍须验证端口。 */
    record BranchCell(int x0, int z0, int x1, int z1, long seed) { }

    /** 单个主路街区的不可变布局，后置支路关闭或未命中概率时，候选列表均为空。 */
    public record BlockLayout(
            int blockX,
            int blockZ,
            int westX,
            int northZ,
            int eastX,
            int southZ,
            double density,
            List<Integer> secondaryX,
            List<Integer> secondaryZ,
            List<SecondaryGap> gaps,
            PrimaryRoutes routes,
            StreetSubdivision.Node subdivision,
            boolean naturalBranches,
            List<BranchCell> branchCells
    ) { }
}
