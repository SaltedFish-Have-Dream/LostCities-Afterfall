package mcjty.lostcities.worldgen.district;

/** 单个普通城市的局部选址。所有偏移和距离以区块计，工作数组不跨线程共享。 */
public final class CitySiteSearch {
    public static final int RANGE = 8;
    private static final int STEP = 2;
    private static final double MAX_LOSS = 0.10;
    private static final double MIN_GAIN = 0.06;

    /** 由调用方提供地形、邻区避让和最终建城核验，坐标均相对原中心。 */
    public interface Probe {
        /** 只读基础地形，可在候选之间复用。 */
        boolean flat(int dx, int dz);

        /** 只按周围原始中心判断，不能递归查询迁移结果。 */
        boolean allowed(int dx, int dz);

        /** 核验最终位置的完整高度、群系、出生点限制和预设占地。 */
        boolean confirm(int dx, int dz);
    }

    /** 只返回位移，由原址提供半径。 */
    public record Shift(int dx, int dz) {}
    private static final Shift STAY = new Shift(0, 0);

    /** 相对原址的区块偏移。新址严格归本中心，且不能向相距不足六区块的邻址继续靠近。 */
    public static boolean keepsDistance(int dx, int dz, int neighborX, int neighborZ) {
        int x = neighborX - dx, z = neighborZ - dz;
        int gap = x * x + z * z;
        return gap > dx * dx + dz * dz && gap >= Math.min(36, neighborX * neighborX + neighborZ * neighborZ);
    }

    /** 可建面积用于原址保护，连通面积用于筛选和排序。 */
    private record Rating(Shift shift, double core, double dense, double score, boolean fits) {
        /** 原本合格时要求明显改善，两圈均不能牺牲过多可建面积。 */
        boolean improves(Rating original) {
            return fits && core + MAX_LOSS >= original.core && dense + MAX_LOSS >= original.dense
                    && (!original.fits || score >= original.score + MIN_GAIN);
        }
    }

    private final Probe probe;
    private final double innerSquared, outerSquared;
    private final int reach, width, middle;
    private final byte[] land, seen;
    private final int[] queue;
    private final int[] edges;
    private byte visit;

    /** 输入为两圈外沿的区块半径，外加两格边框以便粗筛时安全访问四邻。 */
    public CitySiteSearch(double inner, double outer, Probe probe) {
        this.probe = probe;
        innerSquared = inner * inner;
        outerSquared = outer * outer;
        reach = (int) Math.ceil(outer) - 1;
        int half = RANGE + reach + STEP;
        width = 2 * half + 1;
        middle = half * (width + 1);
        land = new byte[width * width];
        seen = new byte[land.length];
        queue = new int[land.length];
        edges = new int[]{1, -1, width, -width};
    }

    /** 每个相对坐标至多采样一次，0 未查，1 可建，2 不可建。 */
    private boolean flat(int dx, int dz) {
        int index = middle + dx + dz * width;
        if (land[index] == 0) {
            land[index] = (byte) (probe.flat(dx, dz) ? 1 : 2);
        }
        return land[index] == 1;
    }

    /** 在同一格距上统计面积并从中心四邻接搜索，分界点归外圈。 */
    private Rating rate(Shift shift, int step) {
        int cx = shift.dx, cz = shift.dz;
        int core = 0, dense = 0, flatCore = 0, flatDense = 0;
        int limit = reach / step * step;
        for (int z = -limit; z <= limit; z += step) {
            for (int x = -limit; x <= limit; x += step) {
                int d = x * x + z * z;
                if (d >= outerSquared) continue;
                boolean buildable = flat(cx + x, cz + z);
                if (d < innerSquared) {
                    core++;
                    if (buildable) flatCore++;
                } else {
                    dense++;
                    if (buildable) flatDense++;
                }
            }
        }
        int root = middle + cx + cz * width;
        int count = 0, connectedCore = 0;
        // 单次最多评估 49 + 3 个位置，访问标记不会回绕。
        visit++;
        if (land[root] == 1) {
            queue[count++] = root;
            seen[root] = visit;
        }
        for (int i = 0; i < count; i++) {
            int p = queue[i];
            if (distanceSquared(p, root) < innerSquared) connectedCore++;
            for (int edge : edges) {
                int next = p + edge * step;
                // 邻近候选的采样已在表中，不能跨出当前候选的外圈。
                if (seen[next] == visit || land[next] != 1 || distanceSquared(next, root) >= outerSquared) continue;
                seen[next] = visit;
                queue[count++] = next;
            }
        }
        double a = (double) connectedCore / core;
        double b = (double) (count - connectedCore) / Math.max(1, dense);
        double continuity = (double) count / Math.max(1, flatCore + flatDense);
        // 相近分数优先留在原址附近，避免在平坦城区无意义地移动。
        double score = .55 * a + .35 * b + .10 * continuity - .0125 * Math.sqrt(cx * cx + cz * cz);
        return new Rating(shift, (double) flatCore / core, (double) flatDense / Math.max(1, dense),
                score, a >= .60 && b >= .35);
    }

    /** 数组行列须分别作差，线性索引之差不能直接表示横向位移。 */
    private int distanceSquared(int p, int root) {
        int x = p % width - root % width, z = p / width - root / width;
        return x * x + z * z;
    }

    /** 固定顺序粗筛 49 个点，逐区块复核最多两个候选与原址，不合格就保留原中心。 */
    public Shift choose() {
        Rating first = null, second = null;
        for (int z = -RANGE; z <= RANGE; z += STEP) {
            for (int x = -RANGE; x <= RANGE; x += STEP) {
                if (x * x + z * z > RANGE * RANGE || !flat(x, z) || !probe.allowed(x, z)) continue;
                Rating candidate = rate(new Shift(x, z), STEP);
                if (first == null || candidate.score > first.score) {
                    second = first;
                    first = candidate;
                } else if (second == null || candidate.score > second.score) {
                    second = candidate;
                }
            }
        }
        if (first == null) return STAY;
        Rating original = rate(STAY, 1);
        Rating best = null;
        for (Rating candidate : new Rating[]{first, second}) {
            if (candidate == null || candidate.shift.equals(STAY)) continue;
            Rating fine = rate(candidate.shift, 1);
            if (fine.improves(original) && (best == null || fine.score > best.score)
                    && probe.confirm(fine.shift.dx, fine.shift.dz)) {
                best = fine;
            }
        }
        return best == null ? STAY : best.shift;
    }
}
