package mcjty.lostcities.worldgen.district;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** 独立于客户端渲染器的城区图，北朝上，未着色位置为黑色。 */
public final class DistrictImage {
    private final BufferedImage pixels;

    /** 每个区块占三乘三像素，中心点不遮住城区底色。 */
    public DistrictImage(int side) {
        pixels = new BufferedImage(side * 3, side * 3, BufferedImage.TYPE_INT_RGB);
    }

    /** 从西北角开始按列行写入一个区块。 */
    public void mark(int column, int row, DistrictRules.Zone zone, boolean center) {
        mark(column, row, zone.rgb, center);
    }

    /** 特殊区域复用同一绘图尺寸及白色中心标记。 */
    public void mark(int column, int row, int rgb, boolean center) {
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                int color = center && i == 1 && j == 1 ? 0xffffff : rgb;
                pixels.setRGB(column * 3 + i, row * 3 + j, color);
            }
        }
    }

    /** 独占文件名，编码失败时只清理本次创建的空图。 */
    public Path write(Path folder, String prefix) throws IOException {
        Path file = Files.createTempFile(Files.createDirectories(folder), prefix, ".png");
        try {
            if (!ImageIO.write(pixels, "png", file.toFile())) {
                throw new IOException("No PNG writer");
            }
            return file;
        } catch (IOException | RuntimeException error) {
            Files.deleteIfExists(file);
            throw error;
        }
    }
}
