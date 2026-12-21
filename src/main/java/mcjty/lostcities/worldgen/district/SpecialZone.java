package mcjty.lostcities.worldgen.district;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/** 服务端特殊区域。网格以区块计，基础半径以方块计。 */
public record SpecialZone(boolean enabled, int spacing, double chance, int minRadius, int maxRadius,
                          ResourceLocation cityStyle, List<String> traits, String color) {
    // 半径上限保证扰动后的轮廓只可能来自相邻网格，颜色保留黑白给背景和中心。
    private static final Codec<SpecialZone> RAW = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.optionalFieldOf("enabled", true).forGetter(SpecialZone::enabled),
            Codec.intRange(1, 65536).fieldOf("spacing").forGetter(SpecialZone::spacing),
            Codec.doubleRange(0, 1).fieldOf("chance").forGetter(SpecialZone::chance),
            Codec.intRange(1, 524288).fieldOf("minRadius").forGetter(SpecialZone::minRadius),
            Codec.intRange(1, 524288).fieldOf("maxRadius").forGetter(SpecialZone::maxRadius),
            ResourceLocation.CODEC.fieldOf("cityStyle").forGetter(SpecialZone::cityStyle),
            Codec.STRING.listOf().optionalFieldOf("traits", List.of()).forGetter(SpecialZone::traits),
            Codec.STRING.fieldOf("color").forGetter(SpecialZone::color)
    ).apply(i, SpecialZone::new));

    public static final Codec<SpecialZone> CODEC = RAW.comapFlatMap(SpecialZone::validate, java.util.function.Function.identity());

    /** 加载时拒绝无法可靠搜索的半径或调试颜色。 */
    private DataResult<SpecialZone> validate() {
        if (minRadius > maxRadius || maxRadius > spacing * 8 || !Double.isFinite(chance)) {
            // 报告相互依赖的约束。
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
