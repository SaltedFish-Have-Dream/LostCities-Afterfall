package mcjty.lostcities.worldgen.street;

import mcjty.lostcities.worldgen.street.HierarchicalStreetPlanner.BlockLayout;
import mcjty.lostcities.worldgen.street.HierarchicalStreetPlanner.BranchCell;

import java.util.Arrays;
import java.util.Comparator;

import static mcjty.lostcities.worldgen.street.HierarchicalStreetPlanner.mix64;
import static mcjty.lostcities.worldgen.street.StreetAccess.*;

/** V4.5 在已经接通的主次路之间选择支路。坐标以区块计，数组下标只在单个主路街区内有效。 */
final class TertiaryRoadPlanner {
    // 分开保留贯通与尽头候选，避免前三名都遇到同一段河岸后无路可选。
    private static final int SHORTLIST = 3;
    private final Work work;
    private final HierarchicalStreetPlanner roads;
    private final BlockLayout block;
    private final StreetPlannerSettings settings;
    private final byte[] cells, levels;
    private final int width;
    private final Route[] links = new Route[SHORTLIST], ends = new Route[SHORTLIST];
    private final int[] seen;
    private int stamp;
    private int considered, geometry, lowValue, blocked, loops, through, bends, stubs;

    /** 统计按主路街区汇总。入围前、入围后分别记数，一个末级地块最多保留一条。 */
    record Summary(int sites, int considered, int geometry, int lowValue, int blocked, int loops,
                   int through, int bends, int stubs) { }

    /** 入口和出口不占支路长度。首臂包含转角，单端路线的出口为 -1。 */
    private record Route(int start, int step, int first, int turn, int length, int exit, int score) {
        /** 只遍历第 1 至 length 格，避免转角计入两次。 */
        int at(int n) {
            return n <= first ? start + n * step : start + first * step + (n - first) * turn;
        }
    }

    /** 只在本次计算中缓存层级与临街去重标记，不能把维度回调留在布局缓存里。 */
    private TertiaryRoadPlanner(Work work, HierarchicalStreetPlanner roads, BlockLayout block) {
        this.work = work;
        this.roads = roads;
        this.block = block;
        this.settings = roads.settings();
        cells = work.cells;
        width = work.width;
        levels = new byte[cells.length];
        seen = new int[cells.length];
    }

    /** 以叶子种子决定共用采样预算和路口的优先权，不依赖玩家从哪一格进入。 */
    static Summary plan(Work work, HierarchicalStreetPlanner roads, BlockLayout block) {
        if (block.branchCells().isEmpty()) return new Summary(0, 0, 0, 0, 0, 0, 0, 0, 0);
        TertiaryRoadPlanner planner = new TertiaryRoadPlanner(work, roads, block);
        BranchCell[] sites = block.branchCells().toArray(BranchCell[]::new);
        Arrays.sort(sites, Comparator.comparingLong(BranchCell::seed));
        for (BranchCell site : sites) planner.choose(site);
        return new Summary(sites.length, planner.considered, planner.geometry, planner.lowValue, planner.blocked,
                planner.loops, planner.through, planner.bends, planner.stubs);
    }

    /** 横、纵及四角在相同的路网快照上竞争。所有候选失败时保留整块用地。 */
    private void choose(BranchCell site) {
        Arrays.fill(links, null);
        Arrays.fill(ends, null);
        straight(site, true);
        straight(site, false);
        corners(site);
        int i = 0, j = 0;
        while (i < links.length || j < ends.length) {
            Route link = i < links.length ? links[i] : null;
            Route end = j < ends.length ? ends[j] : null;
            if (link == null && end == null) return;
            // 通过几何初选后才查询陆地和交通设施，所有落选路线共享采样记录。
            boolean useLink = end == null || (link != null && link.score >= end.score);
            Route route = useLink ? links[i++] : ends[j++];
            if (place(route)) return;
        }
    }

    /** 从安全矩形边界沿法线找到真实主路，内部切分线保持原位，不能跨过缺失的次干道。 */
    private int port(BranchCell site, boolean vertical, boolean high, int across) {
        PrimaryRoutes frame = block.routes();
        if (vertical) {
            int z = high ? site.z1() : site.z0();
            if (z == block.northZ()) z = frame.north().at(across);
            if (z == block.southZ()) z = frame.south().at(across);
            return (z - work.north) * width + across - work.west;
        }
        int x = high ? site.x1() : site.x0();
        if (x == block.westX()) x = frame.west().at(across);
        if (x == block.eastX()) x = frame.east().at(across);
        return (across - work.north) * width + x - work.west;
    }

    /** 直穿两侧满足净宽；尽头两侧至少两排，纵深足够才生成 3～4 格候选。 */
    private void straight(BranchCell site, boolean vertical) {
        int low = vertical ? site.x0() : site.z0();
        int high = vertical ? site.x1() : site.z1();
        int step = vertical ? width : 1;
        int inset = work.minBlockWidth + 1;
        // 窄地块只有尽头候选。较大地块单轴均匀取至多七个入口，也覆盖正中合法的唯一入口。
        int count = high - low - 5;
        int samples = Math.min(7, count);
        for (int i = 0; i < samples; i++) {
            int axis = low + 3 + (samples == 1 ? 0 : (i * (count - 1) + (samples - 1) / 2) / (samples - 1));
            int from = port(site, vertical, false, axis);
            int to = port(site, vertical, true, axis);
            int length = (to - from) / step - 1;
            int margin = Math.min(axis - low, high - axis);
            // 直穿上限计入错位主路的接长，避免跨越过深的街区。
            int loss = axisCost(low, high, axis);
            if (margin >= inset && length >= Math.max(work.minBlockWidth, settings.tertiaryMinLength())
                    && length <= settings.throughMaxLength()) {
                consider(site, from, step, length, step, length, to, loss);
            }
            // 河岸截断时，任一有效入口均可退回短路，无需从另一端填地。
            if (length < 7) continue;
            // 窄条和浅街区已有足够外沿，修一条尽头路通常只会切碎可建用地。
            int cost = loss + (margin == 3 ? 12 : 0) + (length < 9 ? 7 : 0);
            for (int n = Math.max(3, settings.tertiaryMinLength()); n <= Math.min(4, settings.tertiaryMaxLength()); n++) {
                // 深地块优先多服务一排住宅，短地块给尽端留下后院。
                int setback = n == (length >= 10 ? 4 : 3) ? 0 : 4;
                consider(site, from, step, n, step, n, -1, cost + setback);
                consider(site, to, -step, n, -step, n, -1, cost + setback);
            }
        }
    }

    /** 相邻两边可用时尝试一次直角转弯。内侧留足净宽，外侧至少两排用地。 */
    private void corners(BranchCell site) {
        int inset = work.minBlockWidth + 1;
        int max = settings.bendMaxLength();
        int spanX = site.x1() - site.x0(), spanZ = site.z1() - site.z0();
        if (max < 2 * inset - 1 || Math.min(spanX, spanZ) < inset + 3) return;
        for (int corner = 0; corner < 4; corner++) {
            boolean east = (corner & 1) != 0, south = (corner & 2) != 0;
            // 两臂各比较下限、上限及中间值，避开枚举整个矩形。
            int lastX = Math.min(spanX - 3, max + 1 - inset);
            int lastZ = Math.min(spanZ - 3, max + 1 - inset);
            for (int dx = inset; dx <= lastX; dx = nextArm(dx, inset, lastX, site.seed())) {
                for (int dz = inset; dz <= lastZ; dz = nextArm(dz, inset, lastZ, site.seed() >>> 1)) {
                    int x = east ? site.x1() - dx : site.x0() + dx;
                    int z = south ? site.z1() - dz : site.z0() + dz;
                    int from = port(site, true, south, x);
                    int to = port(site, false, east, z);
                    int bend = (z - work.north) * width + x - work.west;
                    // 在真实主路轮廓上计长，拐角属于首臂。
                    int first = Math.abs(bend - from) / width;
                    int length = first + Math.abs(to - bend) - 1;
                    if (length > max || length < settings.tertiaryMinLength()) continue;
                    int cost = axisCost(site.x0(), site.x1(), x) + axisCost(site.z0(), site.z1(), z);
                    if (Math.min(spanX - dx, spanZ - dz) == 3) cost += 8;
                    consider(site, from, south ? -width : width, first, east ? 1 : -1, length, to, cost);
                }
            }
        }
    }

    /** 只取两端及一个中值，奇数跨度按叶子种子选择中值的舍入方向。 */
    private static int nextArm(int value, int first, int last, long seed) {
        if (value == last) return last + 1;
        if (value != first || last == first + 1) return last;
        return (first + last + (int) (seed & 1)) / 2;
    }

    /** 用同一建筑网格内的连续净宽估计切地代价，避免切掉整段最后一个四格宽的位置。 */
    private int axisCost(int low, int high, int axis) {
        int grid = settings.lotGridSize();
        // 负坐标同样按向下取模对齐，已有道路和网格边界都能截断建筑。
        int offset = Math.floorMod(axis, grid);
        int left = Math.min(axis - low - 1, offset);
        int right = Math.min(high - axis - 1, grid - 1 - offset);
        if (left + right + 1 >= 4 && Math.max(left, right) < 4) return 12;
        return 2 * Math.min(3, Math.min(left, right));
    }

    /** 工作区外沿可能是主路，沿行查找时禁止向上一行或下一行折返。 */
    private int adjacent(int i, int step) {
        int j = i + step;
        if (j < 0 || j >= cells.length || (Math.abs(step) == 1 && j / width != i / width)) return -1;
        return cells[j] > EMPTY ? j : -1;
    }

    /** 只在直路中段增设丁字口。距离已有岔口或转角一格时禁止，两格时降低优先级。 */
    private int entryScore(int port, int inward, boolean dead) {
        if (cells[port] < SECONDARY || work.bridgeApproach(port) || adjacent(port, -inward) >= 0) return -1;
        int side = Math.abs(inward) == 1 ? width : 1;
        int score = cells[port] == SECONDARY ? 18 : 10;
        for (int d = -side; d <= side; d += 2 * side) {
            int next = adjacent(port, d);
            if (next < 0 || cells[next] < SECONDARY || work.bridgeApproach(next)) return -1;
            if (adjacent(next, inward) >= 0 || adjacent(next, -inward) >= 0) return -1;
            int second = adjacent(next, d);
            if (second < 0 || adjacent(second, inward) >= 0 || adjacent(second, -inward) >= 0) score -= 5;
        }
        if (cells[port] == PRIMARY) {
            // 相邻主路街区不读取彼此的修整结果。每三格交换一次偏好侧，禁止两侧尽头路对冲。
            int x = work.west + port % width, z = work.north + port / width;
            int line = side == 1 ? z : x, along = side == 1 ? x : z;
            int phase = Math.floorMod(mix64(line ^ (side == 1 ? 0x58L : 0x5aL)), 6);
            if ((Math.floorDiv(along + phase, 3) & 1) != (inward > 0 ? 1 : 0)) {
                if (dead) return -1;
                score -= 5;
            }
        }
        return Math.max(0, score);
    }

    /** 廉价筛选只读本地几何，不在这里触发任何地形查询。 */
    private void consider(BranchCell site, int start, int step, int first, int turn, int length, int exit, int cost) {
        considered++;
        boolean dead = exit < 0;
        int entrance = entryScore(start, step, dead);
        int departure = dead ? 0 : entryScore(exit, -turn, false);
        if (entrance < 0 || departure < 0) {
            geometry++;
            return;
        }
        Route path = new Route(start, step, first, turn, length, exit, 0);
        int lots = frontage(path, false, 0);
        if (lots < 0) {
            geometry++;
            return;
        }
        // 尽头路超过五处临街后不再奖励，避免每个入口都优先伸到四格。
        int score = entrance + departure + Math.min(dead ? 5 : 10, lots) * 5 - length * 2 - cost;
        score -= dead ? 25 : step == turn ? 4 : 21;
        // 种子只打散收益接近的候选，不占用建筑和次干道的随机序列。
        score += Math.floorMod(mix64(site.seed() ^ ((long) start << 32) ^ path.at(length)), 11) - 5;
        if (lots < 2 || score <= 0) {
            lowValue++;
            return;
        }
        Route[] top = dead ? ends : links;
        // 同入口只保留最优长度，四格末端被截断时在落地阶段退回三格。
        if (dead) {
            for (int i = 0; i < top.length && top[i] != null; i++) {
                if (top[i].start != start) continue;
                if (top[i].score >= score) return;
                System.arraycopy(top, i + 1, top, i, top.length - i - 1);
                top[top.length - 1] = null;
                break;
            }
        }
        for (int i = 0; i < top.length; i++) {
            if (top[i] != null && top[i].score >= score) continue;
            System.arraycopy(top, i, top, i + 1, top.length - i - 1);
            top[i] = new Route(start, step, first, turn, length, exit, score);
            break;
        }
    }

    /** 路面必须全部为空，除明确的两个端点外不允许四邻接产生额外路口。 */
    private boolean clear(Route route) {
        for (int n = 1; n <= route.length; n++) {
            int i = route.at(n);
            if (cells[i] != EMPTY) return false;
            for (int d : work.steps) {
                int j = i + d;
                if (cells[j] > EMPTY && !(n == 1 && j == route.start) && !(n == route.length && j == route.exit)) return false;
            }
        }
        return true;
    }

    /** 统计首次临街的不同地块，转弯内角只计一次。实际核验从远端开始，确认两处即可停止。 */
    private int frontage(Route route, boolean verify, int level) {
        if (!verify && !clear(route)) return -1;
        // 将路径与临街地块标为同一轮，路径本身不能给自己提供临街收益。
        stamp++;
        for (int n = 1; n <= route.length; n++) seen[route.at(n)] = stamp;
        int served = 0;
        for (int n = route.length; n >= 1; n--) {
            int i = route.at(n);
            for (int d : work.steps) {
                int lot = i + d;
                if (cells[lot] != EMPTY || seen[lot] == stamp) continue;
                seen[lot] = stamp;
                // 先排除已有临街面，减少需要核实的地形与层级数量。
                if (cells[lot - 1] > EMPTY || cells[lot + 1] > EMPTY
                        || cells[lot - width] > EMPTY || cells[lot + width] > EMPTY) continue;
                if (verify && level(lot) != level) continue;
                served++;
                if (verify && served >= 2) return served;
            }
        }
        return served;
    }

    /** 零表示尚未查询，负数表示无街面，其余存储城市层级加一。 */
    private int level(int i) {
        if (levels[i] == 0) {
            int actual = work.branchLevel(i);
            levels[i] = actual < 0 ? -1 : (byte) (actual + 1);
        }
        return levels[i];
    }

    /** 上级道路两侧必须能平接。跨主路只读对面的纯几何，绝不向邻区请求支路快照。 */
    private boolean openPort(int port, int inward, int level) {
        int side = Math.abs(inward) == 1 ? width : 1;
        if (cells[port] == PRIMARY) {
            int x = work.west + port % width - (side == width ? inward : 0);
            int z = work.north + port / width - (side == 1 ? inward / width : 0);
            // 对面主路外的次干道口不能形成紧挨的双丁字，允许隔一格再接入。
            for (int d = -1; d <= 1; d++) {
                int xx = side == 1 ? x + d : x;
                int zz = side == 1 ? z : z + d;
                if (roads.getRoadType(xx, zz) == PlannedRoadType.SECONDARY) return false;
            }
        }
        return level(port) == level && level(port - side) == level && level(port + side) == level;
    }

    /** 候选落地前复核出入口、地形和已有桥。任何失败只影响本候选。 */
    private boolean place(Route route) {
        if (route.exit >= 0) {
            // 先临时铺好整条路径再走两侧边界。纯几何淘汰不消耗共享的用地预算。
            for (int n = 1; n <= route.length; n++) cells[route.at(n)] = PROPOSED;
            boolean fits = work.fitsBranch(route.start, route.step);
            for (int n = 1; n <= route.length; n++) cells[route.at(n)] = EMPTY;
            if (!fits) {
                loops++;
                return false;
            }
        }
        int level = level(route.start);
        if (level < 0 || !openPort(route.start, route.step, level)
                || (route.exit >= 0 && !openPort(route.exit, -route.turn, level))) {
            blocked++;
            return false;
        }
        for (int n = 1; n <= route.length; n++) {
            if (level(route.at(n)) != level) {
                // 单端路最后一格落入河岸时可缩短，仍须验证剩余路面有实际服务价值。
                if (route.exit < 0 && n == 4 && settings.tertiaryMinLength() <= 3) {
                    route = new Route(route.start, route.step, 3, route.step, 3, -1, route.score);
                    break;
                }
                blocked++;
                return false;
            }
        }
        if (frontage(route, true, level) < 2) {
            lowValue++;
            return false;
        }
        // 验证通过才占用路面，后续地块据此避开已经使用的入口。
        for (int n = 1; n <= route.length; n++) cells[route.at(n)] = BRANCH;
        if (route.exit < 0) stubs++;
        else if (route.turn != route.step) bends++;
        else through++;
        return true;
    }
}
