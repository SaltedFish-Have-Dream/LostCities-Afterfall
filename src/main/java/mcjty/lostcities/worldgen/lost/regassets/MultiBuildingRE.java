package mcjty.lostcities.worldgen.lost.regassets;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import mcjty.lostcities.worldgen.lost.regassets.data.BuildingPlacement;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Function;

public class MultiBuildingRE implements IAsset<MultiBuildingRE> {

    // 旋转由整栋资源显式启用，旧数据包继续按原方向解析。
    public static final Codec<MultiBuildingRE> CODEC = RecordCodecBuilder.<MultiBuildingRE>create(instance ->
            instance.group(
                    Codec.INT.fieldOf("dimx").forGetter(l -> l.dimX),
                    Codec.INT.fieldOf("dimz").forGetter(l -> l.dimZ),
                    Codec.list(Codec.list(Codec.STRING)).fieldOf("buildings").forGetter(l -> l.buildings),
                    Codec.BOOL.optionalFieldOf("allowRotation", false).forGetter(MultiBuildingRE::allowsRotation),
                    BuildingPlacement.MULTI_FIELD.forGetter(MultiBuildingRE::getPlacement)
            ).apply(instance, MultiBuildingRE::new)).comapFlatMap(MultiBuildingRE::validate, Function.identity());

    private ResourceLocation name;
    private final int dimX;
    private final int dimZ;
    private final List<List<String>> buildings;
    private final boolean allowRotation;
    private final BuildingPlacement placement;

    /** 保留原有构造方式，默认固定朝向。 */
    public MultiBuildingRE(int dimX, int dimZ, List<List<String>> buildings) {
        this(dimX, dimZ, buildings, false);
    }

    /** 读取整栋的原始尺寸、子楼矩阵与自然生成旋转开关。 */
    public MultiBuildingRE(int dimX, int dimZ, List<List<String>> buildings, boolean allowRotation) {
        this(dimX, dimZ, buildings, allowRotation, BuildingPlacement.DEFAULT);
    }

    /** 旋转权限与临街要求独立，固定朝向的建筑也可以要求入口临街。 */
    public MultiBuildingRE(int dimX, int dimZ, List<List<String>> buildings, boolean allowRotation, BuildingPlacement placement) {
        this.dimX = dimX;
        this.dimZ = dimZ;
        this.buildings = buildings;
        this.allowRotation = allowRotation;
        this.placement = placement;
    }

    /** 在读取数据包时拒绝越界或偏离正面的入口。 */
    private DataResult<MultiBuildingRE> validate() {
        var tile = placement.entrance();
        if (tile != null) {
            boolean onFront = switch (placement.front()) {
                case NORTH -> tile.z() == 0;
                case SOUTH -> tile.z() == dimZ - 1;
                case WEST -> tile.x() == 0;
                case EAST -> tile.x() == dimX - 1;
            };
            if (!onFront || tile.x() >= dimX || tile.z() >= dimZ || placement.street() == BuildingPlacement.Street.NONE) {
                return DataResult.error(() -> "placement.entrance must be on the " + placement.front()
                        + " edge of " + dimX + "x" + dimZ + " with preferred or required street");
            }
        }
        return DataResult.success(this);
    }

    /** 组合楼只采用整栋资源的规则，忽略单个子楼的临街配置。 */
    public BuildingPlacement getPlacement() {
        return placement;
    }

    /** 预设城市仍直接引用原矩阵，不参与自然选址。 */
    public boolean allowsRotation() {
        return allowRotation;
    }

    public int getDimX() {
        return dimX;
    }

    public int getDimZ() {
        return dimZ;
    }

    public List<List<String>> getBuildings() {
        return buildings;
    }

    @Override
    public MultiBuildingRE setRegistryName(ResourceLocation name) {
        this.name = name;
        return this;
    }

    @Nullable
    public ResourceLocation getRegistryName() {
        return name;
    }
}
