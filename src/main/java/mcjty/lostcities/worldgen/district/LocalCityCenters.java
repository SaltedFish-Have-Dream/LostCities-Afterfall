package mcjty.lostcities.worldgen.district;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.City;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

import java.util.ArrayList;
import java.util.List;

/** 每个维度独立索引原始中心。先查原址再查迁移，任何路径都不从迁移结果反推原始抽签。 */
public final class LocalCityCenters {
    private static final int CELL = 16;
    private static final int RANGE = CitySiteSearch.RANGE;
    private static final ResourceLocation CITY = new ResourceLocation("afterfall", "city");

    /** 坐标为区块，半径为方块。预设中心不参与迁移。 */
    private record Origin(ChunkCoord pos, float radius, boolean fixed) {}
    public record Site(ChunkCoord origin, ChunkCoord pos, float radius) {}

    /** 访问实际覆盖查询区块的城市，合力与风格使用同一距离权重。 */
    @FunctionalInterface
    public interface Visitor {
        /** 权重按最终中心到查询点的方块距离计算。 */
        void accept(Site site, float distance, float weight);
    }

    private final IDimensionInfo owner;
    private final DensityFunction surface;
    private final double core, dense;
    private final int extent;
    // 区块线程首次访问同一原址时合并计算。网格只依赖原始抽签，选址最多向下查网格。
    private final LoadingCache<ChunkCoord, List<Origin>> cells = CacheBuilder.newBuilder()
            .maximumSize(2048).build(CacheLoader.from(this::origins));
    private final LoadingCache<Origin, Site> sites = CacheBuilder.newBuilder()
            .maximumSize(2048).build(CacheLoader.from(this::relocate));

    /** Y66、Y67 两层估算仅用于 AfterFall 城市噪声。其他高度和不适合粗筛的尺度保留原址。 */
    static LocalCityCenters create(IDimensionInfo owner, DistrictProfile config) {
        var profile = owner.getProfile();
        var source = owner.getWorld().getLevel().getChunkSource();
        double inner = config.breaks().get(0), outer = config.breaks().get(1);
        // 限制单次采样范围，防止自定义极大半径放大每个中心的工作数组。
        if (profile.CITY_MINHEIGHT != 67 || profile.CITY_MAXHEIGHT != 67
                || profile.CITY_MINRADIUS * inner < 32 || profile.CITY_MAXRADIUS * outer > 256
                || profile.CITY_MINRADIUS > profile.CITY_MAXRADIUS
                || !(source.getGenerator() instanceof NoiseBasedChunkGenerator noise)
                || !noise.generatorSettings().is(ResourceKey.create(Registries.NOISE_SETTINGS, CITY))) {
            return null;
        }
        return new LocalCityCenters(owner, source.randomState().router().initialDensityWithoutJaggedness(), inner, outer);
    }

    /** 半径上限向上取整到区块，额外覆盖可能移入查询范围的原址。 */
    private LocalCityCenters(IDimensionInfo owner, DensityFunction surface, double core, double dense) {
        this.owner = owner;
        this.surface = surface;
        this.core = core;
        this.dense = dense;
        extent = (owner.getProfile().CITY_MAXRADIUS + 15) / 16 + RANGE;
    }

    /** 以网格左上角为键。空网格也缓存，只在首次访问时运行原版概率判定。 */
    private List<Origin> origins(ChunkCoord corner) {
        List<Origin> result = new ArrayList<>();
        for (int x = 0; x < CELL; x++) {
            for (int z = 0; z < CELL; z++) {
                ChunkCoord pos = corner.offset(x, z);
                if (!City.isOriginalCenter(pos, owner)) continue;
                boolean fixed = City.getPredefinedCity(owner.getWorld(), pos) != null;
                result.add(new Origin(pos, City.originalRadius(pos, owner), fixed));
            }
        }
        return List.copyOf(result);
    }

    /** 负区块按向下取整找到网格左上角。 */
    private static int corner(int value) {
        return Math.floorDiv(value, CELL) * CELL;
    }

    /** 只读取两倍位移内的原始中心，两个相邻城市不互相等待最终落点。 */
    private List<ChunkCoord> neighbors(ChunkCoord pos) {
        List<ChunkCoord> nearby = new ArrayList<>();
        int limit = 2 * RANGE;
        for (int x = corner(pos.chunkX() - limit); x <= pos.chunkX() + limit; x += CELL) {
            for (int z = corner(pos.chunkZ() - limit); z <= pos.chunkZ() + limit; z += CELL) {
                for (Origin other : cells.getUnchecked(new ChunkCoord(pos.dimension(), x, z))) {
                    if (!pos.equals(other.pos)) nearby.add(other.pos);
                }
            }
        }
        return nearby;
    }

    /** 只对普通中心执行局部迁移，始终携带原来的城市半径。 */
    private Site relocate(Origin origin) {
        ChunkCoord pos = origin.pos;
        if (origin.fixed) return new Site(pos, pos, origin.radius);
        List<ChunkCoord> nearby = neighbors(pos);
        double radius = origin.radius / 16.0;
        CitySiteSearch.Shift shift = new CitySiteSearch(core * radius, dense * radius, new CitySiteSearch.Probe() {
            /** 当前维度的 mountain_surface 已包含山地和水系，无需加载或生成邻区块。 */
            @Override
            public boolean flat(int dx, int dz) {
                int x = (pos.chunkX() + dx) * 16 + 8, z = (pos.chunkZ() + dz) * 16 + 8;
                return surface.compute(new DensityFunction.SinglePointContext(x, 66, z)) > 0
                        && surface.compute(new DensityFunction.SinglePointContext(x, 67, z)) <= 0;
            }

            /** 新址须严格更靠近自己的原址，杜绝抢占同一点。原本不足六区块的间距不再向邻址缩短。 */
            @Override
            public boolean allowed(int dx, int dz) {
                for (ChunkCoord other : nearby) {
                    int x = other.chunkX() - pos.chunkX(), z = other.chunkZ() - pos.chunkZ();
                    if (!CitySiteSearch.keepsDistance(dx, dz, x, z)) return false;
                }
                return true;
            }

            /** 核验不经过建城合力、园区和建筑风格，避免递归进入本中心的加载器。 */
            @Override
            public boolean confirm(int dx, int dz) {
                ChunkCoord target = pos.offset(dx, dz);
                return !City.isChunkOccupied(owner, target)
                        && City.applyCityFilters(target, owner, owner.getProfile(), 1) > owner.getProfile().CITY_THRESHOLD;
            }
        }).choose();
        return new Site(pos, pos.offset(shift.dx(), shift.dz()), origin.radius);
    }

    /** API 和调试按最终坐标查回同一中心，不使用新址重新抽半径。 */
    public Site at(ChunkCoord pos) {
        for (int x = corner(pos.chunkX() - RANGE); x <= pos.chunkX() + RANGE; x += CELL) {
            for (int z = corner(pos.chunkZ() - RANGE); z <= pos.chunkZ() + RANGE; z += CELL) {
                for (Origin origin : cells.getUnchecked(new ChunkCoord(pos.dimension(), x, z))) {
                    int dx = origin.pos.chunkX() - pos.chunkX(), dz = origin.pos.chunkZ() - pos.chunkZ();
                    if (dx * dx + dz * dz > RANGE * RANGE) continue;
                    Site site = sites.getUnchecked(origin);
                    if (site.pos.equals(pos)) return site;
                }
            }
        }
        return null;
    }

    /** 在稳定的网格、原址顺序中累加影响，先用最大位移排除不可能覆盖的原址。 */
    public float collect(ChunkCoord pos, Visitor visitor) {
        float sum = 0;
        for (int x = corner(pos.chunkX() - extent); x <= pos.chunkX() + extent; x += CELL) {
            for (int z = corner(pos.chunkZ() - extent); z <= pos.chunkZ() + extent; z += CELL) {
                for (Origin origin : cells.getUnchecked(new ChunkCoord(pos.dimension(), x, z))) {
                    int dx = (origin.pos.chunkX() - pos.chunkX()) * 16;
                    int dz = (origin.pos.chunkZ() - pos.chunkZ()) * 16;
                    float max = origin.radius + (origin.fixed ? 0 : RANGE * 16);
                    if (dx * dx + dz * dz >= max * max) continue;
                    Site site = sites.getUnchecked(origin);
                    dx = (site.pos.chunkX() - pos.chunkX()) * 16;
                    dz = (site.pos.chunkZ() - pos.chunkZ()) * 16;
                    int squared = dx * dx + dz * dz;
                    if (squared >= site.radius * site.radius) continue;
                    float distance = (float) Math.sqrt(squared);
                    float weight = (site.radius - distance) / site.radius;
                    sum += weight;
                    if (visitor != null) visitor.accept(site, distance, weight);
                }
            }
        }
        return sum;
    }
}
