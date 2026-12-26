package mcjty.lostcities.worldgen.district;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;

/** 服务端分区配置。分开控制中心迁移、小片区降级和孤立片区的郊区分流。 */
public record DistrictProfile(boolean enabled, ResourceLocation dimension, List<Double> breaks,
                              Suppression suppression,
                              Map<String, Map<String, ResourceLocation>> styles,
                              List<ResourceLocation> specialZones, Map<String, List<String>> districtTraits,
                              Optional<ZoneSettings> specialZoneSettings, double suburbRedistribution,
                              Optional<Boolean> relocateCenters, Optional<Boolean> reduceFragments,
                              Optional<Boolean> suburbanFragments) {
    /** V2.1 每个网格只判定一次概率，边长以区块计。 */
    public record ZoneSettings(int spacing, double chance) {
        // 共享网格不从任何单个园区推导间距和概率。
        static final Codec<ZoneSettings> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.intRange(1, 65536).fieldOf("spacing").forGetter(ZoneSettings::spacing),
                Codec.doubleRange(0, 1).fieldOf("chance").forGetter(ZoneSettings::chance)
        ).apply(i, ZoneSettings::new));
    }

    /** 多中心合力使用未截断值。 */
    public record Suppression(int minCenters, double threshold) {
        // 两个条件同时满足才提升郊区。
        static final Codec<Suppression> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.intRange(1, Integer.MAX_VALUE).fieldOf("minCenters").forGetter(Suppression::minCenters),
                Codec.doubleRange(0, Double.MAX_VALUE).fieldOf("minTotalInfluence").forGetter(Suppression::threshold)
        ).apply(i, Suppression::new));
    }

    // 映射按名称查找，群系标签可以与默认组共用部分风格。
    private static final Codec<DistrictProfile> RAW = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.fieldOf("enabled").forGetter(DistrictProfile::enabled),
            ResourceLocation.CODEC.fieldOf("dimension").forGetter(DistrictProfile::dimension),
            Codec.DOUBLE.listOf().fieldOf("radiusBreaks").forGetter(DistrictProfile::breaks),
            Suppression.CODEC.fieldOf("suburbSuppression").forGetter(DistrictProfile::suppression),
            Codec.unboundedMap(Codec.STRING, Codec.unboundedMap(Codec.STRING, ResourceLocation.CODEC))
                    .fieldOf("styles").forGetter(DistrictProfile::styles),
            ResourceLocation.CODEC.listOf().fieldOf("specialZones").forGetter(DistrictProfile::specialZones),
            Codec.unboundedMap(Codec.STRING, Codec.STRING.listOf()).optionalFieldOf("districtTraits", Map.of())
                    .forGetter(DistrictProfile::districtTraits),
            ZoneSettings.CODEC.optionalFieldOf("specialZoneSettings").forGetter(DistrictProfile::specialZoneSettings),
            Codec.doubleRange(0, 1).optionalFieldOf("suburbRedistribution", 0.0)
                    .forGetter(DistrictProfile::suburbRedistribution),
            // 未填写时由分区 ID 和维度确定默认值，允许分开对照选址与碎片处理。
            Codec.BOOL.optionalFieldOf("relocateCenters").forGetter(DistrictProfile::relocateCenters),
            Codec.BOOL.optionalFieldOf("reduceFragments").forGetter(DistrictProfile::reduceFragments),
            Codec.BOOL.optionalFieldOf("suburbanFragments").forGetter(DistrictProfile::suburbanFragments)
    ).apply(i, DistrictProfile::new));

    public static final Codec<DistrictProfile> CODEC = RAW.comapFlatMap(DistrictProfile::validate, java.util.function.Function.identity());

    /** 在注册阶段报告具体字段，避免地形线程读取不完整的区间。 */
    private DataResult<DistrictProfile> validate() {
        if (breaks.size() != 3 || !(0 < breaks.get(0) && breaks.get(0) < breaks.get(1)
                && breaks.get(1) < breaks.get(2) && breaks.get(2) < 1)) {
            // 延迟生成无效分界的诊断文本。
            return DataResult.error(() -> "radiusBreaks requires 0 < core < dense < residential < 1");
        }
        // 空列表显式关闭特殊园区。非空列表必须统一在分区中给出网格参数。
        if (!specialZones.isEmpty() && specialZoneSettings.isEmpty()) {
            return DataResult.error(() -> "Non-empty specialZones requires specialZoneSettings with spacing and chance");
        }
        if (specialZoneSettings.isPresent() && !Double.isFinite(specialZoneSettings.get().chance())) {
            return DataResult.error(() -> "specialZoneSettings.chance must be finite");
        }
        Set<String> ordinary = Set.of("core", "dense", "residential", "suburb");
        for (var entry : districtTraits.entrySet()) {
            if (!ordinary.contains(entry.getKey()) || entry.getValue().stream().anyMatch(String::isBlank)) {
                // 防止拼错城区名造成脚本静默失效。
                return DataResult.error(() -> "Invalid districtTraits for " + entry.getKey());
            }
        }
        for (var zone : specialZones) {
            if (ordinary.contains(zone.getPath()) || zone.getPath().equals("wilderness")) {
                // 保留普通用途和荒野名。
                return DataResult.error(() -> "Reserved zone path " + zone);
            }
        }
        Set<String> keys = Set.of("biomeTag", "core", "dense", "residential", "suburb");
        for (var group : styles.entrySet()) {
            // 默认组不使用标签，其他组必须有标签，拼错的字段应在加载时可见。
            if (!keys.containsAll(group.getValue().keySet()) ||
                    group.getKey().equals("default") == group.getValue().containsKey("biomeTag")) {
                // 诊断中保留失败的气候组名。
                return DataResult.error(() -> "Invalid district styles or biomeTag in " + group.getKey());
            }
        }
        return DataResult.success(this);
    }

    /** 按世界和维度派生普通分区种子，保留主导中心和郊区方向的随机序列。 */
    public DistrictRules rules(long seed) {
        return new DistrictRules(seed ^ dimension.toString().hashCode(), breaks.get(0), breaks.get(1), breaks.get(2),
                suppression.minCenters(), suppression.threshold(), suburbRedistribution);
    }
}
