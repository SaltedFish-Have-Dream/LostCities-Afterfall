package mcjty.lostcities.worldgen;

import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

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
        int cx = coord.chunkX() << 4;
        int cz = coord.chunkZ() << 4;

        for (int x = cx - 1; x <= cx + 16; x++) {
            removeUnsupportedVinesInColumn(world, x, cz - 1);
            removeUnsupportedVinesInColumn(world, x, cz);
            removeUnsupportedVinesInColumn(world, x, cz + 15);
            removeUnsupportedVinesInColumn(world, x, cz + 16);
        }
        for (int z = cz + 1; z <= cz + 14; z++) {
            removeUnsupportedVinesInColumn(world, cx - 1, z);
            removeUnsupportedVinesInColumn(world, cx, z);
            removeUnsupportedVinesInColumn(world, cx + 15, z);
            removeUnsupportedVinesInColumn(world, cx + 16, z);
        }
    }

    /** 自上而下检查同一列，使下方藤蔓能感知上方支撑的移除。 */
    private static void removeUnsupportedVinesInColumn(LevelAccessor world, int x, int z) {
        int top = Math.min(world.getMaxBuildHeight() - 1,
                world.getHeight(Heightmap.Types.WORLD_SURFACE, x, z));
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, top, z);
        for (int y = top; y >= world.getMinBuildHeight(); y--) {
            pos.setY(y);
            BlockState existing = world.getBlockState(pos);
            if (existing.getBlock() instanceof VineBlock && !existing.canSurvive(world, pos)) {
                world.removeBlock(pos, false);
            }
        }
    }

    /** 为提交后的回调设置独立的区块随机序列，最后修复跨区块悬空藤蔓。 */
    public static void fix(IDimensionInfo info, ChunkCoord coord) {
        RandomSource random = GenerationContext.current().random();
        random.setSeed(info.getSeed() ^ (long) coord.chunkX() * 341873128712L ^ (long) coord.chunkZ() * 132897987541L);
        executePostTodo(coord, info);
        removeUnsupportedBoundaryVines(coord, info.getWorld());
    }
}
