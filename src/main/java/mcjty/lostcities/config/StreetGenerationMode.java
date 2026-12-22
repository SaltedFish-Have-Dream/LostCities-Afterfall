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
    ADAPTIVE_GRID_V4_1;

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
