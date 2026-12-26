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
                              Suppression suppression, Optional<Industry> industrial,
                              Map<String, Map<String, ResourceLocation>> styles,
                              Optional<List<ResourceLocation>> specialZones, Map<String, List<String>> districtTraits,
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

    // 未配置旧工业扇区时使用零概率占位，V2 由列表是否存在区分。
    private static final Industry OFF = new Industry(0, List.of(0.55, 0.9), List.of(60.0, 100.0));
    /** 多中心合力使用未截断值。 */
    public record Suppression(int minCenters, double threshold) {
        // 两个条件同时满足才提升郊区。
        static final Codec<Suppression> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.intRange(1, Integer.MAX_VALUE).fieldOf("minCenters").forGetter(Suppression::minCenters),
                Codec.doubleRange(0, Double.MAX_VALUE).fieldOf("minTotalInfluence").forGetter(Suppression::threshold)
        ).apply(i, Suppression::new));
    }

    /** 工业区半径为比例，张角单位为度。 */
    public record Industry(double chance, List<Double> radius, List<Double> angles) {
        // 范围端点在完整对象构造后统一校验。
        static final Codec<Industry> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.doubleRange(0, 1).fieldOf("chance").forGetter(Industry::chance),
                Codec.DOUBLE.listOf().fieldOf("radiusRange").forGetter(Industry::radius),
                Codec.DOUBLE.listOf().fieldOf("angleDegrees").forGetter(Industry::angles)
        ).apply(i, Industry::new));
    }

    // 映射按名称查找，群系标签可以与默认组共用部分风格。
    private static final Codec<DistrictProfile> RAW = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.fieldOf("enabled").forGetter(DistrictProfile::enabled),
            ResourceLocation.CODEC.fieldOf("dimension").forGetter(DistrictProfile::dimension),
            Codec.DOUBLE.listOf().fieldOf("radiusBreaks").forGetter(DistrictProfile::breaks),
            Suppression.CODEC.fieldOf("suburbSuppression").forGetter(DistrictProfile::suppression),
            Industry.CODEC.optionalFieldOf("industrial").forGetter(DistrictProfile::industrial),
            Codec.unboundedMap(Codec.STRING, Codec.unboundedMap(Codec.STRING, ResourceLocation.CODEC))
                    .fieldOf("styles").forGetter(DistrictProfile::styles),
            ResourceLocation.CODEC.listOf().optionalFieldOf("specialZones").forGetter(DistrictProfile::specialZones),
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
        if (specialZoneSettings.isPresent() && (specialZones.isEmpty() || !Double.isFinite(specialZoneSettings.get().chance()))) {
            // 共享网格需要显式的候选列表，允许空列表关闭园区。
            return DataResult.error(() -> "specialZoneSettings requires specialZones and finite chance");
        }
        if (specialZones.isEmpty() && industrial.isEmpty()) {
            // 保留旧配置缺失必填项时的报错。
            return DataResult.error(() -> "Set industrial (V1) or specialZones (V2)");
        }
        Set<String> ordinary = Set.of("core", "dense", "residential", "suburb");
        for (var entry : districtTraits.entrySet()) {
            if (!ordinary.contains(entry.getKey()) || entry.getValue().stream().anyMatch(String::isBlank)) {
                // 防止拼错城区名造成脚本静默失效。
                return DataResult.error(() -> "Invalid districtTraits for " + entry.getKey());
            }
        }
        for (var zone : specialZones.orElse(List.of())) {
            if (ordinary.contains(zone.getPath()) || zone.getPath().equals("wilderness")) {
                // 保留普通用途和荒野名。
                return DataResult.error(() -> "Reserved zone path " + zone);
            }
        }
        var sector = industrial.orElse(OFF);
        List<Double> r = sector.radius();
        List<Double> a = sector.angles();
        if (r.size() != 2 || !(0 <= r.get(0) && r.get(0) < r.get(1) && r.get(1) <= 1)) {
            // 指明错误的扇区距离字段。
            return DataResult.error(() -> "industrial.radiusRange requires 0 <= start < end <= 1");
        }
        if (a.size() != 2 || !(0 < a.get(0) && a.get(0) <= a.get(1) && a.get(1) <= 360)) {
            // 张角可固定，但不能为零。
            return DataResult.error(() -> "industrial.angleDegrees requires 0 < min <= max <= 360");
        }
        Set<String> keys = Set.of("biomeTag", "core", "dense", "residential", "suburb", "industrial");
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

    /** 使用维度和世界的固定盐，避免同一世界各维度扇区同步。 */
    public DistrictRules rules(long seed) {
        var sector = specialZones.isPresent() ? OFF : industrial.orElse(OFF);
        return new DistrictRules(seed ^ dimension.toString().hashCode(), breaks.get(0), breaks.get(1), breaks.get(2),
                suppression.minCenters(), suppression.threshold(), sector.chance(),
                sector.radius().get(0), sector.radius().get(1),
                sector.angles().get(0), sector.angles().get(1), suburbRedistribution);
    }
}
