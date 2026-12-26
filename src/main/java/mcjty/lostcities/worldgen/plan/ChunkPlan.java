package mcjty.lostcities.worldgen.plan;

import mcjty.lostcities.api.LostChunkCharacteristics;
import mcjty.lostcities.worldgen.GenerationContext;
import mcjty.lostcities.worldgen.highway.HighwayInfo;
import mcjty.lostcities.worldgen.lost.BuildingInfo;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

final class ChunkPlan {

    private final ReentrantLock infrastructureLock = new ReentrantLock();
    private final ReentrantLock characteristicsLock = new ReentrantLock();
    private final ReentrantLock chunkLock = new ReentrantLock();

    private volatile HighwayInfo highway;
    private volatile LostChunkCharacteristics characteristics;
    private volatile BuildingInfo buildingInfo;
    // 只在对应阶段锁内访问，失败后首次实际重算可跨区块归因。
    private boolean pendingCharacteristics;
    private boolean pendingBuilding;

    HighwayInfo highway(Supplier<HighwayInfo> supplier) {
        HighwayInfo result = highway;
        if (result != null) {
            return result;
        }
        infrastructureLock.lock();
        try {
            if (highway == null) {
                highway = supplier.get();
            }
            return highway;
        } finally {
            infrastructureLock.unlock();
        }
    }

    /** 只在持锁后确定需要重新计算时登记一次特征重试。 */
    LostChunkCharacteristics characteristics(Supplier<Staged<LostChunkCharacteristics>> supplier) {
        LostChunkCharacteristics result = characteristics;
        if (result != null) {
            return result;
        }
        characteristicsLock.lock();
        try {
            if (characteristics != null) {
                return characteristics;
            }
            if (pendingCharacteristics) countRetry();
            Staged<LostChunkCharacteristics> staged = supplier.get();
            pendingCharacteristics = !staged.cacheable();
            if (staged.cacheable()) {
                characteristics = staged.value();
            }
            return staged.value();
        } finally {
            characteristicsLock.unlock();
        }
    }

    /** 单独统计楼栋阶段因结果未稳定而引起的重算。 */
    BuildingInfo buildingInfo(Supplier<Staged<BuildingInfo>> supplier) {
        BuildingInfo result = buildingInfo;
        if (result != null) {
            return result;
        }
        chunkLock.lock();
        try {
            if (buildingInfo != null) {
                return buildingInfo;
            }
            if (pendingBuilding) countRetry();
            Staged<BuildingInfo> staged = supplier.get();
            pendingBuilding = !staged.cacheable();
            if (staged.cacheable()) {
                buildingInfo = staged.value();
            }
            return staged.value();
        } finally {
            chunkLock.unlock();
        }
    }

    /** 不为导图、预览和未采样的生成调用创建统计对象。 */
    private static void countRetry() {
        var sample = GenerationContext.sample();
        if (sample != null) sample.retry();
    }
}
