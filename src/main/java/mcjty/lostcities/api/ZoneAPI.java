package mcjty.lostcities.api;

import mcjty.lostcities.setup.Registration;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.district.DistrictPlanner;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.Set;

/** 供 KubeJS 和其他模组在服务端主线程按方块坐标查询规划归属，不请求加载区块。 */
public final class ZoneAPI {
    /** 仅提供静态入口。 */
    private ZoneAPI() {}

    /** 通过现有生命周期入口取得当前维度的分区器，不持有存档引用。 */
    private static DistrictPlanner planner(ServerLevel level) {
        var info = Registration.LOSTCITY_FEATURE.get().getDimensionInfo(level);
        return info == null ? null : DistrictPlanner.get(info, info.getProfile());
    }

    /** 右移按负无穷方向取整，负坐标与区块索引一致。 */
    private static ChunkCoord chunk(ServerLevel level, BlockPos pos) {
        return new ChunkCoord(level.dimension(), pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** 返回完整 ID，无分区维度返回空字符串。 */
    public static String getZoneId(ServerLevel level, BlockPos pos) {
        var p = planner(level);
        return p == null ? "" : p.zoneId(chunk(level, pos));
    }

    /** 返回区域声明的只读标签集合。 */
    public static Set<String> getTraits(ServerLevel level, BlockPos pos) {
        var p = planner(level);
        return p == null ? Set.of() : p.traits(chunk(level, pos));
    }

    /** 区分大小写，未知特质返回假。 */
    public static boolean hasTrait(ServerLevel level, BlockPos pos, String trait) {
        return trait != null && getTraits(level, pos).contains(trait);
    }

    /** 道路、园区空地同样属于建设范围。 */
    public static boolean isCity(ServerLevel level, BlockPos pos) {
        var p = planner(level);
        if (p == null) return false;
        var q = chunk(level, pos);
        return p.area(q) != null || p.zone(q) != null;
    }

    /** 仅独立园区命中，旧工业扇区不属于独立园区。 */
    public static boolean isSpecialZone(ServerLevel level, BlockPos pos) {
        var p = planner(level);
        return p != null && p.area(chunk(level, pos)) != null;
    }
}
