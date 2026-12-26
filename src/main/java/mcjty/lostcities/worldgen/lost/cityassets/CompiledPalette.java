package mcjty.lostcities.worldgen.lost.cityassets;

import it.unimi.dsi.fastutil.chars.Char2ObjectOpenHashMap;
import mcjty.lostcities.LostCities;
import mcjty.lostcities.worldgen.GenerationContext;
import net.minecraft.world.level.block.state.BlockState;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.logging.log4j.Level;

import javax.annotation.Nullable;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** 编译后的字符映射。区块基础层和可独立铺设的部件各自持有编译结果。 */
public class CompiledPalette {

    // 键保留权重、方块状态和顺序。数组只在构造时写入，不存储世界、坐标或随机抽取结果。
    private static final Map<List<Pair<Integer, BlockState>>, BlockState[]> WEIGHT_TABLES = new ConcurrentHashMap<>();

    private final Map<Character, Object> palette = new HashMap<>();
    // 特殊信息只按字符索引，通常为空或仅有少量家具。主映射仍保留编辑器原来的迭代顺序。
    private final Char2ObjectOpenHashMap<Palette.Info> information = new Char2ObjectOpenHashMap<>(2);

    /** 继承基础映射和特殊方块信息，再叠加局部调色板。 */
    public CompiledPalette(CompiledPalette other, Palette... palettes) {
        this.palette.putAll(other.palette);
        this.information.putAll(other.information);
        addPalettes(palettes);
    }

    /** 编译不依赖其他已编译映射的基础层或独立部件。 */
    public CompiledPalette(Palette... palettes) {
        addPalettes(palettes);
    }

    /** 与资源注册表同步清理，已编译的旧部件仍可安全读完原有数组。 */
    static void resetWeightTables() {
        WEIGHT_TABLES.clear();
    }

    /** 按原顺序展开前 128 个槽，保留超额截断、非正权重跳过和不足时报错的规则。 */
    private static BlockState[] expandWeights(char symbol, List<Pair<Integer, BlockState>> choices) {
        BlockState[] states = new BlockState[128];
        int index = 0;
        for (Pair<Integer, BlockState> choice : choices) {
            // 先限制剩余长度，极大权重也不会使终点溢出。
            int count = Math.min(states.length - index, Math.max(0, choice.getLeft()));
            Arrays.fill(states, index, index + count, choice.getRight());
            index += count;
            if (index == states.length) {
                var sample = GenerationContext.sample();
                if (sample != null) sample.expandedWeights();
                return states;
            }
        }
        throw new RuntimeException("Invalid palette entry for '" + symbol + "'! Not enough blocks in the random list (factor should go up to 128)");
    }

    /** 展开权重表，解析别名并登记带有额外数据的字符。 */
    private void addPalettes(Palette[] palettes) {
        var sample = GenerationContext.sample();
        if (sample != null) sample.compiledPalette();
        // First add the straight palette entries
        for (Palette p : palettes) {
            if (p != null) {
                for (Map.Entry<Character, Palette.PE> entry : p.getPalette().entrySet()) {
                    Palette.PE pe = entry.getValue();
                    if (pe.blocks() instanceof BlockState) {
                        palette.put(entry.getKey(), pe.blocks());
                    } else if (pe.blocks() instanceof Pair[]) {
                        Pair<Integer, BlockState>[] r = (Pair<Integer, BlockState>[]) pe.blocks();
                        // 资源解析使用不可变 Pair，复制有序列表作为键，避免引用可变的来源数组。
                        Character symbol = entry.getKey();
                        palette.put(symbol, WEIGHT_TABLES.computeIfAbsent(List.of(r), choices -> expandWeights(symbol, choices)));
                    } else if (!(pe.blocks() instanceof String)) {
                        if (pe.blocks() == null) {
                            throw new RuntimeException("Invalid palette entry for '" + entry.getKey() + "'!");
                        }
                        palette.put(entry.getKey(), pe.blocks());
                    }
                    // Remove information for this character here. If we need it again we will add it below
                    information.remove(entry.getKey().charValue());
                }
            }
        }

        boolean dirty = true;
        while (dirty) {
            dirty = false;

            // Now add the palette entries that refer to other palette entries
            for (Palette p : palettes) {
                if (p != null) {
                    for (Map.Entry<Character, Palette.PE> entry : p.getPalette().entrySet()) {
                        Palette.PE pe = entry.getValue();
                        if (pe.blocks() instanceof String blocks) {
                            char c = blocks.charAt(0);
                            if (palette.containsKey(c) && !palette.containsKey(entry.getKey())) {
                                palette.put(entry.getKey(), palette.get(c));
                                information.remove(entry.getKey().charValue());
                                dirty = true;
                            }
                        }
                    }
                }
            }
        }

        for (Palette p : palettes) {
            if (p != null) {
                for (Map.Entry<Character, Palette.PE> entry : p.getPalette().entrySet()) {
                    Palette.PE pe = entry.getValue();
                    if (pe.info().isSpecial()) {
                        information.put(entry.getKey().charValue(), pe.info());
                    }
                }
            }
        }
    }

    /** 编译结果可以被多个放置操作共享，只提供只读的字符视图。 */
    public Set<Character> getCharacters() {
        return Collections.unmodifiableSet(palette.keySet());
    }

    public boolean hasSameBlocks(char symbol, CompiledPalette other, char otherSymbol) {
        Object blocks = palette.get(symbol);
        Object otherBlocks = other.palette.get(otherSymbol);
        return blocks == otherBlocks || blocks instanceof BlockState[] states && otherBlocks instanceof BlockState[] otherStates
                && Arrays.equals(states, otherStates);
    }

    public boolean isFixedState(char symbol, BlockState state) {
        Object blocks = palette.get(symbol);
        if (blocks instanceof BlockState[] states) {
            for (BlockState choice : states) {
                if (choice != state) {
                    return false;
                }
            }
            return true;
        }
        return blocks == state;
    }

    public Map<BlockState, Integer> getWeights(char symbol) {
        Map<BlockState, Integer> weights = new LinkedHashMap<>();
        Object blocks = palette.get(symbol);
        if (blocks instanceof BlockState state) {
            weights.put(state, 128);
        } else if (blocks instanceof BlockState[] states) {
            for (BlockState state : states) {
                weights.merge(state, 1, Integer::sum);
            }
        }
        return weights;
    }

    /**
     * Return true if this palette entry exists
     */
    public boolean isDefined(Character c) {
        return c != null && palette.containsKey(c);
    }

    /**
     * Return true if this is a simple character that can have only one value in the palette
     */
    public boolean isSimple(char c) {
        Object o = palette.get(c);
        return o instanceof Character;
    }

    // Same as get(c) but with a predefined random generator that is predictable
    public BlockState get(char c, Random rand) {
        try {
            Object o = palette.get(c);
            if (o instanceof BlockState state) {
                return state;
            } else if (o == null) {
                return null;
            } else {
                BlockState[] randomBlocks = (BlockState[]) o;
                return randomBlocks[rand.nextInt(128)];
            }
        } catch (Exception e) {
            LostCities.LOGGER.log(Level.ERROR, e);
            return null;
        }

    }

    public Set<BlockState> getAll(char c) {
        try {
            Object o = palette.get(c);
            if (o instanceof BlockState state) {
                return Collections.singleton(state);
            } else if (o == null) {
                return Collections.emptySet();
            } else {
                BlockState[] randomBlocks = (BlockState[]) o;
                return new HashSet<>(Arrays.asList(randomBlocks));
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public BlockState get(char c) {
        try {
            Object o = palette.get(c);
            if (o instanceof BlockState state) {
                return state;
            } else if (o == null) {
                return null;
            } else {
                BlockState[] randomBlocks = (BlockState[]) o;
                return randomBlocks[GenerationContext.nextPaletteIndex()];
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** 逐格查询直接使用原始字符，避免为中文符号重复创建包装对象。 */
    public Palette.Info getInfo(char c) {
        return information.isEmpty() ? null : information.get(c);
    }

    /** 保留已有调用方的签名及空字符引用的查询行为。 */
    public Palette.Info getInfo(Character c) {
        return c == null ? null : getInfo(c.charValue());
    }

    /**
     * For editor. Return the palette entry given a state
     */
    @Nullable
    public Character find(BlockState state) {
        for (Map.Entry<Character, Object> entry : palette.entrySet()) {
            Object o = entry.getValue();
            if (o instanceof BlockState s) {
                if (s == state) {
                    return entry.getKey();
                }
            } else {
                BlockState[] randomBlocks = (BlockState[]) o;
                for (BlockState randomBlock : randomBlocks) {
                    if (randomBlock == state) {
                        return entry.getKey();
                    }
                }
            }
        }
        return null;
    }

    /**
     * For editor. See if a state matches with a character
     */
    public boolean isMatch(char c, BlockState state) {
        Object o = palette.get(c);
        if (o instanceof BlockState s) {
            return s.getBlock() == state.getBlock();
        } else {
            BlockState[] randomBlocks = (BlockState[]) o;
            for (BlockState randomBlock : randomBlocks) {
                if (randomBlock.getBlock() == state.getBlock()) {
                    return true;
                }
            }
        }
        return false;
    }
}
