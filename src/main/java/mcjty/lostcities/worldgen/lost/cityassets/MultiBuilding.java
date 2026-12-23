package mcjty.lostcities.worldgen.lost.cityassets;

import mcjty.lostcities.api.ILostCityMultiBuilding;
import mcjty.lostcities.worldgen.lost.Transform;
import mcjty.lostcities.worldgen.lost.regassets.MultiBuildingRE;
import mcjty.lostcities.worldgen.lost.regassets.data.BuildingPlacement;
import mcjty.lostcities.worldgen.lost.regassets.data.DataTools;
import mcjty.lostcities.worldgen.street.PlannedRoadType;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MultiBuilding implements ILostCityMultiBuilding {

    private final ResourceLocation name;
    private final int dimX;
    private final int dimZ;
    private final List<List<String>> buildings;
    private final Set<String> buildingSet;
    private final Layout[] layouts;
    private final BuildingPlacement placement;

    /** 每个允许的方向只建立一个共享视图，预设建筑仍可直接读取母版。 */
    public MultiBuilding(MultiBuildingRE object) {
        name = object.getRegistryName();
        this.dimX = object.getDimX();
        this.dimZ = object.getDimZ();
        this.buildings = object.getBuildings();
        this.placement = object.getPlacement();
        this.buildingSet = new HashSet<>();
        boolean managed = object.allowsRotation() || placement.street() != BuildingPlacement.Street.NONE;
        if (managed && (dimX <= 0 || dimZ <= 0 || buildings.size() != dimX)) {
            throw new IllegalArgumentException("Invalid multibuilding dimensions for " + name);
        }
        for (List<String> row : buildings) {
            if (managed && row.size() != dimZ) {
                throw new IllegalArgumentException("Expected buildings[x][z] for " + name + " (" + dimX + "x" + dimZ + ")");
            }
            for (String building : row) {
                if (managed && (building == null || building.isBlank())) {
                    throw new IllegalArgumentException("Missing multibuilding tile in " + name);
                }
                if (building != null && !building.isEmpty()) {
                    buildingSet.add(building);
                }
            }
        }
        layouts = object.allowsRotation() ? new Layout[] {
                new Layout(this, Transform.ROTATE_NONE), new Layout(this, Transform.ROTATE_90),
                new Layout(this, Transform.ROTATE_180), new Layout(this, Transform.ROTATE_270)
        } : managed ? new Layout[] { new Layout(this, Transform.ROTATE_NONE) } : null;
    }

    /** 固定朝向的临街模板只有一个视图，不参与随机转向。 */
    public boolean allowsRotation() {
        return layouts != null && layouts.length == 4;
    }

    /** 返回整栋建筑共用的临街约束。 */
    public BuildingPlacement placement() {
        return placement;
    }

    /** 按顺时针四分之一圈数获取本次选址使用的占地和拼装视图。 */
    public ILostCityMultiBuilding layout(int turns) {
        return allowsRotation() ? layouts[turns & 3] : this;
    }

    /** 仅在临街规划阶段使用，固定模板不允许因换址而转向。 */
    public Layout frontageLayout(int turns) {
        return layouts[allowsRotation() ? turns & 3 : 0];
    }

    /** 输入始终为旋转后占地内的世界偏移，反查母版后再由生成器正向旋转每个部件。 */
    public record Layout(MultiBuilding template, Transform rotation, @Nullable PlannedRoadType frontage) implements ILostCityMultiBuilding {
        /** 共享视图没有地块信息，只有选址完成后才保存匹配的道路等级。 */
        public Layout(MultiBuilding template, Transform rotation) {
            this(template, rotation, null);
        }

        /** 主入口随母版转向，始终采用原始正面。 */
        public Direction facing() {
            return rotation.getMcRotation().rotate(Direction.valueOf(template.placement.front().name()));
        }

        /** 四分之一圈与四分之三圈交换矩形长宽。 */
        private boolean swapsAxes() {
            return rotation == Transform.ROTATE_90 || rotation == Transform.ROTATE_270;
        }

        /** 返回沿世界 X 轴的占地宽度。 */
        @Override
        public int getDimX() {
            return swapsAxes() ? template.dimZ : template.dimX;
        }

        /** 返回沿世界 Z 轴的占地深度。 */
        @Override
        public int getDimZ() {
            return swapsAxes() ? template.dimX : template.dimZ;
        }

        /** 将母版子块映射到旋转后占地的 X 偏移。 */
        public int worldX(int x, int z) {
            return switch (rotation) {
                case ROTATE_NONE -> x;
                case ROTATE_90 -> template.dimZ - 1 - z;
                case ROTATE_180 -> template.dimX - 1 - x;
                case ROTATE_270 -> z;
                default -> throw new IllegalArgumentException("Unsupported multibuilding transform " + rotation);
            };
        }

        /** 将母版子块映射到旋转后占地的 Z 偏移。 */
        public int worldZ(int x, int z) {
            return switch (rotation) {
                case ROTATE_NONE -> z;
                case ROTATE_90 -> x;
                case ROTATE_180 -> template.dimZ - 1 - z;
                case ROTATE_270 -> template.dimX - 1 - x;
                default -> throw new IllegalArgumentException("Unsupported multibuilding transform " + rotation);
            };
        }

        /** 楼层主块跟随母版原点，独立于实际入口。 */
        public int originX() {
            return worldX(0, 0);
        }

        /** 母版原点转到世界占地南侧时，楼层主块随之移动。 */
        public int originZ() {
            return worldZ(0, 0);
        }

        /** 逆转区块偏移得到母版列。 */
        public int sourceX(int x, int z) {
            return switch (rotation) {
                case ROTATE_NONE -> x;
                case ROTATE_90 -> z;
                case ROTATE_180 -> template.dimX - 1 - x;
                case ROTATE_270 -> template.dimX - 1 - z;
                default -> throw new IllegalArgumentException("Unsupported multibuilding transform " + rotation);
            };
        }

        /** 逆转区块偏移得到母版行。 */
        public int sourceZ(int x, int z) {
            return switch (rotation) {
                case ROTATE_NONE -> z;
                case ROTATE_90 -> template.dimZ - 1 - x;
                case ROTATE_180 -> template.dimZ - 1 - z;
                case ROTATE_270 -> x;
                default -> throw new IllegalArgumentException("Unsupported multibuilding transform " + rotation);
            };
        }

        /** 读取当前区块对应的子楼，无需重排或复制矩阵。 */
        @Override
        public String getBuilding(int x, int z) {
            return template.getBuilding(sourceX(x, z), sourceZ(x, z));
        }

        /** 旋转不改变建筑资源名称。 */
        @Override
        public String getName() {
            return template.getName();
        }

        /** 所有方向对外仍公开母版标识。 */
        @Override
        public ResourceLocation getId() {
            return template.getId();
        }
    }

    @Override
    public String getBuilding(int x, int z) {
        return buildings.get(x).get(z);
    }

    @Override
    public int getDimX() {
        return dimX;
    }

    @Override
    public int getDimZ() {
        return dimZ;
    }

    @Override
    public String getName() {
        return DataTools.toName(name);
    }

    @Override
    public ResourceLocation getId() {
        return name;
    }

    public Set<String> getBuildingSet() {
        return buildingSet;
    }
}
