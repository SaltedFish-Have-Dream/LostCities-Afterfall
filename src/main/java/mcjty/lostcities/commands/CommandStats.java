package mcjty.lostcities.commands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.ArgumentBuilder;
import mcjty.lostcities.setup.Registration;
import mcjty.lostcities.varia.Statistics;
import mcjty.lostcities.varia.TimedCache;
import mcjty.lostcities.worldgen.CacheStatistics;
import mcjty.lostcities.worldgen.IDimensionInfo;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import java.util.Locale;

/** 在命令来源维度查询最近样本，或控制详细采样窗口。 */
public final class CommandStats {
    private enum Action { SHOW, START, STOP, RESET, CACHE }

    /** 默认查询面向玩家，修改采样窗口需要二级权限。 */
    public static ArgumentBuilder<CommandSourceStack, ?> register(CommandDispatcher<CommandSourceStack> dispatcher) {
        // 裸命令保持原有的只读用途。
        var root = Commands.literal("stats").executes(context -> run(context.getSource(), Action.SHOW));
        for (Action action : Action.values()) {
            if (action == Action.SHOW) continue;
            // 只有管理员可调整采样或推进当前维度的缓存对照基线。
            root.then(Commands.literal(action.name().toLowerCase(Locale.ROOT))
                    .requires(source -> source.hasPermission(2))
                    .executes(context -> run(context.getSource(), action)));
        }
        return root;
    }

    /** 支持玩家和控制台的执行维度，读取时不触发区块生成。 */
    private static int run(CommandSourceStack source, Action action) {
        IDimensionInfo info = Registration.LOSTCITY_FEATURE.get().getDimensionInfo(source.getLevel());
        if (info == null) {
            source.sendFailure(Component.literal("当前维度未配置 Lost Cities。"));
            return 0;
        }
        if (action == Action.CACHE) {
            showCaches(source, info);
            return 1;
        }
        Statistics stats = info.getFeature().getStatistics();
        switch (action) {
            case START -> stats.reset(true);
            case STOP -> stats.stop();
            case RESET -> stats.reset(false);
            case SHOW -> { }
        }
        Statistics.Report report = stats.report();
        String status = report.recording() ? "采样中" : report.elapsed() > 0 ? "已停止" : "未开启";
        send(source, "%s  详细统计%s  重置后失败 %d", info.getType().location(), status, report.failures());
        if (report.recent().count() == 0) {
            send(source, "尚无成功生成的区块。");
        } else {
            showTiming(source, "最近", report.recent());
        }
        if (report.elapsed() > 0) {
            long count = 0;
            for (Statistics.Timing timing : report.details()) {
                if (timing.phase() == Statistics.Phase.ENTRY) count = timing.count();
            }
            double seconds = report.elapsed() / 1e9;
            send(source, "%.2fs  成功 %d  失败 %d  %.2f 次/s（模组调用）", seconds, count, report.errors(), count / seconds);
            String allocation = report.measured() == 0 ? "不可用" : String.format(Locale.ROOT,
                    "%.1f KiB/次", (double) report.bytes() / report.measured() / 1024);
            send(source, "线程分配 %s  区段数组 %d  提交 %d  组合楼尝试 %d  规划重算 %d",
                    allocation, report.sections(), report.commits(), report.attempts(), report.retries());
            Statistics.VineStats vines = report.vines();
            send(source, "边界藤蔓  区段查询 %d  逐格读取 %d  已清除 %d", vines.queries(), vines.reads(), vines.removed());
            Statistics.PaletteStats palettes = report.palettes();
            send(source, "部件铺设 %d  独立调色板 %d  各层编译 %d  新建权重表 %d",
                    palettes.parts(), palettes.standalone(), palettes.compiled(), palettes.expanded());
            Statistics.AdjacencyStats adjacency = report.adjacency();
            send(source, "单格修正 %d  复用区块 %d  内圈 %d  省略空气回调 %d",
                    adjacency.writes(), adjacency.reused(), adjacency.interior(), adjacency.air());
            send(source, "邻接回调 %d  状态变化 %d  跨块回写 %d",
                    adjacency.callbacks(), adjacency.changed(), adjacency.crossWrites());
            if (!report.details().isEmpty()) {
                send(source, "详细窗口分位数为估计值，阶段有重叠。");
                for (Statistics.Timing timing : report.details()) {
                    showTiming(source, timing.phase().name(), timing);
                }
            }
        }
        return 1;
    }

    /** 仅在手动查询时读取堆使用量，不请求 GC，不改变详细计时开关。 */
    private static void showCaches(CommandSourceStack source, IDimensionInfo info) {
        CacheStatistics.Report report = info.getFeature().sampleCaches();
        Runtime runtime = Runtime.getRuntime();
        long committed = runtime.totalMemory();
        send(source, "%s  JVM 堆已用 / 已提交 / 上限  %.1f / %.1f / %.1f MiB",
                info.getType().location(), (committed - runtime.freeMemory()) / 1048576.0,
                committed / 1048576.0, runtime.maxMemory() / 1048576.0);
        if (report.first()) {
            send(source, "已建立本维度基线。再次查询可看净增量。");
        } else {
            send(source, "间隔 %.1f 秒，本维度成功生成 %d 次。共享表含其他维度。", report.elapsed() / 1e9, report.successes());
        }
        send(source, "表名  条目（净增量）  每万次净增  |  累计清扫次数 / 移除数 / 总毫秒 / 最长毫秒");
        for (CacheStatistics.Row row : report.rows()) {
            String change = report.first() ? "" : String.format(Locale.ROOT, "（%+d）", row.delta());
            String rate = report.successes() == 0 ? "" : String.format(Locale.ROOT, "  %+.1f", row.delta() * 10000.0 / report.successes());
            TimedCache.Snapshot sweep = row.cleanup();
            String cleanup = sweep == null ? "" : String.format(Locale.ROOT, "  |  %d / %d / %.3f / %.3f",
                    sweep.sweeps(), sweep.removed(), sweep.totalNanos() / 1e6, sweep.maxNanos() / 1e6);
            send(source, "%s  %d%s%s%s", row.label(), row.entries(), change, rate, cleanup);
        }
    }

    /** 两类窗口均以毫秒显示，最近窗口使用精确排序。 */
    private static void showTiming(CommandSourceStack source, String label, Statistics.Timing t) {
        send(source, "%s n=%d  均值 %.3f  最小 %.3f  P50 %.3f  P95 %.3f  P99 %.3f  最大 %.3f ms",
                label, t.count(), t.mean() / 1e6, t.min() / 1e6, t.p50() / 1e6, t.p95() / 1e6, t.p99() / 1e6, t.max() / 1e6);
    }

    /** 统一小数点格式，只向请求者发送报告。 */
    private static void send(CommandSourceStack source, String format, Object... args) {
        source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, format, args)).withStyle(ChatFormatting.YELLOW), false);
    }
}
