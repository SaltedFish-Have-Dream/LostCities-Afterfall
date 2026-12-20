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
                if (zone == Zone.INDUSTRIAL) {
                    industrialStyles.add(style);
                }
            }
            mappings.put(name, styles);
        }
    }

    /** 只缓存纯中心统计，避免将地形或建筑回调置于缓存锁内。 */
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

    /** 原始建城判定仍由 LC 执行，预设建筑和指定风格的中心不接管。 */
    public Zone zone(ChunkCoord coord) {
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
        Zone zone = zone(coord);
        if (zone == null) {
            return null;
        }
        ResourceLocation selected = mappings.getOrDefault(climate(coord), Map.of()).get(zone);
        if (selected == null) {
            selected = mappings.getOrDefault("default", Map.of()).get(zone);
        }
        return selected == null ? null : AssetRegistries.CITYSTYLES.get(owner.getWorld(), selected);
    }

    /** 按选中建筑池检查保护区，即使 80% 的风格覆盖率达标也不可侵入。 */
    public boolean conflicts(CityStyle source, ChunkCoord coord) {
        if (!industrialStyles.contains(source.getId())) {
            return false;
        }
        Zone zone = sample(coord).zone();
        return zone != null && zone.protectedArea();
    }
}
