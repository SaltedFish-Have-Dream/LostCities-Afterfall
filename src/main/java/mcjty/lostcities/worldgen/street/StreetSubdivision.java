package mcjty.lostcities.worldgen.street;

import java.util.List;
import java.util.TreeSet;

import static mcjty.lostcities.worldgen.street.HierarchicalStreetPlanner.*;

/** V4.1 单个街区的临时规划器。所有坐标均为世界区块坐标，矩形四边是道路。 */
final class StreetSubdivision {
    private final HierarchicalStreetPlanner planner;
    private final StreetPlannerSettings settings;
    private final PrimaryRoutes routes;
    private final int west, north, east, south;
    private final boolean[] ports;
    // 只在分割期间追加。旧模式和超预算回退传入 null，仍在叶子内直接选路。
    private final List<BranchCell> branchCells;
    private final TreeSet<Integer> xs = new TreeSet<>();
    private final TreeSet<Integer> zs = new TreeSet<>();

    /** 记录分隔线接入口和可选的支路候选列表，均不读取实际区块。 */
    StreetSubdivision(HierarchicalStreetPlanner planner, PrimaryRoutes routes, int west, int north, int east, int south,
                      List<BranchCell> branchCells) {
        this.planner = planner;
        this.settings = planner.settings();
        this.routes = routes;
        this.west = west;
        this.north = north;
        this.east = east;
        this.south = south;
        this.branchCells = branchCells;
        ports = new boolean[(east - west + 1) * (south - north + 1)];
    }

    /** 调试输出为所有纵向分隔段所在的 X 坐标，不代表它们贯穿整个街区。 */
    List<Integer> axesX() { return List.copyOf(xs); }

    /** 调试输出为所有横向分隔段所在的 Z 坐标。 */
    List<Integer> axesZ() { return List.copyOf(zs); }

    /** 仅内部节点含分隔线和两个子矩形，仅叶子可含支路。 */
    record Node(boolean vertical, int at, Node low, Node high, Branch branch) {
        /** 叶子没有分隔线，坐标零本身仍然可以是合法路面。 */
        boolean split() { return low != null; }

        /** 从根沿唯一一侧下降，遇到分隔线即返回，避免扫描整棵树。 */
        Node locate(int x, int z) {
            Node node = this;
            while (node.split()) {
                int coordinate = node.vertical ? x : z;
                if (coordinate == node.at) break;
                node = coordinate < node.at ? node.low : node.high;
            }
            return node;
        }

        /** 转弯处返回覆盖当前地块的那一段，建筑地块返回空。 */
        TertiaryRoadSegment segmentAt(int x, int z) {
            if (branch == null) return null;
            if (branch.first().contains(x, z)) return branch.first();
            return branch.exit() != null && branch.exit().contains(x, z) ? branch.exit() : null;
        }
    }

    /** 横纵预算分别限制任意一条横截面穿过的次干道数。 */
    Node plan(int countX, int countZ, long seed) {
        return divide(west, north, east, south, countX, countZ, seed);
    }

    /** 先分长边。两侧独立选线，后规划的一侧可以避开对面的接入口。 */
    private Node divide(int x0, int z0, int x1, int z1, int nx, int nz, long seed) {
        if (nx == 0 && nz == 0) {
            return new Node(false, 0, null, null, chooseBranch(x0, z0, x1, z1, seed));
        }
        // 尺寸相近时随机选择优先方向，窄长地块优先缩短长边。
        boolean vertical = nz == 0 || (nx > 0 && x1 - x0 + Math.floorMod(seed, 7) - 3 >= z1 - z0);
        int count = vertical ? nx : nz;
        int start = vertical ? x0 : z0;
        int end = vertical ? x1 : z1;
        int a = vertical ? z0 : x0;
        int b = vertical ? z1 : x1;
        // 分隔线消耗一次预算，偶数条时按种子决定哪侧多分一次。
        int before = (count - 1 + (int) (seed & 1)) / 2;
        int after = count - 1 - before;
        int at = chooseCut(vertical, start, end, a, b, before, after, seed);
        (vertical ? xs : zs).add(at);
        ports[index(vertical, at, a)] = true;
        ports[index(vertical, at, b)] = true;

        // 较短的一侧可少接一段横路，留下整块用地。用户指定的最小条数优先。
        int across = vertical ? nz : nx;
        int minimum = vertical ? settings.secondaryMinCountZ() : settings.secondaryMinCountX();
        boolean smallerFirst = at - start < end - at || (at - start == end - at && (seed & 2) == 0);
        boolean omit = across > minimum && Math.min(at - start, end - at) <= 12
                && unitDouble(mix64(seed ^ 0x4f4d4954L)) < 0.55;
        int first = omit && smallerFirst ? across - 1 : across;
        int second = omit && !smallerFirst ? across - 1 : across;
        // 子树固定使用西/北在前的顺序，与外部请求区块的顺序无关。
        long lowSeed = mix64(seed + 0x9e3779b97f4a7c15L);
        long highSeed = mix64(seed + 0xc2b2ae3d27d4eb4fL);
        Node low = vertical ? divide(x0, z0, at, z1, before, first, lowSeed)
                : divide(x0, z0, x1, at, first, before, lowSeed);
        Node high = vertical ? divide(at, z0, x1, z1, after, second, highSeed)
                : divide(x0, at, x1, z1, second, after, highSeed);
        return new Node(vertical, at, low, high, null);
    }

    /** 在等分点附近最多比较七条分隔线，分数越小越好。 */
    private int chooseCut(boolean vertical, int start, int end, int a, int b, int before, int after, long seed) {
        int edge = settings.minimumEdgeDistance();
        int gap = settings.minimumRoadSeparation();
        // 提前扣除剩余分隔线所需的空间，边界为主路时使用主路退距。
        int first = start + (start == (vertical ? west : north) ? edge : gap) + before * gap;
        int last = end - (end == (vertical ? east : south) ? edge : gap) - after * gap;
        int parts = before + after + 2;
        int center = start + ((end - start) * (before + 1) + parts / 2) / parts;
        center = Math.max(first, Math.min(last, center));
        // 随机偏好与硬间距分开，让同宽街区也能有不同的分割比例。
        int preferred = center + Math.floorMod(mix64(seed), 5) - 2;
        int best = center;
        int lowest = Integer.MAX_VALUE;
        for (int at = Math.max(first, center - 3); at <= Math.min(last, center + 3); at++) {
            // 保护净宽至少四格的地块，并给两侧后续道路留下均衡空间。
            int narrow = Math.max(0, 5 * (before + 1) - (at - start))
                    + Math.max(0, 5 * (after + 1) - (end - at));
            int cost = narrow * 22 + Math.abs(at - preferred) * 5 + Math.abs(at - center) * 2;
            // 在不挤窄子地块的前提下，优先靠近建筑网格边界，减少切碎完整方形用地。
            cost += frontageLoss(start, end, at) * 6;
            cost += portCost(vertical, at, a) + portCost(vertical, at, b);
            // 平分时使用种子打散，避免固定向西或向北偏移。
            cost += Math.floorMod(mix64(seed ^ at), 5);
            if (cost < lowest) {
                lowest = cost;
                best = at;
            }
        }
        return best;
    }

    /** 按纵横方向统一换算临时接入口的行优先下标。 */
    private int index(boolean vertical, int at, int edge) {
        return ((vertical ? edge : at) - north) * (east - west + 1) + (vertical ? at : edge) - west;
    }

    /** 两个相距一格的丁字口比十字口更难通行，尽量错开至少两格。主路转角附近也降权。 */
    private int portCost(boolean vertical, int at, int edge) {
        if (ports[index(vertical, at - 1, edge)] || ports[index(vertical, at + 1, edge)]) return 64;
        if (ports[index(vertical, at, edge)]) return 15;
        PrimaryRoutes.Track track = vertical ? (edge == north ? routes.north() : edge == south ? routes.south() : null)
                : (edge == west ? routes.west() : edge == east ? routes.east() : null);
        if (track == null) return 0;
        if (track.from() != track.to() && Math.abs(track.bend() - at) <= 1) return 40;
        // 用实际主路坐标生成两侧共用的交错接入口偏好，无需查询相邻布局。
        // 每两格一组，使偏移后的两处丁字口有直行空间。跨负坐标仍使用向下取整。
        boolean lowSide = edge == (vertical ? south : east);
        int line = track.at(at);
        int phase = (int) mix64(line + (vertical ? 0x584dL : 0x5a4dL)) & 3;
        boolean preferLowSide = (Math.floorDiv(at + phase, 2) & 1) == 0;
        return preferLowSide == lowSide ? 0 : 22;
    }

    /** 估计一条路切掉的 2～4 区块宽候选区间，限定在同一建筑网格和两条已有道路之间。 */
    private int frontageLoss(int start, int end, int at) {
        int grid = settings.lotGridSize();
        // 负坐标用向下取模，与 MultiChunk 的 floorDiv 边界一致。
        int offset = Math.floorMod(at, grid);
        int left = Math.min(at - start - 1, offset);
        int right = Math.min(end - at - 1, grid - 1 - offset);
        int lost = 0;
        for (int width = 2; width <= 4; width++) {
            // 起点最多向左移 width-1 格，右侧空间不足时则必须提前起步。
            lost += Math.max(0, Math.min(left, width - 1) - Math.max(0, width - 1 - right) + 1);
        }
        return lost;
    }

    /** 每个叶子只抽一次。后置模式保留边界和种子，旧模式继续比较三条几何候选。 */
    private Branch chooseBranch(int x0, int z0, int x1, int z1, long seed) {
        if (unitDouble(mix64(seed ^ 0x4252414e4348L)) >= settings.tertiaryChance()) return null;
        if (branchCells != null) {
            // 上限低于下限时所有支路均关闭，包括单独配置长度的直穿和转弯。
            if (settings.tertiaryMaxLength() >= settings.tertiaryMinLength()) {
                branchCells.add(new BranchCell(x0, z0, x1, z1, seed));
            }
            // 只留下次干道骨架，等城市裁剪和次干道修复结束再利用真实接入点。
            return null;
        }
        Branch best = null;
        int lowest = Integer.MAX_VALUE;
        boolean connected = settings.throughMaxLength() > 0;
        for (int i = 0; i < 3; i++) {
            // 旧版完整保留候选序列，V4.2 才按支路用途筛选。
            long id = mix64(seed + i);
            Branch path = connected ? planner.localBranch(id, x0, x1, z0, z1, settings.throughMaxLength())
                    : planner.localBranch(id, x0, x1, z0, z1);
            if (path == null) continue;
            if (connected && !planner.useful(path, x0, x1, z0, z1)) continue;
            // 两段分别按横切的建筑空间计价，保留一定随机性，避免所有支路都趋向同一形状。
            int cost = branchCost(path.first(), x0, z0, x1, z1);
            // 以两段的平均值衡量转弯路，防止相同总长的弯路因计价两次几乎全部落选。
            if (path.exit() != null) cost = (cost + branchCost(path.exit(), x0, z0, x1, z1)) / 2;
            cost += Math.floorMod(mix64(~path.first().id()), 12);
            // 在用地损失相近时优先直穿，其次转弯，最后才保留有纵深的尽头路。
            if (connected) {
                int span = path.first().direction().stepX() == 0 ? z1 - z0 : x1 - x0;
                cost += path.exit() != null ? 5 : path.first().length() == span - 1 ? 0 : 20;
            }
            if (cost < lowest) {
                lowest = cost;
                best = path;
            }
        }
        return best;
    }

    /** 支路按横向损失和长度计价，额外保护可容纳至少两排建筑的侧面。 */
    private int branchCost(TertiaryRoadSegment segment, int x0, int z0, int x1, int z1) {
        boolean vertical = segment.direction().stepX() == 0;
        int at = vertical ? segment.originX() : segment.originZ();
        int start = vertical ? x0 : z0;
        int end = vertical ? x1 : z1;
        int strip = Math.min(at - start, end - at) == 2 ? 6 : 0;
        return 2 * frontageLoss(start, end, at) + strip + segment.length();
    }
}
