package mcjty.lostcities.worldgen.street;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReferenceArray;

import static mcjty.lostcities.worldgen.street.HierarchicalStreetPlanner.BlockLayout;

/** 普通城区内街修整。V4.3 的短桥只在本街区内连接两岸，不改变主路几何。 */
public final class StreetAccess {
    /** 只查询同一维度的原始建城条件和预设占地，不得回查最终建筑或内街。 */
    public interface Land {
        /** 世界区块坐标是否可作为普通城市道路。 */
        boolean available(int x, int z);

        /** 仅供入围的整跨查询。水面须可架桥，两端须为可通行的平地。 */
        boolean bridgeSite(int x, int z, boolean water);

        /** 已确认可用的地块返回城市层级，占用路面时返回负数。无高差信息的离线图按平地处理。 */
        default int branchLevel(int x, int z) {
            return 0;
        }
    }

    /** 一个街区至多一座次干道桥。坐标从西向东或从北向南，包含两端陆地。 */
    public record Span(int x0, int z0, int x1, int z1) {
        /** 多区块建筑为两个桥头和各一格直行引道留地。 */
        public boolean protects(int x, int z) {
            return z0 == z1 ? z == z0 && (x == x0 - 1 || x == x0 || x == x1 || x == x1 + 1)
                    : x == x0 && (z == z0 - 1 || z == z0 || z == z1 || z == z1 + 1);
        }

        /** 水面仅沿桥轴贯通，侧向支路不能在水上接入。 */
        public boolean crosses(int x, int z, boolean horizontal) {
            return horizontal ? z0 == z1 && z == z0 && x > x0 && x < x1
                    : x0 == x1 && x == x0 && z > z0 && z < z1;
        }
    }

    private static final byte GAP = -2;
    static final byte OUTSIDE = -1, EMPTY = 0, BRANCH = 1, SECONDARY = 2, PRIMARY = 3, PROPOSED = 4;
    static final int MAX_SIDE = 32;
    static final int MAX_ROADS = 160;
    private static final int MAX_STRIP_LENGTH = 8;
    private static final int CACHE_SIZE = 1024;
    private final AtomicReferenceArray<Plan> cache = new AtomicReferenceArray<>(CACHE_SIZE);
    private final HierarchicalStreetPlanner roads;

    /** 每个维度规划器独享缓存，不持有世界对象或城区查询回调。 */
    StreetAccess(HierarchicalStreetPlanner roads) {
        this.roads = roads;
    }

    /** 已发布的路面快照不再修改，空数组表示该街区超预算，沿用旧版裁剪。 */
    record Plan(long key, int west, int north, int width, byte[] cells, Span span, TertiaryRoadPlanner.Summary branches) {
        /** 仅执行调试命令时格式化本主路街区的支路筛选统计。 */
        String branchDebug() {
            return branches == null ? null : branches.toString();
        }

        /** 只读取已由原规划器认领的内部地块。 */
        PlannedRoadType at(int x, int z) {
            if (cells.length == 0) return null;
            return switch (cells[(z - north) * width + x - west]) {
                case SECONDARY -> PlannedRoadType.SECONDARY;
                case BRANCH -> PlannedRoadType.TERTIARY;
                default -> PlannedRoadType.NONE;
            };
        }
    }

    /** 键使用实际主路街区，跨候选网格共享同一次裁剪。槽位冲突或并发未命中只导致重算。 */
    Plan plan(BlockLayout block, Land land) {
        PrimaryRoutes frame = block.routes();
        int west = frame.west().min(), north = frame.north().min();
        int width = frame.east().max() - west + 1, height = frame.south().max() - north + 1;
        // 非常规大街区不分配大数组，也不跨多个街区做环境查询。
        if (width > MAX_SIDE || height > MAX_SIDE) return null;
        long key = ((long) block.blockX() << 32) | Integer.toUnsignedLong(block.blockZ());
        int slot = (int) HierarchicalStreetPlanner.mix64(key) & (CACHE_SIZE - 1);
        Plan plan = cache.get(slot);
        if (plan == null || plan.key != key) {
            Work work = new Work(west, north, width, height, land, roads.settings().minBlockWidth());
            byte[] cells = work.build(roads, block);
            // 桥位确认或撤回后只布置一次支路，失败的候选不能改变已经修好的次干道。
            TertiaryRoadPlanner.Summary branches = null;
            if (cells.length != 0 && block.naturalBranches()) {
                branches = TertiaryRoadPlanner.plan(work, roads, block);
            }
            plan = new Plan(key, west, north, width, cells, work.span(), branches);
            cache.set(slot, plan);
        }
        return plan;
    }

    /** 单次构建独占的工作区。四条实际主路组成外圈，所有内街至少距数组边缘一格。 */
    static final class Work {
        final int west, north, width, minBlockWidth;
        private final Land land;
        final byte[] cells;
        private final byte[] sampled;
        final int[] steps;
        private final int[] queue;
        private final boolean[] linked;
        private int extra = 32;
        private int near = -1, far = -1;

        /** 使用扁平数组和可复用队列，避免逐个路面分配图节点。 */
        Work(int west, int north, int width, int height, Land land, int minBlockWidth) {
            this.west = west;
            this.north = north;
            this.width = width;
            this.minBlockWidth = minBlockWidth;
            this.land = land;
            steps = new int[]{-width, -1, 1, width};
            cells = new byte[width * height];
            sampled = new byte[cells.length];
            linked = new boolean[cells.length];
            queue = new int[cells.length];
        }

        /** 先从纯几何结果枚举实际道路。只对道路和可能补通的少量地块查询城市条件。 */
        byte[] build(HierarchicalStreetPlanner roads, BlockLayout block) {
            PrimaryRoutes frame = block.routes();
            int count = 0;
            for (int i = 0; i < cells.length; i++) {
                int x = west + i % width, z = north + i / width;
                if (frame.contains(x, z)) {
                    cells[i] = PRIMARY;
                } else if (x <= frame.west().at(z) || x >= frame.east().at(z)
                        || z <= frame.north().at(x) || z >= frame.south().at(x)) {
                    // 折线外侧属于邻区，绝不跨越实际主路或借用另一个街区的内街。
                    cells[i] = OUTSIDE;
                } else {
                    cells[i] = switch (roads.inside(block, x, z)) {
                        case SECONDARY -> SECONDARY;
                        case TERTIARY -> BRANCH;
                        default -> EMPTY;
                    };
                    if (cells[i] > EMPTY && ++count > MAX_ROADS) return new byte[0];
                }
            }
            // 只标记被裁掉的原生次干道，水面始终不能参与陆地补路、侧向接入或建筑分配。
            int limit = roads.settings().secondaryBridgeMaxLength();
            boolean hasGap = false;
            for (int i = 0; i < cells.length; i++) {
                if ((cells[i] == SECONDARY || cells[i] == BRANCH) && !available(i)) {
                    cells[i] = limit > 0 && cells[i] == SECONDARY ? GAP : OUTSIDE;
                    hasGap |= cells[i] == GAP;
                }
            }
            flood();
            if (hasGap && chooseBridge(limit)) {
                // 短桥只增加两个桥头之间的虚拟边。若后续补路形成短环，整块回退一次。
                byte[] original = cells.clone();
                linked[near] = linked[far] = true;
                flood();
                finish(roads.settings());
                int step = near / width == far / width ? 1 : width;
                if (approach(near - step) && approach(far + step) && !shortLoop(near, far)
                        && fitsBothSides(near, far, step)) return cells;
                System.arraycopy(original, 0, cells, 0, cells.length);
                near = far = -1;
                Arrays.fill(linked, false);
                flood();
            }
            finish(roads.settings());
            return cells;
        }

        /** 先给孤段找出口，再处理断头。回退时复用采样记录和剩余预算。 */
        private void finish(StreetPlannerSettings settings) {
            if (settings.dropTinyIslands()) dropTinyIslands();
            for (int pass = 0; pass < 4; pass++) {
                if (!repair()) break;
                flood();
            }
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] == SECONDARY && !linked[i]) cells[i] = EMPTY;
            }
            pruneStubs();
            if (settings.trimParallelEnds()) trimParallelEnds();
            // V4.5 的几何阶段没有预放支路，无需扫描和清理。
            if (!settings.naturalBranches()) cleanBranches(settings.throughMaxLength());
            // V4.4 已逐段检查新增闭环，旧存档仍按原顺序裁掉单排窄环。
            if (minBlockWidth == 0 && settings.removeNarrowLoops()) removeNarrowLoops();
        }

        /** 快照只保存绝对坐标，不保留规划时的环境查询对象。 */
        private Span span() {
            return near < 0 ? null : new Span(west + near % width, north + near / width,
                    west + far % width, north + far / width);
        }

        /** 同分时保留从北到南、从西到东的枚举顺序。 */
        private record Candidate(int start, int end, int step, int score) { }

        /** 从两岸中坐标较小的一端枚举。先救孤段，再缩短长绕行，同等收益优先窄河。 */
        private boolean chooseBridge(int limit) {
            // 只让排名前四的候选进入地形、高速和短环检查。
            Candidate[] best = null;
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] != SECONDARY) continue;
                for (int step : steps) {
                    if (step < 0 || cells[i + step] != GAP) continue;
                    int gap = 1;
                    while (gap <= limit && cells[i + (gap + 1) * step] == GAP) gap++;
                    if (gap > limit) continue;
                    int end = i + (gap + 1) * step;
                    if (cells[end] != SECONDARY || (!linked[i] && !linked[end])
                            || !approach(i - step) || !approach(end + step)) continue;
                    // 只有一两格的孤立残段不值得单独修桥。
                    if ((!linked[i] && degree(i) == 1 && degree(i - step) == 1)
                            || (!linked[end] && degree(end) == 1 && degree(end + step) == 1)) continue;
                    if (nearPrimary(i, end, step)) continue;
                    if (best == null) best = new Candidate[4];
                    int score = (linked[i] && linked[end] ? limit : 0) + gap;
                    for (int k = 0; k < best.length; k++) {
                        if (best[k] != null && score >= best[k].score) continue;
                        System.arraycopy(best, k, best, k + 1, best.length - k - 1);
                        best[k] = new Candidate(i, end, step, score);
                        break;
                    }
                }
            }
            if (best == null) return false;
            for (Candidate candidate : best) {
                if (candidate == null) break;
                int start = candidate.start, end = candidate.end, step = candidate.step;
                if (shortLoop(start, end)) continue;
                // 先排除干地缺口，最后才查询两岸和直行引道的高度与高速占用。
                int j = start + step;
                while (j < end && bridgeSite(j, true)) j += step;
                if (j != end || !bridgeSite(start, false) || !bridgeSite(end, false)
                        || !bridgeSite(start - step, false) || !bridgeSite(end + step, false)) continue;
                near = start;
                far = end;
                if (fitsBothSides(near, far, step)) return true;
                near = far = -1;
            }
            return false;
        }

        /** 用同一原点还原候选区块的世界坐标。 */
        private boolean bridgeSite(int i, boolean water) {
            return land.bridgeSite(west + i % width, north + i / width, water);
        }

        /** 两岸都要有直行引道，桥不能从一个孤点起步。 */
        private boolean approach(int i) {
            return cells[i] == SECONDARY || anchor(i);
        }

        /** 给两侧三格内的主路预留桥位，跨街区也无需询问邻区是否已生成。 */
        private boolean nearPrimary(int start, int end, int step) {
            int side = step == 1 ? width : 1;
            for (int i = start + step; i < end; i += step) {
                int offset = side == 1 ? i % width : i / width;
                int size = side == 1 ? width : cells.length / width;
                if (offset < 3 || offset + 3 >= size) return true;
                for (int d = side; d <= 3 * side; d += side) {
                    if (cells[i - d] == PRIMARY || cells[i + d] == PRIMARY) return true;
                }
            }
            return false;
        }

        /** 排除含桥周长不超过 22 格的环。将外圈主路视作可通，保守覆盖可能存在的主路桥。 */
        private boolean shortLoop(int start, int end) {
            int limit = 22 - (end / width - start / width) - (end % width - start % width);
            // 按层扫描陆地，含三级路和补线，不通过虚拟桥边。外圈可位于数组边界。
            boolean[] seen = new boolean[cells.length];
            seen[start] = true;
            queue[0] = start;
            int head = 0, tail = 1;
            for (int depth = 0; depth < limit && head < tail; depth++) {
                int boundary = tail;
                while (head < boundary) {
                    int i = queue[head++];
                    for (int step : steps) {
                        int j = i + step;
                        if (j < 0 || j >= cells.length || (Math.abs(step) == 1 && j / width != i / width)) continue;
                        if (j == end) return true;
                        if (cells[j] <= EMPTY || seen[j]) continue;
                        seen[j] = true;
                        queue[tail++] = j;
                    }
                }
            }
            return false;
        }

        /** 只从西、北两面临路的空地开始，识别单排矩形。正常宽街区及未闭合的平行道路不受影响。 */
        private void removeNarrowLoops() {
            for (int i = 0; i < cells.length; i++) {
                // 数组外圈只有主路和街区外地块，空地可安全查询四邻。
                if (cells[i] != EMPTY || cells[i - 1] < SECONDARY || cells[i - width] < SECONDARY) continue;
                if (cells[i + width] >= SECONDARY) {
                    trimStrip(i, 1, width);
                } else if (cells[i + 1] >= SECONDARY) {
                    trimStrip(i, width, 1);
                }
            }
        }

        /** 沿横向或纵向验证两侧道路和两个封口，复用洪泛队列按绕行顺序记录整圈。 */
        private void trimStrip(int first, int along, int side) {
            int length = 0;
            int end = first;
            while (cells[end] == EMPTY) {
                if (++length > MAX_STRIP_LENGTH || cells[end - side] < SECONDARY || cells[end + side] < SECONDARY) return;
                end += along;
            }
            if (cells[end] < SECONDARY) return;
            // 两条长边包含各自的两个角，短边只需补入中间一格。
            int start = first - along;
            int size = 0;
            for (int j = start; j <= end; j += along) queue[size++] = j - side;
            queue[size++] = end;
            for (int j = end; j >= start; j -= along) queue[size++] = j + side;
            queue[size++] = start;

            // 必须存在完整可走的替代路线。主路经过水面时不假定有桥，检查仍受用地预算限制。
            int firstPort = -1;
            for (int k = 0; k < size; k++) {
                int i = queue[k];
                if (cells[i] < SECONDARY) return;
                if (cells[i] == PRIMARY) {
                    // 主路必须有真实的相邻主路，不能通过裁剪后留下的孤点绕行。
                    if (!free(i) || !anchor(i)) return;
                    firstPort = k;
                    continue;
                }
                if (i == near || i == far || degree(i) >= 3) firstPort = k;
                // 支路接点若失去任一侧次干道，可能形成新的次干道断头，保守保留整圈。
                for (int step : steps) if (cells[i + step] == BRANCH) return;
            }
            if (firstPort < 0) return;
            // 仅删除两个不同接点之间最长的一段无分叉次干道。其余弧段连接全部原接点。
            int previous = firstPort, bestStart = 0, bestLength = 0;
            for (int k = firstPort + 1; k <= firstPort + size; k++) {
                int i = queue[k % size];
                if (cells[i] != PRIMARY && i != near && i != far && degree(i) < 3) continue;
                int count = k - previous - 1;
                if (count > bestLength && count < size - 1) {
                    bestStart = previous + 1;
                    bestLength = count;
                }
                previous = k;
            }
            for (int k = 0; k < bestLength; k++) cells[queue[(bestStart + k) % size]] = EMPTY;
        }

        /** 单个位置只问一次城区条件，负坐标按数组原点反算。 */
        private boolean available(int i) {
            if (sampled[i] == 0) sampled[i] = (byte) (land.available(west + i % width, north + i / width) ? 1 : -1);
            return sampled[i] > 0;
        }

        /** 主路接入口至少还要有一格可通的主路，排除河中央的孤点。 */
        private boolean anchor(int i) {
            if (cells[i] != PRIMARY || !available(i)) return false;
            for (int step : steps) {
                int j = i + step;
                if (j < 0 || j >= cells.length || (Math.abs(step) == 1 && j / width != i / width)) continue;
                if (cells[j] == PRIMARY && available(j)) return true;
            }
            return false;
        }

        /** 仅计算同级及以上邻接，三级路不能掩盖次干道缺口。 */
        private int degree(int i) {
            int count = i == near || i == far ? 1 : 0;
            for (int step : steps) if (cells[i + step] == SECONDARY || anchor(i + step)) count++;
            return count;
        }

        /** 只增加道路的修复阶段允许增量扩展，原有可达节点仍作起点。 */
        private void flood() {
            int tail = 0;
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] != SECONDARY) continue;
                for (int step : steps) {
                    if (linked[i] || anchor(i + step)) {
                        linked[i] = true;
                        queue[tail++] = i;
                        break;
                    }
                }
            }
            // 每格只入队一次，按四邻接遍历，禁止斜穿地块。
            for (int head = 0; head < tail; head++) {
                for (int step : steps) {
                    int next = queue[head] + step;
                    if (cells[next] == SECONDARY && !linked[next]) {
                        linked[next] = true;
                        queue[tail++] = next;
                    }
                }
            }
        }

        /** 裁剪和修复共用采样记录，每个街区最多补查 32 个空地。 */
        boolean free(int i) {
            if (sampled[i] == 0) {
                if (extra == 0) return false;
                extra--;
            }
            return available(i);
        }

        /** 支路和次干道补地共用预算，未确认用地不能推断为平地。 */
        int branchLevel(int i) {
            return free(i) ? land.branchLevel(west + i % width, north + i / width) : -1;
        }

        /** 排除两个桥头及其陆侧第一格引道，不在桥面开支路。 */
        boolean bridgeApproach(int i) {
            if (near < 0) return false;
            int step = near / width == far / width ? 1 : width;
            return i == near || i == far || i == near - step || i == far + step;
        }

        /** 路径已临时铺好且中途无侧接，只检查本次分出的两个面和既有桥的绕行距离。 */
        boolean fitsBranch(int from, int step) {
            return fitsBothSides(from, from + step, step) && (near < 0 || !shortLoop(near, far));
        }

        /** 临时标记候选的空地，已存在的支路不改等级。检查完立即还原，不影响后续候选。 */
        private void mark(int from, int to, int step, byte before, byte after) {
            for (int i = from + step; i != to; i += step) {
                if (cells[i] == before) cells[i] = after;
            }
        }

        /** 只检查新增连接。中间格已通过两侧净空检查，不可能从侧面分叉。 */
        private boolean fitsLink(int from, int to, int step) {
            if (minBlockWidth == 0) return true;
            mark(from, to, step, EMPTY, PROPOSED);
            boolean valid = fitsBothSides(from, from + step, step);
            mark(from, to, step, PROPOSED, EMPTY);
            return valid;
        }

        /** 新增一条无分叉线只可能分出两个相邻街区，分别沿两侧边界检查。 */
        private boolean fitsBothSides(int from, int to, int step) {
            return minBlockWidth == 0 || (fitsFace(from, to, step) && fitsFace(to, from, -step));
        }

        /** 沿道路中心线贴右边行走。两轴跨度都大于净宽下限时即可退出，不必遍历整块用地。 */
        private boolean fitsFace(int start, int next, int step) {
            int minX = start % width, maxX = minX, minZ = start / width, maxZ = minZ;
            int previous = start, current = next;
            // 每格最多四条有向边。折角、支路和桥头都在同一局部图中，不查询地形或邻区。
            for (int remaining = 4 * cells.length; remaining > 0; remaining--) {
                int x = current % width, z = current / width;
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minZ = Math.min(minZ, z);
                maxZ = Math.max(maxZ, z);
                if (maxX - minX > minBlockWidth && maxZ - minZ > minBlockWidth) return true;
                int right = Math.abs(step) == 1 ? step * width : -step / width;
                // 依次尝试右转、直行、左转和原路返回。开口路段会沿反向边回到起点。
                int forward = neighbor(current, right);
                if (forward >= 0) {
                    step = right;
                } else if ((forward = neighbor(current, step)) < 0) {
                    forward = neighbor(current, -right);
                    if (forward >= 0) {
                        step = -right;
                    } else {
                        forward = previous;
                        step = -step;
                    }
                }
                if (current == next && forward == start) return true;
                if (current == start && forward == next) return false;
                previous = current;
                current = forward;
            }
            return false;
        }

        /** 外圈主路按连续处理，次干道桥只在两端之间跨越水面，不允许侧向接入。 */
        private int neighbor(int i, int step) {
            if (i == near || i == far) {
                int axis = near / width == far / width ? 1 : width;
                if (i == near && step == axis) return far;
                if (i == far && step == -axis) return near;
            }
            int j = i + step;
            if (j < 0 || j >= cells.length || (Math.abs(step) == 1 && i / width != j / width)) return -1;
            return cells[j] > EMPTY ? j : -1;
        }

        /** 主路折角也可能围出微型环。禁止补线封闭紧邻的单格院落。 */
        private boolean enclosesLot(int i, int step, int side) {
            int lot = i + side;
            return cells[lot] == EMPTY && cells[lot + side] > EMPTY
                    && cells[lot - step] > EMPTY && cells[lot + step] > EMPTY;
        }

        /** 检查补线路径的中间格，禁止紧贴平行道路或在主路折角围出单格小环。 */
        private boolean clearSides(int i, int step) {
            int side = Math.abs(step) == 1 ? width : 1;
            return cells[i - side] <= EMPTY && cells[i + side] <= EMPTY
                    && !enclosesLot(i, step, side) && !enclosesLot(i, step, -side);
        }

        /** 比较直线短接。先按几何筛选，再查用地。优先升级已有支路，孤段最多补六格，普通断头最多四格。 */
        private boolean repair() {
            int best = Integer.MAX_VALUE, start = 0, stride = 0, length = 0;
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] != SECONDARY) continue;
                int degree = degree(i);
                if (degree == 0 || (linked[i] && degree >= 2)) continue;
                for (int step : steps) {
                    int empty = 0;
                    for (int n = 1; n <= 11; n++) {
                        int j = i + n * step;
                        if (cells[j] < EMPTY) break;
                        if (cells[j] >= SECONDARY) {
                            // 不跨路、不沿街并排铺设，现有通路必须确实接到主路。
                            int cost = (linked[i] ? 100 : 0) + empty * 12 + n;
                            if (n == 1 || cost >= best || (!linked[j] && !anchor(j))) break;
                            boolean clear = true;
                            for (int k = i + step; k != j; k += step) {
                                // 修复阶段对新用地的额外采样总量受限，按固定世界坐标顺序分配。
                                if (!free(k)) {
                                    clear = false;
                                    break;
                                }
                            }
                            if (clear && fitsLink(i, j, step)) {
                                best = cost;
                                start = i;
                                stride = step;
                                length = n - 1;
                            }
                            break;
                        }
                        if (cells[j] == EMPTY && ++empty > (linked[i] ? 4 : 6)) break;
                        if (!clearSides(j, step)) break;
                    }
                }
            }
            // 孤段无法直穿时先尝试沿河岸转向，再处理已连通的道路。
            if (best >= 100 && extra > 0 && bendToPrimary(false)) return true;
            // 直穿会围出窄环时，允许已接通的端点在原四格预算内转一次弯。
            if (length == 0) return minBlockWidth > 0 && extra > 0 && bendToPrimary(true);
            for (int n = 1; n <= length; n++) cells[start + n * stride] = SECONDARY;
            return true;
        }

        /** 孤段允许侧移绕行六格。普通断头最多补四格，侧移后不能折返。 */
        private boolean bendToPrimary(boolean connected) {
            int limit = connected ? 4 : 6;
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] != SECONDARY || linked[i] != connected || degree(i) != 1) continue;
                for (int step : steps) {
                    if (!connected && cells[i - step] == SECONDARY) continue;
                    int side = Math.abs(step) == 1 ? width : 1;
                    for (int n = 1; n < limit; n++) {
                        int turn = i + n * step;
                        if (cells[turn] != EMPTY || !clearSides(turn, step)) break;
                        // 转角前方应为空，防止本应直行的位置产生多余入口。
                        if (cells[turn + step] > EMPTY) break;
                        for (int d = -side; d <= side; d += 2 * side) {
                            if (connected && cells[i + d] >= SECONDARY) continue;
                            int m = 1;
                            while (m + n <= limit && cells[turn + m * d] == EMPTY && clearSides(turn + m * d, d)) m++;
                            int target = turn + m * d;
                            if (m < 2 || (!linked[target] && !anchor(target))) continue;
                            // 先确认目标，再检查两臂。失败时不留下半条路。
                            int a = 1, b = 1;
                            while (a <= n && free(i + a * step)) a++;
                            if (a <= n) break;
                            while (b < m && free(turn + b * d)) b++;
                            if (b < m) continue;
                            for (a = 1; a <= n; a++) cells[i + a * step] = SECONDARY;
                            for (b = 1; b < m; b++) cells[turn + b * d] = SECONDARY;
                            // 两臂均由空地生成，拒绝时整体撤回，再尝试下一个方向。
                            if (!fitsBothSides(i, i + step, step)) {
                                for (a = 1; a <= n; a++) cells[i + a * step] = EMPTY;
                                for (b = 1; b < m; b++) cells[turn + b * d] = EMPTY;
                                continue;
                            }
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        /** 已尝试架桥仍未接入的两格孤段，不再为它额外铺设折返引道。单格孤点原本就不参与补路。 */
        private void dropTinyIslands() {
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] != SECONDARY || linked[i] || degree(i) != 1) continue;
                // 只看东和南，保证每对残段只判断一次。两端均无其他次干道邻居。
                for (int step : steps) {
                    if (step < 0) continue;
                    int other = i + step;
                    if (cells[other] == SECONDARY && !linked[other] && degree(other) == 1) {
                        cells[i] = cells[other] = EMPTY;
                        break;
                    }
                }
            }
        }

        /** 从单端次干道回溯到主路或分叉点。只处理短直尾段，保留接入支路及两岸桥头引道。 */
        private void trimParallelEnds() {
            for (int tip = 0; tip < cells.length; tip++) {
                if (cells[tip] != SECONDARY || degree(tip) != 1) continue;
                for (int step : steps) {
                    if (cells[tip + step] != SECONDARY) continue;
                    int at = tip;
                    // 最多回溯两倍净宽，转角、支路入口和桥头均不得穿过。
                    for (int length = 1; length <= 2 * minBlockWidth; length++) {
                        if (at == near || at == far || touchesBranch(at)) break;
                        int next = at + step;
                        if (next == near || next == far) break;
                        if (anchor(next) || (cells[next] == SECONDARY && degree(next) >= 3)) {
                            if (length >= 3 && parallelArm(next, -step, length)) {
                                for (int pos = tip; pos != next; pos += step) cells[pos] = EMPTY;
                            }
                            break;
                        }
                        if (cells[next] != SECONDARY) break;
                        at = next;
                    }
                    break;
                }
            }
        }

        /** 支路在后续步骤整段清理，当前仍有支路接入时不提前截断。 */
        private boolean touchesBranch(int i) {
            for (int step : steps) if (cells[i + step] == BRANCH) return true;
            return false;
        }

        /** 同一条横路上另有平行主次干道，净距不足且至少并行三格，才移除开口一侧。 */
        private boolean parallelArm(int base, int along, int length) {
            int side = Math.abs(along) == 1 ? width : 1;
            for (int d = -side; d <= side; d += 2 * side) {
                int other = base;
                for (int offset = 1; offset <= minBlockWidth; offset++) {
                    // 外圈的主路可能位于数组边界，不允许跨行或越过主路进入相邻街区。
                    int next = other + d;
                    if (next < 0 || next >= cells.length || (side == 1 && other / width != next / width)) break;
                    if (!armRoad(next)) break;
                    other = next;
                    if (offset == 1) continue;
                    int run = 0;
                    for (int k = 1; k <= length; k++) {
                        int pos = other + k * along;
                        if (!armRoad(pos)) break;
                        run++;
                    }
                    if (run >= 3 && run * 2 >= length) return true;
                }
            }
            return false;
        }

        /** 仅统计连续的陆地主次路，未采样的主路共用补地预算。水面不能当作平行引道。 */
        private boolean armRoad(int pos) {
            return cells[pos] == SECONDARY || (cells[pos] == PRIMARY && free(pos));
        }

        /** 清理仅从路口或主路伸出一两格的残段，长河岸引道保留。 */
        private void pruneStubs() {
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] != SECONDARY || degree(i) != 1) continue;
                int prev = -1, current = i;
                for (int n = 0; n < 2; n++) {
                    if (current == near || current == far) break;
                    int next = -1;
                    for (int step : steps) {
                        int j = current + step;
                        if (j != prev && (cells[j] == SECONDARY || anchor(j))) next = j;
                    }
                    if (next < 0) break;
                    if (cells[next] == PRIMARY || degree(next) >= 3) {
                        cells[i] = cells[current] = EMPTY;
                        break;
                    }
                    prev = current;
                    current = next;
                }
            }
        }

        /** 按整段判断支路。两端可通则保留，单端只允许能新增临街面的短直路。 */
        private void cleanBranches(int throughMax) {
            Arrays.fill(linked, false);
            for (int i = 0; i < cells.length; i++) {
                if (cells[i] != BRANCH || linked[i]) continue;
                int tail = 1, exits = 0, firstExit = -1;
                boolean horizontal = true, vertical = true;
                linked[i] = true;
                queue[0] = i;
                for (int head = 0; head < tail; head++) {
                    int pos = queue[head];
                    horizontal &= pos / width == i / width;
                    vertical &= pos % width == i % width;
                    for (int step : steps) {
                        int j = pos + step;
                        if (cells[j] == BRANCH && !linked[j]) {
                            linked[j] = true;
                            queue[tail++] = j;
                        } else if ((cells[j] == SECONDARY || anchor(j)) && j != firstExit) {
                            firstExit = j;
                            exits++;
                        }
                    }
                }
                if (exits >= 2) continue;
                if (exits == 1 && (horizontal || vertical) && tail >= 3 && tail <= 4) {
                    // 能直穿到另一条有效道路时优先贯通，否则仅保留有实际临街价值的短路。
                    int stride = horizontal ? 1 : width;
                    boolean aligned = horizontal ? firstExit / width == i / width : firstExit % width == i % width;
                    if (aligned && extend(firstExit, i < firstExit ? -stride : stride, tail, throughMax)) continue;
                    if (servesLots(tail)) continue;
                }
                for (int k = 0; k < tail; k++) cells[queue[k]] = EMPTY;
            }
        }

        /** 在同一街区内接到对街。限补六格，整段通过检查后才写入，禁止并行挤占和单格环。 */
        private boolean extend(int from, int step, int length, int throughMax) {
            int end = length + 1;
            while (end <= Math.min(throughMax, length + 6)) {
                int i = from + step * end;
                if (cells[i] != EMPTY) break;
                if (!clearSides(i, step)) return false;
                end++;
            }
            int target = from + step * end;
            if (end <= length + 1 || !(cells[target] == SECONDARY || anchor(target))) return false;
            for (int n = length + 1; n < end; n++) if (!free(from + n * step)) return false;
            if (!fitsLink(from + length * step, target, step)) return false;
            for (int n = length + 1; n < end; n++) {
                int i = from + n * step;
                cells[i] = BRANCH;
                linked[i] = true;
            }
            return true;
        }

        /** 至少两处普通地块可以通过这条支路首次临街，已靠主次路的地块不重复计入。 */
        private boolean servesLots(int length) {
            int served = 0;
            for (int k = 0; k < length; k++) {
                for (int step : steps) {
                    int j = queue[k] + step;
                    if (cells[j] != EMPTY || degree(j) != 0) continue;
                    if (free(j) && ++served >= 2) return true;
                }
            }
            return false;
        }
    }
}
