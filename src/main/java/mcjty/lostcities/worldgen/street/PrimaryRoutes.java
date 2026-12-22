package mcjty.lostcities.worldgen.street;

import java.util.Arrays;
import java.util.Comparator;
import java.util.PriorityQueue;

/** V4 按区块规划两端共享的主干道。所有边均按世界坐标递增方向求解。 */
record PrimaryRoutes(Track west, Track north, Track east, Track south) {
    private static final int LEAD = 6;
    private static final int STEP = 10;
    private static final int TURN = 50;

    /** 沿主行进轴查询另一轴坐标。转弯列包含整条横移路面，两端以直线延伸穿过路口。 */
    record Track(int from, int to, int bend) {
        /** 左侧或上侧地块的安全内边界。 */
        int min() { return Math.min(from, to); }

        /** 右侧或下侧地块的安全内边界。 */
        int max() { return Math.max(from, to); }

        /** 判断实际道路占用，含横移段的两个直角。 */
        boolean contains(int along, int cross) {
            return along == bend ? cross >= min() && cross <= max() : cross == at(along);
        }

        /** 已排除路面后，用端点位置判断地块属于哪一侧。 */
        int at(int along) { return along < bend ? from : to; }
    }

    /** 共边位于任意一侧时都由同一条线段认领。 */
    boolean contains(int x, int z) {
        return west.contains(z, x) || east.contains(z, x) || north.contains(x, z) || south.contains(x, z);
    }

    /** 以两条直行线作为搜索状态，折点记录已完成横移的位置。 */
    private record Visit(int state, int cost, int estimate, int bend) { }

    /** 受限 A*。一次横移压成一条边，禁止折返，至多展开两倍路段长度的状态。 */
    static Track route(int start, int end, int from, int to, int nominalStart, int nominalEnd, long seed) {
        if (from == to) return new Track(from, to, start);
        // 路口前后留直行距离，且不能进入相邻规划单元的角部偏移范围。
        int first = Math.max(start + LEAD, nominalStart + 4);
        int last = Math.min(end - LEAD, nominalEnd - 4);
        int length = last - first;
        if (length < 0) throw new IllegalArgumentException("Insufficient primary road clearance");
        // 偶数状态为起始线，奇数为目标线。相同估值按状态编号确定顺序。
        int goal = length * 2 + 1;
        int[] best = new int[goal + 1];
        Arrays.fill(best, Integer.MAX_VALUE);
        best[0] = 0;
        PriorityQueue<Visit> open = new PriorityQueue<>(Comparator.comparingInt(Visit::estimate).thenComparingInt(Visit::state));
        // 横移必须经过两次转向，作为尚未换线时的估价下界。
        int shift = Math.abs(from - to) * STEP + 2 * TURN;
        open.add(new Visit(0, 0, length * STEP + shift, 0));
        while (!open.isEmpty()) {
            Visit v = open.remove();
            if (v.cost != best[v.state]) continue;
            if (v.state == goal) return new Track(from, to, v.bend);
            int along = first + v.state / 2;
            boolean before = (v.state & 1) == 0;
            // 直行保留当前线，剩余直线距离与尚未执行的换线构成启发式下界。
            if (along < last) {
                int remaining = (last - along - 1) * STEP + (before ? shift : 0);
                offer(open, best, v.state + 2, v.cost + STEP, remaining, v.bend);
            }
            if (before) {
                // 避开内街常见的等分接入口，减少在弯心形成十字路口的机会。
                int distance = along - nominalStart;
                int span = nominalEnd - nominalStart;
                int clearance = Math.min(Math.abs(distance - span / 2),
                        Math.min(Math.abs(distance - span / 3), Math.abs(distance - 2 * span / 3)));
                // 独立坐标扰动令等价路径分散，不改变其他路段的随机序列。
                long roll = seed + along * 0x9e3779b97f4a7c15L;
                int penalty = Math.max(0, 2 - clearance) * 12 + (int) ((roll ^ (roll >>> 29)) & 15);
                offer(open, best, v.state + 1, v.cost + shift + penalty, (last - along) * STEP, along);
            }
        }
        throw new IllegalStateException("Disconnected primary route");
    }

    /** 仅在到达同一位置同一方向的代价更低时入队。 */
    private static void offer(PriorityQueue<Visit> open, int[] best, int state, int cost, int remaining, int bend) {
        if (cost < best[state]) {
            best[state] = cost;
            open.add(new Visit(state, cost, cost + remaining, bend));
        }
    }
}
