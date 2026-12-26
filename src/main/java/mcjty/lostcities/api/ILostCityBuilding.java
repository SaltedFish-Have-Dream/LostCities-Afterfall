package mcjty.lostcities.api;

import mcjty.lostcities.worldgen.lost.cityassets.Palette;
import net.minecraft.world.level.CommonLevelAccessor;

import javax.annotation.Nullable;

public interface ILostCityBuilding extends ILostCityAsset {

    Palette getLocalPalette(CommonLevelAccessor level);

    /**
     * The chance this this building is alone. If 1.0f this building wants to be alone all the time. If 0.0f (default)
     * then the building does not care.
     */
    float getPrefersLonely();

    /**
     * Maximum number of floors for this type of building.
     */
    int getMaxFloors();

    /**
     * Maximum number of cellars for this type of building.
     */
    int getMaxCellars();

    int getMinFloors();

    int getMinCellars();

    /*
     * Allow the generation of doors.
     */
    public Boolean getAllowDoors();

    /*
     * Allow the generation of filler.
     */
    public Boolean getAllowFillers();

    /*
     * Allow building profile floor to override profile/citystyle floors.
     */
    public Boolean getOverrideFloors();

    /**
     * The filler block (from the palette) used to do procedural generation of extra
     * features (like the blocks around a door)
     */
    char getFillerBlock();

    /** 读取数据包中的历史碎石字符，AfterFall 不据此生成碎片。 */
    @Nullable
    Character getRubbleBlock();
}
