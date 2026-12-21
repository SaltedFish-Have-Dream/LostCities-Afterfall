package mcjty.lostcities.worldgen.district;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import mcjty.lostcities.LostCities;
import mcjty.lostcities.setup.CustomRegistries;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.City;
import net.minecraft.resources.ResourceLocation;

import java.util.*;

/** 每个维度独立的城外园区规划器，只依赖普通中心与基础地形。 */
final class SpecialPlanner {
    private final IDimensionInfo owner;
    private final List<Type> types = new ArrayList<>();
    private final Cache<Grid, Optional<Site>> grids = CacheBuilder.newBuilder().maximumSize(4096).build();
    private final Cache<ChunkCoord, Result> results = CacheBuilder.newBuilder().maximumSize(16384).build();

    /** 类型按资源 ID 排序；同一 ID 的不同中心属于不同园区。 */
    private record Type(ResourceLocation id, SpecialZone config, long seed, int rgb, Set<String> traits) {}
    private record Grid(ResourceLocation id, int x, int z) {}
    private record Site(Type type, ChunkCoord center, int radius, List<Double> lengths) {}
    record Result(float factor, DistrictPlanner.Area area) {}

    /** 在服务端维度创建时绑定数据包定义，不提前访问尚未初始化的地形生成器。 */
    SpecialPlanner(IDimensionInfo owner, List<ResourceLocation> ids) {
        this.owner = owner;
        var access = owner.getWorld().registryAccess();
        var registry = access.registryOrThrow(CustomRegistries.SPECIAL_ZONES);
        var styles = access.registryOrThrow(CustomRegistries.CITYSTYLES_REGISTRY_KEY);
        Set<Integer> colors = new HashSet<>();
        for (var id : new TreeSet<>(ids)) {
            var cfg = registry.get(id);
            if (cfg == null || !styles.containsKey(cfg.cityStyle())) {
                LostCities.LOGGER.warn("Skipping special zone {}: missing definition or city style {}", id, cfg == null ? "-" : cfg.cityStyle());
                continue;
            }
            if (!cfg.enabled() || cfg.chance() == 0) continue;
            // 混入完整资源名，避免数据包加载顺序或新增类型改变已有中心。
            long seed = owner.getSeed();
            for (char ch : (owner.getType().location() + "/" + id).toCharArray()) {
                seed = (seed ^ ch) * 1099511628211L;
            }
            int rgb = Integer.parseInt(cfg.color().substring(1), 16);
            if (!colors.add(rgb)) LostCities.LOGGER.warn("Duplicate special zone color {}", cfg.color());
            types.add(new Type(id, cfg, seed, rgb, Set.copyOf(cfg.traits())));
        }
    }

    /** 两条路径共享高度和群系限制；普通合力为零时也需要检查特殊区的地形。 */
    private float potential(ChunkCoord pos) {
        if (BuildingInfo.isVoidChunk(pos, owner) || City.isChunkOccupied(owner, pos)) return 0;
        var fixed = City.getPredefinedCity(owner.getWorld(), pos);
        if (fixed != null && fixed.getCityStyle() != null) return 0;
        return City.applyCityFilters(pos, owner, owner.getProfile(), 1.0f);
    }

    /** 只查询普通建城资格，不得从候选位置回调最终分区或建筑缓存。 */
    private boolean available(ChunkCoord pos) {
        var profile = owner.getProfile();
        return City.ordinaryFactor(pos, owner, profile) <= profile.CITY_THRESHOLD
                && potential(pos) > profile.CITY_THRESHOLD;
    }

    /** 中心和四个方向中至少三个合格，遇到第二个失败方向即可放弃。 */
    private boolean fits(ChunkCoord pos, int step) {
        if (!available(pos)) return false;
        int good = available(pos.offset(step, 0)) ? 1 : 0;
        if (available(pos.offset(-step, 0))) good++;
        if (good == 0) return false;
        if (available(pos.offset(0, step))) good++;
        return good == 3 || (good == 2 && available(pos.offset(0, -step)));
    }

    /** 按网格确定一次概率、半径及最多十六个候选点，半径以方块计。 */
    private Optional<Site> select(Type type, Grid key) {
        var cfg = type.config;
        // 两轴都参与随机种子，独立于 LC 的建筑抽签序列。
        long seed = type.seed ^ (key.x * 341873128712L) ^ (key.z * 132897987541L);
        var random = new SplittableRandom(seed);
        if (random.nextDouble() >= cfg.chance()) return Optional.empty();
        int radius = cfg.minRadius() + random.nextInt(Math.max(1, cfg.maxRadius() - cfg.minRadius()));
        // 半径三分之一换算成区块，最小采样距离为一个区块。
        int step = Math.max(1, radius / 48);
        for (int attempt = 0; attempt < 16; attempt++) {
            int x = key.x * cfg.spacing() + random.nextInt(cfg.spacing());
            int z = key.z * cfg.spacing() + random.nextInt(cfg.spacing());
            var center = new ChunkCoord(owner.getType(), x, z);
            if (!fits(center, step)) continue;
            // 轮廓使用独立种子，从正 X 开始每隔 45 度取一个长度。
            var shape = new SplittableRandom(seed ^ 0x46a3708a383a5d63L);
            var lengths = new ArrayList<Double>(8);
            for (int k = 0; k < 8; k++) lengths.add(radius * shape.nextDouble(0.8, 1.2));
            return Optional.of(new Site(type, center, radius, List.copyOf(lengths)));
        }
        return Optional.empty();
    }

    /** 只在边界带计算角度。返回相对距离平方，未命中时返回正无穷。 */
    private static double score(Site site, int x, int z) {
        double dx = (x - site.center.chunkX()) * 16.0;
        double dz = (z - site.center.chunkZ()) * 16.0;
        double dist = dx * dx + dz * dz;
        double ratio = dist / ((double) site.radius * site.radius);
        if (ratio < 0.64) return ratio;
        if (ratio >= 1.44) return Double.POSITIVE_INFINITY;
        // 角度从负值折回，最后一个扇区平滑衔接第一个扇区。
        double a = StrictMath.atan2(dz, dx) * (4.0 / Math.PI);
        if (a < 0) a += 8.0;
        int i = (int) a;
        double t = a - i;
        double smooth = t * t * (3 - 2 * t);
        double r = site.lengths.get(i & 7) * (1 - smooth) + site.lengths.get((i + 1) & 7) * smooth;
        return dist < r * r ? ratio : Double.POSITIVE_INFINITY;
    }

    /** 查询点到网格区块中心范围的最短轴向距离，单位为区块。 */
    private static int gap(int p, int cell, int size) {
        int local = p - cell * size;
        return Math.max(0, Math.max(-local, local - size + 1));
    }

    /** 仅查询可能覆盖当前位置的相邻网格。平局按类型、网格 X、Z 的固定顺序取首个。 */
    private Site nearest(ChunkCoord pos) {
        int x = pos.chunkX(), z = pos.chunkZ();
        double best = Double.POSITIVE_INFINITY;
        Site winner = null;
        for (Type type : types) {
            int size = type.config.spacing();
            // 负坐标向下取整，防止原点两侧错误共用网格。
            int gx = Math.floorDiv(x, size), gz = Math.floorDiv(z, size);
            double limit = type.config.maxRadius() * 1.2 / 16.0;
            for (int i = gx - 1; i <= gx + 1; i++) {
                double dx = gap(x, i, size);
                for (int j = gz - 1; j <= gz + 1; j++) {
                    double dz = gap(z, j, size);
                    if (dx * dx + dz * dz >= limit * limit) continue;
                    Grid key = new Grid(type.id, i, j);
                    var hit = grids.getIfPresent(key);
                    if (hit == null) {
                        // 不在缓存锁中查询远端高度；并发重复计算得到同一结果，空网格同样缓存。
                        hit = select(type, key);
                        grids.put(key, hit);
                    }
                    if (hit.isEmpty()) continue;
                    double value = score(hit.get(), x, z);
                    if (value < best) {
                        best = value;
                        winner = hit.get();
                    }
                }
            }
        }
        return winner;
    }

    /** 缓存建城因子和区域归属，普通城市优先，空地和道路不改变规划身份。 */
    Result resolve(ChunkCoord pos) {
        Result cached = results.getIfPresent(pos);
        if (cached != null) return cached;
        var profile = owner.getProfile();
        float base = City.ordinaryFactor(pos, owner, profile);
        Result result = new Result(base, null);
        if (!types.isEmpty() && base <= profile.CITY_THRESHOLD) {
            // 先确认查询点是可建设荒野，再定位候选。
            float factor = potential(pos);
            if (factor > profile.CITY_THRESHOLD) {
                Site site = nearest(pos);
                if (site != null) {
                    Type t = site.type;
                    result = new Result(factor, new DistrictPlanner.Area(t.id, site.center, site.radius,
                            t.config.cityStyle(), t.rgb, t.traits));
                }
            }
        }
        results.put(pos, result);
        return result;
    }
}
