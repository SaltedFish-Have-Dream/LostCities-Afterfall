package mcjty.lostcities.config;

import java.util.Locale;

/**
 * Versioned street layout algorithms. Values are persisted in world SavedData;
 * never rename an existing constant without adding a migration.
 */
public enum StreetGenerationMode {
    LEGACY,
    HIERARCHICAL_GRID_V1,
    ADAPTIVE_GRID_V3,
    ADAPTIVE_GRID_V3_2,
    ADAPTIVE_GRID_V4,
    ADAPTIVE_GRID_V4_1,
    ADAPTIVE_GRID_V4_2,
    ADAPTIVE_GRID_V4_2_1,
    ADAPTIVE_GRID_V4_3,
    ADAPTIVE_GRID_V4_4,
    ADAPTIVE_GRID_V4_4_1,
    ADAPTIVE_GRID_V4_4_2,
    ADAPTIVE_GRID_V4_5;

    /** V4.4 起用同一净宽限制约束街区分割和补路。 */
    public boolean limitsBlockWidth() {
        return this == ADAPTIVE_GRID_V4_4 || this == ADAPTIVE_GRID_V4_4_1
                || this == ADAPTIVE_GRID_V4_4_2 || this == ADAPTIVE_GRID_V4_5;
    }

    /** V4.3 起使用同一套次干道短桥和桥头保护规则。 */
    public boolean supportsSecondaryBridges() {
        return this == ADAPTIVE_GRID_V4_3 || limitsBlockWidth();
    }

    /** V4.2 起普通城区对内街进行裁剪后的连通性修整。 */
    public boolean repairsInterior() {
        return this == ADAPTIVE_GRID_V4_2 || this == ADAPTIVE_GRID_V4_2_1 || supportsSecondaryBridges();
    }

    /** 各版分级路网共用道路铺设、桥梁和建筑避让。 */
    public boolean isPlanned() {
        return this != LEGACY;
    }

    /** 解析 profile 和存档中持久化的模式名称。 */
    public static StreetGenerationMode byName(String name) {
        try {
            return valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown street generation mode '" + name + "'", e);
        }
    }
}
