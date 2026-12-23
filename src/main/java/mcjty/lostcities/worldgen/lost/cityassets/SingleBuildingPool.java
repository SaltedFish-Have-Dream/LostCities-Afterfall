package mcjty.lostcities.worldgen.lost.cityassets;

import mcjty.lostcities.setup.CustomRegistries;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.lost.StreetFrontage;
import mcjty.lostcities.worldgen.lost.regassets.data.BuildingPlacement;
import mcjty.lostcities.worldgen.lost.regassets.data.DataTools;
import mcjty.lostcities.worldgen.lost.regassets.data.ObjectSelector;
import net.minecraft.world.level.CommonLevelAccessor;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Random;

/** 只为启用临街规则的风格保留不可变候选表。按原顺序保留继承项和重复权重。 */
public final class SingleBuildingPool {
    public record Candidate(ObjectSelector selector, BuildingPlacement rule) {}

    private final Candidate[] candidates;
    private final boolean usesDistance;

    /** 构建后随 CityStyle 发布，不持有世界或每个地块的临时数据。 */
    private SingleBuildingPool(Candidate[] candidates, boolean usesDistance) {
        this.candidates = candidates;
        this.usesDistance = usesDistance;
    }

    /** 在风格继承完成后读取注册表元数据。返回空值表示沿用原始抽取路径。 */
    @Nullable
    static SingleBuildingPool compile(CommonLevelAccessor level, List<ObjectSelector> selectors) {
        // 无世界的预览没有动态注册表，沿用预览本身的建筑选择。
        if (level == null || selectors.isEmpty()) return null;
        var registry = level.registryAccess().registryOrThrow(CustomRegistries.BUILDING_REGISTRY_KEY);
        Candidate[] entries = new Candidate[selectors.size()];
        boolean enabled = false;
        boolean distances = false;
        for (int i = 0; i < entries.length; i++) {
            ObjectSelector selector = selectors.get(i);
            // 不提前构造建筑或调色板，未注册引用仍由原有抽中后的资源检查报告。
            var asset = registry.get(DataTools.fromName(selector.value()));
            BuildingPlacement rule = asset == null ? BuildingPlacement.DEFAULT : asset.getPlacement();
            entries[i] = new Candidate(selector, rule);
            enabled |= rule.street() != BuildingPlacement.Street.NONE;
            distances |= selector.minSpawnDistance() > 0 || selector.maxSpawnDistance() < Integer.MAX_VALUE;
        }
        return enabled ? new SingleBuildingPool(entries, distances) : null;
    }

    /** 空地仍需楼层和调色板元数据，不会将该占位模板作为有效建筑放置。 */
    public String placeholder() {
        return candidates[0].selector.value();
    }

    /** 所有候选共享一次地块查询。只消费一次原建筑抽签，避免重抽影响其他随机结果。 */
    @Nullable
    public Candidate choose(Random random, ChunkCoord pos, StreetFrontage frontage) {
        // LC 距离以方块为单位，先转 double 避免远离原点或未设置上限时的整数平方溢出。
        double distance = usesDistance ? Math.hypot(pos.chunkX(), pos.chunkZ()) * 16 : 0;
        float total = 0;
        for (Candidate candidate : candidates) {
            total += weight(candidate, frontage, distance);
        }
        float remaining = random.nextFloat() * total;
        if (!(total > 0)) return null;
        Candidate last = null;
        // 二次遍历代替每区块分配候选数组。跳过零权重，随机数恰好为零时也不误选。
        for (Candidate candidate : candidates) {
            float weight = weight(candidate, frontage, distance);
            if (weight <= 0) continue;
            last = candidate;
            remaining -= weight;
            if (remaining <= 0) return candidate;
        }
        // 浮点累减尾差只能落在已经通过筛选的候选上。
        return last;
    }

    /** 先做临街硬筛，再按 LC 的距离区间和两端渐变计算相对权重。 */
    private static float weight(Candidate candidate, StreetFrontage frontage, double distance) {
        if (!frontage.accepts(candidate.rule)) return 0;
        ObjectSelector selector = candidate.selector;
        float factor = selector.factor();
        if (factor <= 0 || !Float.isFinite(factor)) return 0;
        double outside = Math.max(selector.minSpawnDistance() - distance, distance - selector.maxSpawnDistance());
        if (outside <= 0) return factor;
        if (outside >= selector.feather()) return 0;
        return factor * (float) (1 - outside / selector.feather());
    }
}
