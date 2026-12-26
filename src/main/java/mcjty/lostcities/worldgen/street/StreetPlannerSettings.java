package mcjty.lostcities.worldgen.street;

import mcjty.lostcities.config.LostCityProfile;
import mcjty.lostcities.config.StreetGenerationMode;
import mcjty.lostcities.worldgen.lost.regassets.data.MultiSettings;

public record StreetPlannerSettings(
        int primarySpacingX,
        int primarySpacingZ,
        float primaryOptionalChance,
        int primaryForceEvery,
        int secondaryMinCountX,
        int secondaryMaxCountX,
        int secondaryMinCountZ,
        int secondaryMaxCountZ,
        int minimumRoadSeparation,
        int minimumEdgeDistance,
        float tertiaryChance,
        int tertiaryMinLength,
        int tertiaryMaxLength,
        boolean adaptive,
        boolean irregularSecondary,
        boolean routedPrimary,
        int lotGridSize,
        int throughMaxLength,
        boolean removeNarrowLoops,
        int secondaryBridgeMaxLength,
        int minBlockWidth,
        boolean dropTinyIslands,
        boolean trimParallelEnds,
        int bendMaxLength
) {
    /** 验证维度快照。V3 上限低于下限时该街区不出支路。 */
    public StreetPlannerSettings {
        // 零仅用于沿用原有几何支路的模式和地形，正数表示独立的转弯总长上限。
        if (bendMaxLength < 0 || bendMaxLength > 32) {
            throw new IllegalArgumentException("Bend length must be 1 to 32 chunks, or 0 for geometric branches");
        }
        if (minBlockWidth != 0 && (minBlockWidth < 3 || minBlockWidth > 6)) {
            throw new IllegalArgumentException("Minimum block width must be 3 to 6 chunks, or 0 for older modes");
        }
        if (secondaryBridgeMaxLength < 0 || secondaryBridgeMaxLength > 6) {
            throw new IllegalArgumentException("Secondary bridge length must be between 0 and 6 chunks");
        }
        if (primarySpacingX < 8 || primarySpacingZ < 8) {
            throw new IllegalArgumentException("Primary road candidate spacing must be at least 8 chunks");
        }
        if (primaryOptionalChance < 0 || primaryOptionalChance > 1
                || primaryForceEvery < 1 || primaryForceEvery > 16) {
            throw new IllegalArgumentException("Invalid primary road activation settings");
        }
        if (secondaryMinCountX < 0 || secondaryMinCountZ < 0
                || secondaryMinCountX > secondaryMaxCountX || secondaryMinCountZ > secondaryMaxCountZ) {
            throw new IllegalArgumentException("Invalid secondary road count range");
        }
        if (minimumRoadSeparation < 2 || minimumEdgeDistance < 2) {
            throw new IllegalArgumentException("Road separation and edge distance must be at least 2 chunks");
        }
        // V4.4 的净宽不含道路。统一提高主路退距和内街间距，让条数预算、递归分割和直角布局共用硬下限。
        minimumRoadSeparation = Math.max(minimumRoadSeparation, minBlockWidth + 1);
        minimumEdgeDistance = Math.max(minimumEdgeDistance, minBlockWidth + 1);
        if (tertiaryChance < 0 || tertiaryChance > 1 || tertiaryMinLength < 1 || tertiaryMaxLength < 1 || (!adaptive && tertiaryMinLength > tertiaryMaxLength)) {
            throw new IllegalArgumentException("Invalid tertiary road settings");
        }
    }

    /** 是否在普通城区按 V4.5 规则规划支路。上限不足以转弯时仍可规划直路。 */
    public boolean naturalBranches() {
        return bendMaxLength > 0;
    }

    /** 无存档的预览环境使用配置指定的模式。 */
    public static StreetPlannerSettings fromProfile(LostCityProfile profile) {
        return fromProfile(profile, profile.STREET_GENERATION_MODE);
    }

    /** 未提供世界风格时，使用标准多区块建筑网格。 */
    public static StreetPlannerSettings fromProfile(LostCityProfile profile, StreetGenerationMode mode) {
        return fromProfile(profile, mode, MultiSettings.DEFAULT.areasize());
    }

    /** 按维度模式快照参数。V4.1 起读取建筑网格，V4.2 起另设直穿上限，V4.5 起另设转弯上限。 */
    public static StreetPlannerSettings fromProfile(LostCityProfile profile, StreetGenerationMode mode, int areaSize) {
        boolean connected = mode.repairsInterior();
        // 只持久化维度模式。保留旧 profile 净宽，避免旧世界新生成的地块改变布局。
        int width = mode.limitsBlockWidth() ? profile.ADAPTIVE_MIN_BLOCK_WIDTH : 0;
        // 太空和球形维度跳过 StreetAccess，在几何规划阶段保留支路。
        boolean natural = mode == StreetGenerationMode.ADAPTIVE_GRID_V4_5 && !profile.isSpace() && !profile.isSpheres();
        // 即使地形回退，V4.5 仍沿用 V4.4.2 的五区块净宽和两格孤段清理。
        boolean relaxed = mode == StreetGenerationMode.ADAPTIVE_GRID_V4_4_2 || mode == StreetGenerationMode.ADAPTIVE_GRID_V4_5;
        boolean trimParallel = mode == StreetGenerationMode.ADAPTIVE_GRID_V4_4_1;
        boolean subdivide = connected || mode == StreetGenerationMode.ADAPTIVE_GRID_V4_1;
        boolean routed = subdivide || mode == StreetGenerationMode.ADAPTIVE_GRID_V4;
        boolean irregular = routed || mode == StreetGenerationMode.ADAPTIVE_GRID_V3_2;
        boolean adaptive = irregular || mode == StreetGenerationMode.ADAPTIVE_GRID_V3;
        return new StreetPlannerSettings(
                adaptive ? profile.ADAPTIVE_PRIMARY_SPACING : profile.PRIMARY_ROAD_SPACING_X,
                adaptive ? profile.ADAPTIVE_PRIMARY_SPACING : profile.PRIMARY_ROAD_SPACING_Z,
                adaptive ? profile.ADAPTIVE_PRIMARY_CHANCE : profile.PRIMARY_ROAD_OPTIONAL_CHANCE,
                adaptive ? 2 : profile.PRIMARY_ROAD_FORCE_EVERY,
                profile.SECONDARY_ROAD_MIN_COUNT_X,
                profile.SECONDARY_ROAD_MAX_COUNT_X,
                profile.SECONDARY_ROAD_MIN_COUNT_Z,
                profile.SECONDARY_ROAD_MAX_COUNT_Z,
                profile.MINIMUM_ROAD_SEPARATION,
                profile.MINIMUM_ROAD_EDGE_DISTANCE,
                adaptive ? profile.ADAPTIVE_BRANCH_CHANCE : profile.TERTIARY_ROAD_CHANCE,
                profile.TERTIARY_ROAD_MIN_LENGTH,
                adaptive ? profile.ADAPTIVE_BRANCH_MAX_LENGTH : profile.TERTIARY_ROAD_MAX_LENGTH,
                adaptive, irregular, routed, subdivide ? Math.max(1, areaSize) : 0,
                connected ? profile.ADAPTIVE_THROUGH_MAX_LENGTH : 0,
                mode == StreetGenerationMode.ADAPTIVE_GRID_V4_2_1 || mode.supportsSecondaryBridges(),
                mode.supportsSecondaryBridges() ? profile.PLANNED_SECONDARY_BRIDGE_MAX_LENGTH : 0,
                relaxed ? Math.max(5, width) : width,
                relaxed || trimParallel, trimParallel,
                natural ? profile.ADAPTIVE_BEND_MAX_LENGTH : 0);
    }
}
