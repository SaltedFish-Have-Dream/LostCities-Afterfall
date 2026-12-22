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
        int lotGridSize
) {
    /** 验证维度快照。V3 上限低于下限时该街区不出支路。 */
    public StreetPlannerSettings {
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
        if (tertiaryChance < 0 || tertiaryChance > 1 || tertiaryMinLength < 1 || tertiaryMaxLength < 1 || (!adaptive && tertiaryMinLength > tertiaryMaxLength)) {
            throw new IllegalArgumentException("Invalid tertiary road settings");
        }
    }

    /** 无存档的预览环境使用配置指定的模式。 */
    public static StreetPlannerSettings fromProfile(LostCityProfile profile) {
        return fromProfile(profile, profile.STREET_GENERATION_MODE);
    }

    /** 未提供世界风格时，使用标准多区块建筑网格。 */
    public static StreetPlannerSettings fromProfile(LostCityProfile profile, StreetGenerationMode mode) {
        return fromProfile(profile, mode, MultiSettings.DEFAULT.areasize());
    }

    /** 按存档模式快照参数。仅 V4.1 使用建筑网格边长（区块），零表示沿用旧内街。 */
    public static StreetPlannerSettings fromProfile(LostCityProfile profile, StreetGenerationMode mode, int areaSize) {
        boolean subdivide = mode == StreetGenerationMode.ADAPTIVE_GRID_V4_1;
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
                adaptive, irregular, routed, subdivide ? Math.max(1, areaSize) : 0);
    }
}
