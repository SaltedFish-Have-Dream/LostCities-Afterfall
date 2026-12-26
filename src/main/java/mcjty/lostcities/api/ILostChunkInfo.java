package mcjty.lostcities.api;

import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;

public interface ILostChunkInfo {

    record MultiBuildingInfo(ResourceLocation buildingType, int offsetX, int offsetZ, int w, int h) {
    }

    /**
     * Return true if this chunk represents a part of a city (building or street)
     */
    boolean isCity();

    /**
     * Return the city style for this chunk, even when isCity() is false.
     * The style is resolved from surrounding city influences and the active profile,
     * with the world-style fallback when no city influences this chunk. City streets
     * use the neighboring chunks' majority style, as they do during generation.
     * Use getName() on the returned asset for the city-style name.
     */
    ILostCityCityStyle getCityStyle();

    /**
     * If this chunk hosts the center of a city then this will retrieve the city information
     * of that city.
     */
    @Nullable
    ILostCityInfo getCityInfo();

    /**
     * Return the name of the building if there is a building here (name from asset registry)
     * Returns null otherwise. If isCity() returns true and this returns null then we have
     * a 'street' chunk. Note that this will always return an invidiual building name even if
     * it is part of a multi-building.
     */
    String getBuildingType();

    /**
     * Return the resource location for the building if there is a building here
     */
    ResourceLocation getBuildingId();

    /**
     * Return a MultiBuildingInfo if this chunk is part of a multi-building. This will return
     * null if this chunk is not part of a multi-building.
     */
    @Nullable
    MultiBuildingInfo getMultiBuildingInfo();

    /**
     * Return the kind of railway type at this spot
     */
    @Nonnull
    RailChunkType getRailType();

    /**
     * Return the citylevel of the railway structure. The underground subway system runs
     * at level -3 but surface stations can go up to city level
     */
    int getRailLevel();

    /**
     * Get the level of the city/landscape at this point. 0 is the lowest level. You can get
     * the real height uwing ILostChunkGenerator.getRealHeight(level).
     * If there is a building at this chunk then this is the level of the first floor.
     * If there is no city here then this represents a rough estimate of the height of the
     * terrain
     */
    int getCityLevel();

    /**
     * Get the number of floors of a building (above ground) including the top part of a
     * building
     */
    int getNumFloors();

    /**
     * Get the number of cellars of a building (below ground)
     * @return
     */
    int getNumCellars();


    /** AfterFall 保留区段损伤查询，固定返回零。 */
    float getDamage(int chunkY);

    /** 返回 -1，表示原生生成器不再截断建筑。 */
    int getRuinLevel();

    /** 返回空集合，生成器不再创建爆炸。 */
    Collection<ILostExplosion> getExplosions();

    /**
     * Return the maximum highway level at this chunk. Returns -1 if there is no highway here
     */
    int getMaxHighwayLevel();

    /**
     * Get the closest sphere for this chunk (if there is one). This doesn't mean this chunk
     * has to be in that sphere
     */
    @Nullable
    ILostSphere getSphere();
}
