package mcjty.lostcities.worldgen.district;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import mcjty.lostcities.LostCities;
import mcjty.lostcities.config.LostCityProfile;
import mcjty.lostcities.setup.CustomRegistries;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.DefaultDimensionInfo;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.BiomeInfo;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.City;
import mcjty.lostcities.worldgen.lost.cityassets.AssetRegistries;
import mcjty.lostcities.worldgen.lost.cityassets.CityStyle;
import mcjty.lostcities.worldgen.district.DistrictFragments.Decision;
import mcjty.lostcities.worldgen.district.DistrictRules.Sample;
import mcjty.lostcities.worldgen.district.DistrictRules.Zone;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** 一个分区器只属于一个 DefaultDimensionInfo，世界关闭时连同缓存一起释放。 */
public final class DistrictPlanner {
    private final IDimensionInfo owner;
    private final DistrictRules rules;
    private final SpecialPlanner special;
    private final LocalCityCenters centers;
    private final Cache<ChunkCoord, Decision> reductions;
    private final boolean suburbanFragments;
    private final Set<ResourceLocation> suburbStyles = new HashSet<>();
    private final Map<String, Set<String>> traits = new HashMap<>();

    /** 每个区块只归属一个园区，半径单位为方块，中心单位为区块。 */
    public record Area(ResourceLocation id, ChunkCoord center, int radius, ResourceLocation style,
                       int rgb, Set<String> traits) {}
    private final ResourceLocation id;
    private final Map<String, TagKey<Biome>> climates = new TreeMap<>();
    private final Map<String, Map<Zone, ResourceLocation>> mappings = new HashMap<>();
    private final Set<ResourceLocation> industrialStyles = new HashSet<>();
    private final AtomicBoolean warned = new AtomicBoolean();
    private final Cache<ChunkCoord, Sample> geometry = CacheBuilder.newBuilder().maximumSize(16384).build();

    /** 仅匹配真实服务端维度和指定预设，GUI 模拟世界保留原逻辑。 */
    public static DistrictPlanner get(IDimensionInfo provider, LostCityProfile profile) {
        return provider instanceof DefaultDimensionInfo info && provider.getProfile() == profile ? info.districts() : null;
    }

    /** 未配置、负概率、球形世界或维度不匹配时不创建任何分区缓存。 */
    public static DistrictPlanner create(IDimensionInfo provider) {
        LostCityProfile profile = provider.getProfile();
        String key = profile.DISTRICT_PROFILE;
        if (key.isBlank() || profile.CITY_CHANCE < 0 || profile.isSpace() || profile.isSpheres()) {
            return null;
        }
        ResourceLocation id = ResourceLocation.tryParse(key);
        DistrictProfile config = id == null ? null :
                provider.getWorld().registryAccess().registryOrThrow(CustomRegistries.DISTRICTS).get(id);
        if (config == null) {
            LostCities.LOGGER.warn("Missing lostcities/districtprofiles resource {} for {}", key, profile.getName());
            return null;
        }
        return config.enabled() && config.dimension().equals(provider.getType().location())
                ? new DistrictPlanner(provider, id, config) : null;
    }

    /** 在维度初始化时校验引用，缺少风格时跳过该项并保留默认回退。 */
    private DistrictPlanner(IDimensionInfo owner, ResourceLocation id, DistrictProfile config) {
        this.owner = owner;
        this.id = id;
        rules = config.rules(owner.getSeed());
        // 限定默认启用范围，未选择 AfterFall 城市的其他数据包继续使用原来的中心与分区。
        boolean metro = id.toString().equals("afterfall:metro") && config.dimension().toString().equals("afterfall:city");
        centers = config.relocateCenters().orElse(metro) ? LocalCityCenters.create(owner, config) : null;
        reductions = config.reduceFragments().orElse(metro) ? CacheBuilder.newBuilder().maximumSize(16384).build() : null;
        if (config.relocateCenters().orElse(metro) && centers == null) {
            LostCities.LOGGER.warn("Keeping original city centers for {} because the terrain or radius is unsupported", id);
        }
        // 迁移中的资源允许共存，旧扇区不会叠加到独立工业园上。
        if (config.specialZones().isPresent() && config.industrial().isPresent()) {
            LostCities.LOGGER.info("District profile {} uses specialZones, ignoring V1 industrial sectors", id);
        }
        var ids = config.specialZones().orElse(List.of());
        special = ids.isEmpty() ? null : new SpecialPlanner(owner, ids, config.specialZoneSettings());
        for (var entry : config.districtTraits().entrySet()) {
            traits.put(entry.getKey(), Set.copyOf(entry.getValue()));
        }
        var registry = owner.getWorld().registryAccess().registryOrThrow(CustomRegistries.CITYSTYLES_REGISTRY_KEY);
        for (var group : config.styles().entrySet()) {
            String name = group.getKey();
            var entries = group.getValue();
            if (entries.containsKey("biomeTag")) {
                climates.put(name, TagKey.create(Registries.BIOME, entries.get("biomeTag")));
            }
            Map<Zone, ResourceLocation> styles = new EnumMap<>(Zone.class);
            for (Zone zone : Zone.values()) {
                ResourceLocation style = entries.get(zone.key);
                if (style == null) {
                    continue;
                }
                if (!registry.containsKey(style)) {
                    LostCities.LOGGER.warn("Missing district style {} at {}/styles/{}/{}", style, id, name, zone.key);
                    continue;
                }
                styles.put(zone, style);
                // 收集全部气候变体，组合楼选址可以跳过与郊区无关的风格。
                if (zone == Zone.SUBURB) suburbStyles.add(style);
                if (zone == Zone.INDUSTRIAL && config.specialZones().isEmpty()) {
                    industrialStyles.add(style);
                }
            }
            mappings.put(name, styles);
        }
        // 同一片区可能跨气候组，缺少有效的默认郊区风格时统一沿用住宅降级。
        boolean requested = reductions != null && config.suburbanFragments().orElse(metro);
        suburbanFragments = requested && mappings.getOrDefault("default", Map.of()).containsKey(Zone.SUBURB);
        if (requested && !suburbanFragments) {
            LostCities.LOGGER.warn("Using residential fragments for {} because styles.default.suburb is unavailable", id);
        }
    }

    /** 关闭迁移时返回空，城市合力、后备风格与 API 统一选择原有路径。 */
    public LocalCityCenters centers() {
        return centers;
    }

    /** 缓存迁移后的中心统计，避免将地形或建筑回调置于缓存锁内。 */
    public Sample sample(ChunkCoord coord) {
        Sample cached = geometry.getIfPresent(coord);
        if (cached != null) {
            return cached;
        }
        // 并发首次查询允许重复计算同一结果，不互相阻塞区块生成线程。
        DistrictRules.Accumulator acc = rules.new Accumulator();
        float sum = City.collectCenters(coord, owner, owner.getProfile(), acc);
        Sample result = acc.finish(coord.chunkX(), coord.chunkZ(), sum);
        geometry.put(coord, result);
        return result;
    }

    /** 普通世界沿用原有因子，特殊区域与地图复用同一规划结果。 */
    public float factor(ChunkCoord pos) {
        return special == null ? City.ordinaryFactor(pos, owner, owner.getProfile()) : special.resolve(pos).factor();
    }

    /** 获取特殊区域实例；普通城区和荒野返回空。 */
    public Area area(ChunkCoord pos) {
        return special == null ? null : special.resolve(pos).area();
    }

    /** 建筑和路网无需创建完整的 BuildingInfo 即可检查园区归属。 */
    public static Area areaAt(IDimensionInfo provider, ChunkCoord pos) {
        DistrictPlanner planner = get(provider, provider.getProfile());
        return planner == null ? null : planner.area(pos);
    }

    /** 只有主干轴两端都接普通城市才贯通，不在独立园区内生成支路。 */
    public static boolean throughRoad(IDimensionInfo provider, ChunkCoord pos) {
        var roads = provider.getStreetPlanner();
        return (roads.straightPrimary(pos.chunkX(), pos.chunkZ(), false) && crosses(provider, pos, 0, 1))
                || (roads.straightPrimary(pos.chunkX(), pos.chunkZ(), true) && crosses(provider, pos, 1, 0));
    }

    /** 双向沿主干轴查找连续园区段，限制总跨度以免超大园区触发无界扫描。 */
    private static boolean crosses(IDimensionInfo provider, ChunkCoord pos, int dx, int dz) {
        int length = 1;
        for (int sign = -1; sign <= 1; sign += 2) {
            ChunkCoord q = pos.offset(dx * sign, dz * sign);
            while (areaAt(provider, q) != null) {
                // 每个园区区块都要同向贯通，防止折线中途离开主路后仍沿旧轴放行。
                if (++length > 32 || !provider.getStreetPlanner().straightPrimary(q.chunkX(), q.chunkZ(), dx != 0)) return false;
                q = q.offset(dx * sign, dz * sign);
            }
            // 首个非园区地块必须属于普通城市，遇到荒野即中止。
            if (!BuildingInfo.isCityRaw(q, provider, provider.getProfile())) return false;
        }
        return true;
    }

    /** 普通区 ID 取 profile 命名空间，气候变体不改变身份。 */
    public String zoneId(ChunkCoord pos) {
        Area area = area(pos);
        if (area != null) return area.id.toString();
        Zone zone = zone(pos);
        return id.getNamespace() + ":" + (zone == null ? "wilderness" : zone.key);
    }

    /** 返回定义中的不可变特质，无所属区域时返回空集合。 */
    public Set<String> traits(ChunkCoord pos) {
        Area area = area(pos);
        if (area != null) return area.traits;
        Zone zone = zone(pos);
        return zone == null ? Set.of() : traits.getOrDefault(zone.key, Set.of());
    }

    /** 原始建城判定仍由 LC 执行，预设建筑和指定风格的中心不接管。 */
    private Zone rawZone(ChunkCoord coord) {
        if (area(coord) != null) return null;
        Sample sample = sample(coord);
        if (sample.count() == 0 || !BuildingInfo.isCityRaw(coord, owner, owner.getProfile())
                || City.isChunkOccupied(owner, coord)) {
            return null;
        }
        var predefined = City.getPredefinedCity(owner.getWorld(), coord);
        if (predefined != null && predefined.getCityStyle() != null) {
            return null;
        }
        return sample.zone();
    }

    /** 只扩展可建内城区，遇到有效中心或已知大街区即可保留整个相连片区。 */
    private DistrictFragments.Cell innerCell(int x, int z) {
        ChunkCoord pos = new ChunkCoord(owner.getType(), x, z);
        Sample s = sample(pos);
        // 先按几何分区排除外圈，避免对无关邻区触发高度和园区规划。
        if (s.zone() == null || !s.zone().protectedArea()) return DistrictFragments.Cell.OUTSIDE;
        if (reductions.getIfPresent(pos) == Decision.KEEP) return DistrictFragments.Cell.PROTECTED;
        if (rawZone(pos) == null) return DistrictFragments.Cell.OUTSIDE;
        return s.distance() == 0 ? DistrictFragments.Cell.PROTECTED : DistrictFragments.Cell.INNER;
    }

    /** 先过滤几何用途，再核实资格。不能把山地、园区或另一次降级当作住宅街区。 */
    private boolean residential(int x, int z) {
        ChunkCoord pos = new ChunkCoord(owner.getType(), x, z);
        return sample(pos).zone() == Zone.RESIDENTIAL && rawZone(pos) == Zone.RESIDENTIAL;
    }

    /** 调试信息使用实际生效的开关，包括风格缺失时的回退。 */
    public boolean suburbanFragments() {
        return suburbanFragments;
    }

    /** 已完成资格筛选后统一降级，保留原有城市合力、路网和特殊园区归属。 */
    public Zone zone(ChunkCoord coord) {
        Zone raw = rawZone(coord);
        if (reductions == null || raw == null || !raw.protectedArea()) return raw;
        Decision decision = reductions.getIfPresent(coord);
        if (decision == null) {
            // 不在加载锁内访问邻区。并发冷算只写入相同的原始连通片结论。
            var component = new DistrictFragments(coord.chunkX(), coord.chunkZ(), this::innerCell);
            // 只有走完整片且命中降级条件时，才回调原始住宅查询。
            decision = component.decision(suburbanFragments, this::residential);
            for (var point : component.visited()) {
                reductions.put(new ChunkCoord(owner.getType(), point.x(), point.z()), decision);
            }
        }
        return switch (decision) {
            case KEEP -> raw;
            case RESIDENTIAL -> Zone.RESIDENTIAL;
            case SUBURB -> Zone.SUBURB;
        };
    }

    /** 标签重叠时按名称升序取第一组，单个维度只报告一次。 */
    public String climate(ChunkCoord coord) {
        if (climates.isEmpty()) {
            return "default";
        }
        var biome = BiomeInfo.getBiomeInfo(owner, coord).getMainBiome();
        String chosen = null;
        for (var entry : climates.entrySet()) {
            if (biome.is(entry.getValue())) {
                if (chosen == null) {
                    chosen = entry.getKey();
                } else if (warned.compareAndSet(false, true)) {
                    LostCities.LOGGER.warn("District {} overlapping climates {} and {} at {}", id, chosen, entry.getKey(), coord);
                }
            }
        }
        return chosen == null ? "default" : chosen;
    }

    /** 气候专属、默认用途、LC 原风格逐级回退。 */
    public CityStyle style(ChunkCoord coord) {
        Area area = area(coord);
        if (area != null) return AssetRegistries.CITYSTYLES.get(owner.getWorld(), area.style);
        return styleFor(coord, zone(coord));
    }

    /** 实际选楼与组合楼权重共用气候回退顺序。 */
    private CityStyle styleFor(ChunkCoord coord, Zone zone) {
        if (zone == null) {
            return null;
        }
        ResourceLocation selected = mappings.getOrDefault(climate(coord), Map.of()).get(zone);
        if (selected == null) {
            selected = mappings.getOrDefault("default", Map.of()).get(zone);
        }
        return selected == null ? null : AssetRegistries.CITYSTYLES.get(owner.getWorld(), selected);
    }

    /** 区分普通郊区和降级的孤立地块。风格缓存可能比片区缓存保留得更久。 */
    private boolean isolatedFragment(ChunkCoord coord, CityStyle actual) {
        if (!suburbanFragments || !suburbStyles.contains(actual.getId())) return false;
        Decision decision = reductions.getIfPresent(coord);
        if (decision != null) return decision == Decision.SUBURB;
        // 缓存淘汰后仅对原内两圈重算，普通郊区仍然允许组合楼。
        Zone original = sample(coord).zone();
        return original != null && original.protectedArea() && zone(coord) == Zone.SUBURB;
    }

    /** 孤立地块沿用原住宅权重，避免给同一规划网格额外抽取郊区组合楼。 */
    public CityStyle multiWeightStyle(ChunkCoord coord, CityStyle actual) {
        if (!isolatedFragment(coord, actual)) return actual;
        CityStyle residential = styleFor(coord, Zone.RESIDENTIAL);
        return residential == null ? actual : residential;
    }

    /** 整栋占地逐格避开孤立地块，即使跨区风格覆盖率达标也不可侵入。 */
    public boolean conflicts(CityStyle source, ChunkCoord coord, CityStyle actual) {
        if (isolatedFragment(coord, actual)) return true;
        if (!industrialStyles.contains(source.getId())) {
            return false;
        }
        Zone zone = reductions == null ? sample(coord).zone() : zone(coord);
        return zone != null && zone.protectedArea();
    }
}
