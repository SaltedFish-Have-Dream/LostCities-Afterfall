package mcjty.lostcities.worldgen.district;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/** 共享网格中的园区类型。权重为正整数，半径以方块计。 */
public record SpecialZone(boolean enabled, int weight, int minRadius, int maxRadius,
                          ResourceLocation cityStyle, List<String> traits, String color) {
    // 半径上限保证扰动后的轮廓只可能来自相邻网格，颜色保留黑白给背景和中心。
    private static final Codec<SpecialZone> RAW = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.optionalFieldOf("enabled", true).forGetter(SpecialZone::enabled),
            Codec.intRange(1, Integer.MAX_VALUE).fieldOf("weight").forGetter(SpecialZone::weight),
            Codec.intRange(1, 524288).fieldOf("minRadius").forGetter(SpecialZone::minRadius),
            Codec.intRange(1, 524288).fieldOf("maxRadius").forGetter(SpecialZone::maxRadius),
            ResourceLocation.CODEC.fieldOf("cityStyle").forGetter(SpecialZone::cityStyle),
            Codec.STRING.listOf().optionalFieldOf("traits", List.of()).forGetter(SpecialZone::traits),
            Codec.STRING.fieldOf("color").forGetter(SpecialZone::color)
    ).apply(i, SpecialZone::new));

    public static final Codec<SpecialZone> CODEC = RAW.comapFlatMap(SpecialZone::validate, java.util.function.Function.identity());

    /** 半径和颜色在注册时验证，网格间距在绑定维度时检查。 */
    private DataResult<SpecialZone> validate() {
        if (minRadius > maxRadius) {
            return DataResult.error(() -> "Expected minRadius <= maxRadius");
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
