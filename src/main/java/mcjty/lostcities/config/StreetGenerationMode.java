package mcjty.lostcities.config;

import java.util.Arrays;
import java.util.Locale;

/** 预设和维度存档共用的路网模式，名称也用于配置界面。 */
public enum StreetGenerationMode {
    LEGACY,
    HIERARCHICAL_GRID_V1,
    ADAPTIVE_GRID_V4_5;

    /** 由枚举生成可选值，避免预设与解析器各自维护版本列表。 */
    public static String[] names() {
        return Arrays.stream(values()).map(Enum::name).toArray(String[]::new);
    }

    /** 自适应街区在裁剪后修复内街，普通网格只检查道路邻接。 */
    public boolean repairsInterior() {
        return this == ADAPTIVE_GRID_V4_5;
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
            throw new IllegalArgumentException("Unknown street generation mode '" + name
                    + "'. Expected one of " + String.join(", ", names()), e);
        }
    }
}
