package mcjty.lostcities.worldgen;

import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.varia.Statistics;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Arrays;

public class ChunkFixer {

    /** 在方块提交后执行本区块登记的任务，再清空队列。 */
    private static void executePostTodo(ChunkCoord coord, IDimensionInfo provider) {
        BuildingInfo info = BuildingInfo.getBuildingInfo(coord, provider);
        // 每个位置只执行最后登记的回调。
        info.getPostTodo().forEach((pos, runnable) -> runnable.run());
        info.clearPostTodo();
    }

    /** 城市填削可能移除相邻区块内原版藤蔓的支撑，批量写入后须检查边界两侧。 */
    private static void removeUnsupportedBoundaryVines(ChunkCoord coord, LevelAccessor world) {
        BoundaryScan scan = new BoundaryScan(coord, world);
        // 保持原先 128 列的访问顺序，四角也要检查相邻的对角区块。
        for (int x = -1; x <= 16; x++) {
            scan.column(x, -1);
            scan.column(x, 0);
            scan.column(x, 15);
            scan.column(x, 16);
        }
        for (int z = 1; z <= 14; z++) {
            scan.column(-1, z);
            scan.column(0, z);
            scan.column(15, z);
            scan.column(16, z);
        }
        if (scan.sample != null) {
            scan.sample.vines(scan.queries, scan.reads, scan.removed);
        }
    }

    /** 只在一次受邻域锁保护的修复内复用判定，不保留区块引用或跨次假设。 */
    private static final class BoundaryScan {
        private static final byte UNKNOWN = 0, ABSENT = 1, POSSIBLE = 2;
        private final LevelAccessor world;
        private final int originX, originZ, minY, sectionCount;
        private final byte[] checks;
        private final Statistics.Sample sample = GenerationContext.sample();
        private int queries, reads, removed;

        /** 缓存按九宫格和世界实际区段数分配，普通世界访问器沿用逐格读取。 */
        private BoundaryScan(ChunkCoord coord, LevelAccessor world) {
            this.world = world;
            originX = coord.chunkX() << 4;
            originZ = coord.chunkZ() << 4;
            minY = world.getMinBuildHeight();
            sectionCount = world instanceof WorldGenRegion ? world.getSectionsCount() : 0;
            checks = new byte[9 * sectionCount];
        }

        /** 坐标相对中心区块西北角，范围为 -1 到 16 格。逐列取最新高度，仍从上向下处理。 */
        private void column(int localX, int localZ) {
            int x = originX + localX;
            int z = originZ + localZ;
            int top = Math.min(world.getMaxBuildHeight() - 1, world.getHeight(Heightmap.Types.WORLD_SURFACE, x, z));
            if (top < minY) return;
            LevelChunkSection[] sections = null;
            if (world instanceof WorldGenRegion region) {
                // 只访问上面高度查询已取得的区块，生成区域不会到服务端加载新区块。
                ChunkAccess chunk = region.getChunk(x >> 4, z >> 4);
                // 只读 ImposterProtoChunk 的单个 getSection 可能取到外壳，getSections 才对应实际方块。
                LevelChunkSection[] available = chunk.getSections();
                if (available.length == sectionCount && chunk.getMinBuildHeight() == minY) {
                    sections = available;
                }
            }
            // 算术右移使负一格归到西侧或北侧，九宫格从西北角开始按行编号。
            int offset = ((1 + (localZ >> 4)) * 3 + 1 + (localX >> 4)) * sectionCount;
            BlockPos.MutableBlockPos pos = null;
            while (top >= minY) {
                // 负高度也向下对齐到 16 格区段；首尾可能各只扫描一部分。
                int bottom = Math.max(minY, top & ~15);
                int index = (top >> 4) - (minY >> 4);
                if (sections == null || index >= sectionCount || mayHaveVines(sections[index], offset + index)) {
                    // 整列均被排除时不构造坐标；实际读取时仍在一列内复用。
                    if (pos == null) pos = new BlockPos.MutableBlockPos(x, top, z);
                    scanRange(pos, top, bottom);
                }
                top = bottom - 1;
            }
        }

        /** 只跳过确定不含藤蔓的区段；全局调色盘和无法检查的区段都走原有逻辑。 */
        private boolean mayHaveVines(LevelChunkSection section, int slot) {
            if (checks[slot] == UNKNOWN) {
                checks[slot] = POSSIBLE;
                if (section != null) {
                    if (sample != null) queries++;
                    try {
                        // 与逐格检查保持同样的类型范围，包含模组派生的藤蔓。
                        if (!section.maybeHas(state -> state.getBlock() instanceof VineBlock)) {
                            checks[slot] = ABSENT;
                        }
                    } catch (IllegalStateException | UnsupportedOperationException ignored) {
                        // 未初始化或不支持查询的调色盘不能给出可靠的否定结果。
                    }
                }
            }
            return checks[slot] == POSSIBLE;
        }

        /** 按闭区间累计直接读取次数，先移除上方失去支撑的藤蔓再检查下方。 */
        private void scanRange(BlockPos.MutableBlockPos pos, int top, int bottom) {
            if (sample != null) reads += top - bottom + 1;
            for (int y = top; y >= bottom; y--) {
                pos.setY(y);
                BlockState existing = world.getBlockState(pos);
                if (existing.getBlock() instanceof VineBlock && !existing.canSurvive(world, pos)) {
                    boolean changed = world.removeBlock(pos, false);
                    if (sample != null && changed) removed++;
                    // 移除可能触发跨区段更新，后面的区段和列必须重新查询。
                    Arrays.fill(checks, UNKNOWN);
                }
            }
        }
    }

    /** 为提交后的回调设置独立的区块随机序列，最后修复跨区块悬空藤蔓。 */
    public static void fix(IDimensionInfo info, ChunkCoord coord) {
        RandomSource random = GenerationContext.current().random();
        random.setSeed(info.getSeed() ^ (long) coord.chunkX() * 341873128712L ^ (long) coord.chunkZ() * 132897987541L);
        executePostTodo(coord, info);
        // 藤蔓计时归在 FIX 内，不计入上面已执行的回调。
        Statistics.Sample sample = GenerationContext.sample();
        long start = sample == null ? 0 : System.nanoTime();
        removeUnsupportedBoundaryVines(coord, info.getWorld());
        if (sample != null) sample.end(Statistics.Phase.VINES, start);
    }
}
