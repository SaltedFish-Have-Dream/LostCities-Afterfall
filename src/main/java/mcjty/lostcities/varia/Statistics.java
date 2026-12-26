package mcjty.lostcities.varia;

import javax.annotation.Nullable;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 每个维度独立统计。日常只保留最近的成功耗时，主动采样时再按区块归并各阶段。 */
public final class Statistics {
    public static final int COUNT = 100;
    private final long[] recent = new long[COUNT];
    private int size;
    private int next;
    private long failures;
    private long successfulGenerations;
    private long resetAt = System.nanoTime();
    private volatile Window active;
    private Window last;

    /** 当前维度内主生成的累计成功次数，独立于可重置的耗时窗口。 */
    public synchronized long successfulGenerations() {
        return successfulGenerations;
    }

    /** 场景行与生成体使用相同的起止点，各阶段可以嵌套，不应相加。 */
    public enum Phase {
        ENTRY, LIFECYCLE, NEIGHBORS, GENERATE, HEIGHT, PLAN, TERRAIN, PLACEMENT, COMMIT, FIX,
        BUILDING, STREET, OUTSIDE, EDIT, VINES, PALETTE
    }

    private static final Phase[] PHASES = Phase.values();

    /** 所有耗时均为纳秒。详细窗口的分位数取桶上界，最近样本直接排序。 */
    public record Timing(Phase phase, long count, double mean, long min, long p50, long p95, long p99, long max) {}

    /** 边界检查中的区段查询次数、直接方块读取次数及成功清除数。 */
    public record VineStats(long queries, long reads, long removed) {}

    /** 铺设次数、独立部件次数，以及采样期间所有实际编译和展开次数。 */
    public record PaletteStats(long parts, long standalone, long compiled, long expanded) {}

    /** 只统计单格放置的水平邻接，范围填充和楼梯额外查询不在内。 */
    public record AdjacencyStats(long writes, long reused, long interior, long air, long callbacks,
                                 long changed, long crossWrites) {}

    /** 命令线程只读取不可变快照，避免在生成锁内拼接消息。 */
    public record Report(Timing recent, long failures, boolean recording, List<Timing> details, long errors,
                         long elapsed, long commits, long sections, long attempts, long retries,
                         long bytes, long measured, VineStats vines, PaletteStats palettes, AdjacencyStats adjacency) {}

    /** 仅在管理员开启详细采样后查询 JVM 计数器，不修改全局监控设置。 */
    private static final class Allocation {
        private static final com.sun.management.ThreadMXBean BEAN = findBean();

        /** 无扩展计数器或权限时，仍保留区段数量及耗时。 */
        private static com.sun.management.ThreadMXBean findBean() {
            try {
                if (ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean
                        && bean.isThreadAllocatedMemorySupported() && bean.isThreadAllocatedMemoryEnabled()) {
                    return bean;
                }
            } catch (SecurityException | LinkageError ignored) {
                // 部分启动器裁剪了 JDK 诊断模块。
            }
            return null;
        }

        /** 返回本线程累计分配字节数，负数表示没有可用读数。 */
        private static long bytes() {
            return BEAN == null ? -1 : BEAN.getCurrentThreadAllocatedBytes();
        }
    }

    /** 一次真实生成仅由当前工作线程写入，随生成上下文退出而释放。 */
    public static final class Sample {
        private final Window window;
        private final long entry;
        private final long[] nanos = new long[PHASES.length];
        private final long allocated = Allocation.bytes();
        private Phase scene;
        private int sections;
        private int commits;
        private int attempts;
        private int retries;
        private int vineQueries, vineReads, vinesRemoved;
        private int parts, standalone, compiled, expanded;
        private int writes, reused, interior, air, callbacks, changed, crossWrites;

        /** 记录生命周期锁及必要的维度刷新耗时。 */
        private Sample(Window window, long entry, long acquired) {
            this.window = window;
            this.entry = entry;
            Arrays.fill(nanos, -1);
            nanos[Phase.LIFECYCLE.ordinal()] = acquired - entry;
        }

        /** 累计一个阶段的墙钟时间，返回相同的结束时间供下一阶段复用。 */
        public long end(Phase phase, long started) {
            long now = System.nanoTime();
            int i = phase.ordinal();
            nanos[i] = Math.max(0, nanos[i]) + now - started;
            return now;
        }

        /** 场景只标记主生成路径，编辑模式单独归类。 */
        public void scene(Phase scene) {
            this.scene = scene;
        }

        /** 同一区块的中间提交和最终提交都要计入。 */
        public void committed(long started, int arrays) {
            end(Phase.COMMIT, started);
            commits++;
            sections += arrays;
        }

        /** 整次边界扫描结束后一次性登记，排除生存判断内部的附加读取。 */
        public void vines(int queries, int reads, int removed) {
            vineQueries += queries;
            vineReads += reads;
            vinesRemoved += removed;
        }

        /** 仅测量逐格铺设前的调色板准备，独立路径包含首次编译。 */
        public void partPalette(long started, boolean independent) {
            end(Phase.PALETTE, started);
            parts++;
            if (independent) standalone++;
        }

        /** 统计本线程实际编译的基础层、合并层和独立部件。 */
        public void compiledPalette() {
            compiled++;
        }

        /** 只有实际创建了新的 128 槽权重表才计数。 */
        public void expandedWeights() {
            expanded++;
        }

        /** 每次单格修正只计一次，复用区块和内圈读取两种路径可重叠。 */
        public void corrected(boolean reusedChunk, boolean inside) {
            writes++;
            if (reusedChunk) reused++;
            if (inside) interior++;
        }

        /** 只计被省略的普通空气回调，不含梯子。 */
        public void skippedAir() {
            air++;
        }

        /** 实际执行的形状回调，包括回调抛出异常的情况。 */
        public void shapeCallback() {
            callbacks++;
        }

        /** 邻居返回不同状态，即使尚未达到跨区块回写条件也计数。 */
        public void shapeChanged() {
            changed++;
        }

        /** 记录向 FULL 邻块发起的世界写入。 */
        public void crossWrite() {
            crossWrites++;
        }

        /** 只在实际消耗一次组合楼选址预算时累加。 */
        public void attempt() {
            attempts++;
        }

        /** 上次规划结果不可缓存，本次再次计算该阶段。 */
        public void retry() {
            retries++;
        }
    }

    /** 一个区间持有固定容量的直方图，探索时长不会增加保留的对象数量。 */
    private static final class Window {
        final long start = System.nanoTime();
        final Histogram[] times = new Histogram[PHASES.length];
        long elapsed, errors, commits, sections, attempts, retries, bytes, measured;
        long vineQueries, vineReads, vinesRemoved;
        long parts, standalone, compiled, expanded;
        long writes, reused, interior, air, callbacks, changed, crossWrites;

        /** 初始化各阶段的累积器。 */
        Window() {
            Arrays.setAll(times, i -> new Histogram());
        }
    }

    /** 固定桶从 1 微秒开始，每档增长约 4%，最大值单独保留。 */
    private static final class Histogram {
        private static final long[] LIMITS = limits();
        private final long[] buckets = new long[LIMITS.length];
        private long total, count, max;
        private long min = Long.MAX_VALUE;

        /** 最后一个桶容纳调试暂停等超长样本。 */
        private static long[] limits() {
            long[] values = new long[640];
            values[0] = 1_000;
            for (int i = 1; i < values.length - 1; i++) {
                values[i] = values[i - 1] + values[i - 1] / 25;
            }
            values[values.length - 1] = Long.MAX_VALUE;
            return values;
        }

        /** 每次调用的同一阶段最多入桶一次。 */
        void add(long value) {
            int index = Arrays.binarySearch(LIMITS, value);
            buckets[index < 0 ? -index - 1 : index]++;
            total += value;
            count++;
            min = Math.min(min, value);
            max = Math.max(max, value);
        }

        /** 以最小的累计达标桶估计分位数，不能超过已观测最大值。 */
        long percentile(int percent) {
            long remaining = (count * percent + 99) / 100;
            for (int i = 0; i < buckets.length; i++) {
                remaining -= buckets[i];
                if (remaining <= 0) return Math.min(max, LIMITS[i]);
            }
            return max;
        }

        /** 仅对非空阶段生成命令快照。 */
        Timing timing(Phase phase) {
            return new Timing(phase, count, (double) total / count, min, percentile(50), percentile(95), percentile(99), max);
        }
    }

    /** 关闭时不创建样本。启动或重置前已进入的请求不跨窗口登记。 */
    @Nullable
    public Sample begin(long entry, long acquired) {
        Window window = active;
        return window == null || entry - window.start < 0 ? null : new Sample(window, entry, acquired);
    }

    /** 读取结束时间和分配量后才进入归并锁，不把其他工作线程的统计开销计入样本。 */
    public void complete(long started, @Nullable Sample sample, boolean success) {
        long end = System.nanoTime();
        long allocated = sample == null ? -1 : Allocation.bytes();
        synchronized (this) {
            // 沿用原有归并锁，跨越采样重置的调用也计入缓存增长的分母。
            if (success) successfulGenerations++;
            if (started - resetAt < 0) return;
            long duration = end - started;
            if (success) {
                recent[next] = duration;
                next = (next + 1) % COUNT;
                size = Math.min(COUNT, size + 1);
            } else {
                failures++;
            }
            // 停止或重置时尚未结束的样本不进入另一轮统计。
            if (sample == null || sample.window != active) return;
            if (!success) {
                active.errors++;
                return;
            }
            sample.nanos[Phase.ENTRY.ordinal()] = end - sample.entry;
            sample.nanos[Phase.GENERATE.ordinal()] = duration;
            if (sample.scene != null) sample.nanos[sample.scene.ordinal()] = duration;
            for (int i = 0; i < PHASES.length; i++) {
                long ns = sample.nanos[i];
                if (ns >= 0) active.times[i].add(ns);
            }
            active.commits += sample.commits;
            active.sections += sample.sections;
            active.attempts += sample.attempts;
            active.retries += sample.retries;
            active.vineQueries += sample.vineQueries;
            active.vineReads += sample.vineReads;
            active.vinesRemoved += sample.vinesRemoved;
            active.parts += sample.parts;
            active.standalone += sample.standalone;
            active.compiled += sample.compiled;
            active.expanded += sample.expanded;
            active.writes += sample.writes;
            active.reused += sample.reused;
            active.interior += sample.interior;
            active.air += sample.air;
            active.callbacks += sample.callbacks;
            active.changed += sample.changed;
            active.crossWrites += sample.crossWrites;
            if (sample.allocated >= 0 && allocated >= sample.allocated) {
                active.bytes += allocated - sample.allocated;
                active.measured++;
            }
        }
    }

    /** 新开或重置采样。未开启时重置只清空历史。 */
    public synchronized void reset(boolean start) {
        next = size = 0;
        failures = 0;
        resetAt = System.nanoTime();
        last = start || active != null ? new Window() : null;
        active = last;
    }

    /** 停止详细统计并冻结已完成的记录，最近成功样本继续滚动。 */
    public synchronized void stop() {
        if (active != null) {
            active.elapsed = System.nanoTime() - active.start;
            active = null;
        }
    }

    /** 最近窗口的均值和分位数都只使用实际写入的样本。 */
    private Timing recentTiming() {
        if (size == 0) return new Timing(Phase.GENERATE, 0, 0, 0, 0, 0, 0, 0);
        long[] sorted = Arrays.copyOf(recent, size);
        Arrays.sort(sorted);
        return new Timing(Phase.GENERATE, size, (double) Arrays.stream(sorted).sum() / size, sorted[0],
                sorted[(size - 1) / 2], sorted[(size * 95 - 1) / 100], sorted[(size * 99 - 1) / 100], sorted[size - 1]);
    }

    /** 仅在查询时读取直方图，空窗口不展示伪造的耗时。 */
    public synchronized Report report() {
        Timing latest = recentTiming();
        if (last == null) return new Report(latest, failures, false, List.of(), 0, 0, 0, 0, 0, 0, 0, 0,
                new VineStats(0, 0, 0), new PaletteStats(0, 0, 0, 0), new AdjacencyStats(0, 0, 0, 0, 0, 0, 0));
        List<Timing> details = new ArrayList<>();
        for (Phase phase : PHASES) {
            Histogram h = last.times[phase.ordinal()];
            if (h.count > 0) details.add(h.timing(phase));
        }
        long elapsed = active == null ? last.elapsed : System.nanoTime() - last.start;
        return new Report(latest, failures, active != null, List.copyOf(details), last.errors, elapsed,
                last.commits, last.sections, last.attempts, last.retries, last.bytes, last.measured,
                new VineStats(last.vineQueries, last.vineReads, last.vinesRemoved),
                new PaletteStats(last.parts, last.standalone, last.compiled, last.expanded),
                new AdjacencyStats(last.writes, last.reused, last.interior, last.air, last.callbacks, last.changed, last.crossWrites));
    }
}
