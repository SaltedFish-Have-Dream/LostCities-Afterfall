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
    private final List<Pool> pools = new ArrayList<>();
    private final Cache<Grid, Optional<Site>> grids = CacheBuilder.newBuilder().maximumSize(4096).build();
    private final Cache<ChunkCoord, Result> results = CacheBuilder.newBuilder().maximumSize(16384).build();

    /** 类型按资源 ID 排序；同一 ID 的不同中心属于不同园区。 */
    private record Type(ResourceLocation id, SpecialZone config, int rgb, Set<String> traits) {}
    // 同一维度中池的身份固定，缓存键不需要遍历候选列表。
    private record Grid(Pool pool, int x, int z) {}

    /** 共享模式只建一个池。兼容模式按类型各建一个池，保持旧种子和抽取顺序。 */
    private static final class Pool {
        final long seed;
        final int spacing;
        final double chance;
        final int maxRadius;
        final List<Type> types;
        final long[] cumulative;

        /** 初始化时预计算权重前缀和与搜索上限，旧网格无需权重表。 */
        Pool(long seed, int spacing, double chance, List<Type> sorted, boolean shared) {
            this.seed = seed;
            this.spacing = spacing;
            this.chance = chance;
            this.types = List.copyOf(sorted);
            this.cumulative = shared ? new long[types.size()] : null;
            int radius = 0;
            // 正整数权重累加到 long，避免多个大权重相加时溢出 int。
            long sum = 0;
            for (int i = 0; i < types.size(); i++) {
                SpecialZone config = types.get(i).config;
                // 只要有一种园区能够触及相邻网格，就不能提前跳过。
                radius = Math.max(radius, config.maxRadius());
                if (shared) {
                    sum += config.weight().orElseThrow();
                    cumulative[i] = sum;
                }
            }
            this.maxRadius = radius;
        }

        /** 共享网格用坐标线性组合区分正负方向，旧网格保留原异或序列。 */
        long cellSeed(int x, int z) {
            long a = x * 341873128712L;
            long b = z * 132897987541L;
            return cumulative == null ? seed ^ a ^ b : seed + a + b;
        }

        /** 每格只抽一次。旧网格直接返回唯一类型，不消耗额外随机数。 */
        Type draw(SplittableRandom random) {
            if (cumulative == null) return types.get(0);
            // 用闭区间 [1, 总权重]，恰落在分界时属于左侧类型。
            long ticket = 1 + random.nextLong(cumulative[cumulative.length - 1]);
            // 未精确命中时，插入点就是第一个覆盖该票号的类型。
            int index = Arrays.binarySearch(cumulative, ticket);
            return types.get(index >= 0 ? index : -index - 1);
        }
    }

    private record Site(Type type, ChunkCoord center, int radius, List<Double> lengths) {}
    record Result(float factor, DistrictPlanner.Area area) {}

    /** 在服务端维度创建时绑定数据包定义，不提前访问尚未初始化的地形生成器。 */
    SpecialPlanner(IDimensionInfo owner, List<ResourceLocation> ids, Optional<DistrictProfile.ZoneSettings> settings) {
        this.owner = owner;
        var access = owner.getWorld().registryAccess();
        var registry = access.registryOrThrow(CustomRegistries.SPECIAL_ZONES);
        var styles = access.registryOrThrow(CustomRegistries.CITYSTYLES_REGISTRY_KEY);
        Set<Integer> colors = new HashSet<>();
        List<Type> shared = new ArrayList<>();
        // 按完整 ID 去重排序，资源加载或引用列表顺序不影响权重区间。
        for (var id : new TreeSet<>(ids)) {
            var cfg = registry.get(id);
            if (cfg == null || !styles.containsKey(cfg.cityStyle())) {
                LostCities.LOGGER.warn("Skipping special zone {}: missing definition or city style {}", id, cfg == null ? "-" : cfg.cityStyle());
                continue;
            }
            if (!cfg.enabled()) continue;
            if (settings.isPresent() != cfg.weight().isPresent()) {
                // 不允许将独立概率误作共享权重，混用时跳过不匹配的定义。
                LostCities.LOGGER.warn("Skipping special zone {}: expected {}", id,
                        settings.isPresent() ? "weight" : "legacy spacing and chance");
                continue;
            }
            if (settings.isPresent() && cfg.maxRadius() > settings.get().spacing() * 8) {
                // 限制扰动范围，保证只搜索周围八格就能找到所有命中。
                LostCities.LOGGER.warn("Skipping special zone {}: maxRadius {} exceeds shared limit {}",
                        id, cfg.maxRadius(), settings.get().spacing() * 8);
                continue;
            }
            if (cfg.chance().orElse(1.0) == 0) continue;
            int rgb = Integer.parseInt(cfg.color().substring(1), 16);
            if (!colors.add(rgb)) LostCities.LOGGER.warn("Duplicate special zone color {}", cfg.color());
            Type type = new Type(id, cfg, rgb, Set.copyOf(cfg.traits()));
            if (settings.isPresent()) {
                shared.add(type);
            } else {
                // 旧资源继续以完整类型 ID 为盐，逐类独立选址。
                pools.add(new Pool(saltedSeed(id.toString()), cfg.spacing().orElseThrow(),
                        cfg.chance().orElseThrow(), List.of(type), false));
            }
        }
        if (!shared.isEmpty()) {
            var grid = settings.orElseThrow();
            // 全禁用时直接保留普通城市结果，不对空集合抽签。
            if (grid.chance() > 0) {
                pools.add(new Pool(saltedSeed("shared_zones_v21"), grid.spacing(), grid.chance(), shared, true));
            }
        }
    }

    /** 混合世界种子与维度 ID，独立于普通城市的随机序列。 */
    private long saltedSeed(String salt) {
        long seed = owner.getSeed();
        for (char ch : (owner.getType().location() + "/" + salt).toCharArray()) {
            seed = (seed ^ ch) * 1099511628211L;
        }
        return seed;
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

    /** 按网格依次确定概率、类型和半径，最多尝试十六个位置，失败后不换类型。 */
    private Optional<Site> select(Grid key) {
        Pool pool = key.pool;
        // 所有随机状态都局限于当前网格，负坐标、查询顺序和缓存淘汰不影响结果。
        long seed = pool.cellSeed(key.x, key.z);
        var random = new SplittableRandom(seed);
        if (random.nextDouble() >= pool.chance) return Optional.empty();
        // 先选类型，后续各个点共用该类型的半径与周边采样步长。
        Type type = pool.draw(random);
        var cfg = type.config;
        int radius = cfg.minRadius() + random.nextInt(Math.max(1, cfg.maxRadius() - cfg.minRadius()));
        // 半径三分之一换算成区块，最小采样距离为一个区块。
        int step = Math.max(1, radius / 48);
        for (int attempt = 0; attempt < 16; attempt++) {
            int x = key.x * pool.spacing + random.nextInt(pool.spacing);
            int z = key.z * pool.spacing + random.nextInt(pool.spacing);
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
        for (Pool pool : pools) {
            int size = pool.spacing;
            // 负坐标向下取整，防止原点两侧错误共用网格。
            int gx = Math.floorDiv(x, size), gz = Math.floorDiv(z, size);
            double limit = pool.maxRadius * 1.2 / 16.0;
            for (int i = gx - 1; i <= gx + 1; i++) {
                double dx = gap(x, i, size);
                for (int j = gz - 1; j <= gz + 1; j++) {
                    double dz = gap(z, j, size);
                    if (dx * dx + dz * dz >= limit * limit) continue;
                    Grid key = new Grid(pool, i, j);
                    var hit = grids.getIfPresent(key);
                    if (hit == null) {
                        // 不在缓存锁中查询远端高度；并发重复计算得到同一结果，空网格同样缓存。
                        hit = select(key);
                        grids.put(key, hit);
                    }
                    if (hit.isEmpty()) continue;
                    double value = score(hit.get(), x, z);
                    // 同分时优先较小的资源 ID，相同类型保留先遍历的网格。
                    if (value < best || (value == best && winner != null
                            && hit.get().type.id.compareTo(winner.type.id) < 0)) {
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
        if (!pools.isEmpty() && base <= profile.CITY_THRESHOLD) {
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
