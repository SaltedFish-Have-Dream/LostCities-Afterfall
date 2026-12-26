package mcjty.lostcities.worldgen.district;

import java.util.ArrayList;
import java.util.List;

/** 对降级前的核心区和高密度区做一次有界四邻接搜索。 */
public final class DistrictFragments {
    private static final int LIMIT = 16;
    private static final int[] DX = {-1, 1, 0, 0};
    private static final int[] DZ = {0, 0, -1, 1};

    /** 坐标以区块为单位，保留整个搜索前缀，供同一片区的后续查询复用。 */
    public record Point(int x, int z) {}
    public enum Cell { OUTSIDE, INNER, PROTECTED }

    @FunctionalInterface
    public interface Grid {
        /** 有效中心或已确认保留的相邻地块返回 PROTECTED。 */
        Cell read(int x, int z);
    }

    private final List<Point> visited = new ArrayList<>(LIMIT);
    private final boolean reduce;

    /** 输入必须是已通过建城筛选的内城区地块，搜索不读取降级后的分区。 */
    public DistrictFragments(int x, int z, Grid grid) {
        visited.add(new Point(x, z));
        reduce = grid.read(x, z) != Cell.PROTECTED && small(grid) && !hasSquare();
    }

    /** 仅当搜索耗尽整片且没有有效中心时，才可能降级。 */
    private boolean small(Grid grid) {
        for (int i = 0; i < visited.size(); i++) {
            Point p = visited.get(i);
            for (int d = 0; d < DX.length; d++) {
                Point next = new Point(p.x + DX[d], p.z + DZ[d]);
                if (visited.contains(next)) continue;
                Cell cell = grid.read(next.x, next.z);
                if (cell == Cell.OUTSIDE) continue;
                visited.add(next);
                if (cell == Cell.PROTECTED || visited.size() == LIMIT) return false;
            }
        }
        return true;
    }

    /** 最多十五个区块，逐一检查能否作为完整 3×3 地块的左上角。 */
    private boolean hasSquare() {
        if (visited.size() < 9) return false;
        for (Point corner : visited) {
            int count = 0;
            for (Point p : visited) {
                int dx = p.x - corner.x, dz = p.z - corner.z;
                if (dx >= 0 && dx < 3 && dz >= 0 && dz < 3) count++;
            }
            if (count == 9) return true;
        }
        return false;
    }

    /** 只有完整小片区才降为住宅区，提前退出时整个搜索前缀都可保留。 */
    public boolean reduce() {
        return reduce;
    }

    /** 返回本次已确认属于同一片区的区块。 */
    public List<Point> visited() {
        return List.copyOf(visited);
    }
}
