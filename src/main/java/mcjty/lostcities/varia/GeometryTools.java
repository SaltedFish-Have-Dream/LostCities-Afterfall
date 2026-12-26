package mcjty.lostcities.varia;

import net.minecraft.world.phys.AABB;
import net.minecraft.core.BlockPos;

public class GeometryTools {

    public static double squaredDistanceBoxPoint(AABB chunkBox, BlockPos center) {
        double dmin = 0;

        if (center.getX() < chunkBox.minX) {
            dmin += Math.pow(center.getX() - chunkBox.minX, 2);
        } else if (center.getX() > chunkBox.maxX) {
            dmin += Math.pow(center.getX() - chunkBox.maxX, 2);
        }

        if (center.getY() < chunkBox.minY) {
            dmin += Math.pow(center.getY() - chunkBox.minY, 2);
        } else if (center.getY() > chunkBox.maxY) {
            dmin += Math.pow(center.getY() - chunkBox.maxY, 2);
        }

        if (center.getZ() < chunkBox.minZ) {
            dmin += Math.pow(center.getZ() - chunkBox.minZ, 2);
        } else if (center.getZ() > chunkBox.maxZ) {
            dmin += Math.pow(center.getZ() - chunkBox.maxZ, 2);
        }
        return dmin;
    }
}
