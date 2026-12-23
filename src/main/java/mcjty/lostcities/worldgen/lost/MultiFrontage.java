package mcjty.lostcities.worldgen.lost;

import mcjty.lostcities.config.LostCityProfile;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.cityassets.MultiBuilding;
import mcjty.lostcities.worldgen.lost.cityassets.MultiBuilding.Layout;
import mcjty.lostcities.worldgen.street.PlannedRoadType;
import org.jetbrains.annotations.Nullable;

import static mcjty.lostcities.worldgen.LostCityTerrainFeature.FLOORHEIGHT;

/** 单次规划期间共享的临街查询，仅按需采样网格及其外围一圈。 */
final class MultiFrontage {
    private record Road(PlannedRoadType type, int y) {}
    private static final Road EMPTY = new Road(PlannedRoadType.NONE, 0);

    private final IDimensionInfo provider;
    private final ChunkCoord origin;
    private final int stride;
    private final Road[] roads;

    /** 数组在当前 MultiChunk 规划完成后释放，不进入全局缓存。 */
    MultiFrontage(IDimensionInfo provider, ChunkCoord origin, int size) {
        this.provider = provider;
        this.origin = origin;
        stride = size + 2;
        roads = new Road[stride * stride];
    }

    /** 仅采纳不会被后续组合楼覆盖的道路，查询相邻网格的路面时不触发其建筑规划。 */
    private Road road(int x, int z) {
        int index = (z + 1) * stride + x + 1;
        if (roads[index] != null) return roads[index];
        ChunkCoord pos = origin.offset(x, z);
        LostCityProfile profile = BuildingInfo.getProfile(pos, provider);
        PlannedRoadType type = StreetFrontage.preview(pos, provider, profile);
        Road result = EMPTY;
        if (provider.getProfile().MULTI_BUILDING_STREET_CONFLICT.roadBlocks(type)) {
            int level = BuildingInfo.getCityLevel(pos, provider);
            if (StreetFrontage.openSurface(pos, provider, profile, level)) {
                result = new Road(type, profile.GROUNDLEVEL + level * FLOORHEIGHT);
            }
        }
        roads[index] = result;
        return result;
    }

    /** 同一占地只做一次高度计算，矩形比较两个反向，正方形比较四向。 */
    @Nullable
    Layout inspect(MultiBuilding template, int turn, int x, int z) {
        var rule = template.placement();
        var entrance = rule.entrance();
        int step = template.getDimX() == template.getDimZ() ? 1 : 2;
        int limit = template.allowsRotation() ? 4 : 1;
        int ground = Integer.MIN_VALUE;
        PlannedRoadType best = PlannedRoadType.NONE;
        Layout chosen = null;
        for (int i = 0; i < limit; i += step) {
            Layout layout = template.frontageLayout(turn + i);
            var facing = layout.facing();
            int dx = facing.getStepX();
            int dz = facing.getStepZ();
            int w = layout.getDimX();
            int h = layout.getDimZ();
            // 未指定入口时从正面最西或最北的一格起逐格比较。指定后只看该子块的正前方。
            int startX = entrance == null ? (dx > 0 ? w - 1 : 0) : layout.worldX(entrance.x(), entrance.z());
            int startZ = entrance == null ? (dz > 0 ? h - 1 : 0) : layout.worldZ(entrance.x(), entrance.z());
            int length = entrance != null ? 1 : dx == 0 ? w : h;
            for (int j = 0; j < length; j++) {
                Road road = road(x + startX + dx + (dx == 0 ? j : 0), z + startZ + dz + (dz == 0 ? j : 0));
                if (road.type.compareTo(best) <= 0 || road.type.compareTo(rule.minRoadType()) < 0) continue;
                // 无道路或等级不足时无需采样整栋地坪。
                if (ground == Integer.MIN_VALUE) {
                    ChunkCoord corner = origin.offset(x, z);
                    LostCityProfile profile = BuildingInfo.getProfile(corner, provider);
                    ground = profile.GROUNDLEVEL + BuildingInfo.multiCityLevel(corner, w, h, provider, profile) * FLOORHEIGHT;
                }
                if (road.y != ground) continue;
                best = road.type;
                chosen = layout;
                // 起始方向已由世界种子决定，同级保留先遇到的方向。
                if (best == PlannedRoadType.PRIMARY) return new Layout(template, layout.rotation(), best);
            }
        }
        return chosen == null ? null : new Layout(template, chosen.rotation(), best);
    }
}
