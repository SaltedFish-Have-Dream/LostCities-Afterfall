package mcjty.lostcities.worldgen.lost;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import mcjty.lostcities.config.HighwayGenerationMode;
import mcjty.lostcities.config.LostCityProfile;
import mcjty.lostcities.config.StreetGenerationMode;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.regassets.data.WorldSettings;

import javax.annotation.Nullable;

/** 仅缓存允许按原算法重算的铁路判定。每个维度独享容量，不持有世界或区块。 */
public final class RailwayCache {
    public static final int MAX_ENTRIES = 32_768;

    private final Cache<ChunkCoord, Railway.RailChunkInfo> entries =
            CacheBuilder.newBuilder().maximumSize(MAX_ENTRIES).build();
    private final int spacingX;
    private final int spacingZ;

    /** 保存东西和南北方向的网格间距，单位均为区块。 */
    RailwayCache(int spacingX, int spacingZ) {
        this.spacingX = spacingX;
        this.spacingZ = spacingZ;
    }

    /** 仅开放已核对的普通地形、固定网格及无建筑禁轨回写的组合。 */
    @Nullable
    public static RailwayCache create(IDimensionInfo provider) {
        LostCityProfile profile = provider.getProfile();
        // 球体内外可能采用不同预设。允许断轨时，弯道和分岔还会查询邻线。
        if (!profile.isDefault() || profile.USE_AVG_HEIGHTMAP || profile.RAILWAYS_CAN_END
                || !profile.RAILWAYS_ENABLED || !profile.RAILWAY_STATIONS_ENABLED || !profile.RAILWAY_SURFACE_STATIONS_ENABLED
                || profile.RAILWAY_SPACING_EAST_WEST != LostCityProfile.DEFAULT_RAILWAY_SPACING
                || profile.RAILWAY_SPACING_NORTH_SOUTH != LostCityProfile.DEFAULT_RAILWAY_SPACING) {
            return null;
        }
        // 其他路网可能将整平后的高度写回规划高度图，改变重算时的车站判定。
        if (provider.getStreetGenerationMode() != StreetGenerationMode.ADAPTIVE_GRID_V4_5
                || provider.getStreetPlanner().settings().secondaryBridgeMaxLength() <= 0
                || provider.getHighwayGenerationMode() != HighwayGenerationMode.INTERCITY_NETWORK_V1
                || provider.getWorldStyle().getWorldSettings().railwayAvoidance() != WorldSettings.RailwayAvoidance.IGNORE) {
            return null;
        }
        return new RailwayCache(profile.RAILWAY_SPACING_EAST_WEST, profile.RAILWAY_SPACING_NORTH_SOUTH);
    }

    /** 原网格的两条站行和两条纵轨列各相距一个间距。保留原点偏移及负坐标取模。 */
    boolean isCandidate(ChunkCoord coord) {
        return Math.floorMod(coord.chunkZ() + 1, spacingZ) == 0
                || Math.floorMod(coord.chunkX() + 1, spacingX) == spacingX / 2;
    }

    /** 只查询已发布结果。站侧区块会递归查询邻格，不能在加载回调中计算。 */
    @Nullable
    Railway.RailChunkInfo get(ChunkCoord coord) {
        return entries.getIfPresent(coord);
    }

    /** 锁外完成计算后再原子发布，同坐标并发时沿用已发布的结果。 */
    Railway.RailChunkInfo publish(ChunkCoord coord, Railway.RailChunkInfo info) {
        Railway.RailChunkInfo existing = entries.asMap().putIfAbsent(coord, info);
        return existing == null ? info : existing;
    }

    /** 按需读取当前条目数，不遍历坐标，也不刷新条目。 */
    public int size() {
        return (int) entries.size();
    }

    /** 维度关闭时释放所有判定，下一维度实例从空表开始。 */
    public void clear() {
        entries.invalidateAll();
    }
}
