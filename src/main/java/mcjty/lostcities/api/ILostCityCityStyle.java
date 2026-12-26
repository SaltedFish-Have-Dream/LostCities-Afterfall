package mcjty.lostcities.api;

public interface ILostCityCityStyle extends ILostCityAsset {

    String getStyle();

    /** 读取数据包中的历史属性，AfterFall 不据此生成爆炸。 */
    Float getExplosionChance();

    int getStreetWidth();

    Integer getMinFloorCount();

    Integer getMinCellarCount();

    Integer getMaxFloorCount();

    Integer getMaxCellarCount();

    Float getParkChance();

    Float getFountainChance();

    Float getBuildingChance();

    Float getCorridorChance();

    Float getFrontChance();

    Boolean getAvoidFoliage();

    Boolean getParkBorder();

    Boolean getParkElevation();

    Integer getParkStreetThreshold();

    Character getStreetBlock();

    Character getStreetBaseBlock();

    Character getStreetVariantBlock();

    Character getRailMainBlock();

    Character getParkElevationBlock();

    Character getCorridorRoofBlock();

    Character getCorridorGlassBlock();

    Character getBorderBlock();

    Character getWallBlock();

    /**
     * If this returns null it will be the default minecraft:grass_block
     */
    Character getGrassBlock();

    /** 资源中的铁栏杆字符，仅保留数据查询，不再用于自动破坏。 */
    Character getIronbarsBlock();

    /**
     * If this returns null it will be the default minecraft:glowstone
     */
    Character getGlowstoneBlock();

    /** 资源中的树叶字符，仅保留数据查询，不再用于自动堆放树叶。 */
    Character getLeavesBlock();
}
