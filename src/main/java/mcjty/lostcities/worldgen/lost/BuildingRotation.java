package mcjty.lostcities.worldgen.lost;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/** 单栋与多区块建筑的水平旋转。自然生成、编辑预览和回写共用相同的属性规则。 */
public final class BuildingRotation {
    /** 工具类不持有世界、区块或可变的调色板数据。 */
    private BuildingRotation() {
    }

    /** 优先使用方块自身的旋转实现。只为原样返回的状态补转标准空间属性。 */
    public static BlockState rotate(BlockState source, Rotation turn) {
        if (turn == Rotation.NONE) return source;
        BlockState state = source.rotate(turn);
        // 方块自定义旋转可能同时重排多个属性，不能再按通用规则转第二次。
        if (state != source) return state;

        // 家具的左右件、铰链、行列和前后偏移均相对家具自身，保持不变。
        if (source.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            state = state.setValue(BlockStateProperties.HORIZONTAL_FACING,
                    turn.rotate(source.getValue(BlockStateProperties.HORIZONTAL_FACING)));
        } else if (source.hasProperty(BlockStateProperties.FACING)) {
            // 水平旋转会保留向上和向下的朝向。
            state = state.setValue(BlockStateProperties.FACING, turn.rotate(source.getValue(BlockStateProperties.FACING)));
        }
        if (source.hasProperty(BlockStateProperties.ROTATION_16)) {
            state = state.setValue(BlockStateProperties.ROTATION_16,
                    turn.rotate(source.getValue(BlockStateProperties.ROTATION_16), 16));
        }
        // 四分之一圈交换水平轴，半圈和垂直轴无需处理。
        if (turn != Rotation.CLOCKWISE_180) {
            if (source.hasProperty(BlockStateProperties.AXIS)) {
                Direction.Axis axis = source.getValue(BlockStateProperties.AXIS);
                if (axis.isHorizontal()) state = state.setValue(BlockStateProperties.AXIS, swapAxis(axis));
            } else if (source.hasProperty(BlockStateProperties.HORIZONTAL_AXIS)) {
                state = state.setValue(BlockStateProperties.HORIZONTAL_AXIS,
                        swapAxis(source.getValue(BlockStateProperties.HORIZONTAL_AXIS)));
            }
        }
        // 四向连接必须成组读取原值，避免写入东侧后又把新东侧当作旧值。
        if (source.hasProperty(BlockStateProperties.NORTH) && source.hasProperty(BlockStateProperties.EAST)
                && source.hasProperty(BlockStateProperties.SOUTH) && source.hasProperty(BlockStateProperties.WEST)) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                state = state.setValue(connection(turn.rotate(side)), source.getValue(connection(side)));
            }
        }
        return state;
    }

    /** 仅用于交换水平 X、Z 轴。 */
    private static Direction.Axis swapAxis(Direction.Axis axis) {
        return axis == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X;
    }

    /** 将水平方向映射到原版的布尔连接属性。 */
    private static BooleanProperty connection(Direction side) {
        return switch (side) {
            case NORTH -> BlockStateProperties.NORTH;
            case EAST -> BlockStateProperties.EAST;
            case SOUTH -> BlockStateProperties.SOUTH;
            case WEST -> BlockStateProperties.WEST;
            default -> throw new IllegalArgumentException("Expected a horizontal direction");
        };
    }
}
