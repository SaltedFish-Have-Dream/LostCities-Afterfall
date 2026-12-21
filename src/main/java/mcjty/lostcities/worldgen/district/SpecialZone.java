package mcjty.lostcities.worldgen.district;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Optional;

/** 服务端特殊区域。网格以区块计，基础半径以方块计。 */
public record SpecialZone(boolean enabled, Optional<Integer> spacing, Optional<Double> chance,
                          Optional<Integer> weight, int minRadius, int maxRadius,
                          ResourceLocation cityStyle, List<String> traits, String color) {
    // 半径上限保证扰动后的轮廓只可能来自相邻网格，颜色保留黑白给背景和中心。
    private static final Codec<SpecialZone> RAW = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.optionalFieldOf("enabled", true).forGetter(SpecialZone::enabled),
            Codec.intRange(1, 65536).optionalFieldOf("spacing").forGetter(SpecialZone::spacing),
            Codec.doubleRange(0, 1).optionalFieldOf("chance").forGetter(SpecialZone::chance),
            Codec.intRange(1, Integer.MAX_VALUE).optionalFieldOf("weight").forGetter(SpecialZone::weight),
            Codec.intRange(1, 524288).fieldOf("minRadius").forGetter(SpecialZone::minRadius),
            Codec.intRange(1, 524288).fieldOf("maxRadius").forGetter(SpecialZone::maxRadius),
            ResourceLocation.CODEC.fieldOf("cityStyle").forGetter(SpecialZone::cityStyle),
            Codec.STRING.listOf().optionalFieldOf("traits", List.of()).forGetter(SpecialZone::traits),
            Codec.STRING.fieldOf("color").forGetter(SpecialZone::color)
    ).apply(i, SpecialZone::new));

    public static final Codec<SpecialZone> CODEC = RAW.comapFlatMap(SpecialZone::validate, java.util.function.Function.identity());

    /** 加载时拒绝无法可靠搜索的半径或调试颜色。 */
    private DataResult<SpecialZone> validate() {
        if (weight.isPresent() ? spacing.isPresent() || chance.isPresent() : spacing.isEmpty() || chance.isEmpty()) {
            // 区分 V2 的独立网格和 V2.1 的共享权重，防止只迁移了部分字段。
            return DataResult.error(() -> "Use either positive weight or legacy spacing and chance");
        }
        if (minRadius > maxRadius || !Double.isFinite(chance.orElse(1.0))
                || (spacing.isPresent() && maxRadius > spacing.get() * 8)) {
            // 共享网格的半径限制必须在绑定维度配置时检查。
            return DataResult.error(() -> "Expected finite chance and minRadius <= maxRadius <= spacing * 8");
        }
        if (!color.matches("#[0-9a-fA-F]{6}") || color.equals("#000000") || color.equalsIgnoreCase("#ffffff")) {
            // 黑色和白色由导图占用。
            return DataResult.error(() -> "Expected #RRGGBB except black and white");
        }
        if (traits.stream().anyMatch(String::isBlank)) {
            // 允许任意非空脚本标签。
            return DataResult.error(() -> "Empty special zone trait");
        }
        return DataResult.success(this);
    }
}
