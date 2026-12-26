package mcjty.lostcities.worldgen;

import mcjty.lostcities.editor.ChunkPartData;
import mcjty.lostcities.varia.Statistics;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.LegacyRandomSource;

/**
 * Scratch state belonging to one chunk-generation call. Keeping this state thread-local lets
 * deeply nested generation helpers use it without storing mutable state in shared palettes.
 */
public final class GenerationContext {

    private static final ThreadLocal<GenerationContext> CURRENT = new ThreadLocal<>();
    // 附属特征可以只使用生命周期回调，不必为了读取区域而重置随机序列。
    private static final ThreadLocal<WorldGenLevel> COMPANION_WORLD = new ThreadLocal<>();
    private static final ThreadLocal<GenerationContext> FALLBACK =
            ThreadLocal.withInitial(() -> new GenerationContext(123456789));
    private static final ThreadLocal<ScratchBuffers> REUSABLE_BUFFERS =
            ThreadLocal.withInitial(ScratchBuffers::new);

    private int paletteSeed;
    private final ScratchBuffers buffers;
    private final WorldGenLevel world;
    private char street;
    private ChunkPartData.Tracker partTracker;
    private ChunkDriver driver;
    private Statistics.Sample sample;

    /** 非实际区块生成的导图、规划预览和球体通道不参与主通道的统计。 */
    public static Statistics.Sample sample() {
        GenerationContext context = CURRENT.get();
        return context == null ? null : context.sample;
    }

    /** 样本只属于本次上下文，不挂到可复用的线程缓冲上。 */
    void setSample(Statistics.Sample sample) {
        this.sample = sample;
    }

    private GenerationContext(int paletteSeed) {
        this(paletteSeed, new ScratchBuffers(), null);
    }

    private GenerationContext(int paletteSeed, ScratchBuffers buffers, WorldGenLevel world) {
        this.paletteSeed = paletteSeed;
        this.buffers = buffers;
        this.world = world;
        this.driver = buffers.driver;
    }

    public static Scope open(WorldGenLevel world, long worldSeed, ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        GenerationContext previous = CURRENT.get();
        ScratchBuffers buffers = previous == null ? REUSABLE_BUFFERS.get() : new ScratchBuffers();
        long seed = mixSeed(worldSeed, dimension, chunkX, chunkZ);
        buffers.random.setSeed(seed);
        CURRENT.set(new GenerationContext((int) (seed ^ (seed >>> 32)), buffers, world));
        return new Scope(previous);
    }

    static GenerationContext current() {
        GenerationContext context = CURRENT.get();
        if (context == null) {
            throw new IllegalStateException("Lost Cities generation context is not active");
        }
        return context;
    }

    /** 正式生成作用域优先，未自行打开作用域的附属特征也能访问本次区域。 */
    static WorldGenLevel currentWorld() {
        GenerationContext context = CURRENT.get();
        return context == null ? COMPANION_WORLD.get() : context.world;
    }

    /** 嵌套回调退出时还原外层区域，最外层退出时移除线程绑定。 */
    static boolean runCompanion(WorldGenLevel world, IDimensionInfo info, LostCityFeature.GenerationAction action) {
        WorldGenLevel previous = COMPANION_WORLD.get();
        COMPANION_WORLD.set(world);
        try {
            return action.generate(info);
        } finally {
            if (previous == null) {
                COMPANION_WORLD.remove();
            } else {
                COMPANION_WORLD.set(previous);
            }
        }
    }

    public static int nextPaletteIndex() {
        GenerationContext context = CURRENT.get();
        // Palette lookups are also used by editor and command code outside world generation.
        // Keep those callers functional without reintroducing one shared mutable sequence.
        return (context == null ? FALLBACK.get() : context).next128();
    }

    private int next128() {
        paletteSeed = 214013 * paletteSeed + 2531011;
        return (paletteSeed >> 16) & 0x7f;
    }

    char street() {
        return street;
    }

    void setStreet(char street) {
        this.street = street;
    }

    ChunkPartData.Tracker partTracker() {
        return partTracker;
    }

    void setPartTracker(ChunkPartData.Tracker partTracker) {
        this.partTracker = partTracker;
        this.driver = new ChunkDriver.Editing(partTracker);
    }

    double[] bottomLayerBuffer() {
        return buffers.bottomLayer;
    }

    void setBottomLayerBuffer(double[] bottomLayer) {
        buffers.bottomLayer = bottomLayer;
    }

    RandomSource random() {
        return buffers.random;
    }

    ChunkDriver driver() {
        return driver;
    }

    private static long mixSeed(long worldSeed, ResourceKey<Level> dimension, int chunkX, int chunkZ) {
        long mixed = worldSeed;
        mixed ^= (long) dimension.location().hashCode() * 0x9e3779b97f4a7c15L;
        mixed ^= (long) chunkX * 257017164707L;
        mixed ^= (long) chunkZ * 101754694003L;
        mixed ^= mixed >>> 33;
        mixed *= 0xff51afd7ed558ccdl;
        mixed ^= mixed >>> 33;
        mixed *= 0xc4ceb9fe1a85ec53L;
        mixed ^= mixed >>> 33;
        return mixed;
    }

    public static final class Scope implements AutoCloseable {
        private final GenerationContext previous;
        private boolean closed;

        private Scope(GenerationContext previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    private static final class ScratchBuffers {
        private double[] bottomLayer = new double[256];
        private final RandomSource random = new LegacyRandomSource(0L);
        private final ChunkDriver driver = new ChunkDriver();
    }
}
