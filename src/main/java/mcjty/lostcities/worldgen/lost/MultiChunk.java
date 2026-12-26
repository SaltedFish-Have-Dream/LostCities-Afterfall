package mcjty.lostcities.worldgen.lost;

import com.google.common.math.IntMath;
import mcjty.lostcities.api.ILostCityMultiBuilding;
import mcjty.lostcities.api.RailChunkType;
import mcjty.lostcities.config.LostCityProfile;
import mcjty.lostcities.config.MultiBuildingStreetConflict;
import mcjty.lostcities.setup.Config;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.varia.Counter;
import mcjty.lostcities.varia.TimedCache;
import mcjty.lostcities.varia.Tools;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.district.DistrictPlanner;
import mcjty.lostcities.worldgen.lost.cityassets.AssetRegistries;
import mcjty.lostcities.worldgen.lost.cityassets.Building;
import mcjty.lostcities.worldgen.lost.cityassets.CityStyle;
import mcjty.lostcities.worldgen.lost.cityassets.MultiBuilding;
import mcjty.lostcities.worldgen.lost.regassets.data.BuildingPlacement;
import mcjty.lostcities.worldgen.lost.regassets.data.MultiSettings;
import mcjty.lostcities.worldgen.lost.regassets.data.WorldSettings;
import mcjty.lostcities.worldgen.street.PlannedRoadType;
import org.jetbrains.annotations.NotNull;

import java.util.*;

// @todo handle predefined cities

/**
 * This is a representation of a number of chunks (NxN) for the purpose of calculating multibuildings
 */
public class MultiChunk {

    /** 同一栋楼的所有格子共享已选方向，偏移相对实际占地西北角。 */
    record MB(ILostCityMultiBuilding building, int offsetX, int offsetZ) {}

    /** 原有选址先完成占地，随后只用剩余次数尝试临街，避免前一栋挤占后一栋的用地。 */
    private record Reservation(MultiBuilding template, CityStyle style, int maxCellars, int x, int z, int turn, int remaining) {}
    private static final int PREFERRED_RETRIES = 6;

    // Multichunks are indexed by the chunk coordinates divided by the area size
    private static final TimedCache<ChunkCoord, MultiChunk> MULTICHUNKS = new TimedCache<>(Config.CACHE_CLEANUP_SECONDS::get);
    public static void cleanCache() {
        MULTICHUNKS.clear();
    }

    private final ChunkCoord mc;    // This coordinate is divided by areasize
    private final ChunkCoord topleft;
    private final int areasize;
    private final MB[][] buildingGrid;

    public MultiChunk(ChunkCoord mc, int areasize) {
        this.mc = mc;
        this.topleft = new ChunkCoord(mc.dimension(), mc.chunkX() * areasize, mc.chunkZ() * areasize);
        this.areasize = areasize;
        this.buildingGrid = new MB[areasize][areasize];
        // Initialize to null
        for (int x = 0 ; x < areasize ; x++) {
            for (int z = 0 ; z < areasize ; z++) {
                buildingGrid[x][z] = null;
            }
        }
    }

    public static MultiChunk getOrCreate(IDimensionInfo provider, ChunkCoord coord) {
        int areasize = provider.getWorldStyle().getMultiSettings().areasize();
        ChunkCoord mc = getMultiCoord(coord, areasize);
        return MULTICHUNKS.computeIfAbsent(mc, k -> new MultiChunk(mc, areasize).calculateBuildings(provider));
    }

    public MB getMultiBuilding(ChunkCoord coord) {
        return buildingGrid[coord.chunkX() - topleft.chunkX()][coord.chunkZ() - topleft.chunkZ()];
    }

    private static @NotNull ChunkCoord getMultiCoord(ChunkCoord coord, int areasize) {
        return new ChunkCoord(coord.dimension(),
                Math.floorDiv(coord.chunkX(), areasize),
                Math.floorDiv(coord.chunkZ(), areasize));
    }

    /** 保留原抽取顺序和选址次数，方向使用独立的区域随机序列。 */
    private MultiChunk calculateBuildings(IDimensionInfo provider) {
        Random rand = new Random(mc.chunkX() * 797013493L + mc.chunkZ() * 295085213L);

        // Determine how many multibuildings we want to place in this multichunk
        MultiSettings settings = provider.getWorldStyle().getMultiSettings();
        int min = settings.minimum();
        int max = settings.maximum();
        int cnt = min + rand.nextInt(max - min + 1);
        if (cnt <= 0) {
            // No buildings, early exit
            return this;
        }

        ChunkCoord topleft = new ChunkCoord(mc.dimension(), mc.chunkX() * areasize, mc.chunkZ() * areasize);
        int cityLevel = BuildingInfo.getCityLevel(topleft, provider);

        // Find all city styles in this multichunk and count them
        DistrictPlanner districts = DistrictPlanner.get(provider, provider.getProfile());
        Counter<CityStyle> cityStyleCounter = new Counter<>();
        for (int x = 0 ; x < areasize ; x++) {
            for (int z = 0 ; z < areasize ; z++) {
                ChunkCoord pos = topleft.offset(x, z);
                CityStyle cityStyle = City.getCityStyle(pos, provider, provider.getProfile());
                if (cityStyle == null) {
                    throw new RuntimeException("Cannot find city style for chunk: " + pos);
                }
                // 孤立小片区只改变单栋池，保留周边街区原有的组合楼抽签权重。
                cityStyleCounter.add(districts == null ? cityStyle : districts.multiWeightStyle(pos, cityStyle));
            }
        }

        // Get all the desired multibuildings based on the percentage of the city styles and the counter
        List<MultiBuilding> multiBuildings = new ArrayList<>();
        List<CityStyle> styleList = new ArrayList<>(cityStyleCounter.getMap().keySet());
        styleList.sort(Comparator.comparing(CityStyle::getName));
        List<CityStyle> styleForBuilding = new ArrayList<>();
        for (int i = 0 ; i < cnt ; i++) {
            // 继续按各风格在规划网格中的地块数抽样。
            CityStyle cityStyle = Tools.getRandomFromList(rand, styleList, style -> (float) cityStyleCounter.get(style));
            String multiBuilding = cityStyle.getRandomMultiBuilding(rand, topleft);
            // 允许某些分区只提供单栋候选，未抽中时不创建残缺组合。
            if (districts != null && multiBuilding == null) {
                continue;
            }
            MultiBuilding mb = AssetRegistries.MULTI_BUILDINGS.get(provider.getWorld(), multiBuilding);
            if (mb == null) {
                throw new RuntimeException("Cannot find multibuilding: " + multiBuilding);
            }
            multiBuildings.add(mb);
            styleForBuilding.add(cityStyle);
        }

        // Sort the multibuildings by size. Largest first
        // 分区模式按原始索引稳定排序，让候选与来源风格始终配对，兼容模式保留旧顺序。
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < multiBuildings.size(); i++) {
            order.add(i);
        }
        // 大建筑先尝试，尺寸相同时保持抽取顺序。
        order.sort(Comparator.comparingInt((Integer i) -> multiBuildings.get(i).getDimX() + multiBuildings.get(i).getDimZ()).reversed());

        Random rotations = null;
        List<Reservation> reservations = null;
        for (int i = 0 ; i < multiBuildings.size() ; i++) {
            MultiBuilding mb = multiBuildings.get(order.get(i));
            // 规划区域为正方形，任一边超出区域时换向也无法容纳。
            if (mb.getDimX() > areasize || mb.getDimZ() > areasize) continue;
            CityStyle source = styleForBuilding.get(districts == null ? i : order.get(i));
            // Find the maximum possible number of cellars for all buildings in this multibuilding
            int maxCellars = 0;
            for (String b : mb.getBuildingSet()) {
                Building building = AssetRegistries.BUILDINGS.get(provider.getWorld(), b);
                if (building == null) {
                    throw new RuntimeException("Cannot find building: " + b);
                }
                if (building.getMaxCellars() > maxCellars) {
                    maxCellars = building.getMaxCellars();
                }
            }
            int firstTurn = 0;
            if (mb.allowsRotation()) {
                if (rotations == null) {
                    rotations = BuildingInfo.getBuildingRandom(mc.chunkX(), mc.chunkZ(), provider.getSeed() ^ 0x4d554c5449545552L);
                }
                firstTurn = rotations.nextInt(4);
            }
            // 矩形失败后交替试横纵占地，每次仍只检查一个矩形。正方形无需重选朝向。
            boolean alternate = mb.allowsRotation() && mb.getDimX() != mb.getDimZ();
            int attempts = settings.attempts();
            for (int att = 0 ; att < attempts ; att++) {
                int turn = alternate ? firstTurn + att : firstTurn;
                ILostCityMultiBuilding layout = mb.layout(turn);
                int x = rand.nextInt(areasize - layout.getDimX() + 1);
                int z = rand.nextInt(areasize - layout.getDimZ() + 1);
                if (canPlaceBuilding(topleft, provider, provider.getProfile(), source, layout, cityLevel, maxCellars, x, z)) {
                    if (mb.placement().street() != BuildingPlacement.Street.NONE && provider.getStreetGenerationMode().isPlanned()) {
                        if (reservations == null) reservations = new ArrayList<>();
                        reservations.add(new Reservation(mb, source, maxCellars, x, z, turn, attempts - att - 1));
                        // 临时占地仅作非空标记，网格发布前统一替换为实际子块。
                        fillReservation(layout, x, z, new MB(layout, -1, -1));
                    } else {
                        placeBuilding(layout, x, z);
                    }
                    break;
                }
            }
        }

        if (reservations != null) {
            MultiFrontage streets = new MultiFrontage(provider, topleft, areasize);
            // 先处理不可退让的入口，优先临街楼只能使用尚未占用的空地。
            for (Reservation lot : reservations) {
                if (lot.template.placement().street() == BuildingPlacement.Street.REQUIRED) {
                    orient(lot, streets, cityLevel, provider);
                }
            }
            for (Reservation lot : reservations) {
                if (lot.template.placement().street() == BuildingPlacement.Street.PREFERRED) {
                    orient(lot, streets, cityLevel, provider);
                }
            }
        }
        return this;
    }

    /** 同一块用地保留或解锁时共用矩形边界，其他候选的预留位置始终不可写。 */
    private void fillReservation(ILostCityMultiBuilding layout, int x, int z, MB value) {
        for (int i = x; i < x + layout.getDimX(); i++) {
            Arrays.fill(buildingGrid[i], z, z + layout.getDimZ(), value);
        }
    }

    /** 先在原地比较可用方向，再尝试交换长宽。只有原地无法临街才寻找其他位置。 */
    private void orient(Reservation lot, MultiFrontage streets, int cityLevel, IDimensionInfo provider) {
        MultiBuilding mb = lot.template;
        ILostCityMultiBuilding original = mb.layout(lot.turn);
        fillReservation(original, lot.x, lot.z, null);
        MultiBuilding.Layout chosen = streets.inspect(mb, lot.turn, lot.x, lot.z);
        boolean preferred = mb.placement().street() == BuildingPlacement.Street.PREFERRED;
        int budget = preferred ? Math.min(PREFERRED_RETRIES, lot.remaining) : lot.remaining;
        boolean rectangular = mb.allowsRotation() && mb.getDimX() != mb.getDimZ();
        if (budget > 0 && rectangular && (chosen == null || chosen.frontage() != PlannedRoadType.PRIMARY)
                && lot.x + original.getDimZ() <= areasize && lot.z + original.getDimX() <= areasize) {
            budget--;
            MultiBuilding.Layout swapped = streets.inspect(mb, lot.turn + 1, lot.x, lot.z);
            if (swapped != null && (chosen == null || swapped.frontage().compareTo(chosen.frontage()) > 0)
                    && canPlaceBuilding(topleft, provider, provider.getProfile(), lot.style, swapped,
                            cityLevel, lot.maxCellars, lot.x, lot.z)) {
                chosen = swapped;
            }
        }
        if (chosen != null) {
            placeBuilding(chosen, lot.x, lot.z);
            return;
        }

        // 换址使用独立的坐标种子，不改变后续建筑的抽取和旋转序列。
        if (budget > 0 && relocate(lot, streets, cityLevel, provider, budget, rectangular)) return;
        // 优先临街无条件保留原合法地块。强制临街失败则释放整块用地。
        if (preferred) {
            placeBuilding(new MultiBuilding.Layout(mb, mb.frontageLayout(lot.turn).rotation(), PlannedRoadType.NONE), lot.x, lot.z);
        }
    }

    /** 以互质步长遍历有限候选位置，横竖矩形交替尝试，不重复探测同一占地。 */
    private boolean relocate(Reservation lot, MultiFrontage streets, int cityLevel, IDimensionInfo provider,
                             int budget, boolean rectangular) {
        MultiBuilding mb = lot.template;
        Random retry = BuildingInfo.getBuildingRandom(topleft.chunkX() + lot.x, topleft.chunkZ() + lot.z,
                provider.getSeed() ^ 0x46524f4e54414745L);
        int positions = (areasize - mb.getDimX() + 1) * (areasize - mb.getDimZ() + 1);
        int index = retry.nextInt(positions);
        int step = 1 + retry.nextInt(positions);
        while (IntMath.gcd(step, positions) != 1) step--;
        int shapes = rectangular ? 2 : 1;
        boolean pinned = mb.placement().entrance() != null;
        for (int i = 0; i < positions * shapes && budget > 0; i++) {
            if (i % shapes == 0) index = (index + step) % positions;
            int turn = lot.turn + i % shapes;
            ILostCityMultiBuilding layout = mb.layout(turn);
            int columns = areasize - layout.getDimX() + 1;
            int x = index % columns;
            int z = index / columns;
            if (x == lot.x && z == lot.z) continue;
            budget--;
            if (buildingGrid[x][z] != null) continue;
            // 指定门位只需少量查表，先筛道路。整面临街则先排除放不下整栋的地块。
            MultiBuilding.Layout chosen = pinned ? streets.inspect(mb, turn, x, z) : null;
            if (pinned && chosen == null) continue;
            if (!canPlaceBuilding(topleft, provider, provider.getProfile(), lot.style, layout,
                    cityLevel, lot.maxCellars, x, z)) continue;
            if (!pinned) chosen = streets.inspect(mb, turn, x, z);
            if (chosen != null) {
                placeBuilding(chosen, x, z);
                return true;
            }
        }
        return false;
    }

    /** 按母版名称显示占地，旋转不新增资源名。 */
    private void dump() {
        // Make a debug dump of the grid in this multichunk with each building a different character
        Map<String, String> charMap = new HashMap<>();
        String chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
        System.out.println("################################");
        System.out.println("mc = " + mc);
        for (int z = 0 ; z < areasize ; z++) {
            for (int x = 0 ; x < areasize ; x++) {
                MB building = buildingGrid[x][z];
                if (building == null) {
                    System.out.print(" ");
                } else {
                    String name = building.building().getName();
                    String s = charMap.get(name);
                    if (s == null) {
                        s = chars.substring(0, 1);
                        chars = chars.substring(1);
                        charMap.put(name, s);
                    }
                    System.out.print(s);
                }
            }
            System.out.println();
        }
    }

    /** 检查整栋多区块建筑的占地、交通避让及区域边界。 */
    private boolean canPlaceBuilding(ChunkCoord topleft, IDimensionInfo provider, LostCityProfile profile, CityStyle buildingCityStyle, ILostCityMultiBuilding building,
                                     int cityLevel, int maxCellars, int x, int z) {
        int partlevel = provider.getWorldStyle().getWorldSettings().railPartHeight6();
        // 固定整栋的园区实例。普通楼不能跨入园区，园区楼不能跨越同风格的另一座园区。
        DistrictPlanner districts = DistrictPlanner.get(provider, profile);
        var origin = districts == null ? null : districts.area(topleft.offset(x, z));
        if (origin != null && !origin.style().equals(buildingCityStyle.getId())) return false;
        int correctStyle = 0;
        for (int xx = 0 ; xx < building.getDimX() ; xx++) {
            for (int zz = 0 ; zz < building.getDimZ() ; zz++) {
                if (buildingGrid[x+xx][z+zz] != null) {
                    return false;
                }
                ChunkCoord coord = topleft.offset(x + xx, z + zz);
                if (City.isChunkOccupied(provider, coord)) {
                    return false;
                }
                if (districts != null && !Objects.equals(origin, districts.area(coord))) return false;
                if (origin != null) {
                    // 园区只避让贯通主干道，未实际生成的次干道和支路不占用建筑用地。
                    if (provider.getStreetGenerationMode().isPlanned()
                            && DistrictPlanner.throughRoad(provider, coord)) return false;
                } else if (provider.getStreetGenerationMode().isPlanned()) {
                    PlannedRoadType roadType = provider.getStreetPlanner().getRoadType(coord.chunkX(), coord.chunkZ());
                    // 默认允许覆盖次干道，但已选中的短桥需要保留两岸的桥头。
                    if (roadType == PlannedRoadType.SECONDARY && provider.getStreetPlanner().settings().secondaryBridgeMaxLength() > 0
                            && profile.MULTI_BUILDING_STREET_CONFLICT == MultiBuildingStreetConflict.OVERRIDE_MINOR) {
                        var span = BuildingInfo.secondarySpan(coord, provider);
                        if (span != null && span.protects(coord.chunkX(), coord.chunkZ())) return false;
                    }
                    // 禁止覆盖所有道路时，还需提前查询陆地补线。
                    if (provider.getStreetGenerationMode().repairsInterior()
                            && profile.MULTI_BUILDING_STREET_CONFLICT == MultiBuildingStreetConflict.BLOCK_ALL
                            && roadType != PlannedRoadType.PRIMARY) {
                        if (!BuildingInfo.isCityRaw(coord, provider, profile)) return false;
                        PlannedRoadType connected = BuildingInfo.connectedInterior(coord, provider);
                        if (connected != null) roadType = connected;
                    }
                    if (profile.MULTI_BUILDING_STREET_CONFLICT.roadBlocks(roadType)) {
                        return false;
                    }
                }
                Railway.RailChunkInfo railChunkInfo = Railway.getRailChunkType(coord, provider, profile);
                RailChunkType type = railChunkInfo.getType();
                boolean atSurface = type.isSurface() || type.isStation();

                if (atSurface || !BuildingInfo.isCityRaw(coord, provider, profile) || BuildingInfo.hasHighway(coord, provider, profile)) {
                    return false;
                }
                WorldSettings.RailwayAvoidance avoidance = provider.getWorldStyle().getWorldSettings().railwayAvoidance();
                if (type != RailChunkType.NONE && avoidance != WorldSettings.RailwayAvoidance.BLOCK_RAILWAY) {
                    int level = railChunkInfo.getLevel();
                    int max = Math.min(cityLevel - level - partlevel, maxCellars);
                    if (max < maxCellars) {
                        return false;
                    }
                }
                CityStyle cityStyle = City.getCityStyle(coord, provider, profile);
                // 任何一格侵入受保护城区都整栋重试，跨区块部件不能截断。
                if (districts != null && districts.conflicts(buildingCityStyle, coord, cityStyle)) {
                    return false;
                }
                if (Objects.equals(cityStyle, buildingCityStyle)) {
                    correctStyle++;
                }
            }
        }
        // Sufficient chunks need to be the correct cityStyle
        float correctStyleFactor = provider.getWorldStyle().getMultiSettings().correctStyleFactor();
        if (correctStyle < building.getDimX() * building.getDimZ() * correctStyleFactor) {
            return false;
        }
        return true;
    }

    /** 只在完整占地通过检查后写入所有子块。 */
    private void placeBuilding(ILostCityMultiBuilding building, int x, int z) {
        for (int xx = 0 ; xx < building.getDimX() ; xx++) {
            for (int zz = 0 ; zz < building.getDimZ() ; zz++) {
                buildingGrid[x+xx][z+zz] = new MB(building, xx, zz);
            }
        }
    }
}
