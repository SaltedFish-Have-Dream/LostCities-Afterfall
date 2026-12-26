package mcjty.lostcities.worldgen;

import mcjty.lostcities.config.HighwayGenerationMode;
import mcjty.lostcities.varia.TimedCache;
import mcjty.lostcities.worldgen.gen.Scattered;
import mcjty.lostcities.worldgen.lost.BiomeInfo;
import mcjty.lostcities.worldgen.lost.City;
import mcjty.lostcities.worldgen.lost.CitySphere;
import mcjty.lostcities.worldgen.lost.Highway;
import mcjty.lostcities.worldgen.lost.MultiChunk;
import mcjty.lostcities.worldgen.lost.Railway;
import mcjty.lostcities.worldgen.lost.RailwayCache;
import mcjty.lostcities.worldgen.lost.StructureAvoidance;
import mcjty.lostcities.worldgen.plan.ChunkPlanner;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 每个维度只保留上次手动查询的数字，不保存世界、规划对象或历史序列。 */
public final class CacheStatistics {
    private final Map<String, Integer> previous = new HashMap<>();
    private long lastTime;
    private long lastSuccesses;

    /** 清扫信息仅适用于有过期时间的表，差值为两次查询之间的净变化。 */
    public record Row(String label, int entries, int delta, @Nullable TimedCache.Snapshot cleanup) {}

    /** 两次查询之间经过的纳秒及本维度主生成成功次数。首次查询仅建立基线。 */
    public record Report(boolean first, long elapsed, long successes, List<Row> rows) {}

    /** 查询在服务端命令线程执行。表独立读取，生成过程不等待整个报告完成。 */
    Report sample(IDimensionInfo info, long successes, TimedCache.Snapshot heights, int pendingHeights) {
        long now = System.nanoTime();
        boolean first = previous.isEmpty();
        List<Row> rows = new ArrayList<>();
        rows.add(row("当前·高度图", heights));
        rows.add(row("当前·在途高度", pendingHeights, null));
        if (info.getHighwayGenerationMode() == HighwayGenerationMode.INTERCITY_NETWORK_V1) {
            rows.add(row("当前·高速任务", info.getHighwayPlanningService().cachedFutureCount(), null));
        }
        RailwayCache railways = info.getRailwayCache();
        if (railways != null) {
            rows.add(row("当前·铁路（上限 " + RailwayCache.MAX_ENTRIES + "）", railways.size(), null));
        }
        rows.add(row("共享·区块计划", ChunkPlanner.planSnapshot()));
        rows.add(row("共享·城市等级", ChunkPlanner.levelSnapshot()));
        rows.add(row("共享·群系", BiomeInfo.cacheSnapshot()));
        rows.add(row("共享·城市风格", City.cacheSnapshot()));
        rows.add(row("共享·组合楼", MultiChunk.cacheSnapshot()));
        rows.add(row("共享·铁路回退及禁轨", Railway.cachedEntries(), null));
        rows.add(row("共享·散布", Scattered.cachedEntries(), null));
        rows.add(row("共享·结构避让", StructureAvoidance.cachedEntries(), null));
        rows.add(row("共享·球体", CitySphere.cachedEntries(), null));
        rows.add(row("共享·旧高速", Highway.cachedEntries(), null));
        Report report = new Report(first, first ? 0 : now - lastTime,
                first ? 0 : successes - lastSuccesses, List.copyOf(rows));
        lastTime = now;
        lastSuccesses = successes;
        return report;
    }

    /** 读取同一次快照中的大小及清扫信息。 */
    private Row row(String label, TimedCache.Snapshot snapshot) {
        return row(label, snapshot.entries(), snapshot);
    }

    /** 原地替换上次的条目数，首次观察不推算增速。 */
    private Row row(String label, int count, @Nullable TimedCache.Snapshot cleanup) {
        Integer old = previous.put(label, count);
        return new Row(label, count, old == null ? 0 : count - old, cleanup);
    }
}
