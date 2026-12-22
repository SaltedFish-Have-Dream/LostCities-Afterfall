package mcjty.lostcities.worldgen.street;

import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.lost.Orientation;

/** 主路和次干道共用的直桥，长度只包含两岸之间的水面区块。 */
public record PlannedBridgeInfo(
        long id,
        Orientation orientation,
        ChunkCoord minimumEndpoint,
        ChunkCoord maximumEndpoint,
        int gapLength
) {
}
