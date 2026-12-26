package mcjty.lostcities.worldgen;

import mcjty.lostcities.editor.ChunkPartData;
import mcjty.lostcities.varia.Statistics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.level.block.state.properties.WallSide;
import net.minecraft.world.level.chunk.BulkSectionAccess;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.function.Predicate;

import static net.minecraft.world.level.chunk.LevelChunkSection.*;

public class ChunkDriver {

    private LevelAccessor region;
    private ChunkAccess primer;
    private final BlockPos.MutableBlockPos current = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private SectionCache cache;
    private int cx;
    private int cz;

    /** 绑定一个新的独立写入批次。解绑时也释放异常中断后残留的区段引用。 */
    public void setPrimer(LevelAccessor region, ChunkAccess primer) {
        this.region = region;
        this.primer = primer;
        if (primer != null) {
            cache = new SectionCache(region, primer.getPos().x << 4, primer.getPos().z << 4);
            this.cx = primer.getPos().x;
            this.cz = primer.getPos().z;
        } else {
            cache = null;
        }
    }

    /** 中间提交。附加部件必须从已写入的世界重新读取方块。 */
    public void actuallyGenerate(ChunkAccess chunk) {
        commit(chunk);
        cache.clear();
    }

    /** 最终提交。后续不再读写这一批，直接释放，避免重新分配空缓冲。 */
    public void finish(ChunkAccess chunk) {
        try {
            commit(chunk);
        } finally {
            cache = null;
        }
    }

    /** 先按原有区段和方块顺序写入，再更新四类高度图。 */
    private void commit(ChunkAccess chunk) {
        Statistics.Sample sample = GenerationContext.sample();
        long start = sample == null ? 0 : System.nanoTime();
        // 写块异常时也必须释放所有已取得的区段。
        try (BulkSectionAccess bulk = new BulkSectionAccess(region)) {
            cache.generate(bulk);
        }

        BlockState bedrock = Blocks.BEDROCK.defaultBlockState();
        for (int x = 0 ; x < 16 ; x++) {
            for (int z = 0 ; z < 16 ; z++) {
                int y = cache.heightmap[x][z];
                if (y > Integer.MIN_VALUE) {
                    chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.MOTION_BLOCKING).update(x, y, z, bedrock);
                    chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES).update(x, y, z, bedrock);
                    chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR).update(x, y, z, bedrock);
                    chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE).update(x, y, z, bedrock);
                }
            }
        }
        if (sample != null) {
            sample.committed(start, cache.allocated);
        }
    }

    /** 结构空位等返回空引用时保留原格子。 */
    private void setBlock(BlockPos p, BlockState state) {
        if (state != null) {
            cache.put(p, state);
        }
    }

    /** 跨区块直接读取世界，不能把邻块数据写入本块的同名局部坐标。 */
    private BlockState getBlockSafe(BlockPos p) {
        return isThisChunk(p) ? getBlock(p) : region.getBlockState(p);
    }

    /** 读取本区块，未命中时回填状态及临时高度。 */
    private BlockState getBlock(BlockPos p) {
        return readLocal(p, cache.get(p));
    }

    /** 内部四邻与普通查询共用回填规则，未缓存和显式空气必须区分。 */
    private BlockState readLocal(BlockPos p, @Nullable BlockState state) {
        if (state == null) {
            state = region.getBlockState(p);
            cache.put(p, state);
        }
        return state;
    }

    public LevelAccessor getRegion() {
        return region;
    }

    public ChunkAccess getPrimer() {
        return primer;
    }

    public ChunkDriver current(int x, int y, int z) {
        current.set(x + (primer.getPos().x << 4), y, z + (primer.getPos().z << 4));
        return this;
    }

    public ChunkDriver currentAbsolute(BlockPos pos) {
        current.set(pos);
        return this;
    }

    public ChunkDriver currentRelative(BlockPos pos) {
        current(pos.getX(), pos.getY(), pos.getZ());
        return this;
    }

    public BlockPos getCurrentCopy() {
        return current.immutable();
    }

    public BlockPos.MutableBlockPos getCurrent() {
        return current;
    }

    public void incY() {
        current.setY(current.getY()+1);
    }

    public void decY() {
        current.setY(current.getY()-1);
    }

    public void incX() {
        current.setX(current.getX()+1);
    }

    public void incZ() {
        current.setZ(current.getZ()+1);
    }

    public int getX() {
        return current.getX();
    }

    public int getY() {
        return current.getY();
    }

    public int getZ() {
        return current.getZ();
    }

    public void setBlockRange(int x, int y, int z, int y2, BlockState state) {
        cache.putRange(x + (primer.getPos().x << 4), z + (primer.getPos().z << 4), y, y2-1, state);
    }

    public void setBlockRange(int x, int y, int z, int y2, BlockState state, Predicate<BlockState> test) {
        cache.putRange(x + (primer.getPos().x << 4), z + (primer.getPos().z << 4), y, y2-1, state, test);
    }

    public void setBlockRangeToAir(int x, int y, int z, int y2) {
        cache.putRange(x + (primer.getPos().x << 4), z + (primer.getPos().z << 4), y, y2-1, Blocks.AIR.defaultBlockState());
    }

    public void setBlockRangeToAir(int x, int y, int z, int y2, Predicate<BlockState> test) {
        cache.putRange(x + (primer.getPos().x << 4), z + (primer.getPos().z << 4), y, y2-1, Blocks.AIR.defaultBlockState(), test);
    }

    /** 使用算术右移，使负坐标也按区块边界向下取整。 */
    private boolean isThisChunk(BlockPos pos) {
        int px = pos.getX() >> 4;
        int pz = pos.getZ() >> 4;
        return px == cx && pz == cz;
    }

    /** 每个方向在前一个回调结束后才读邻格。负区段索引表示仍需做完整边界判断。 */
    private BlockState updateAdjacent(BlockState state, Direction direction, BlockPos pos, ChunkAccess thisChunk,
                                      int section, int slot) {
        BlockState adjacent = section < 0 ? getBlockSafe(pos) : readLocal(pos, cache.get(section, slot));
        Statistics.Sample sample = cache.sample;
        // 只省略原版普通空气自身无副作用的回调，不依据正在放置的方块或 isAir() 推断。
        if (adjacent == cache.plainAir) {
            if (sample != null) sample.skippedAir();
            return adjacent;
        }
        if (adjacent.getBlock() instanceof LadderBlock) {
            return adjacent;
        }
        if (sample != null) sample.shapeCallback();
        BlockState newAdjacent;
        try {
            // 回调仍收到原方向和不可变来源坐标，模组方块可能保留该坐标或安排流体更新。
            newAdjacent = adjacent.updateShape(direction, state, region, pos, pos.relative(direction));
        } catch (Exception e) {
            // 沿用旧版容错行为，异常时本方向继续使用原邻格。
            return adjacent;
        }
        if (newAdjacent != adjacent) {
            if (sample != null) sample.shapeChanged();
            // 区块代理与实际区块可能不同，仍按引用判断，跨块只回写 FULL。
            ChunkAccess chunk = region.getChunk(pos);
            if (chunk == thisChunk) {
                setBlock(pos, newAdjacent);
            } else if (chunk.getStatus().isOrAfter(ChunkStatus.FULL)) {
                if (sample != null) sample.crossWrite();
                region.setBlock(pos, newAdjacent, Block.UPDATE_CLIENTS);
            }
        }
        return newAdjacent;
    }

    public static boolean isBlockStairs(BlockState state) {
        return state.getBlock() instanceof StairBlock;
    }

    private boolean isDifferentStairs(BlockState state, BlockPos pos, Direction face) {
        BlockPos relative = pos.relative(face);
        BlockState blockstate = getBlockSafe(relative);
        return !isBlockStairs(blockstate) || blockstate.getValue(StairBlock.FACING) != state.getValue(StairBlock.FACING) || blockstate.getValue(StairBlock.HALF) != state.getValue(StairBlock.HALF);
    }

    private StairsShape getShapeProperty(BlockState state, BlockPos pos) {
        Direction direction = state.getValue(StairBlock.FACING);
        BlockPos relative = pos.relative(direction);
        BlockState blockstate = getBlockSafe(relative);
        if (isBlockStairs(blockstate) && state.getValue(StairBlock.HALF) == blockstate.getValue(StairBlock.HALF)) {
            Direction direction1 = blockstate.getValue(StairBlock.FACING);
            if (direction1.getAxis() != state.getValue(StairBlock.FACING).getAxis() && isDifferentStairs(state, pos, direction1.getOpposite())) {
                if (direction1 == direction.getCounterClockWise()) {
                    return StairsShape.OUTER_LEFT;
                }

                return StairsShape.OUTER_RIGHT;
            }
        }

        BlockPos relativeOpposite = pos.relative(direction.getOpposite());
        BlockState blockstate1 = getBlockSafe(relativeOpposite);
        if (isBlockStairs(blockstate1) && state.getValue(StairBlock.HALF) == blockstate1.getValue(StairBlock.HALF)) {
            Direction direction2 = blockstate1.getValue(StairBlock.FACING);
            if (direction2.getAxis() != state.getValue(StairBlock.FACING).getAxis() && isDifferentStairs(state, pos, direction2)) {
                if (direction2 == direction.getCounterClockWise()) {
                    return StairsShape.INNER_LEFT;
                }

                return StairsShape.INNER_RIGHT;
            }
        }

        return StairsShape.STRAIGHT;
    }

    private static WallSide canAttachWall(BlockState state) {
        return canAttach(state) ? WallSide.LOW : WallSide.NONE;
    }

    private static boolean canAttach(BlockState state) {
        if (state.isAir()) {
            return false;
        }
        if (state.canOcclude()) {
            return true;
        }
        return !Block.isExceptionForConnection(state);
    }

    /** 依次更新西、东、北、南的邻格，再据更新结果修正当前方块的形状。 */
    private BlockState correct(BlockState state) {
        int cx = current.getX();
        int cy = current.getY();
        int cz = current.getZ();

        boolean local = isThisChunk(current);
        // 原生生成区域从固定区块列表读取。首次确认绑定引用后才可复用，越界和其他访问器照旧查询。
        boolean reuse = local && cache.verifiedPrimer;
        ChunkAccess thisChunk = reuse ? primer : region.getChunk(cx >> 4, cz >> 4);
        if (!reuse && local && region.getClass() == WorldGenRegion.class && thisChunk == primer) {
            cache.verifiedPrimer = true;
        }

        // 仅内圈四邻全部属于当前区块。共享 Y 区段号和中心索引，不能预取四个邻格的状态。
        int x = cx & 15;
        int z = cz & 15;
        boolean interior = local && x > 0 && x < 15 && z > 0 && z < 15;
        int section = interior ? cache.sectionIndex(cy) : -1;
        int slot = SectionCache.slot(cx, cy, cz);
        if (cache.sample != null) cache.sample.corrected(reuse, interior);
        // 区段按 X、Y、Z 排列，X 方向步长 256，Z 方向步长 1。边界路径不使用偏移索引。
        BlockState westState = updateAdjacent(state, Direction.EAST, pos.set(cx - 1, cy, cz), thisChunk, section, slot - 256);
        BlockState eastState = updateAdjacent(state, Direction.WEST, pos.set(cx + 1, cy, cz), thisChunk, section, slot + 256);
        BlockState northState = updateAdjacent(state, Direction.SOUTH, pos.set(cx, cy, cz - 1), thisChunk, section, slot - 1);
        BlockState southState = updateAdjacent(state, Direction.NORTH, pos.set(cx, cy, cz + 1), thisChunk, section, slot + 1);

        if (state.getBlock() instanceof CrossCollisionBlock) {
            state = state.setValue(CrossCollisionBlock.WEST, canAttach(westState));
            state = state.setValue(CrossCollisionBlock.EAST, canAttach(eastState));
            state = state.setValue(CrossCollisionBlock.NORTH, canAttach(northState));
            state = state.setValue(CrossCollisionBlock.SOUTH, canAttach(southState));
        } else if (state.getBlock() instanceof WallBlock) {
            state = state.setValue(WallBlock.WEST_WALL, canAttachWall(westState));
            state = state.setValue(WallBlock.EAST_WALL, canAttachWall(eastState));
            state = state.setValue(WallBlock.NORTH_WALL, canAttachWall(northState));
            state = state.setValue(WallBlock.SOUTH_WALL, canAttachWall(southState));
        } else if (state.getBlock() instanceof StairBlock) {
            state = state.setValue(StairBlock.SHAPE, getShapeProperty(state, pos.set(cx, cy, cz)));
        } else if (state.getBlock() instanceof StructureVoidBlock){
            //like an alpha channel - but for parts! Uses whatever block was previously there instead of changing it!
            return null;
        }
        return state;
    }

//    private void validate() {
//        if (current.getX() < 0 || current.getY() < 0 || current.getZ() < 0) {
//            throw new RuntimeException("current: " + current.getX() + "," + current.getY() + "," + current.getZ());
//        }
//        if (current.getX() > 15 || current.getY() > 255 || current.getZ() > 15) {
//            throw new RuntimeException("current: " + current.getX() + "," + current.getY() + "," + current.getZ());
//        }
//    }

    public ChunkDriver block(BlockState c) {
//        validate();
        setBlock(current, correct(c));
        return this;
    }

    public ChunkDriver add(BlockState state) {
//        validate();
        setBlock(current, correct(state));
        incY();
        return this;
    }

    public BlockState getBlock() {
        return getBlock(current);
    }

    public BlockState getBlockDown() {
        return getBlock(pos.set(current.getX(), current.getY()-1, current.getZ()));
    }

    public BlockState getBlockEast() {
        return getBlock(pos.set(current.getX()+1, current.getY(), current.getZ()));
    }

    public BlockState getBlockWest() {
        return getBlock(pos.set(current.getX()-1, current.getY(), current.getZ()));
    }

    public BlockState getBlockSouth() {
        return getBlock(pos.set(current.getX(), current.getY(), current.getZ()+1));
    }

    public BlockState getBlockNorth() {
        return getBlock(pos.set(current.getX(), current.getY(), current.getZ()-1));
    }


    public BlockState getBlock(int x, int y, int z) {
        return getBlock(pos.set(x + (primer.getPos().x << 4), y, z + (primer.getPos().z << 4)));
    }

    /** The normal driver never visits the edit tracker, including inside the range-write loops. */
    static final class Editing extends ChunkDriver {

        private final ChunkPartData.Tracker tracker;

        Editing(ChunkPartData.Tracker tracker) {
            this.tracker = tracker;
        }

        @Override
        public ChunkDriver block(BlockState state) {
            super.block(state);
            if (!(state.getBlock() instanceof StructureVoidBlock) && ((ChunkDriver) this).isThisChunk(getCurrent())) {
                tracker.recordWrite(getX() & 15, getY(), getZ() & 15);
            }
            return this;
        }

        @Override
        public ChunkDriver add(BlockState state) {
            block(state);
            incY();
            return this;
        }

        @Override
        public void decY() {
            if (((ChunkDriver) this).isThisChunk(getCurrent())) {
                tracker.recordSupportCell(getX() & 15, getY(), getZ() & 15);
            }
            super.decY();
        }

        @Override
        public void setBlockRange(int x, int y, int z, int y2, BlockState state) {
            super.setBlockRange(x, y, z, y2, state);
            if (state != null) {
                for (int yy = y; yy < y2; yy++) {
                    tracker.recordWrite(x & 15, yy, z & 15);
                }
            }
        }

        @Override
        public void setBlockRange(int x, int y, int z, int y2, BlockState state, Predicate<BlockState> test) {
            SectionCache sections = ((ChunkDriver) this).cache;
            BlockPos.MutableBlockPos next = new BlockPos.MutableBlockPos(x, y, z);
            super.setBlockRange(x, y, z, y2, state, old -> {
                // The range writer only calls its predicate for cached cells with a different state.
                while (sections.get(next) == null || sections.get(next) == state) {
                    next.move(Direction.UP);
                }
                int yy = next.getY();
                next.move(Direction.UP);
                if (test.test(old)) {
                    tracker.recordWrite(x & 15, yy, z & 15);
                    return true;
                }
                return false;
            });
        }

        @Override
        public void setBlockRangeToAir(int x, int y, int z, int y2) {
            setBlockRange(x, y, z, y2, Blocks.AIR.defaultBlockState());
        }

        @Override
        public void setBlockRangeToAir(int x, int y, int z, int y2, Predicate<BlockState> test) {
            setBlockRange(x, y, z, y2, Blocks.AIR.defaultBlockState(), test);
        }
    }

    /** 每个已访问的区段只有一份方块数组，纯空气写入仍遵循原有提交规则。 */
    private static final class S {
        private final BlockState[] section = new BlockState[SECTION_SIZE];
        private boolean isEmpty = true;
    }

    /** 当前区块的写入缓冲，未分配的区段等价于所有槽均为空引用。 */
    private static final class SectionCache {
        // 随写入批次释放，线程复用的驱动器不会跨世界保留采样窗口或绑定验证结果。
        private final Statistics.Sample sample = GenerationContext.sample();
        private final BlockState plainAir;
        private boolean verifiedPrimer;
        private final int minY;
        private final int cx;
        private final int cz;
        private final S[] cache;
        private int allocated;
        private final int[][] heightmap = new int[16][16];

        /** 仅创建区段索引和高度图，地表附近的操作无需分配整座世界高度。 */
        private SectionCache(LevelAccessor level, int cx, int cz) {
            // 只对标准生成区域的原版空气实例启用，派生空气和自定义世界保留回调。
            plainAir = level.getClass() == WorldGenRegion.class && Blocks.AIR.getClass() == AirBlock.class
                    ? Blocks.AIR.defaultBlockState() : null;
            minY = level.getMinBuildHeight();
            this.cx = cx;
            this.cz = cz;
            cache = new S[(level.getMaxBuildHeight() - minY) / SECTION_HEIGHT];
            resetHeights();
        }

        /** 首次写入时分配。读取后回填和显式写空气都需要真实的缓存槽。 */
        private S writable(int index) {
            S section = cache[index];
            if (section == null) {
                cache[index] = section = new S();
                allocated++;
            }
            return section;
        }

        /** 覆盖闭区间，含起止两端的方块。 */
        private void putRange(int x, int z, int y1, int y2, BlockState state) {
            putRange(x, z, y1, y2, state, null);
        }

        /** 按区段递增处理闭区间。条件写入只检查已有值，未缓存的格子不能当成空气。 */
        private void putRange(int x, int z, int y1, int y2, BlockState state, @Nullable Predicate<BlockState> test) {
            if (state == null || y1 > y2) {
                return;
            }
            int px = x & 15;
            int pz = z & 15;
            boolean air = state.isAir();
            boolean dirty = false;
            int y = y1;
            while (y <= y2) {
                int si = (y - minY) / SECTION_HEIGHT;
                // 保留原来的列内顺序，谓词可能同时记录编辑快照。
                int end = Math.min(y2, minY + (si + 1) * SECTION_HEIGHT - 1);
                S section = test == null ? writable(si) : cache[si];
                if (section == null) {
                    y = end + 1;
                    continue;
                }
                int idx = (px << 8) + ((y & 15) << 4) + pz;
                for (; y <= end; y++, idx += SECTION_WIDTH) {
                    BlockState old = section.section[idx];
                    if (old == state || (test != null && (old == null || !test.test(old)))) {
                        continue;
                    }
                    dirty = true;
                    section.section[idx] = state;
                    if (!air) {
                        section.isEmpty = false;
                    }
                }
            }
            // 即使只更新了范围的一部分，也沿用原来的高度上界和回扫起点。
            if (dirty) {
                if (air) {
                    fixHeightmapForAir(y1, px, pz);
                } else {
                    heightmap[px][pz] = Math.max(heightmap[px][pz], y2);
                }
            }
        }

        /** 写入单格或回填一次世界读取，维护列顶高度。 */
        private void put(BlockPos pos, BlockState state) {
            int sectionIdx = sectionIndex(pos.getY());
            int px = pos.getX() & 0xf;
            int pz = pos.getZ() & 0xf;
            int idx = slot(px, pos.getY(), pz);
            S section = writable(sectionIdx);
            if (section.section[idx] == state) {
                return;
            }
            section.section[idx] = state;
            if (!state.isAir()) {
                section.isEmpty = false;
                if (heightmap[px][pz] < pos.getY()) {
                    heightmap[px][pz] = pos.getY();
                }
            } else {
                // If state is air we need to recalculate the heightmap
                fixHeightmapForAir(pos.getY(), px, pz);
            }
        }

        /** 只在已有缓冲中向下查找非空气方块，不能为回扫创建区段。 */
        private void fixHeightmapForAir(int y1, int px, int pz) {
            if (heightmap[px][pz] >= y1) {
                int y = Math.max(heightmap[px][pz], y1);
                while (y >= minY) {
                    int si = (y - minY) / SECTION_HEIGHT;
                    int i = (px << 8) + ((y & 0xf) << 4) + pz;
                    S section = cache[si];
                    BlockState st = section == null ? null : section.section[i];
                    if (st != null && !st.isAir()) {
                        heightmap[px][pz] = y;
                        return;
                    }
                    y--;
                }
                heightmap[px][pz] = Integer.MIN_VALUE;
            }
        }

        /** 从世界最低方块高度起算区段号，与范围写入的划分一致。 */
        private int sectionIndex(int y) {
            return (y - minY) / SECTION_HEIGHT;
        }

        /** 绝对坐标低四位即区段内坐标，X、Y、Z 分别占高、中、低四位。 */
        private static int slot(int x, int y, int z) {
            return ((x & 15) << 8) | ((y & 15) << 4) | (z & 15);
        }

        /** 按绝对坐标读取本区块的缓冲。 */
        @Nullable
        private BlockState get(BlockPos pos) {
            return get(sectionIndex(pos.getY()), slot(pos.getX(), pos.getY(), pos.getZ()));
        }

        /** 返回空引用表示尚未读取。每次重新取当前区段，前一方向的回填可能刚创建它。 */
        @Nullable
        private BlockState get(int sectionIdx, int idx) {
            S section = cache[sectionIdx];
            return section == null ? null : section.section[idx];
        }

        /** 按区段从低到高提交，保留原来的 X、Y、Z 遍历顺序。 */
        private void generate(BulkSectionAccess bulk) {
            for (int si = 0; si < cache.length; si++) {
                S c = cache[si];
                if (c != null && !c.isEmpty) {
                    int cy = si * SECTION_HEIGHT + minY;
                    LevelChunkSection section = bulk.getSection(new BlockPos(cx, cy, cz));
                    if (section == null) {
                        throw new RuntimeException("This cannot happen: " + si);
                    }
                    int i = 0;
                    for (int x = 0 ; x < SECTION_WIDTH ; x++) {
                        for (int y = 0 ; y < SECTION_HEIGHT ; y++) {
                            for (int z = 0 ; z < SECTION_WIDTH ; z++) {
                                BlockState state = c.section[i++];
                                if (state != null) {
                                    section.setBlockState(x, y, z, state, false);
                                }
                            }
                        }
                    }
                }
            }
        }

        /** 中间提交后丢弃所有已访问的区段，包括只读或只写空气的区段。 */
        private void clear() {
            Arrays.fill(cache, null);
            allocated = 0;
            resetHeights();
        }

        /** 空列使用独立哨兵，不能与负高度或世界下界混淆。 */
        private void resetHeights() {
            for (int[] row : heightmap) {
                Arrays.fill(row, Integer.MIN_VALUE);
            }
        }
    }
}
