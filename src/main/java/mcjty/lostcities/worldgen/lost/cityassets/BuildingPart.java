package mcjty.lostcities.worldgen.lost.cityassets;

import mcjty.lostcities.api.ILostCityAsset;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.regassets.BuildingPartRE;
import mcjty.lostcities.worldgen.lost.regassets.data.DataTools;
import mcjty.lostcities.worldgen.lost.regassets.data.PartMeta;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.CommonLevelAccessor;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * A structure part
 */
public class BuildingPart implements IBuildingPart, ILostCityAsset {

    private final ResourceLocation name;

    // Data per height level
    private final String[] slices;

    // Dimension (should be less then 16x16)
    private final int xSize;
    private final int zSize;

    // Optimized version of this part which is organized in xSize*ySize vertical strings
    private volatile char[][] vslices;

    private volatile Palette localPalette;
    private String refPaletteName;
    // null 表示尚未检查，空值表示需要基础调色板。缓存随当前部件资源一起释放。
    private volatile Optional<CompiledPalette> standalonePalette;

    private final Map<String, Object> metadata = new HashMap<>();

    public BuildingPart(BuildingPartRE object) {
        name = object.getRegistryName();
        xSize = object.getxSize();
        zSize = object.getzSize();
        slices = object.getSlices();
        if (object.getLocalPalette() != null) {
            localPalette = new Palette("__local__" + name.getPath());
            localPalette.parsePaletteArray(object.getLocalPalette()); // @todo get the full palette instead
        } else if (object.getRefPaletteName() != null) {
            refPaletteName = object.getRefPaletteName();
        }
        if (object.getMetadata() != null) {
            for (PartMeta meta : object.getMetadata()) {
                String key = meta.key();
                if (meta.i() != null) {
                    metadata.put(key, meta.i());
                } else if (meta.f() != null) {
                    metadata.put(key, meta.f());
                } else if (meta.bool() != null) {
                    metadata.put(key, meta.bool());
                } else if (meta.chr() != null) {
                    metadata.put(key, meta.chr().charAt(0));
                } else if (meta.str() != null) {
                    metadata.put(key, meta.str());
                }
            }
        }
    }

    @Override
    public Character getMetaChar(String key) {
        return (Character) metadata.get(key);
    }

    @Override
    public Integer getMetaInteger(String key) {
        return (Integer) metadata.get(key);
    }
    @Override
    public boolean getMetaBoolean(String key) {
        Object o = metadata.get(key);
        return o instanceof Boolean ? (Boolean) o : false;
    }
    @Override
    public Float getMetaFloat(String key) {
        return (Float) metadata.get(key);
    }
    @Override
    public String getMetaString(String key) {
        return (String) metadata.get(key);
    }

    public String getRefPaletteName() {
        return refPaletteName;
    }

    @Override
    public String getName() {
        return DataTools.toName(name);
    }

    @Override
    public ResourceLocation getId() {
        return name;
    }


    /** 首次编译时将水平切片转为按 z*xSize+x 索引的竖列，与独立调色板共用。 */
    @Override
    public char[][] getVslices() {
        char[][] result = vslices;
        if (result == null) {
            synchronized (this) {
                result = vslices;
                if (result == null) {
                    result = new char[xSize * zSize][];
                    for (int x = 0 ; x < xSize ; x++) {
                        for (int z = 0 ; z < zSize ; z++) {
                            // 列高固定，直接填充最终数组，避免逐格转字符串及整列复制。
                            char[] vs = new char[slices.length];
                            boolean empty = true;
                            for (int y = 0; y < slices.length; y++) {
                                char c = getC(x, y, z);
                                vs[y] = c;
                                if (c != ' ') {
                                    empty = false;
                                }
                            }
                            if (!empty) {
                                result[z*xSize+x] = vs;
                            }
                        }
                    }
                    vslices = result;
                }
            }
        }
        return result;
    }

    @Override
    public char[] getVSlice(int x, int z) {
        return getVslices()[z*xSize + x];
    }

    /** 只供铺设本部件的切片使用。编辑、导出和查询其他字符仍需完整调色板。 */
    @Nullable
    public CompiledPalette getStandalonePalette() {
        // 引用的调色板即使已经解析到 localPalette，也不能当作本部件的内联数据。
        if (refPaletteName != null || localPalette == null) {
            return null;
        }
        Optional<CompiledPalette> result = standalonePalette;
        if (result == null) {
            // 与竖切片共用部件锁，避免并发首用时重复编译或发布半成品。
            synchronized (this) {
                result = standalonePalette;
                if (result == null) {
                    result = Optional.ofNullable(compileStandalone(localPalette));
                    standalonePalette = result;
                }
            }
        }
        return result.orElse(null);
    }

    /** 别名的解析取决于基础层已有的字符，只有完整的直接映射才可脱离区块复用。 */
    @Nullable
    private CompiledPalette compileStandalone(Palette local) {
        Map<Character, Palette.PE> entries = local.getPalette();
        for (Palette.PE entry : entries.values()) {
            if (entry.blocks() instanceof String) {
                return null;
            }
        }
        // 与 generatePart 相同，跳过整列空白，但保留非空列中间的空格。
        for (char[] column : getVslices()) {
            if (column == null) continue;
            for (char symbol : column) {
                if (!entries.containsKey(symbol)) {
                    return null;
                }
            }
        }
        // 仅保存字符定义和特殊信息，随机采样、旋转和方块实体复制仍在放置时完成。
        return new CompiledPalette(local);
    }

    @Override
    public Palette getLocalPalette(CommonLevelAccessor level) {
        Palette result = localPalette;
        if (result == null && refPaletteName != null) {
            synchronized (this) {
                result = localPalette;
                if (result == null) {
                    result = AssetRegistries.PALETTES.getOrThrow(level, refPaletteName);
                    localPalette = result;
                }
            }
        }
        return result;
    }

    @Override
    public int getSliceCount() {
        return slices.length;
    }

    public String getSlice(int i) {
        return slices[i];
    }

    public String[] getSlices() {
        return slices;
    }

    @Override
    public int getXSize() {
        return xSize;
    }

    @Override
    public int getZSize() {
        return zSize;
    }

    public Character getPaletteChar(int x, int y, int z) {
        return slices[y].charAt(z * xSize + x);
    }

    public BlockState get(BuildingInfo info, int x, int y, int z) {
        return info.getCompiledPalette().get(slices[y].charAt(z * xSize + x));
    }

    public Character getC(int x, int y, int z) {
        return slices[y].charAt(z * xSize + x);
    }
}
