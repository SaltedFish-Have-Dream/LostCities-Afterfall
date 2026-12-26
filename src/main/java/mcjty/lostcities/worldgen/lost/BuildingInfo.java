package mcjty.lostcities.worldgen.lost;

import mcjty.lostcities.LostCities;
import mcjty.lostcities.api.*;
import mcjty.lostcities.config.LostCityProfile;
import mcjty.lostcities.config.StreetGenerationMode;
import mcjty.lostcities.setup.Config;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.varia.Counter;
import mcjty.lostcities.varia.QualityRandom;
import mcjty.lostcities.varia.Tools;
import mcjty.lostcities.worldgen.ChunkHeightmap;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.district.DistrictPlanner;
import mcjty.lostcities.worldgen.LostCityTerrainFeature;
import mcjty.lostcities.worldgen.lost.cityassets.*;
import mcjty.lostcities.worldgen.lost.regassets.data.BuildingPlacement;
import mcjty.lostcities.worldgen.lost.regassets.data.CitySphereSettings;
import mcjty.lostcities.worldgen.lost.regassets.data.PredefinedBuilding;
import mcjty.lostcities.worldgen.lost.regassets.data.PredefinedStreet;
import mcjty.lostcities.worldgen.lost.regassets.data.WorldSettings;
import mcjty.lostcities.worldgen.highway.HighwayInfo;
import mcjty.lostcities.worldgen.plan.ChunkPlanner;
import mcjty.lostcities.worldgen.plan.Staged;
import mcjty.lostcities.worldgen.street.PlannedRoadType;
import mcjty.lostcities.worldgen.street.PlannedStreetInfo;
import mcjty.lostcities.worldgen.street.RoadDirection;
import mcjty.lostcities.worldgen.street.EffectiveStreetResolver;
import mcjty.lostcities.worldgen.street.HierarchicalBridgePlanner;
import mcjty.lostcities.worldgen.street.PlannedBridgeInfo;
import mcjty.lostcities.worldgen.street.StreetAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.MinecraftForge;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static mcjty.lostcities.worldgen.LostCityTerrainFeature.FLOORHEIGHT;

public class BuildingInfo implements ILostChunkInfo {

    public final ChunkCoord coord;
    public final IDimensionInfo provider;
    public final LostCityProfile profile;       // Profile cactive for this chunk: can be different in city sphere worlds

    public final boolean outsideChunk;  // Only used for citysphere worlds and when this chunk is outside
    public int groundLevel;
    public final int waterLevel;

    public boolean isCity;
    public boolean hasBuilding;
    public final PlannedRoadType rawPlannedRoadType;
    public final PlannedRoadType plannedRoadType;
    private final boolean hierarchicalOpen;
    private final boolean naturalLot;
    private final boolean predefinedStreet;
    public final MultiPos multiBuildingPos;
    public final ILostCityMultiBuilding multiBuilding;
    public ILostCityBuilding buildingType;
    // 未接管的模板不分配记录。显式零度仍需保留设计好的入口。
    private SinglePlacement singlePlacement;
    // 编辑器手工切换模板时可以独立解除自然生成的方向。
    @Nullable private MultiBuilding.Layout multiLayout;

    public final BuildingPart fountainType;
    public final BuildingPart parkType;
    public final BuildingPart bridgeType;
    public final BuildingPart largeBridgeType;
    public final BuildingPart stairType;
    public final BuildingPart frontType;
    private final float stairPriority;      // A random number that indicates if this chunk should get a stair if there are competing stairs around it. The highest wins
    public final BuildingPart railDungeon;    // Dungeon next to rails. Will only generate if there are actually rails next to it
    public StreetType streetType;

    private int floors;
    public int cellars;
    public BuildingPart[] floorTypes;
    public BuildingPart[] floorTypes2;

    public final boolean[] connectionAtX;
    public final boolean[] connectionAtZ;
    public final boolean noLoot;
    public final float ruinHeight;      // The height (as a percentage between 0 and 1) at which we focus the ruin layer. Set to -1 if this building is not ruined

    public final int highwayXLevel;     // 0 or 1 if there is a highway at this chunk
    public final int highwayZLevel;     // 0 or 1 if there is a highway at this chunk
    public final int cityLevel;         // The first floor of buildings starts at groundLevel + cityLevel * 6
    private final EffectiveCitySettings effectiveCitySettings;

    public final boolean xBridge;       // A boolean indicating that this chunk is a candidate for holding a bridge (no guarantee)
    public final boolean zBridge;       // A boolean indicating that this chunk is a candidate for holding a bridge (no guarantee)

    public final boolean xRailCorridor; // A boolean indicating that this chunk is a candidate for holding a corridor (no guarantee)
    public final boolean zRailCorridor; // A boolean indicating that this chunk is a candidate for holding a corridor (no guarantee)

    public final Block doorBlock;

    // Transient info that is calculated on demand
    // Weak links let the planner's evicted neighbors be collected even while this chunk is cached.
    private volatile WeakReference<BuildingInfo> xmin;
    private volatile WeakReference<BuildingInfo> xmax;
    private volatile WeakReference<BuildingInfo> zmin;
    private volatile WeakReference<BuildingInfo> zmax;
    private volatile DamageArea damageArea;
    private Palette palette = null;
    private volatile CompiledPalette compiledPalette;
    private volatile Boolean isOcean;

    private boolean xBridgeTypeCalculated = false;
    private boolean zBridgeTypeCalculated = false;
    private BuildingPart xBridgeType = null;
    private BuildingPart zBridgeType = null;

    private boolean stairsCalculated = false;
    private Direction stairDirection;
    private boolean actualStairsCalculated = false;
    private Direction actualStairDirection;

    private volatile Boolean horizontalMonorail;
    private volatile Boolean verticalMonorail;

    private volatile MinMax desiredTerrainCorrectionHeights;
    private volatile MinMax desiredMaxHeight1;

    // A list of todo's
    private final List<BlockPos> torchTodo = new ArrayList<>();
    private final Map<BlockPos, Runnable> postTodo = new HashMap<>();

    public static class ConditionTodo {
        private final String condition;
        private final String part;
        private final String building;

        public ConditionTodo(String condition, String part, BuildingInfo info) {
            this.part = part == null ? "<none>" : part;
            this.condition = condition;
            if (info.hasBuilding) {
                this.building = info.getBuildingType();
            } else {
                this.building = "<none>";
            }
        }

        public String getCondition() {
            return condition;
        }

        public String getPart() {
            return part;
        }

        public String getBuilding() {
            return building;
        }
    }

    private static final Map<ResourceKey<Level>, Object> MEMOIZATION_LOCKS = new ConcurrentHashMap<>();

    private final Object memoizationLock;
    private final Object instanceLock = new Object();
    private final StructureAvoidance.Result structureAvoidance;

    public void addTorchTodo(BlockPos index) {
        torchTodo.add(index);
    }

    public List<BlockPos> getTorchTodo() {
        return torchTodo;
    }

    public void clearTorchTodo() {
        torchTodo.clear();
    }

    public void addPostTodo(BlockPos index, Runnable inf) {
        postTodo.put(index, inf);
    }

    public Map<BlockPos, Runnable> getPostTodo() {
        return postTodo;
    }

    public void clearPostTodo() {
        postTodo.clear();
    }

    public BlockPos getCenter(int y) {
        return new BlockPos((coord.chunkX() << 4) + 8, y, (coord.chunkZ() << 4) + 8);
    }

    public BlockPos getRelativePos(int rx, int y, int rz) {
        return new BlockPos((coord.chunkX() << 4) + rx, y, (coord.chunkZ() << 4) + rz);
    }

    public CompiledPalette getCompiledPalette() {
        CompiledPalette result = compiledPalette;
        if (result == null) {
            synchronized (instanceLock) {
                result = compiledPalette;
                if (result == null) {
                    result = new CompiledPalette(palette);
                    if (hasBuilding) {
                        Palette buildingPalette = buildingType.getLocalPalette(provider.getWorld());
                        if (buildingPalette != null) {
                            result = new CompiledPalette(result, buildingPalette);
                        }
                    }
                    compiledPalette = result;
                }
            }
        }
        return result;
    }

    public DamageArea getDamageArea() {
        DamageArea result = damageArea;
        if (result == null) {
            synchronized (instanceLock) {
                result = damageArea;
                if (result == null) {
                    result = new DamageArea(coord.chunkX(), coord.chunkZ(), provider, this);
                    damageArea = result;
                }
            }
        }
        return result;
    }

    public Style getOutsideStyle() {
        return AssetRegistries.STYLES.get(provider.getWorld(), provider.getWorldStyle().getOutsideStyle());
    }

    private void createPalette(Random rand) {
        Style style;
        if (!isCity) {
            style = getOutsideStyle();
        } else {
            String name = getCityStyle().getStyle();
            style = AssetRegistries.STYLES.getOrThrow(provider.getWorld(), name);
        }
        palette = provider.getProfile().EDITMODE ? style.getRandomEditPalette(provider, rand) : style.getRandomPalette(provider, rand);
    }

    public List<Palette> getSelectedStylePalettes() {
        return palette instanceof Style.SelectedPalette selected ? selected.sources() : List.of();
    }

    /** 编辑与生成使用相同的母版原点，避免旋转后从错误的子块读取调色板。 */
    @Nullable
    public ILostCityBuilding getPaletteBuilding() {
        BuildingInfo root = multiRoot();
        return root.hasBuilding ? root.buildingType : null;
    }

    @Nullable
    private static BuildingInfo getCachedNeighbor(@Nullable WeakReference<BuildingInfo> reference) {
        return reference == null ? null : reference.get();
    }

    public BuildingInfo getXmin() {
        BuildingInfo info = getCachedNeighbor(xmin);
        if (info == null) {
            info = getBuildingInfo(coord.west(), provider);
            xmin = new WeakReference<>(info);
        }
        return info;
    }

    public BuildingInfo getXmax() {
        BuildingInfo info = getCachedNeighbor(xmax);
        if (info == null) {
            info = getBuildingInfo(coord.east(), provider);
            xmax = new WeakReference<>(info);
        }
        return info;
    }

    public BuildingInfo getZmin() {
        BuildingInfo info = getCachedNeighbor(zmin);
        if (info == null) {
            info = getBuildingInfo(coord.north(), provider);
            zmin = new WeakReference<>(info);
        }
        return info;
    }

    public BuildingInfo getZmax() {
        BuildingInfo info = getCachedNeighbor(zmax);
        if (info == null) {
            info = getBuildingInfo(coord.south(), provider);
            zmax = new WeakReference<>(info);
        }
        return info;
    }

    public int getMaxHeight() {
        if (hasBuilding) {
            return getCityGroundLevel() + floors * FLOORHEIGHT;
        } else {
            int m = getMaxHighwayLevel();
            if (m >= 0) {
                return groundLevel + m * FLOORHEIGHT;
            } else {
                return getCityGroundLevel();
            }
        }
    }

    public int getCityGroundLevel() {
        return groundLevel + cityLevel * FLOORHEIGHT;
    }

    /**
     * Get the city ground level but lower the level outside cities
     */
    public int getCityGroundLevelOutsideLower() {
        if (isCity) {
            return groundLevel + cityLevel * FLOORHEIGHT;
        } else {
            return groundLevel + cityLevel * FLOORHEIGHT - 1;
        }
    }

    public boolean isValidFloor(int l) {
        return (l + cellars) >= 0 && (l + cellars) < floorTypes.length;
    }

    public boolean hasDirectStructureAvoidance() {
        return structureAvoidance == StructureAvoidance.Result.DIRECT;
    }

    public BuildingPart getFloor(int l) {
        return floorTypes[l + cellars];
    }

    public BuildingPart getFloorPart2(int l) {
        return floorTypes2[l + cellars];
    }

    public ILostCityBuilding getBuilding() {
        return buildingType;
    }

    @Override
    public CityStyle getCityStyle() {
        return (CityStyle) getChunkCharacteristics(coord, provider).cityStyle;
    }

    public EffectiveCitySettings getEffectiveCitySettings() {
        return effectiveCitySettings;
    }

    // Version for usage inside the gui
    public static boolean hasBuildingGui(int chunkX, int chunkZ, IDimensionInfo provider, LostChunkCharacteristics characteristics) {
//        Random rand = getBuildingRandom(chunkX, chunkZ, provider.getSeed());
//        rand.nextFloat();       // Compatibility?

        return characteristics.couldHaveBuilding;
    }

    public static LostChunkCharacteristics getChunkCharacteristicsGui(ChunkCoord key, IDimensionInfo provider) {
//        LostChunkCharacteristics cached = CITY_INFO_MAP.get(key);
//        if (cached != null) {
//            return cached;
//        }
        int chunkX = key.chunkX();
        int chunkZ = key.chunkZ();
        LostCityProfile profile = getProfile(key, provider);
        LostChunkCharacteristics characteristics = new LostChunkCharacteristics();

        characteristics.isCity = isCityRaw(key, provider, profile);
        characteristics.cityLevel = getCityLevelGui(key, provider);
        Random rand = getBuildingRandom(chunkX, chunkZ, provider.getSeed());
        characteristics.couldHaveBuilding = characteristics.isCity && rand.nextFloat() < profile.BUILDING_CHANCE;
//        CITY_INFO_MAP.put(key, characteristics);
        return characteristics;
    }

    public static LostChunkCharacteristics getChunkCharacteristics(ChunkCoord coord, IDimensionInfo provider) {
        return ChunkPlanner.characteristics(coord, provider);
    }

    /** 保留选址时的道路等级供调试，空规则表示全部候选失效。 */
    public record SinglePlacement(@Nullable BuildingPlacement rule, PlannedRoadType strongest, Transform rotation) {
        /** 空地只借用模板元数据，不产生入口或独栋退让。 */
        public boolean rejected() {
            return rule == null;
        }
    }

    /** 随区块特征一起缓存单栋决策，避免修改对外 API 或建立另一份全局缓存。 */
    private static final class PlannedCharacteristics extends LostChunkCharacteristics {
        private SinglePlacement placement;
    }

    /** 先锁定多区块占地和道路，再选择单栋建筑及其朝向。 */
    public static Staged<LostChunkCharacteristics> computeChunkCharacteristics(ChunkCoord coord, IDimensionInfo provider) {
        int chunkX = coord.chunkX();
        int chunkZ = coord.chunkZ();
        LostCityProfile profile = getProfile(coord, provider);
        PlannedCharacteristics characteristics = new PlannedCharacteristics();

        WorldGenLevel world = provider.getWorld();
        characteristics.isCity = isCityRaw(coord, provider, profile);

        if (!characteristics.isCity) {
            characteristics.multiPos = MultiPos.SINGLE;
            characteristics.multiBuilding = null;
        } else {
            initMultiBuildingSection(characteristics, coord, provider, profile);
        }

        StructureAvoidance.Result structureAvoidance = StructureAvoidance.check(coord, characteristics.multiPos, world);
        boolean avoidCity = structureAvoidance.avoidsCity()
                || (characteristics.multiPos.isMulti() && world instanceof WorldGenRegion && !structureAvoidance.isKnown());
        if (avoidCity) {
            characteristics.isCity = false;
        }

        if (characteristics.multiPos.isSingle()) {
            characteristics.cityLevel = getCityLevel(coord, provider);
        } else {
            MultiPos mp = characteristics.multiPos;
            characteristics.cityLevel = multiCityLevel(coord.offset(-mp.x(), -mp.z()), mp.w(), mp.h(), provider, profile);
        }
        Random rand = getBuildingRandom(chunkX, chunkZ, provider.getSeed());
        // 特殊园区先于道路与建筑抽签确定，只有贯通主路需要查询完整的路口布局。
        boolean specialArea = characteristics.isCity && DistrictPlanner.areaAt(provider, coord) != null;
        if (provider.getStreetGenerationMode().isPlanned()
                && (!specialArea || DistrictPlanner.throughRoad(provider, coord))) {
            PlannedStreetInfo rawStreet = provider.getStreetPlanner().getStreetInfo(chunkX, chunkZ);
            characteristics.rawPlannedRoadType = rawStreet.roadType();
            characteristics.plannedRoadType = getEffectivePlannedRoadType(coord, provider, profile, characteristics, rawStreet);
        }
        characteristics.couldHaveBuilding = characteristics.isCity && checkBuildingPossibility(coord, provider, profile,
                characteristics.multiPos, characteristics.cityLevel, characteristics.plannedRoadType, rand);
        if ((profile.isSpace() || profile.isSpheres()) && characteristics.multiPos.isSingle()) {
            // Minimize cities at the edge of the city in an orb
            float dist = CitySphere.getRelativeDistanceToCityCenter(coord, provider);
            if (dist > .7f) {
                characteristics.couldHaveBuilding = false;
            }
        }

        CityStyle cityStyle;
        // If this is a street we find other chunks connected to this and pick the cityStyle
        // that represents the majority. This is to prevent streets from switching style randomly if two
        // different styled cities mix
        if (characteristics.isCity && !characteristics.couldHaveBuilding && !specialArea) {
            Counter<String> counter = new Counter<>();
            for (int cx = -1; cx <= 1; cx++) {
                for (int cz = -1; cz <= 1; cz++) {
                    ChunkCoord key = coord.offset(cx, cz);
                    cityStyle = City.getCityStyle(key, provider, profile);
                    counter.add(cityStyle.getName());
                    if (cx == 0 && cz == 0) {
                        counter.add(cityStyle.getName());   // Add this chunk again for a bias
                    }
                }
            }
            cityStyle = AssetRegistries.CITYSTYLES.get(world, counter.getMostOccuring());
        } else {
            cityStyle = City.getCityStyle(coord, provider, profile);
        }
        characteristics.cityStyle = cityStyle;

        if (characteristics.multiPos.isMulti()) {
            // 多区块规划已包含整栋视图，含世界西北角在内的每块都按同一映射取子楼。
            String b = characteristics.multiBuilding.getBuilding(characteristics.multiPos.x(), characteristics.multiPos.z());
            characteristics.buildingType = AssetRegistries.BUILDINGS.getOrThrow(world, b);
        } else {
            PredefinedBuilding predefinedBuilding = City.getPredefinedBuildingAtTopLeft(world, coord);
            if (predefinedBuilding == null && characteristics.couldHaveBuilding
                    && provider.getStreetGenerationMode().isPlanned() && cityStyle.getSingleBuildingPool() != null) {
                // 只对参与自然生成的单栋做查询，预设建筑和多区块拼接保持模板坐标。
                selectSingleBuilding(characteristics, cityStyle.getSingleBuildingPool(), coord, provider, rand);
            } else {
                String name = cityStyle.getRandomBuilding(rand, coord);
                if (predefinedBuilding != null) {
                    name = predefinedBuilding.building();
                }
                if (name == null) {
                    throw new RuntimeException("Invalid building for multibuilding!");
                }
                characteristics.buildingType = AssetRegistries.BUILDINGS.getOrThrow(world, name);
            }
        }

        ILostCityBuilding selected = characteristics.buildingType;
        LostCityEvent.CharacteristicsEvent event = new LostCityEvent.CharacteristicsEvent(world, LostCities.lostCitiesImp,
                chunkX, chunkZ, characteristics);
        MinecraftForge.EVENT_BUS.post(event);
        // 事件替换的模板不继承原候选朝向和拒绝标记。
        if (selected != characteristics.buildingType || (characteristics.placement != null
                && characteristics.placement.rejected() && characteristics.couldHaveBuilding)) {
            characteristics.placement = null;
        }
        // Structure avoidance used to run after the complete BuildingInfo (and therefore after
        // this event) had been created. Keep it authoritative while moving the decision earlier.
        if (avoidCity) {
            characteristics.isCity = false;
            characteristics.couldHaveBuilding = false;
        }

        // Building information is sometimes requested speculatively for chunks outside the part
        // of the active WorldGenRegion that has structure references. Do not let such a provisional
        // city decision become the permanent cached result for that chunk.
        return new Staged<>(characteristics, structureAvoidance.isKnown());
    }

    /** 共享四邻域结果完成筛选和定向。没有有效权重时让地块走既有空地逻辑。 */
    private static void selectSingleBuilding(PlannedCharacteristics plan, SingleBuildingPool pool,
                                             ChunkCoord coord, IDimensionInfo provider, Random random) {
        StreetFrontage frontage = StreetFrontage.inspect(coord, provider, plan.cityLevel);
        var choice = pool.choose(random, coord, frontage);
        if (choice == null) {
            // 即便是空地，LC 仍读取楼层和调色板。只保留元数据，不生成建筑或影响邻楼。
            plan.couldHaveBuilding = false;
            plan.placement = new SinglePlacement(null, frontage.strongest(), Transform.ROTATE_NONE);
            plan.buildingType = AssetRegistries.BUILDINGS.getOrThrow(provider.getWorld(), pool.placeholder());
            return;
        }
        plan.buildingType = AssetRegistries.BUILDINGS.getOrThrow(provider.getWorld(), choice.selector().value());
        if (choice.rule().street() != BuildingPlacement.Street.NONE) {
            plan.placement = new SinglePlacement(choice.rule(), frontage.strongest(),
                    frontage.rotation(choice.rule(), provider.getSeed(), coord.chunkX(), coord.chunkZ()));
        }
    }

    /** 被临街筛选拒绝的占位模板不享有独栋退让，其余保留原有判定。 */
    private static float prefersLonely(ChunkCoord coord, IDimensionInfo provider) {
        LostChunkCharacteristics neighbor = getChunkCharacteristics(coord, provider);
        if (neighbor instanceof PlannedCharacteristics plan && plan.placement != null && plan.placement.rejected()) return 0;
        return neighbor.buildingType.getPrefersLonely();
    }

    /**
     * Don't use the cache as we're busy building the cache.
     */
    public static boolean isCityRaw(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile) {
        if (isVoidChunk(coord, provider)) {
            // If we have a void chunk then no city here
            return false;
        } else if (provider.getProfile().isSpace() || provider.getProfile().isSpheres()) {
            if (CitySphere.onCitySphereBorder(coord, provider)) {
                return false;
            } else if (CitySphere.hasMonorailStation(coord, provider)) {
                return false;
            }
        }

        float cityFactor = City.getCityFactor(coord, provider, profile);
        return cityFactor > profile.CITY_THRESHOLD;
    }

    public static boolean isCity(ChunkCoord coord, IDimensionInfo provider) {
        return getChunkCharacteristics(coord, provider).isCity;
    }

    /** 综合预设占地、组合楼位置与交通限制，判断本区块能否放置建筑。 */
    private static boolean checkBuildingPossibility(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile,
                                                     MultiPos section, int cityLevel, PlannedRoadType plannedRoadType, Random rand) {
        boolean b;
        float bc = rand.nextFloat();

        PredefinedBuilding predefinedBuilding = City.getPredefinedBuildingAtTopLeft(provider.getWorld(), coord);
        if (predefinedBuilding != null) {
            return true;    // We don't need other tests
        }
        PredefinedStreet predefinedStreet = City.getPredefinedStreet(provider, coord);
        if (predefinedStreet != null) {
            return false;   // No building here
        }

        CityStyle style = City.getCityStyle(coord, provider, profile);
        float buildingChance = EffectiveCitySettings.resolve(profile, style).buildingChance();

        if (section.isMulti()) {
            // Part of multi-building. We have checked everything above
            b = true;
        } else if (plannedRoadType != PlannedRoadType.NONE) {
            b = false;
        } else if (bc >= buildingChance) {
            // Random says we should have no building here
            b = false;
        } else if (hasHighway(coord, provider, profile)) {
            // We are above a highway. Check if we have room for a building
            int maxh = Math.max(Highway.getXHighwayLevel(coord, provider, profile), Highway.getZHighwayLevel(coord, provider, profile));
            b = cityLevel > maxh + 1;       // Allow a building if it is higher than the maximum highway + one
            // Later we will take care to make sure we don't have too many cellars
            // Note that for easy of coding we still disallow multi-buildings above highways
        } else if (hasRailway(coord, provider, profile)) {
            // We are above a railway. Check if we have room for a building
            Railway.RailChunkInfo info = Railway.getRailChunkType(coord, provider, profile);
            if (info.getType() == RailChunkType.STATION_UNDERGROUND) {
                b = false;  // No building directly above the underground station
            } else {
                int maxh = info.getLevel();
                int partlevel = provider.getWorldStyle().getWorldSettings().railPartHeight6();
                b = cityLevel >= maxh + partlevel;
                // Later we will take care to make sure we don't have too many cellars
                // Note that for easy of coding we still disallow multi-buildings above railways
            }
        } else {
            // General case
            b = true;
        }
        return b;
    }

    /** 导图复用道路的城市边界裁切，不创建建筑，也不查询真实结构。仅在已判定为城市时调用。 */
    public static PlannedRoadType previewRoad(ChunkCoord coord, IDimensionInfo provider) {
        if (!provider.getStreetGenerationMode().isPlanned()) return PlannedRoadType.NONE;
        if (DistrictPlanner.areaAt(provider, coord) != null && !DistrictPlanner.throughRoad(provider, coord)) {
            return PlannedRoadType.NONE;
        }
        PlannedStreetInfo raw = provider.getStreetPlanner().getStreetInfo(coord.chunkX(), coord.chunkZ());
        return resolveRoad(coord, provider, getProfile(coord, provider), raw, false);
    }

    /** 正式生成时先保留结构避让和多区块建筑的最终决定权。 */
    private static PlannedRoadType getEffectivePlannedRoadType(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile,
                                                                LostChunkCharacteristics characteristics, PlannedStreetInfo rawStreet) {
        if (!characteristics.isCity) {
            return EffectiveStreetResolver.resolve(rawStreet.roadType(), characteristics.isCity, false, false);
        }
        return resolveRoad(coord, provider, profile, rawStreet, characteristics.multiPos.isMulti());
    }

    /** 普通城区的内街裁剪复用低层建城判定。园区与混合 profile 的球形世界保留原规则。 */
    static PlannedRoadType connectedInterior(ChunkCoord coord, IDimensionInfo provider) {
        LostCityProfile profile = provider.getProfile();
        if (profile.isSpace() || profile.isSpheres()) return null;
        return provider.getStreetPlanner().connectedInterior(coord.chunkX(), coord.chunkZ(), new RoadLand(provider));
    }

    /** 调试命令读取与预览及实际选址相同的支路快照，避免重新模拟候选。 */
    public static String branchDebug(ChunkCoord coord, IDimensionInfo provider) {
        return provider.getStreetPlanner().branchDebug(coord.chunkX(), coord.chunkZ(), new RoadLand(provider));
    }

    /** 桥梁生成和多区块建筑选址共用内街快照。球形世界与陆地修整保持相同的排除条件。 */
    public static StreetAccess.Span secondarySpan(ChunkCoord coord, IDimensionInfo provider) {
        LostCityProfile profile = provider.getProfile();
        if (profile.isSpace() || profile.isSpheres()) return null;
        return provider.getStreetPlanner().secondarySpan(coord.chunkX(), coord.chunkZ(), new RoadLand(provider));
    }

    /** 仅在缓存未命中时采样，不回查最终建筑、结构或修整后的内街。 */
    private record RoadLand(IDimensionInfo provider) implements StreetAccess.Land {
        /** 仅允许内街修整使用普通城区内的可用地块。 */
        @Override
        public boolean available(int x, int z) {
            ChunkCoord pos = new ChunkCoord(provider.dimension(), x, z);
            return isCityRaw(pos, provider, provider.getProfile()) && DistrictPlanner.areaAt(provider, pos) == null
                    && !City.isChunkOccupied(provider, pos);
        }

        /** 仅对入围支路检查同层高速和地面铁路，不能从这里回查最终道路或建筑。 */
        @Override
        public int branchLevel(int x, int z) {
            ChunkCoord pos = new ChunkCoord(provider.dimension(), x, z);
            int level = getCityLevel(pos, provider);
            return StreetFrontage.openSurface(pos, provider, provider.getProfile(), level) ? level : -1;
        }

        /** 整跨排除地面高速，避免 LC 按单区块跳过桥梁后留下缺口。 */
        @Override
        public boolean bridgeSite(int x, int z, boolean water) {
            ChunkCoord pos = new ChunkCoord(provider.dimension(), x, z);
            LostCityProfile profile = provider.getProfile();
            if (water) {
                if (isCityRaw(pos, provider, profile) || City.isChunkOccupied(provider, pos)
                        || DistrictPlanner.areaAt(provider, pos) != null) return false;
                int sea = profile.SEALEVEL == -1 ? Tools.getSeaLevel(provider.getWorld()) : profile.SEALEVEL;
                // LC 的水域标签也包含干燥沙滩，次干道只跨水底采样低于水位的连续缺口。
                if (provider.getHeightmap(pos).getHeight() >= sea) return false;
            } else if (getCityLevel(pos, provider) != 0) {
                return false;
            }
            HighwayInfo highway = Highway.getHighwayInfo(pos, provider, profile);
            return highway.xLevel() != 0 && highway.zLevel() != 0;
        }
    }

    /** 街道预览和实际生成共享预设地块与邻接检查，避免对周围建筑递归求值。 */
    private static PlannedRoadType resolveRoad(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile,
                                               PlannedStreetInfo rawStreet, boolean multi) {
        // 短接可经过原本空白的地块，必须先查修整结果再排除空地。多区块建筑仍有最终决定权。
        if (provider.getStreetGenerationMode().repairsInterior()
                && rawStreet.roadType() != PlannedRoadType.PRIMARY) {
            if (multi) return PlannedRoadType.NONE;
            PlannedRoadType connected = connectedInterior(coord, provider);
            if (connected != null) return connected;
        }
        if (!rawStreet.isRoad()) return PlannedRoadType.NONE;
        boolean overridden = City.getPredefinedBuilding(provider, coord) != null || City.getPredefinedStreet(provider, coord) != null
                || multi;
        // Avoid one-chunk fragments at tiny city-mask protrusions. This only asks
        // lower-level raw city membership and never final BuildingInfo state.
        boolean connectedCityNeighbor = false;
        for (RoadDirection direction : RoadDirection.values()) {
            if (rawStreet.connects(direction)) {
                ChunkCoord adjacent = coord.offset(direction.stepX(), direction.stepZ());
                LostCityProfile adjacentProfile = getProfile(adjacent, provider);
                if (adjacentProfile == profile && isCityRaw(adjacent, provider, adjacentProfile)) {
                    connectedCityNeighbor = true;
                    break;
                }
            }
        }
        return EffectiveStreetResolver.resolve(rawStreet.roadType(), true, connectedCityNeighbor, overridden);
    }

    /** 预设建筑直接读取母版，自然生成沿用选址时的实际占地和朝向。 */
    private static void initMultiBuildingSection(LostChunkCharacteristics characteristics, ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile) {
        // If a chunk is occupied according to City then there is a predefined building or street here.
        // Try to look for it
        if (City.isChunkOccupied(provider, coord)) {
            City.PreDefBuildingOffset predefinedBuilding = City.getPredefinedBuilding(provider, coord);
            if (predefinedBuilding != null) {
                if (predefinedBuilding.building().multi()) {
                    MultiBuilding building = AssetRegistries.MULTI_BUILDINGS.getOrThrow(provider.getWorld(), predefinedBuilding.building().building());
                    characteristics.multiPos = new MultiPos(predefinedBuilding.offsetX(), predefinedBuilding.offsetZ(), building.getDimX(), building.getDimZ());
                    characteristics.multiBuilding = building;
                    return;
                }
            }
            characteristics.multiPos = MultiPos.SINGLE;
            characteristics.multiBuilding = null;
            return;
        }

        MultiChunk multiChunk = MultiChunk.getOrCreate(provider, coord);
        MultiChunk.MB multiBuilding = multiChunk.getMultiBuilding(coord);
        if (multiBuilding == null) {
            characteristics.multiPos = MultiPos.SINGLE;
            characteristics.multiBuilding = null;
            return;
        }

        ILostCityMultiBuilding building = multiBuilding.building();
        characteristics.multiPos = new MultiPos(multiBuilding.offsetX(), multiBuilding.offsetZ(), building.getDimX(), building.getDimZ());
        characteristics.multiBuilding = building;
    }

    /** 所有子块只依赖母版 (0,0)，主块本身不查询邻居。地形高度仍按世界占地计算。 */
    private BuildingInfo multiRoot() {
        if (multiBuildingPos.isSingle()) return this;
        int dx = (multiLayout == null ? 0 : multiLayout.originX()) - multiBuildingPos.x();
        int dz = (multiLayout == null ? 0 : multiLayout.originZ()) - multiBuildingPos.z();
        return dx == 0 && dz == 0 ? this : getBuildingInfo(coord.offset(dx, dz), provider);
    }

    /** 临街预览和实际生成使用同一地坪，按物理占地的西北角或矩形平均值计算。 */
    static int multiCityLevel(ChunkCoord origin, int width, int depth, IDimensionInfo provider, LostCityProfile profile) {
        if (profile.MULTI_USE_CORNER) return getCityLevel(origin, provider);
        int level = 0;
        for (int x = 0; x < width; x++) {
            for (int z = 0; z < depth; z++) {
                level += getCityLevel(origin.offset(x, z), provider);
            }
        }
        return level / (width * depth);
    }

    public static boolean hasHighway(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile) {
        return Highway.getXHighwayLevel(coord, provider, profile) >= 0 || Highway.getZHighwayLevel(coord, provider, profile) >= 0;
    }

    public static boolean hasRailway(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile) {
        return Railway.getRailChunkType(coord, provider, profile).getType() != RailChunkType.NONE;
    }

    public static boolean hasRailwayAtSurface(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile) {
        RailChunkType type = Railway.getRailChunkType(coord, provider, profile).getType();
        return type.isSurface() || type.isStation();
    }

    public Railway.RailChunkInfo getRailInfo() {
        return Railway.getRailChunkType(coord, provider, profile);
    }

    // Return true if a highway at this level would be a tunnel
    public boolean isTunnel(int level) {
        if (isCity) {
            // We need a tunnel if the city goes above this level
            return cityLevel > level;
        }

        // Get the (possbily cached) heightmap for this chunk
        ChunkHeightmap heightmap = provider.getHeightmap(coord);
        // The height at which the highway would be + a threshold of 3
        int highwayHeight = groundLevel + level * FLOORHEIGHT + 3;
        // If there are many places in the chunk above this height we will need a tunnel
        return heightmap.getHeight() > highwayHeight;
    }

    public static void cleanCache() {
        ChunkPlanner.clear();
        StructureAvoidance.cleanCache();
    }

    public static BuildingInfo getBuildingInfo(ChunkCoord key, IDimensionInfo provider) {
        return ChunkPlanner.buildingInfo(key, provider);
    }

    public static Staged<BuildingInfo> computeBuildingInfo(ChunkCoord key, IDimensionInfo provider) {
        BuildingInfo info = new BuildingInfo(key, provider);
        return new Staged<>(info, info.structureAvoidance.isKnown());
    }

    private static Object getDimensionLock(ResourceKey<Level> dimension) {
        return MEMOIZATION_LOCKS.computeIfAbsent(dimension, key -> new Object());
    }

    /**
     * Find the correct profile for this chunk. This takes space sphere worlds into account
     */
    public static LostCityProfile getProfile(ChunkCoord coord, IDimensionInfo provider) {
        if ((provider.getProfile().isSpace() || provider.getProfile().isSpheres())) {
            if (CitySphere.intersectsWithCitySphere(coord, provider)) {
                return provider.getProfile();
            } else {
                return provider.getOutsideProfile();
            }
        } else {
            return provider.getProfile();
        }
    }

    /** 返回已缓存的选址结果，调试命令无需重新查询邻居。 */
    @Nullable
    public SinglePlacement getSinglePlacement() {
        return singlePlacement;
    }

    /** 返回自然生成的整栋朝向，含固定方向的临街楼和抽到零度的组合楼。 */
    @Nullable
    public MultiBuilding.Layout getMultiLayout() {
        return multiLayout;
    }

    /** 返回自然生成选定的整栋旋转。未托管的模板按原方向铺设。 */
    public Transform getBuildingRotation() {
        if (multiLayout != null) return multiLayout.rotation();
        return singlePlacement == null ? Transform.ROTATE_NONE : singlePlacement.rotation();
    }

    /** 仅供编辑器指定模板，清除原有的自动旋转。 */
    public void setBuildingType(Building building, int cellars, int floors, int groundLevel) {
        singlePlacement = null;
        multiLayout = null;
        buildingType = building;
        hasBuilding = true;
        this.floors = floors;
        this.cellars = cellars;
        this.groundLevel = groundLevel;

        floorTypes = new BuildingPart[floors + cellars + 1];
        floorTypes2 = new BuildingPart[floors + cellars + 1];

        Random rand = getBuildingRandom(coord.chunkX(), coord.chunkZ(), provider.getSeed());

        String belowPart = "<none>";
        for (int i = 0; i <= floors + cellars; i++) {
            ConditionContext conditionContext = new ConditionContext(cityLevel + i - cellars, i - cellars, cellars, floors, "<none>", belowPart, building.getName(), coord) {
                @Override
                public boolean isBuilding() {
                    return true;
                }

                @Override
                public boolean isSphere() {
                    return CitySphere.isInSphere(coord, getCenter(0), provider);
                }

                @Override
                public ResourceLocation getBiome() {
                    Holder<Biome> biome = provider.getWorld().getBiome(getCenter(0));
                    return biome.unwrap().map(ResourceKey::location, b -> provider.getWorld().registryAccess().registry(Registries.BIOME).orElseThrow().getKey(b));
                }
            };
            String randomPart = building.getRandomPart(rand, conditionContext);
            floorTypes[i] = AssetRegistries.PARTS.getOrThrow(provider.getWorld(), randomPart);
            belowPart = randomPart;

            ConditionContext conditionContext2 = new ConditionContext(cityLevel + i - cellars, i - cellars, cellars, floors, randomPart, belowPart, building.getName(), coord) {
                @Override
                public boolean isBuilding() {
                    return true;
                }

                @Override
                public boolean isSphere() {
                    return CitySphere.isInSphere(coord, getCenter(0), provider);
                }

                @Override
                public ResourceLocation getBiome() {
                    Holder<Biome> biome = provider.getWorld().getBiome(getCenter(0));
                    return biome.unwrap().map(ResourceKey::location, b -> provider.getWorld().registryAccess().registry(Registries.BIOME).orElseThrow().getKey(b));
                }
            };
            randomPart = building.getRandomPart2(rand, conditionContext2);
            floorTypes2[i] = AssetRegistries.PARTS.get(provider.getWorld(), randomPart);    // null is legal
        }
    }

    /** 先解析整栋共享的高度和调色板，再按当前子楼条件选取每层部件。 */
    private BuildingInfo(ChunkCoord key, IDimensionInfo provider) {
        this.provider = provider;
        this.coord = key;
        this.memoizationLock = getDimensionLock(key.dimension());

        outsideChunk = (provider.getProfile().isSpace() || provider.getProfile().isSpheres()) && !CitySphere.intersectsWithCitySphere(key, provider);
        profile = getProfile(key, provider);

        LostChunkCharacteristics characteristics = getChunkCharacteristics(key, provider);

        structureAvoidance = StructureAvoidance.check(coord, characteristics.multiPos, provider.getWorld());

        cityLevel = characteristics.cityLevel;
        buildingType = characteristics.buildingType;
        multiBuilding = characteristics.multiBuilding;
        multiBuildingPos = characteristics.multiPos;
        multiLayout = multiBuilding instanceof MultiBuilding.Layout layout ? layout : null;
        rawPlannedRoadType = characteristics.rawPlannedRoadType;
        predefinedStreet = City.getPredefinedStreet(provider, key) != null;

        Random rand = getBuildingRandom(coord.chunkX(), coord.chunkZ(), provider.getSeed());

        boolean b = characteristics.couldHaveBuilding;
        if (b && multiBuildingPos.isSingle()) {
            if (rand.nextFloat() < prefersLonely(coord.west(), provider)) {
                b = false;
            } else if (rand.nextFloat() < prefersLonely(coord.east(), provider)) {
                b = false;
            } else if (rand.nextFloat() < prefersLonely(coord.north(), provider)) {
                b = false;
            } else if (rand.nextFloat() < prefersLonely(coord.south(), provider)) {
                b = false;
            }
        }

        boolean c = characteristics.isCity;
        if (!structureAvoidance.avoidsCity()
                && (characteristics.multiPos.isSingle() || structureAvoidance.isKnown()
                    || !(provider.getWorld() instanceof WorldGenRegion))
                && (provider.getProfile().isSpace() || provider.getProfile().isSpheres())
                && CitySphere.isCitySphereCenter(coord, provider)) {
            CitySphereSettings settings = provider.getWorldStyle().getCitysphereSettings();
            if (settings != null) {
                CitySphereSettings.CitySphereCenterType centertype = settings.getCenterType();
                switch (centertype) {
                    case DEFAULT -> {
                    }
                    case STREET -> {
                        c = true;
                        b = false;
                    }
                    case BUILDING -> {
                        c = true;
                        b = true;
                    }
                    case NORMAL -> {
                        c = false;
                    }
                }
            }
        }

        isCity = c;
        if (isCity && multiBuildingPos.isSingle() && characteristics instanceof PlannedCharacteristics plan
                && plan.placement != null && (b || plan.placement.rejected())) {
            singlePlacement = plan.placement;
            // 球形世界中心强制建楼时也不能把落选的元数据占位模板放回地面。
            if (singlePlacement.rejected()) b = false;
        }
        hasBuilding = b;
        // Special sphere-center settings are resolved after characteristics, so
        // they get the final say over an otherwise effective automatic road.
        plannedRoadType = isCity && !hasBuilding ? characteristics.plannedRoadType : PlannedRoadType.NONE;
        // 只在非道路、非建筑的园区内保留自然地表，高速与铁路仍由交通生成器处理。
        naturalLot = isCity && !hasBuilding && plannedRoadType == PlannedRoadType.NONE && !predefinedStreet
                && DistrictPlanner.areaAt(provider, coord) != null;
        hierarchicalOpen = !naturalLot && provider.getStreetGenerationMode().isPlanned()
                && isCity && !hasBuilding && plannedRoadType == PlannedRoadType.NONE && !predefinedStreet;

        int wl;
        if (outsideChunk) {
            groundLevel = provider.getOutsideProfile().GROUNDLEVEL;
            wl = provider.getOutsideProfile().SEALEVEL;
        } else {
            groundLevel = provider.getProfile().GROUNDLEVEL;
            wl = provider.getProfile().SEALEVEL;
        }
        waterLevel = wl == -1 ? Tools.getSeaLevel(provider.getWorld()) : wl;
        WorldSettings.RailwayAvoidance avoidance = provider.getWorldStyle().getWorldSettings().railwayAvoidance();

        CityStyle cs = (CityStyle) characteristics.cityStyle;
        effectiveCitySettings = EffectiveCitySettings.resolve(profile, cs);
        EffectiveCitySettings citySettings = effectiveCitySettings;

        BuildingInfo root = multiRoot();
        if (root != this) {
            // 统一实际地坪，即便旋转后占地边缘使用不同的地面基准。
            if (multiLayout != null) groundLevel = root.getCityGroundLevel() - cityLevel * FLOORHEIGHT;
            highwayXLevel = root.highwayXLevel;
            highwayZLevel = root.highwayZLevel;
            streetType = root.streetType;
            fountainType = root.fountainType;
            parkType = root.parkType;
            floors = root.floors;
            cellars = root.cellars;
            doorBlock = root.doorBlock;
            bridgeType = root.bridgeType;
            largeBridgeType = root.largeBridgeType;
            stairType = root.stairType;
            stairPriority = root.stairPriority;
            palette = root.palette;
            compiledPalette = root.getCompiledPalette();
            noLoot = root.noLoot;
            ruinHeight = root.ruinHeight;
        } else {
            PredefinedBuilding predefinedBuilding = City.getPredefinedBuildingAtTopLeft(provider.getWorld(), key);
            HighwayInfo highwayInfo = Highway.getHighwayInfo(key, provider, profile);
            highwayXLevel = highwayInfo.xLevel();
            highwayZLevel = highwayInfo.zLevel();

            if (naturalLot) {
                streetType = StreetType.NORMAL;
                parkType = null;
                fountainType = null;
            } else if (provider.getStreetGenerationMode() == StreetGenerationMode.LEGACY) {
                // Keep this block byte-for-byte equivalent in random consumption:
                // old worlds must retain their historical chunk decisions.
                if (rand.nextDouble() < citySettings.parkChance()) {
                    streetType = StreetType.PARK;
                } else {
                    streetType = StreetType.values()[rand.nextInt(0, BuildingInfo.StreetType.values().length - 2)];
                }
                if (rand.nextFloat() < citySettings.fountainChance()) {
                    fountainType = AssetRegistries.PARTS.getOrWarn(provider.getWorld(), cs.getRandomFountain(rand, this.coord));
                } else {
                    fountainType = null;
                }
                parkType = AssetRegistries.PARTS.getOrWarn(provider.getWorld(), cs.getRandomPark(rand, this.coord));
            } else if (hierarchicalOpen) {
                // Failed building rolls become bounded grass open lots, not an
                // implicit dense road network. The hierarchical-specific chance
                // only decides whether the lot receives a park asset.
                streetType = StreetType.PARK;
                fountainType = null;
                parkType = rand.nextDouble() < citySettings.openLotParkChance()
                        ? AssetRegistries.PARTS.getOrWarn(provider.getWorld(), cs.getRandomPark(rand, this.coord))
                        : null;
            } else {
                // Planned streets need an unobstructed road surface. Resolve a
                // potential fountain anyway to preserve deterministic random
                // consumption for the rest of the chunk.
                streetType = StreetType.NORMAL;
                parkType = null;
                BuildingPart selectedFountain = rand.nextFloat() < citySettings.fountainChance()
                        ? AssetRegistries.PARTS.getOrWarn(provider.getWorld(), cs.getRandomFountain(rand, this.coord))
                        : null;
                fountainType = isPlannedRoad() ? null : selectedFountain;
            }
            float cityFactor = City.getCityFactor(coord, provider, profile);

            int maxfloors = getMaxfloors(citySettings);
            int f = profile.BUILDING_MINFLOORS + rand.nextInt((int) (profile.BUILDING_MINFLOORS_CHANCE + (cityFactor + .1f) * (profile.BUILDING_MAXFLOORS_CHANCE - profile.BUILDING_MINFLOORS_CHANCE)));
            f++;
            if (f > maxfloors) {
                f = maxfloors;
            }
            int minfloors = getMinfloors(citySettings);
            if (f < minfloors) {
                f = minfloors;
            }

            if ((provider.getProfile().isSpace() || provider.getProfile().isSpheres()) && CitySphere.intersectsWithCitySphere(key, provider)) {
                float reldest = CitySphere.getRelativeDistanceToCityCenter(coord, provider);
                if (reldest > .6f) {
                    f = Math.max(minfloors, f - 2);
                } else if (reldest > .5f) {
                    f = Math.max(minfloors, f - 1);
                }
            }

            int max = provider.getWorld().getMaxBuildHeight() - 2 - FLOORHEIGHT;
            while (getCityGroundLevel() + f * FLOORHEIGHT >= max) {
                f--;
            }
            floors = f;

            int maxcellars = getMaxcellars(citySettings);
            int mincellars = Math.max(profile.BUILDING_MINCELLARS, buildingType.getMinCellars());
            int fb = mincellars + ((maxcellars <= 0) ? 0 : rand.nextInt(maxcellars + 1));
            boolean checkHighway = getMaxHighwayLevel() >= 0;
            boolean checkRailway = avoidance != WorldSettings.RailwayAvoidance.BLOCK_RAILWAY && getRailInfo().getType() != RailChunkType.NONE;
            if (checkHighway || checkRailway) {
                // If we are above a highway or railway we make sure we can't have too many cellars
                int maxUnder;
                if (checkRailway && checkHighway) {
                    maxUnder = Math.max(getMaxHighwayLevel(), getRailInfo().getLevel());
                } else if (checkRailway) {
                    maxUnder = getRailInfo().getLevel();
                } else {
                    maxUnder = getMaxHighwayLevel();
                }

                int partlevel = provider.getWorldStyle().getWorldSettings().railPartHeight6();
                fb = Math.min(cityLevel - maxUnder - partlevel, fb);
                if (fb < 0) {
                    fb = 0;
                }
            }
            if (fb > maxcellars) {
                fb = maxcellars;
            }
            // 在分享层数、分配楼层数组之前裁掉越过世界下界的地下室，避免生成先后改变结果。
            if (multiLayout != null) {
                int available = getCityGroundLevel() - provider.getWorld().getMinBuildHeight() - 3;
                fb = Math.min(fb, Math.max(0, available / FLOORHEIGHT));
            }
            cellars = fb;

            doorBlock = getRandomDoor(rand);
            bridgeType = AssetRegistries.PARTS.getOrThrow(provider.getWorld(), cs.getRandomBridge(rand, this.coord));
            if (provider.getStreetGenerationMode().isPlanned()) {
                Random bridgeRandom = new QualityRandom(provider.getSeed() ^ 0x4c41524745425247L
                        ^ (long) coord.chunkX() * 341873128712L ^ (long) coord.chunkZ() * 132897987541L);
                String largeBridge = cs.getRandomLargeBridge(bridgeRandom, this.coord);
                largeBridgeType = largeBridge == null ? null
                        : AssetRegistries.PARTS.getOrWarn(provider.getWorld(), largeBridge);
            } else {
                largeBridgeType = null;
            }
            stairType = AssetRegistries.PARTS.getOrWarn(provider.getWorld(), cs.getRandomStair(rand, this.coord));
            stairPriority = rand.nextFloat();
            createPalette(rand);
            float r = rand.nextFloat();
            noLoot = multiBuildingPos.isSingle() && r < profile.BUILDING_WITHOUT_LOOT_CHANCE;
            r = rand.nextFloat();
            if (rand.nextFloat() < profile.RUIN_CHANCE && (predefinedBuilding == null || !predefinedBuilding.preventRuins())) {
                ruinHeight = profile.RUIN_MINLEVEL_PERCENT + (profile.RUIN_MAXLEVEL_PERCENT - profile.RUIN_MINLEVEL_PERCENT) * r;
            } else {
                ruinHeight = -1;
            }
        }

        // Check railway/building collision
        if (avoidance == WorldSettings.RailwayAvoidance.BLOCK_RAILWAY && hasBuilding) {
            Railway.RailChunkInfo railInfo = getRailInfo();
            if (railInfo != Railway.RailChunkInfo.NOTHING) {
                int lowestLevel = cityLevel - cellars;
                int partlevel = provider.getWorldStyle().getWorldSettings().railPartHeight6();
                if (lowestLevel <= railInfo.getLevel() + partlevel - 1) {
                    // There is a collision
                    Railway.removeRailChunkType(coord);
                }
            }
        }

        floorTypes = new BuildingPart[floors + cellars + 1];
        floorTypes2 = new BuildingPart[floors + cellars + 1];

        connectionAtX = new boolean[floors + cellars + 1];
        connectionAtZ = new boolean[floors + cellars + 1];
        String belowPart = "<none>";
        Building building = (Building) getBuilding();
        // 仅启用整栋旋转的子块复用一个局部随机源。同层使用相同种子，条件筛选仍由各自的子楼决定。
        Random parts = multiLayout == null ? rand : new Random(0L);
        long variantSeed = multiLayout == null ? 0L : provider.getSeed() ^ (long) root.coord.chunkX() * 341873128712L
                ^ (long) root.coord.chunkZ() * 132897987541L;
        for (int i = 0; i <= floors + cellars; i++) {
            ConditionContext conditionContext = new ConditionContext(cityLevel + i - cellars, i - cellars, cellars, floors, "<none>", belowPart, building.getName(), coord) {
                @Override
                public boolean isBuilding() {
                    return true;
                }

                @Override
                public boolean isSphere() {
                    return CitySphere.isInSphere(coord, getCenter(0), provider);
                }

                @Override
                public ResourceLocation getBiome() {
                    Holder<Biome> biome = provider.getWorld().getBiome(getCenter(0));
                    return biome.unwrap().map(ResourceKey::location, b -> provider.getWorld().registryAccess().registry(Registries.BIOME).orElseThrow().getKey(b));
                }
            };
            long layerSeed = variantSeed + (i - cellars) * 0x9e3779b97f4a7c15L;
            if (multiLayout != null) parts.setSeed(layerSeed);
            String randomPart = building.getRandomPart(parts, conditionContext);
            if (randomPart == null) {
                throw new RuntimeException("Misconfiguration! No part condition matches for building " + building.getId()
                        + " at " + coord + ", floor=" + (i - cellars) + ", floors=" + floors
                        + ", cellars=" + cellars + ", cityLevel=" + cityLevel + ", belowPart=" + belowPart
                        + ", multiBuilding=" + (multiBuilding == null ? "<none>" : multiBuilding.getId())
                        + ", multiPosition=" + multiBuildingPos);
            }
            belowPart = randomPart;
            floorTypes[i] = AssetRegistries.PARTS.getOrThrow(provider.getWorld(), randomPart);

            ConditionContext conditionContext2 = new ConditionContext(cityLevel + i - cellars, i - cellars, cellars, floors, randomPart, belowPart, building.getName(), coord) {
                @Override
                public boolean isBuilding() {
                    return true;
                }

                @Override
                public boolean isSphere() {
                    return CitySphere.isInSphere(coord, getCenter(0), provider);
                }

                @Override
                public ResourceLocation getBiome() {
                    Holder<Biome> biome = provider.getWorld().getBiome(getCenter(0));
                    return biome.unwrap().map(ResourceKey::location, b -> provider.getWorld().registryAccess().registry(Registries.BIOME).orElseThrow().getKey(b));
                }
            };
            // 附加部件的有无和候选数量不能影响下一层或主部件的抽取。
            if (multiLayout != null) parts.setSeed(layerSeed ^ 0x504152545332L);
            randomPart = building.getRandomPart2(parts, conditionContext2);
            floorTypes2[i] = AssetRegistries.PARTS.get(provider.getWorld(), randomPart);    // null is legal
            connectionAtX[i] = isCity(coord.west(), provider) && (rand.nextFloat() < profile.BUILDING_DOORWAYCHANCE);
            connectionAtZ[i] = isCity(coord.north(), provider) && (rand.nextFloat() < profile.BUILDING_DOORWAYCHANCE);
        }

        if (hasBuilding && cellars > 0) {
            xRailCorridor = false;
            zRailCorridor = false;
        } else {
            xRailCorridor = rand.nextFloat() < citySettings.corridorChance();
            zRailCorridor = rand.nextFloat() < citySettings.corridorChance();
        }

        if (isCity) {
            xBridge = false;
            zBridge = false;
        } else {
            xBridge = rand.nextFloat() < profile.BRIDGE_CHANCE;
            zBridge = rand.nextFloat() < profile.BRIDGE_CHANCE;
        }

        if (rand.nextFloat() < profile.RAILWAY_DUNGEON_CHANCE) {
            if (!hasBuilding || (Railway.getRailwayLevel(profile) < (cityLevel - cellars))) {
                railDungeon = AssetRegistries.PARTS.getOrWarn(provider.getWorld(), getCityStyle().getRandomRailDungeon(rand, this.coord));
            } else {
                railDungeon = null;
            }
        } else {
            railDungeon = null;
        }

        // 模板自带临街立面，随机门廊会遮住主入口。保持原概率抽签顺序。
        if (rand.nextFloat() < citySettings.frontChance() && singlePlacement == null && multiLayout == null) {
            frontType = AssetRegistries.PARTS.getOrWarn(provider.getWorld(), getCityStyle().getRandomFront(rand, this.coord));
        } else {
            frontType = null;
        }
    }

    public boolean hasHorizontalMonorail() {
        Boolean result = horizontalMonorail;
        if (result == null) {
            result = CitySphere.hasHorizontalMonorail(coord, provider);
            horizontalMonorail = result;
        }
        return result;
    }

    public boolean hasVerticalMonorail() {
        Boolean result = verticalMonorail;
        if (result == null) {
            result = CitySphere.hasVerticalMonorail(coord, provider);
            verticalMonorail = result;
        }
        return result;
    }

    public boolean hasMonorail() {
        return hasHorizontalMonorail() || hasVerticalMonorail();
    }

    private int getMaxcellars(EffectiveCitySettings citySettings) {
        int maxcellars = profile.BUILDING_MAXCELLARS + cityLevel;
        if (buildingType.getMaxCellars() != -1 && buildingType.getOverrideFloors()) {
            maxcellars = buildingType.getMaxCellars();
            return maxcellars;
        }
        if (buildingType.getMinCellars() != -1 && buildingType.getOverrideFloors()) {
            maxcellars = buildingType.getMinCellars();
            return maxcellars;
        }
        if (buildingType.getMaxCellars() != -1) {
            maxcellars = Math.min(maxcellars, buildingType.getMaxCellars());
        }
        if (buildingType.getMinCellars() != -1) {
            maxcellars = Math.max(maxcellars, buildingType.getMinCellars());
        }
        return citySettings.constrainMaximumCellars(maxcellars);
    }

    private int getMinfloors(EffectiveCitySettings citySettings) {
        int minfloors = profile.BUILDING_MINFLOORS + 1;    // +1 because this doesn't count the top
        if (buildingType.getMinFloors() != -1 && buildingType.getOverrideFloors()) {
            minfloors = buildingType.getMinFloors();
            return minfloors;
        }
        if (buildingType.getMinFloors() != -1) {
            minfloors = Math.max(minfloors, buildingType.getMinFloors());
        }
        return citySettings.constrainMinimumFloors(minfloors);
    }

    private int getMaxfloors(EffectiveCitySettings citySettings) {
        int maxfloors = profile.BUILDING_MAXFLOORS;
        if (buildingType.getMaxFloors() != -1 && buildingType.getOverrideFloors()) {
            maxfloors = buildingType.getMaxFloors();
            return maxfloors;
        }
        if (buildingType.getMaxFloors() != -1) {
            maxfloors = Math.min(maxfloors, buildingType.getMaxFloors());
        }
        return citySettings.constrainMaximumFloors(maxfloors);
    }

    public Boolean getAllowDoors() {
        return buildingType.getAllowDoors();
    }

    public Boolean getAllowFillers() {

        return buildingType.getAllowFillers();
    }

    public Boolean getOverrideFloors() {
        return buildingType.getOverrideFloors();
    }


    public int getHighwayXLevel() {
        return Highway.getXHighwayLevel(coord, provider, profile);
    }

    public int getHighwayZLevel() {
        return Highway.getZHighwayLevel(coord, provider, profile);
    }


    /**
     * Return true if this is a void chunk (only for floating island worldtype). This does
     * not use the cache so it is safe to use when the cache is building
     */
    public static boolean isVoidChunk(ChunkCoord coord, IDimensionInfo provider) {
        if (provider.getProfile().isFloating()) {
            return provider.getHeightmap(coord).getHeight() <= 0;
        } else {
            return false;
        }
    }


    /**
     * This function does not use the cache. So safe to use when the cache is building
     * This function uses its own cache.
     */
    public static int getCityLevel(ChunkCoord key, IDimensionInfo provider) {
        return ChunkPlanner.cityLevel(key, provider);
    }

    public static int getCityLevelGui(ChunkCoord key, IDimensionInfo provider) {
        return computeCityLevel(key, provider);
    }

    public static int computeCityLevel(ChunkCoord key, IDimensionInfo provider) {
        if ((provider.getProfile().isSpace() || provider.getProfile().isVoidSpheres())) {
            return getCityLevelSpace(key, provider);
        } else if (provider.getProfile().isFloating()) {
            return getCityLevelFloating(key, provider);
        } else if (provider.getProfile().isCavern()) {
            return getCityLevelCavern(key, provider);
        } else {
            return getCityLevelNormal(key, provider, provider.getProfile());
        }
    }

    private static int getCityLevelCavern(ChunkCoord coord, IDimensionInfo provider) {
        // @todo for now
        return getCityLevelFloating(coord, provider);
    }


    private static int getCityLevelSpace(ChunkCoord coord, IDimensionInfo provider) {
        if (CitySphere.intersectsWithCitySphere(coord, provider)) {
            // In the sphere
            int chunkX = coord.chunkX();
            int chunkZ = coord.chunkZ();
            float dist = CitySphere.getRelativeDistanceToCityCenter(coord, provider);
            Random rand = new Random(provider.getSeed() + chunkZ * 817505771L + chunkX * 217645177L);
            if (dist < .3f) {
                return 2 + rand.nextInt(2);
            } else if (dist < .4f) {
                return 1 + rand.nextInt(2);
            } else if (dist < .6f) {
                return rand.nextInt(2);
            } else {
                return 0;
            }
        } else {
            return getCityLevelNormal(coord, provider, provider.getOutsideProfile());
        }
    }

    private static int getCityLevelNormal(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile) {
        ChunkHeightmap heightmap = provider.getHeightmap(coord);
        int height = heightmap.getHeight();
        if (profile.USE_AVG_HEIGHTMAP && Config.HEIGHT_SAMPLE_SIZE.get() > 2) {
            int sampleSize = Config.HEIGHT_SAMPLE_SIZE.get();
            int constX = coord.chunkX() < 0 ? -1 : 1;
            int constZ = coord.chunkZ() < 0 ? -1 : 1;
            int chunkBaseX =  (coord.chunkX() / sampleSize) * sampleSize + (sampleSize / 2 * constX);
            int chunkBaseZ =  (coord.chunkZ() / sampleSize) * sampleSize + (sampleSize / 2 * constZ);
            int chunkLeft = ((coord.chunkX() / sampleSize) - 1) * sampleSize + (sampleSize / 2 * constX);
            int chunkRight = ((coord.chunkX() / sampleSize) + 1) * sampleSize + (sampleSize / 2 * constX);
            int chunkUp = ((coord.chunkZ() / sampleSize) - 1) * sampleSize + (sampleSize / 2 * constZ);
            int chunkDown = ((coord.chunkZ() / sampleSize) + 1) * sampleSize + (sampleSize / 2 * constZ);
            ChunkCoord left = new ChunkCoord(provider.dimension(), chunkLeft, chunkBaseZ);
            ChunkCoord right = new ChunkCoord(provider.dimension(), chunkRight, chunkBaseZ);
            ChunkCoord up = new ChunkCoord(provider.dimension(), chunkBaseX, chunkUp);
            ChunkCoord down = new ChunkCoord(provider.dimension(), chunkBaseX, chunkDown);
            int avgHeightmap = height;
            int counter = 1;
            if (isCityRaw(left, provider, profile)) {
                avgHeightmap += provider.getHeightmap(left).getHeight();
                counter++;
            }
            if (isCityRaw(right, provider, profile)) {
                avgHeightmap += provider.getHeightmap(right).getHeight();
                counter++;
            }
            if (isCityRaw(up, provider, profile)) {
                avgHeightmap += provider.getHeightmap(up).getHeight();
                counter++;
            }
            if (isCityRaw(down, provider, profile)) {
                avgHeightmap += provider.getHeightmap(down).getHeight();
                counter++;
            }
            avgHeightmap /= counter;
            return getLevelBasedOnHeight(avgHeightmap, profile);
        }
        return getLevelBasedOnHeight(height, profile);
    }

    private static int getCityLevelFloating(ChunkCoord coord, IDimensionInfo provider) {
        int h = provider.getHeightmap(coord).getHeight();
        return getLevelBasedOnHeight(h, provider.getProfile());
    }

    private static int getLevelBasedOnHeight(int height, LostCityProfile profile) {
        if (height < profile.CITY_LEVEL0_HEIGHT) {
            return 0;
        } else if (height < profile.CITY_LEVEL1_HEIGHT) {
            return 1;
        } else if (height < profile.CITY_LEVEL2_HEIGHT) {
            return 2;
        } else if (height < profile.CITY_LEVEL3_HEIGHT) {
            return 3;
        } else if (height < profile.CITY_LEVEL4_HEIGHT) {
            return 4;
        } else if (height < profile.CITY_LEVEL5_HEIGHT) {
            return 5;
        } else if (height < profile.CITY_LEVEL6_HEIGHT) {
            return 6;
        } else if (height < profile.CITY_LEVEL7_HEIGHT) {
            return 7;
        } else {
            return 8;
        }
    }

    private Block getRandomDoor(Random rand) {
        return switch (rand.nextInt(7)) {
            case 0 -> Blocks.BIRCH_DOOR;
            case 1 -> Blocks.ACACIA_DOOR;
            case 2 -> Blocks.DARK_OAK_DOOR;
            case 3 -> Blocks.SPRUCE_DOOR;
            case 4 -> Blocks.OAK_DOOR;
            case 5 -> Blocks.JUNGLE_DOOR;
            case 6 -> Blocks.IRON_DOOR;
            default -> Blocks.OAK_DOOR;
        };
    }

    /** 园区空地不参与公园、街道及边框生成。 */
    public boolean isNaturalLot() {
        return naturalLot;
    }

    /** 仅实际道路和普通城区空地参与相邻公园判断。 */
    public boolean isStreetOrParkSection() {
        return isCity && !hasBuilding && !naturalLot;
    }

    public boolean isPlannedRoad() {
        return plannedRoadType != PlannedRoadType.NONE;
    }

    public boolean isPrimaryRoad() {
        return plannedRoadType == PlannedRoadType.PRIMARY;
    }

    public boolean isHierarchicalOpen() {
        return hierarchicalOpen;
    }

    public boolean isPredefinedStreet() {
        return predefinedStreet;
    }

    /**
     * Return the higher edge of a full-chunk street slope, or {@code null} when
     * this chunk should retain its ordinary flat street part. Slopes require a
     * straight, same-level approach and departure in the same road class.
     */
    public Direction getStreetSlopeDirection() {
        if (!provider.getStreetGenerationMode().isPlanned()
                || !doesRoadExtendTo()) {
            return null;
        }

        Direction slopeDirection = null;
        for (Direction direction : Direction.VALUES) {
            BuildingInfo adjacent = direction.get(this);
            if (isSameSlopeRoadClass(adjacent)
                    && adjacent.cityLevel == cityLevel + 1) {
                if (slopeDirection != null) {
                    return null;
                }
                slopeDirection = direction;
            }
        }
        if (slopeDirection == null) {
            return null;
        }

        BuildingInfo upper = slopeDirection.get(this);
        BuildingInfo approach = slopeDirection.getOpposite().get(this);
        if (!isSameSlopeRoadClass(approach) || approach.cityLevel != cityLevel) {
            return null;
        }
        BuildingInfo departure = slopeDirection.get(upper);
        if (!isSameSlopeRoadClass(departure) || departure.cityLevel != upper.cityLevel) {
            return null;
        }

        for (Direction direction : Direction.VALUES) {
            if (direction != slopeDirection && direction != slopeDirection.getOpposite()) {
                BuildingInfo side = direction.get(this);
                if (isSameSlopeRoadClass(side) && side.cityLevel == cityLevel) {
                    return null;
                }
                BuildingInfo upperSide = direction.get(upper);
                if (isSameSlopeRoadClass(upperSide) && upperSide.cityLevel == upper.cityLevel) {
                    return null;
                }
            }
        }
        return slopeDirection;
    }

    private boolean isSameSlopeRoadClass(BuildingInfo other) {
        return other.doesRoadExtendTo() && isPrimaryRoad() == other.isPrimaryRoad();
    }

    public boolean isElevatedParkSection() {
        if (!isStreetOrParkSection() || (streetType != StreetType.PARK)) {
            return false;
        }
        int threshold = effectiveCitySettings.parkStreetThreshold();
        int counter = 0;
        counter += getXmin().isStreetOrParkSection() ? 1 : 0;
        counter += getXmax().isStreetOrParkSection() ? 1 : 0;
        counter += getZmin().isStreetOrParkSection() ? 1 : 0;
        counter += getZmax().isStreetOrParkSection() ? 1 : 0;
        counter += getXmin().getZmin().isStreetOrParkSection() ? 1 : 0;
        counter += getXmin().getZmax().isStreetOrParkSection() ? 1 : 0;
        counter += getXmax().getZmin().isStreetOrParkSection() ? 1 : 0;
        counter += getXmax().getZmax().isStreetOrParkSection() ? 1 : 0;
        return counter >= threshold;
    }

    private Direction getStairDirection() {
        synchronized (memoizationLock) {
            return calculateStairDirection();
        }
    }

    private Direction calculateStairDirection() {
        if (!stairsCalculated) {
            stairsCalculated = true;
            if (getStreetSlopeDirection() != null) {
                stairDirection = null;
            } else if (streetType != StreetType.PARK && !hasBuilding && isCity) {
                if (cityLevel == getXmin().cityLevel - 1 && !getXmin().hasBuilding && getXmin().isCity) {
                    stairDirection = Direction.XMIN;
                } else if (cityLevel == getXmax().cityLevel - 1 && !getXmax().hasBuilding && getXmax().isCity) {
                    stairDirection = Direction.XMAX;
                } else if (cityLevel == getZmin().cityLevel - 1 && !getZmin().hasBuilding && getZmin().isCity) {
                    stairDirection = Direction.ZMIN;
                } else if (cityLevel == getZmax().cityLevel - 1 && !getZmax().hasBuilding && getZmax().isCity) {
                    stairDirection = Direction.ZMAX;
                } else {
                    stairDirection = null;
                }
            } else {
                stairDirection = null;
            }
        }
        return stairDirection;
    }

    // This returns the actual stair direction. It keeps track if there are stair chunks around
    // it those have higher stair priority
    public Direction getActualStairDirection() {
        synchronized (memoizationLock) {
            return calculateActualStairDirection();
        }
    }

    private Direction calculateActualStairDirection() {
        if (!actualStairsCalculated) {
            actualStairsCalculated = true;
            actualStairDirection = getStairDirection();
            if (actualStairDirection != null) {
                for (int cx = -1; cx <= 1; cx++) {
                    for (int cz = -1; cz <= 1; cz++) {
                        if (cx != 0 || cz != 0) {
                            ChunkCoord key = coord.offset(cx, cz);
                            BuildingInfo adjacent = getBuildingInfo(key, provider);
                            if (adjacent.getStairDirection() != null && adjacent.stairPriority > stairPriority) {
                                actualStairDirection = null;
                                break;
                            }
                        }
                    }
                }
            }
        }
        return actualStairDirection;
    }


    public BuildingPart hasBridge(IDimensionInfo provider, Orientation orientation) {
        return switch (orientation) {
            case X -> hasXBridge(provider);
            case Z -> hasZBridge(provider);
        };
    }

    public boolean hasBridge(IDimensionInfo provider) {
        if (hasXBridge(provider) != null) {
            return true;
        }
        if (hasZBridge(provider) != null) {
            return true;
        }
        return false;
    }

    // To prevent adjacent bridges of the same direction we give the bridges at even chunk Z coordinates higher priority
    public BuildingPart hasXBridge(IDimensionInfo provider) {
        synchronized (memoizationLock) {
            return calculateXBridge(provider);
        }
    }

    /** 两轴共用同一选件规则。普通桥使用负方向桥头的城市风格，整跨保持一致。 */
    private BuildingPart plannedBridgePart(IDimensionInfo provider, Orientation orientation) {
        PlannedBridgeInfo planned = HierarchicalBridgePlanner.getBridgeInfo(this, orientation);
        if (planned == null) return null;
        BuildingInfo endpoint = getBuildingInfo(planned.minimumEndpoint(), provider);
        return endpoint.isPrimaryRoad() && endpoint.largeBridgeType != null ? endpoint.largeBridgeType : endpoint.bridgeType;
    }

    /** 东西向规划桥先取整跨结果，旧模式继续逐格判断。 */
    private BuildingPart calculateXBridge(IDimensionInfo provider) {
        if (xBridgeTypeCalculated) {
            return xBridgeType;
        }
        xBridgeTypeCalculated = true;
        xBridgeType = null;

        if (provider.getStreetGenerationMode().isPlanned()) {
            xBridgeType = plannedBridgePart(provider, Orientation.X);
            return xBridgeType;
        }

        if (!xBridge) {
            return null;
        }
        if (!isSuitableForBridge(provider, this)) {
            return null;
        }
        if (coord.chunkZ() % 2 != 0 && (getZmin().hasXBridge(provider) != null || getZmax().hasXBridge(provider) != null)) {
            return null;
        }
        BuildingPart bt = bridgeType;
        BuildingInfo i = getXmin();
        while ((!i.isCity) && i.xBridge && isSuitableForBridge(provider, i)) {
            if (coord.chunkZ() % 2 != 0 && (i.getZmin().hasXBridge(provider) != null || i.getZmax().hasXBridge(provider) != null)) {
                return null;
            }
            bt = i.bridgeType;
            i = i.getXmin();
        }
        if ((!i.isCity) || i.hasBuilding || i.cityLevel > 0) {  // @todo support bridges at higher levels?
            return null;
        }

        BuildingInfo minimum = i;

        i = getXmax();
        while ((!i.isCity) && i.xBridge && isSuitableForBridge(provider, i)) {
            if (coord.chunkZ() % 2 != 0 && (i.getZmin().hasXBridge(provider) != null || i.getZmax().hasXBridge(provider) != null)) {
                return null;
            }
            i = i.getXmax();
        }
        if ((!i.isCity) || i.hasBuilding || i.cityLevel > 0) {
            return null;
        }
        xBridgeType = bt;
        // Here we can automatically mark the rest of the bridge as ok. Saves on calculation
        i = i.getXmin();
        ChunkCoord minCoord = minimum.coord;
        while (!i.coord.equals(minCoord)) {
            i.xBridgeType = bt;
            i.xBridgeTypeCalculated = true;
            i.zBridgeType = null;
            i.zBridgeTypeCalculated = true;
            i = i.getXmin();
        }

        return bt;
    }

    // To prevent adjacent bridges of the same direction we give the bridges at even chunk X coordinates higher priority
    public BuildingPart hasZBridge(IDimensionInfo provider) {
        synchronized (memoizationLock) {
            return calculateZBridge(provider);
        }
    }

    /** 南北向规划桥沿用相同选件逻辑。 */
    private BuildingPart calculateZBridge(IDimensionInfo provider) {
        if (zBridgeTypeCalculated) {
            return zBridgeType;
        }
        zBridgeTypeCalculated = true;
        zBridgeType = null;

        if (provider.getStreetGenerationMode().isPlanned()) {
            zBridgeType = plannedBridgePart(provider, Orientation.Z);
            return zBridgeType;
        }

        if (!zBridge) {
            return null;
        }
        if (!isSuitableForBridge(provider, this)) {
            return null;
        }
        if (hasXBridge(provider) != null) {
            return null;
        }

        if (coord.chunkX() % 2 != 0 && (getXmin().hasZBridge(provider) != null || getXmax().hasZBridge(provider) != null)) {
            return null;
        }

        BuildingPart bt = bridgeType;
        BuildingInfo i = getZmin();
        while ((!i.isCity) && i.zBridge && isSuitableForBridge(provider, i)) {
            if (i.hasXBridge(provider) != null) {
                return null;
            }
            if (coord.chunkX() % 2 != 0 && (i.getXmin().hasZBridge(provider) != null || i.getXmax().hasZBridge(provider) != null)) {
                return null;
            }

            bt = i.bridgeType;
            i = i.getZmin();
        }

        BuildingInfo minimum = i;

        if ((!i.isCity) || i.hasBuilding || i.cityLevel > 0) {
            return null;
        }
        i = getZmax();
        while ((!i.isCity) && i.zBridge && isSuitableForBridge(provider, i)) {
            if (i.hasXBridge(provider) != null) {
                return null;
            }
            if (coord.chunkX() % 2 != 0 && (i.getXmin().hasZBridge(provider) != null || i.getXmax().hasZBridge(provider) != null)) {
                return null;
            }
            i = i.getZmax();
        }
        if ((!i.isCity) || i.hasBuilding || i.cityLevel > 0) {
            return null;
        }
        zBridgeType = bt;
        // Here we can automatically mark the rest of the bridge as ok. Saves on calculation
        i = i.getZmin();
        ChunkCoord minCoord = minimum.coord;
        while (!i.coord.equals(minCoord)) {
            i.zBridgeType = bt;
            i.zBridgeTypeCalculated = true;
            i.xBridgeType = null;
            i.xBridgeTypeCalculated = true;
            i = i.getZmin();
        }

        return bt;
    }

    public boolean isOcean() {
        Boolean result = isOcean;
        if (result == null) {
            Holder<Biome> mainBiome = BiomeInfo.getBiomeInfo(provider, coord).getMainBiome();
            result = mainBiome.is(BiomeTags.IS_OCEAN) || mainBiome.is(BiomeTags.IS_DEEP_OCEAN);
            isOcean = result;
        }
        return result;
    }


    private boolean isSuitableForBridge(IDimensionInfo provider, BuildingInfo i) {
        if (provider.getProfile().isSpace() && hasMonorail()) {
            return false;
        }
        return i.cityLevel < cityLevel || LostCityTerrainFeature.isWaterBiome(provider, i.coord);
    }


    public boolean hasXCorridor() {
        if (!xRailCorridor) {
            return false;
        }
        BuildingInfo i = getXmin();
        while (i.canRailGoThrough() && i.xRailCorridor) {
            i = i.getXmin();
        }
        if ((!i.hasBuilding) || i.cellars == 0) {
            return false;
        }
        i = getXmax();
        while (i.canRailGoThrough() && i.xRailCorridor) {
            i = i.getXmax();
        }
        return !((!i.hasBuilding) || i.cellars == 0);
    }

    public boolean hasZCorridor() {
        if (!zRailCorridor) {
            return false;
        }
        BuildingInfo i = getZmin();
        while (i.canRailGoThrough() && i.zRailCorridor) {
            i = i.getZmin();
        }
        if ((!i.hasBuilding) || i.cellars == 0) {
            return false;
        }
        i = getZmax();
        while (i.canRailGoThrough() && i.zRailCorridor) {
            i = i.getZmax();
        }
        return !((!i.hasBuilding) || i.cellars == 0);
    }

    // Return true if it is possible for a rail section to go through here
    public boolean canRailGoThrough() {
        if (!isCity) {
            // There is no city here so no passing possible
            return false;
        }
        if (!hasBuilding) {
            // There is no building here but we have a city so we can pass
            return true;
        }
        // Otherwise we can only pass if this building has no floors below ground
        return cellars == 0;
    }

    // Return true if it is possible for a water corridor to go through here
    public boolean canWaterCorridorGoThrough() {
        if (!isCity) {
            // There is no city here so no passing possible
            return false;
        }
        if (!hasBuilding) {
            // There is no building here but we have a city so we can pass
            return true;
        }
        // Otherwise we can only pass if this building has at most one floor below ground
        return cellars <= 1;
    }

    // Return true if the road from a neighbouring chunk can extend into this chunk
    public boolean doesRoadExtendTo() {
        if (naturalLot) return false;
        if (provider.getStreetGenerationMode().isPlanned()) {
            return isCity && !hasBuilding && (isPlannedRoad() || predefinedStreet);
        }
        boolean b = isCity && !hasBuilding;
        if (b) {
            return !isElevatedParkSection();
        }
        return false;
    }

    // Return true if there can be a road connection between the two given chunks
    public static boolean hasRoadConnection(BuildingInfo i1, BuildingInfo i2) {
        if (!i1.doesRoadExtendTo()) {
            return false;
        }
        if (!i2.doesRoadExtendTo()) {
            return false;
        }
        if (i1.cityLevel == i2.cityLevel) {
            return true;
        }
        Direction slope1 = i1.getStreetSlopeDirection();
        Direction slope2 = i2.getStreetSlopeDirection();
        return slope1 != null && slope1.get(i1).coord.equals(i2.coord)
                || slope2 != null && slope2.get(i2).coord.equals(i1.coord);
    }

    public static Random getBuildingRandom(int chunkX, int chunkZ, long seed) {
        return new QualityRandom(seed + chunkZ * 341873128712L + chunkX * 132897987541L);
    }

    // Convert a local building level to a global one (where cityLevel == 0)
    public int localToGlobal(int l) {
        return l + cityLevel;
    }

    public int globalToLocal(int l) {
        return l - cityLevel;
    }

    public boolean hasConnectionAt(int level, Orientation orientation) {
        return switch (orientation) {
            case X -> hasConnectionAtX(level);
            case Z -> hasConnectionAtZ(level);
        };
    }

    // Call this from the street reference with the (potential building) as 'adj'
    // 'streetLevel' is the cityLevel at the position of the street
    public boolean hasFrontPartFrom(BuildingInfo adj) {
        BuildingInfo.StreetType st = streetType;
        boolean elevated = isElevatedParkSection();
        if (elevated) {
            st = BuildingInfo.StreetType.PARK;
        }

        if (adj.hasBuilding && adj.frontType != null && st == BuildingInfo.StreetType.NORMAL && cityLevel < adj.cityLevel + adj.getNumFloors()) {
            RailChunkType type = getRailInfo().getType();
            if (type == RailChunkType.STATION_UNDERGROUND) {
                return false;
            }
            if (type == RailChunkType.GOING_DOWN_ONE_FROM_SURFACE) {
                return false;
            }
            if (getMaxHighwayLevel() >= 0) {
                return false;
            }

            int local = adj.globalToLocal(cityLevel);
            if (adj.isValidFloor(local) && adj.getFloor(local).getMetaBoolean(ILostCities.META_DONTCONNECT)) {
                return false;
            }
        } else {
            return false;
        }
        return true;
    }


    /** 内部接缝由模板负责。对旧楼保留既有的边界判定。 */
    private boolean skipWestDoor() {
        return multiLayout == null ? multiBuildingPos.isRightSide() : multiBuildingPos.x() > 0;
    }

    /** 同一栋楼内部不允许在北侧额外开门。 */
    private boolean skipNorthDoor() {
        return multiLayout == null ? multiBuildingPos.isBottomSide() : multiBuildingPos.z() > 0;
    }

    /** 检查西侧能否与相邻楼层连通。 */
    public boolean hasConnectionAtX(int level) {
        if (!isCity) {
            return false;
        }
        if (skipWestDoor()) {
            return false;
        }
        if (level < 0 || level >= connectionAtX.length) {
            return false;
        }
        if (level < floorTypes.length && floorTypes[level].getMetaBoolean(ILostCities.META_DONTCONNECT)) {
            return false;       // No connection supported
        }
        if (getXmin().hasFrontPartFrom(this)) {
            return true;
        }
        return connectionAtX[level];
    }

    /** 检查西侧能否连接街道。 */
    public boolean hasConnectionAtXFromStreet(int level) {
        if (!isCity) {
            return false;
        }
        if (skipWestDoor()) {
            return false;
        }
        if (level < 0 || level >= connectionAtX.length) {
            return false;
        }
        if (hasFrontPartFrom(getXmin())) {
            return true;
        }
        return connectionAtX[level];
    }

    /** 检查北侧能否与相邻楼层连通。 */
    public boolean hasConnectionAtZ(int level) {
        if (!isCity) {
            return false;
        }
        if (skipNorthDoor()) {
            return false;
        }
        if (level < 0 || level >= connectionAtZ.length) {
            return false;
        }
        if (level < floorTypes.length && floorTypes[level].getMetaBoolean(ILostCities.META_DONTCONNECT)) {
            return false;       // No connection supported
        }
        if (getZmin().hasFrontPartFrom(this)) {
            return true;
        }
        return connectionAtZ[level];
    }

    /** 检查北侧能否连接街道。 */
    public boolean hasConnectionAtZFromStreet(int level) {
        if (!isCity) {
            return false;
        }
        if (skipNorthDoor()) {
            return false;
        }
        if (level < 0 || level >= connectionAtZ.length) {
            return false;
        }
        if (hasFrontPartFrom(getZmin())) {
            return true;
        }
        return connectionAtZ[level];
    }

    /**
     * Calculate the bottom height of a building chunk.
     * Return Integer.MIN_VALUE if the building is degenerate (no floors, no cellars).
     */
    public int getBuildingBottomHeight() {
        int min = provider.getWorld().getMinBuildHeight() + 2;
        int max = provider.getWorld().getMaxBuildHeight() - 2 - FLOORHEIGHT;

        int lowestLevel = getCityGroundLevel() - cellars * FLOORHEIGHT;

        // Fix lowest level so it goes above minimum build height
        while (lowestLevel <= min) {
            lowestLevel += FLOORHEIGHT;
            cellars--;
            if (cellars < 0) {
                return Integer.MIN_VALUE;     // Bail out, this is a degenerate case
            }
        }

        while (getCityGroundLevel() + floors * FLOORHEIGHT >= max) {
            floors--;
            if (floors < 0) {
                return Integer.MIN_VALUE;     // Bail out, this is a degenerate case
            }
        }
        return lowestLevel;
    }

    /**
     * Return the building part at a given y value. Return null if there is no building part at that level
     */
    public BuildingPart getFloorAtY(int lowestLevel, int y) {
        if (y < lowestLevel || y >= lowestLevel + (floors + cellars + 1) * FLOORHEIGHT) {
            return null;    // No building part at this level
        }
        int localY = (y - lowestLevel) / FLOORHEIGHT;
        if (localY < 0 || localY >= floorTypes.length) {
            return null;    // No building part at this level
        }
        return floorTypes[localY];
    }

    /**
     * Get the lowest height of a corner of four chunks (if it is a city chunk).
     * info: reference to the bottom-right chunk. The 0,0 position of this chunk is the reference.
     * Returns 100000 if the corner is not adjacent to any city chunk
     * Also returns 100000 if all corners are city or landscape chunks (as
     * this kind of corner should also have no effect on the landscape beyond those chunks)
     * This is the level 0 version which looks at current chunk corner only
     */
    public int getLowestCityHeightAtChunkCorner() {
        BuildingInfo info00 = getXmin().getZmin();
        BuildingInfo info01 = getXmin();
        BuildingInfo info10 = getZmin();
        if (isCity && info10.isCity && info00.isCity && info01.isCity) {
            return 100000;
        }
        if (!isCity && !info10.isCity && !info00.isCity && !info01.isCity) {
            return 100000;
        }
        // If we come here we have a mix of city and normal chunks
        int h = getCityHeightForChunk();
        h = Math.min(h, info01.getCityHeightForChunk());
        h = Math.min(h, info10.getCityHeightForChunk());
        h = Math.min(h, info00.getCityHeightForChunk());
        return h;
    }

    /*
     * This is used for correcting the terrain and indicates the desired
     * level to which adjacent terrains should interpolate
     */
    public int getCityHeightForChunk() {
        if (isCity) {
            return getCityGroundLevel();
        } else {
            if (isOcean()) {
                return groundLevel - profile.OCEAN_CORRECTION_BORDER;
            } else {
                return 100000;
            }
        }
    }

    /**
     * Given adjacent (city) chunks, calculate the desired height to interpolate the
     * landscape to (minimum/maximum). This is calculated for the reference position of this chunk (0,0 point)
     * This is the level 1 version which looks at adjacent heights only
     */
    private MinMax getDesiredMaxHeightL1() {
        synchronized (memoizationLock) {
            return getDesiredMaxHeightL1Locked();
        }
    }

    private MinMax getDesiredMaxHeightL1Locked() {
        if (desiredMaxHeight1 == null) {
            int h = getLowestCityHeightAtChunkCorner();

            int cx = coord.chunkX();
            int cz = coord.chunkZ();

            // @todo build limit
            if (h < 256) {
                // The L0 height at this corner is fixed so we return that
                desiredMaxHeight1 = new MinMax(
                        h + LostCityTerrainFeature.getRandomizedOffset(cx, cz, profile.TERRAIN_FIX_LOWER_MIN_OFFSET, profile.TERRAIN_FIX_LOWER_MAX_OFFSET),
                        h + LostCityTerrainFeature.getRandomizedOffset(cx, cz, profile.TERRAIN_FIX_UPPER_MIN_OFFSET, profile.TERRAIN_FIX_UPPER_MAX_OFFSET));
                return desiredMaxHeight1;
            }

            MinMax minMax = new MinMax();

            getXmin().getZmin().updateMinMaxL1(minMax, 25 + LostCityTerrainFeature.getHeightOffsetL1(cx - 1, cz - 1));
            getXmin().updateMinMaxL1(minMax, 20 + LostCityTerrainFeature.getHeightOffsetL1(cx - 1, cz));
            getXmin().getZmax().updateMinMaxL1(minMax, 25 + LostCityTerrainFeature.getHeightOffsetL1(cx - 1, cz + 1));

            getZmin().updateMinMaxL1(minMax, 20 + LostCityTerrainFeature.getHeightOffsetL1(cx, cz - 1));
            getZmax().updateMinMaxL1(minMax, 20 + LostCityTerrainFeature.getHeightOffsetL1(cx, cz + 1));

            getXmax().getZmin().updateMinMaxL1(minMax, 25 + LostCityTerrainFeature.getHeightOffsetL1(cx + 1, cz - 1));
            getXmax().updateMinMaxL1(minMax, 20 + LostCityTerrainFeature.getHeightOffsetL1(cx + 1, cz));
            getXmax().getZmax().updateMinMaxL1(minMax, 25 + LostCityTerrainFeature.getHeightOffsetL1(cx + 1, cz + 1));

            desiredMaxHeight1 = minMax;
        }
        return desiredMaxHeight1;
    }

    public static class MinMax {
        public int min;
        public int max;

        public MinMax(int min, int max) {
            this.min = min;
            this.max = max;
        }

        public MinMax(MinMax mm) {
            min = mm.min;
            max = mm.max;
        }

        public MinMax() {
            min = max = 100000;
        }
    }

    /**
     * Given adjacent (city) chunks, calculate the desired height to interpolate the
     * landscape too. This is calculated for the reference position of this chunk (0,0 point)
     * This is the level 2 version which looks at L1 heights of adjacent chunks
     */
    public MinMax getDesiredMaxHeightL2() {
        synchronized (memoizationLock) {
            return getDesiredMaxHeightL2Locked();
        }
    }

    private MinMax getDesiredMaxHeightL2Locked() {
        if (desiredTerrainCorrectionHeights == null) {
            MinMax mm = getDesiredMaxHeightL1();
            // @todo build limit
            if (mm.min < 256) {
                // The L1 height at this corner is fixed so we return that
                desiredTerrainCorrectionHeights = new MinMax(mm);
                return desiredTerrainCorrectionHeights;
            }

            int cx = coord.chunkX();
            int cz = coord.chunkZ();

            MinMax minMax = new MinMax();

            getXmin().getZmin().updateMinMaxL2(minMax, 25 + LostCityTerrainFeature.getHeightOffsetL2(cx - 1, cz - 1));
            getXmin().updateMinMaxL2(minMax, 20 + LostCityTerrainFeature.getHeightOffsetL2(cx - 1, cz));
            getXmin().getZmax().updateMinMaxL2(minMax, 25 + LostCityTerrainFeature.getHeightOffsetL2(cx - 1, cz + 1));

            getZmin().updateMinMaxL2(minMax, 20 + LostCityTerrainFeature.getHeightOffsetL2(cx, cz - 1));
            getZmax().updateMinMaxL2(minMax, 20 + LostCityTerrainFeature.getHeightOffsetL2(cx, cz + 1));

            getXmax().getZmin().updateMinMaxL2(minMax, 25 + LostCityTerrainFeature.getHeightOffsetL2(cx + 1, cz - 1));
            getXmax().updateMinMaxL2(minMax, 20 + LostCityTerrainFeature.getHeightOffsetL2(cx + 1, cz));
            getXmax().getZmax().updateMinMaxL2(minMax, 25 + LostCityTerrainFeature.getHeightOffsetL2(cx + 1, cz + 1));
            desiredTerrainCorrectionHeights = minMax;
        }
        return desiredTerrainCorrectionHeights;
    }

    public void updateMinMaxL2(MinMax minMax, int offs) {
        MinMax h = getDesiredMaxHeightL1();
        if ((h.min - offs) < minMax.min) {
            minMax.min = h.min - offs;
        }
        if ((h.max + offs) < minMax.max) {
            minMax.max = h.max + offs;
        }
    }


    private void updateMinMaxL1(MinMax minMax, int offs) {
        int h = getLowestCityHeightAtChunkCorner();
        if ((h - offs) < minMax.min) {
            minMax.min = h - offs;
        }
        if ((h + offs) < minMax.max) {
            minMax.max = h + offs;
        }
    }


    public enum StreetType {
        NORMAL,
        FULL,
        PARK
    }


    @Override
    public boolean isCity() {
        return this.isCity;
    }

    @Override
    public String getBuildingType() {
        return hasBuilding ? buildingType.getName() : null;
    }

    @Override
    public ResourceLocation getBuildingId() {
        return hasBuilding ? buildingType.getId() : null;
    }

    @Nullable
    @Override
    public MultiBuildingInfo getMultiBuildingInfo() {
        if (multiBuilding != null) {
            return new MultiBuildingInfo(multiBuilding.getId(), multiBuildingPos.x(), multiBuildingPos.z(), multiBuilding.getDimX(), multiBuilding.getDimZ());
        }
        return null;
    }

    @Override
    public int getCityLevel() {
        return cityLevel;
    }

    @Override
    public int getNumFloors() {
        return floors;
    }

    @Override
    public int getNumCellars() {
        return cellars;
    }

    @Override
    public float getDamage(int chunkY) {
        return getDamageArea().getDamage((coord.chunkX() << 4) + 8, (chunkY * 16) + 8, (coord.chunkZ() << 4) + 8);
    }

    @Override
    public Collection<ILostExplosion> getExplosions() {
        return new ArrayList<>(getDamageArea().getExplosions());
    }

    @Override
    public int getMaxHighwayLevel() {
        return Math.max(getHighwayXLevel(), getHighwayZLevel());
    }

    @Nonnull
    @Override
    public RailChunkType getRailType() {
        return getRailInfo().getType();
    }

    @Override
    public int getRailLevel() {
        return getRailInfo().getLevel();
    }

    @Nullable
    @Override
    public ILostCityInfo getCityInfo() {
        // @todo REWRITE FOR THE NEW CITY FACTOR
        if (City.isCityCenter(coord, provider)) {
            return new ILostCityInfo() {
                @Override
                public float getCityRadius() {
                    return City.getCityRadius(coord, provider);
                }

                @Override
                public String getCityStyle() {
                    return City.getCityStyleForCityCenter(coord, provider);
                }
            };
        } else {
            return null;
        }
    }

    @Override
    public int getRuinLevel() {
        if (profile.RUIN_CHANCE <= 0.0) {
            return -1;
        }
        if (ruinHeight < 0) {
            return -1;
        }
        return (int) (getCityGroundLevel() + 1 + (ruinHeight * getNumFloors() * FLOORHEIGHT));
    }

    @Nullable
    @Override
    public ILostSphere getSphere() {
        CitySphere sphere = CitySphere.getCitySphere(coord, provider);
        if (sphere.isEnabled()) {
            return sphere;
        }
        return null;
    }

    @Nullable
    public static CitySphere getSphereInt(int x, int y, int z, IDimensionInfo provider) {
        ChunkCoord coord = new ChunkCoord(provider.dimension(), x >> 4, z >> 4);
        CitySphere sphere = CitySphere.getCitySphere(coord, provider);
        if (sphere.isEnabled()) {
            double sqdist = sphere.getCenterPos().distToCenterSqr(x, y, z);
            if (sqdist <= sphere.getRadius() * sphere.getRadius()) {
                return sphere;
            }
        }
        return null;
    }

    @Nullable
    public static CitySphere getSphereInt(int x, int z, IDimensionInfo provider) {
        ChunkCoord coord = new ChunkCoord(provider.dimension(), x >> 4, z >> 4);
        CitySphere sphere = CitySphere.getCitySphere(coord, provider);
        if (sphere.isEnabled()) {
            double sqdist = sphere.getCenterPos().distToCenterSqr(x, sphere.getCenterPos().getY(), z);
            if (sqdist <= sphere.getRadius() * sphere.getRadius()) {
                return sphere;
            }
        }
        return null;
    }
}
