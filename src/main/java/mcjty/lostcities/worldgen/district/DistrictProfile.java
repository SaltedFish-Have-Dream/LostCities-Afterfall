package mcjty.lostcities.worldgen.district;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** 服务端数据包配置，气候组包含一个群系标签和各功能区的风格引用。 */
public record DistrictProfile(boolean enabled, ResourceLocation dimension, List<Double> breaks,
                              Suppression suppression, Industry industrial,
                              Map<String, Map<String, ResourceLocation>> styles) {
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
            Industry.CODEC.fieldOf("industrial").forGetter(DistrictProfile::industrial),
            Codec.unboundedMap(Codec.STRING, Codec.unboundedMap(Codec.STRING, ResourceLocation.CODEC))
                    .fieldOf("styles").forGetter(DistrictProfile::styles)
    ).apply(i, DistrictProfile::new));

    public static final Codec<DistrictProfile> CODEC = RAW.comapFlatMap(DistrictProfile::validate, java.util.function.Function.identity());

    /** 在注册阶段报告具体字段，避免地形线程读取不完整的区间。 */
    private DataResult<DistrictProfile> validate() {
        if (breaks.size() != 3 || !(0 < breaks.get(0) && breaks.get(0) < breaks.get(1)
                && breaks.get(1) < breaks.get(2) && breaks.get(2) < 1)) {
            // 延迟生成无效分界的诊断文本。
            return DataResult.error(() -> "radiusBreaks requires 0 < core < dense < residential < 1");
        }
        List<Double> r = industrial.radius();
        List<Double> a = industrial.angles();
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
        return new DistrictRules(seed ^ dimension.toString().hashCode(), breaks.get(0), breaks.get(1), breaks.get(2),
                suppression.minCenters(), suppression.threshold(), industrial.chance(),
                industrial.radius().get(0), industrial.radius().get(1),
                industrial.angles().get(0), industrial.angles().get(1));
    }
}
