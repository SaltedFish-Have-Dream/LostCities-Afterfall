package mcjty.lostcities.worldgen.lost;

import mcjty.lostcities.api.RailChunkType;
import mcjty.lostcities.config.LostCityProfile;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.regassets.data.BuildingPlacement;
import mcjty.lostcities.worldgen.street.PlannedRoadType;
import mcjty.lostcities.worldgen.street.RoadDirection;

/** 同一地块的候选共用最高道路等级及其方向位。北、东、南、西依次占低四位。 */
public record StreetFrontage(PlannedRoadType strongest, int directions) {
    private static final RoadDirection[] CLOCKWISE = {
            RoadDirection.NORTH, RoadDirection.EAST, RoadDirection.SOUTH, RoadDirection.WEST
    };
    private static final Transform[] TURNS = {
            Transform.ROTATE_NONE, Transform.ROTATE_90, Transform.ROTATE_180, Transform.ROTATE_270
    };

    /** 只在单栋选址阶段查询四个共边区块，不读取邻居的最终建筑信息。 */
    public static StreetFrontage inspect(ChunkCoord lot, IDimensionInfo provider, int cityLevel) {
        PlannedRoadType best = PlannedRoadType.NONE;
        int mask = 0;
        for (int i = 0; i < CLOCKWISE.length; i++) {
            RoadDirection side = CLOCKWISE[i];
            // 以区块为单位平移，负坐标和跨规划网格沿用相同的取址方式。
            ChunkCoord neighbor = lot.offset(side.stepX(), side.stepZ());
            PlannedRoadType road = approach(neighbor, provider, cityLevel);
            if (road == PlannedRoadType.NONE || road.compareTo(best) < 0) continue;
            // 所有规则只设下限，较低等级不会胜出。
            if (road != best) mask = 0;
            best = road;
            mask |= 1 << i;
        }
        return new StreetFrontage(best, mask);
    }

    /** 复用裁剪后的陆地街道和已确定的多区块占地，避免回调单栋抽签。 */
    private static PlannedRoadType approach(ChunkCoord pos, IDimensionInfo provider, int level) {
        LostCityProfile profile = BuildingInfo.getProfile(pos, provider);
        PlannedRoadType road = preview(pos, provider, profile);
        if (road == PlannedRoadType.NONE || BuildingInfo.getCityLevel(pos, provider) != level) return PlannedRoadType.NONE;
        // 只有可能被覆盖的路面才需要查询相邻网格，MultiChunk 不依赖单栋选择。
        if (!profile.MULTI_BUILDING_STREET_CONFLICT.roadBlocks(road)
                && MultiChunk.getOrCreate(provider, pos).getMultiBuilding(pos) != null) return PlannedRoadType.NONE;
        return openSurface(pos, provider, profile, level) ? road : PlannedRoadType.NONE;
    }

    /** 单栋和组合楼共用陆地街道预览。此层不能查询 MultiChunk，避免跨网格递归。 */
    static PlannedRoadType preview(ChunkCoord pos, IDimensionInfo provider, LostCityProfile profile) {
        if (!BuildingInfo.isCityRaw(pos, provider, profile)) return PlannedRoadType.NONE;
        PlannedRoadType road = BuildingInfo.previewRoad(pos, provider);
        return road != PlannedRoadType.NONE && !City.isChunkOccupied(provider, pos) ? road : PlannedRoadType.NONE;
    }

    /** 对已经确定的道路层级检查同层高速和地面站台。 */
    static boolean openSurface(ChunkCoord pos, IDimensionInfo provider, LostCityProfile profile, int level) {
        var highway = Highway.getHighwayInfo(pos, provider, profile);
        var rail = Railway.getRailChunkType(pos, provider, profile);
        return allowsStreet(level, highway.xLevel(), highway.zLevel(), rail);
    }

    /** 高度参数均为城市层级，地面车站及同层高速会挡住街面。 */
    public static boolean allowsStreet(int level, int highwayX, int highwayZ, Railway.RailChunkInfo rail) {
        return highwayX != level && highwayZ != level && rail.getType() != RailChunkType.STATION_SURFACE
                && (rail.getType() != RailChunkType.STATION_EXTENSION_SURFACE || rail.getLevel() < level);
    }

    /** 只有强制临街模板会被筛除，优先临街仍保留原始权重。 */
    public boolean accepts(BuildingPlacement rule) {
        return rule.street() != BuildingPlacement.Street.REQUIRED || strongest.compareTo(rule.minRoadType()) >= 0;
    }

    /** 从并列最佳方向中稳定选取正面，使用专用盐，不消费建筑、楼层和调色板随机序列。 */
    public Transform rotation(BuildingPlacement rule, long seed, int x, int z) {
        if (rule.street() == BuildingPlacement.Street.NONE) return Transform.ROTATE_NONE;
        if (!accepts(rule)) throw new IllegalArgumentException("No eligible street for required building");
        // 优先模式没有合适的道路时，四向均可选。
        int choices = strongest.compareTo(rule.minRoadType()) >= 0 ? directions : 15;
        // 将两个有符号区块坐标分别装入高低 32 位，再用 SplitMix64 终混打散相邻点。
        long key = seed ^ 0xb7ad165a95673d81L ^ ((long) x << 32) ^ Integer.toUnsignedLong(z);
        key = (key ^ (key >>> 30)) * 0xbf58476d1ce4e5b9L;
        key = (key ^ (key >>> 27)) * 0x94d049bb133111ebL;
        int index = Math.floorMod(key ^ (key >>> 31), Integer.bitCount(choices));
        // 每次清除最低候选位，余下最低位就是选中的世界朝向。
        while (index-- > 0) choices &= choices - 1;
        int facing = Integer.numberOfTrailingZeros(choices);
        // 模板正面未必朝北。旋转量为目标方向与原始方向的差。
        int original = switch (rule.front()) {
            case NORTH -> 0;
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
        };
        return TURNS[(facing - original) & 3];
    }
}
