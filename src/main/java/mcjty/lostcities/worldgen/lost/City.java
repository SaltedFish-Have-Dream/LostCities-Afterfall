package mcjty.lostcities.worldgen.lost;

import mcjty.lostcities.config.LostCityProfile;
import mcjty.lostcities.setup.Config;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.varia.TimedCache;
import mcjty.lostcities.varia.Tools;
import mcjty.lostcities.worldgen.ChunkHeightmap;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.district.DistrictPlanner;
import mcjty.lostcities.worldgen.district.DistrictRules;
import mcjty.lostcities.worldgen.district.LocalCityCenters;
import mcjty.lostcities.worldgen.lost.cityassets.*;
import mcjty.lostcities.worldgen.lost.regassets.data.PredefinedBuilding;
import mcjty.lostcities.worldgen.lost.regassets.data.PredefinedStreet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.CommonLevelAccessor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import org.apache.commons.lang3.tuple.Pair;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A city is defined as a big sphere. Buildings are where the radius is less then 70%
 */
public class City {

    record PreDefBuildingOffset(PredefinedBuilding building, int offsetX, int offsetZ) {}

    private static volatile Map<ChunkCoord, PredefinedCity> predefinedCityMap = null;
    private static volatile Map<ChunkCoord, PredefinedBuilding> predefinedBuildingMap = null;
    private static volatile Map<ChunkCoord, PredefinedStreet> predefinedStreetMap = null;

    // If cityChance == -1 then this is used to control where cities are
    private static final Map<ResourceKey<Level>, CityRarityMap> CITY_RARITY_MAP = new ConcurrentHashMap<>();
    private static final TimedCache<ChunkCoord, CityStyle> CITY_STYLE_CACHE = new TimedCache<>(Config.CACHE_CLEANUP_SECONDS::get);
    private static volatile Map<ChunkCoord, PreDefBuildingOffset> OCCUPIED_CHUNKS_BUILDING = null;
    private static volatile Map<ChunkCoord, PredefinedStreet> OCCUPIED_CHUNKS_STREET = null;

    public static synchronized void cleanCache() {
        predefinedCityMap = null;
        predefinedBuildingMap = null;
        predefinedStreetMap = null;
        CITY_RARITY_MAP.clear();
        CITY_STYLE_CACHE.clear();
        OCCUPIED_CHUNKS_BUILDING = null;
        OCCUPIED_CHUNKS_STREET = null;
    }

    public static CityRarityMap getCityRarityMap(ResourceKey<Level> level, long seed, double scale, double offset, double innerScale) {
        return CITY_RARITY_MAP.computeIfAbsent(level, k -> new CityRarityMap(seed, scale, offset, innerScale));
    }

    public static PredefinedCity getPredefinedCity(CommonLevelAccessor level, ChunkCoord coord) {
        Map<ChunkCoord, PredefinedCity> cities = predefinedCityMap;
        if (cities == null) {
            synchronized (City.class) {
                cities = predefinedCityMap;
                if (cities == null) {
                    AssetRegistries.loadPredefinedStuff(level);
                    Map<ChunkCoord, PredefinedCity> newCities = new HashMap<>();
                    for (PredefinedCity city : AssetRegistries.PREDEFINED_CITIES.getIterable()) {
                        newCities.put(new ChunkCoord(city.getDimension(), city.getChunkX(), city.getChunkZ()), city);
                    }
                    cities = Collections.unmodifiableMap(newCities);
                    predefinedCityMap = cities;
                }
            }
        }
        if (cities.isEmpty()) {
            return null;
        }
        return cities.get(coord);
    }

    public static PredefinedBuilding getPredefinedBuildingAtTopLeft(CommonLevelAccessor level, ChunkCoord coord) {
        calculateMap(level);
        return predefinedBuildingMap.get(coord);
    }

    public static PreDefBuildingOffset getPredefinedBuilding(IDimensionInfo provider, ChunkCoord coord) {
        calculateOccupied(provider);
        return OCCUPIED_CHUNKS_BUILDING.get(coord);
    }

    public static PredefinedStreet getPredefinedStreet(IDimensionInfo provider, ChunkCoord coord) {
        calculateOccupied(provider);
        return OCCUPIED_CHUNKS_STREET.get(coord);
    }

    // Return true if a chunk is occupied (by a predefined building or street)
    public static boolean isChunkOccupied(IDimensionInfo provider, ChunkCoord coord) {
        calculateOccupied(provider);
        return OCCUPIED_CHUNKS_BUILDING.containsKey(coord) || OCCUPIED_CHUNKS_STREET.containsKey(coord);
    }

    private static void calculateOccupied(IDimensionInfo provider) {
        if (OCCUPIED_CHUNKS_BUILDING != null && OCCUPIED_CHUNKS_STREET != null) {
            return;
        }
        synchronized (City.class) {
            if (OCCUPIED_CHUNKS_BUILDING == null) {
                Map<ChunkCoord, PreDefBuildingOffset> occupiedBuildings = new HashMap<>();
                calculateMap(provider.getWorld());
                for (Map.Entry<ChunkCoord, PredefinedBuilding> entry : predefinedBuildingMap.entrySet()) {
                    PredefinedBuilding pb = entry.getValue();
                    ChunkCoord root = entry.getKey();
                    if (pb.multi()) {
                        MultiBuilding building = AssetRegistries.MULTI_BUILDINGS.getOrThrow(provider.getWorld(), pb.building());
                        // Add all occupied chunkcoords for the building to the occupied set
                        for (int x = 0 ; x < building.getDimX() ; x++) {
                            for (int z = 0 ; z < building.getDimZ() ; z++) {
                                occupiedBuildings.put(root.offset(x, z), new PreDefBuildingOffset(pb, x, z));
                            }
                        }
                    } else {
                        occupiedBuildings.put(root, new PreDefBuildingOffset(pb, 0, 0));
                    }
                }
                OCCUPIED_CHUNKS_BUILDING = Collections.unmodifiableMap(occupiedBuildings);
            }
            AssetRegistries.loadPredefinedStuff(provider.getWorld());
            if (OCCUPIED_CHUNKS_STREET == null) {
                Map<ChunkCoord, PredefinedStreet> occupiedStreets = new HashMap<>();
                for (PredefinedCity city : AssetRegistries.PREDEFINED_CITIES.getIterable()) {
                    for (PredefinedStreet street : city.getPredefinedStreets()) {
                        occupiedStreets.put(new ChunkCoord(city.getDimension(),
                                city.getChunkX() + street.relChunkX(), city.getChunkZ() + street.relChunkZ()), street);
                    }
                }
                OCCUPIED_CHUNKS_STREET = Collections.unmodifiableMap(occupiedStreets);
            }
        }
    }

    private static void calculateMap(CommonLevelAccessor level) {
        if (predefinedBuildingMap != null) {
            return;
        }
        synchronized (City.class) {
            if (predefinedBuildingMap == null) {
                AssetRegistries.loadPredefinedStuff(level);
                Map<ChunkCoord, PredefinedBuilding> buildings = new HashMap<>();
                for (PredefinedCity city : AssetRegistries.PREDEFINED_CITIES.getIterable()) {
                    for (PredefinedBuilding building : city.getPredefinedBuildings()) {
                        buildings.put(new ChunkCoord(city.getDimension(),
                                city.getChunkX() + building.relChunkX(), city.getChunkZ() + building.relChunkZ()), building);
                    }
                }
                predefinedBuildingMap = Collections.unmodifiableMap(buildings);
            }
        }
    }

    public static PredefinedStreet getPredefinedStreet(CommonLevelAccessor level, ChunkCoord coord) {
        Map<ChunkCoord, PredefinedStreet> streets = predefinedStreetMap;
        if (streets == null) {
            synchronized (City.class) {
                streets = predefinedStreetMap;
                if (streets == null) {
                    AssetRegistries.loadPredefinedStuff(level);
                    Map<ChunkCoord, PredefinedStreet> newStreets = new HashMap<>();
                    for (PredefinedCity city : AssetRegistries.PREDEFINED_CITIES.getIterable()) {
                        for (PredefinedStreet street : city.getPredefinedStreets()) {
                            newStreets.put(new ChunkCoord(city.getDimension(),
                                    city.getChunkX() + street.relChunkX(), city.getChunkZ() + street.relChunkZ()), street);
                        }
                    }
                    streets = Collections.unmodifiableMap(newStreets);
                    predefinedStreetMap = streets;
                }
            }
        }
        if (streets.isEmpty()) {
            return null;
        }
        return streets.get(coord);
    }


    /** 对外只暴露实际中心，避免迁移前后的坐标同时被视作城市中心。 */
    public static boolean isCityCenter(ChunkCoord coord, IDimensionInfo provider) {
        DistrictPlanner districts = DistrictPlanner.get(provider, provider.getProfile());
        return districts != null && districts.centers() != null
                ? districts.centers().at(coord) != null : isOriginalCenter(coord, provider);
    }

    /** 仅供原始中心索引和未启用迁移的世界使用，保留原抽签序列。 */
    public static boolean isOriginalCenter(ChunkCoord coord, IDimensionInfo provider) {
        PredefinedCity city = getPredefinedCity(provider.getWorld(), coord);
        if (city != null) {
            return true;
        }
        int chunkX = coord.chunkX();
        int chunkZ = coord.chunkZ();
        Random cityCenterRandom = new Random(chunkZ * 797003437L + chunkX * 295075153L);
        if ((provider.getProfile().isSpace() || provider.getProfile().isSpheres())) {
            // @todo config
            CitySphere sphere = CitySphere.getCitySphere(coord, provider);
            if (!sphere.isEnabled()) {
                // No sphere
                return cityCenterRandom.nextDouble() < provider.getOutsideProfile().CITY_CHANCE;
            }
            if (sphere.getCenter().chunkX() == chunkX && sphere.getCenter().chunkZ() == chunkZ) {
                // This chunk is the center of a city
                return cityCenterRandom.nextDouble() < provider.getProfile().CITY_CHANCE;
            }
            return false;
        } else {
            return cityCenterRandom.nextDouble() < provider.getProfile().CITY_CHANCE;
        }
    }

    /** 对迁移后的中心沿用原址半径，单位为方块。 */
    public static float getCityRadius(ChunkCoord coord, IDimensionInfo provider) {
        DistrictPlanner districts = DistrictPlanner.get(provider, provider.getProfile());
        if (districts != null && districts.centers() != null) {
            var site = districts.centers().at(coord);
            if (site != null) return site.radius();
        }
        return originalRadius(coord, provider);
    }

    /** 静态原址半径计算，不能在网格加载时反查最终选址。 */
    public static float originalRadius(ChunkCoord coord, IDimensionInfo provider) {
        PredefinedCity city = getPredefinedCity(provider.getWorld(), coord);
        if (city != null) {
            return city.getRadius();
        }
        int chunkX = coord.chunkX();
        int chunkZ = coord.chunkZ();
        Random cityRadiusRandom = new Random(chunkZ * 100001653L + chunkX * 295075153L);
        LostCityProfile profile = provider.getProfile();
        int cityRange = profile.CITY_MAXRADIUS - profile.CITY_MINRADIUS;
        if (cityRange < 1) {
            cityRange = 1;
        }
        if (profile.isSpace() || profile.isSpheres()) {
            if (CitySphere.intersectsWithCitySphere(coord, provider)) {
                return profile.CITY_MINRADIUS + cityRadiusRandom.nextInt(cityRange);
            } else {
                return provider.getOutsideProfile().CITY_MINRADIUS + cityRadiusRandom.nextInt(provider.getOutsideProfile().CITY_MAXRADIUS - provider.getOutsideProfile().CITY_MINRADIUS);
            }
        } else {
            return profile.CITY_MINRADIUS + cityRadiusRandom.nextInt(cityRange);
        }
    }

    // Call this on a city center to get the style of that city
    public static String getCityStyleForCityCenter(ChunkCoord coord, IDimensionInfo provider) {
        PredefinedCity city = getPredefinedCity(provider.getWorld(), coord);
        if (city != null) {
            if (city.getCityStyle() != null) {
                return city.getCityStyle();
            }
            // Otherwise we chose a random city style
        }
        int chunkX = coord.chunkX();
        int chunkZ = coord.chunkZ();
        Random cityStyleForCenterRandom = new Random(chunkZ * 899809363L + chunkX * 256203221L);
        return provider.getWorldStyle().getRandomCityStyle(provider, coord, cityStyleForCenterRandom);
    }

    // Calculate the citystyle based on all surrounding cities
    public static CityStyle getCityStyle(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile) {
        return CITY_STYLE_CACHE.computeIfAbsent(coord, k -> getCityStyleInt(coord, provider, profile));
    }

    private static CityStyle getCityStyleInt(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile) {
        // 从同一入口为单栋、多区块和道路提供分区风格，未命中时完整沿用原路径。
        DistrictPlanner districts = DistrictPlanner.get(provider, profile);
        if (districts != null) {
            CityStyle selected = districts.style(coord);
            if (selected != null) {
                return selected;
            }
        }
        List<Pair<Float, String>> styles = new ArrayList<>();
        int chunkX = coord.chunkX();
        int chunkZ = coord.chunkZ();
        Random cityStyleRandom = new Random(provider.getSeed() + chunkZ * 593441843L + chunkX * 217645177L);

        if (profile.CITY_CHANCE < 0) {
            WorldGenLevel world = provider.getWorld();
            CityRarityMap rarityMap = getCityRarityMap(world.getLevel().dimension(), world.getSeed(),
                    profile.CITY_PERLIN_SCALE, profile.CITY_PERLIN_OFFSET, profile.CITY_PERLIN_INNERSCALE);
            float factor = rarityMap.getCityFactor(chunkX, chunkZ);
            if (factor < profile.CITY_STYLE_THRESHOLD) {
                styles.add(Pair.of(factor, profile.CITY_STYLE_ALTERNATIVE));
            } else {
                styles.add(Pair.of(factor, getCityStyleForCityCenter(coord, provider)));
            }
        } else if (districts != null && districts.centers() != null) {
            // 缺少分区风格时仍按最终位置和原半径抽取普通城市风格。
            districts.centers().collect(coord, (site, distance, weight) -> styles.add(Pair.of(weight,
                    weight < profile.CITY_STYLE_THRESHOLD ? profile.CITY_STYLE_ALTERNATIVE
                            : getCityStyleForCityCenter(site.pos(), provider))));
        } else {
            int offset = (profile.CITY_MAXRADIUS + 15) / 16;
            for (int cx = chunkX - offset; cx <= chunkX + offset; cx++) {
                for (int cz = chunkZ - offset; cz <= chunkZ + offset; cz++) {
                    ChunkCoord c = new ChunkCoord(provider.getType(), cx, cz);
                    if (isOriginalCenter(c, provider)) {
                        float radius = originalRadius(c, provider);
                        float sqdist = (cx * 16 - (chunkX << 4)) * (cx * 16 - (chunkX << 4)) + (cz * 16 - (chunkZ << 4)) * (cz * 16 - (chunkZ << 4));
                        if (sqdist < radius * radius) {
                            float dist = (float) Math.sqrt(sqdist);
                            float factor = (radius - dist) / radius;
                            if (factor < profile.CITY_STYLE_THRESHOLD) {
                                styles.add(Pair.of(factor, profile.CITY_STYLE_ALTERNATIVE));
                            } else {
                                styles.add(Pair.of(factor, getCityStyleForCityCenter(coord, provider)));
                            }
                        }
                    }
                }
            }
        }

        String cityStyleName;
        if (styles.isEmpty()) {
            cityStyleName = provider.getWorldStyle().getRandomCityStyle(provider, coord, cityStyleRandom);
        } else {
            Pair<Float, String> fromList = Tools.getRandomFromList(cityStyleRandom, styles, Pair::getLeft);
            if (fromList == null) {
                cityStyleName = null;
            } else {
                cityStyleName = fromList.getRight();
            }
        }
        return AssetRegistries.CITYSTYLES.get(provider.getWorld(), cityStyleName);
    }

    /** 迁移与原版分别按固定顺序累加，分区和建城判定共享同一批中心。 */
    public static float collectCenters(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile,
                                       DistrictRules.Accumulator accumulator) {
        DistrictPlanner districts = DistrictPlanner.get(provider, profile);
        if (districts != null && districts.centers() != null) {
            // 主导中心、距离和半径同时取自最终选址。
            LocalCityCenters.Visitor visitor = accumulator == null ? null : (site, distance, weight) ->
                    accumulator.accept(site.pos().chunkX(), site.pos().chunkZ(), site.radius(), distance, weight);
            return districts.centers().collect(coord, visitor);
        }
        ResourceKey<Level> type = provider.getType();
        int chunkX = coord.chunkX();
        int chunkZ = coord.chunkZ();
        float factor = 0;
        // 半径单位是方块，向上取整求候选区块范围。
        int offset = (profile.CITY_MAXRADIUS + 15) / 16;
        for (int cx = chunkX - offset; cx <= chunkX + offset; cx++) {
            for (int cz = chunkZ - offset; cz <= chunkZ + offset; cz++) {
                ChunkCoord c = new ChunkCoord(type, cx, cz);
                // 球内外预设不能互相贡献影响力。
                if (BuildingInfo.getProfile(c, provider) != profile || !isOriginalCenter(c, provider)) {
                    continue;
                }
                float radius = originalRadius(c, provider);
                // 相对坐标换算为格，负坐标与正坐标使用相同距离。
                int dx = (cx - chunkX) * 16;
                int dz = (cz - chunkZ) * 16;
                float sqdist = dx * dx + dz * dz;
                if (sqdist < radius * radius) {
                    float dist = (float) Math.sqrt(sqdist);
                    float weight = (radius - dist) / radius;
                    factor += weight;
                    // 关闭分区时不分配累加器，也不改变中心随机数。
                    if (accumulator != null) {
                        accumulator.accept(cx, cz, radius, dist, weight);
                    }
                }
            }
        }
        return factor;
    }

    /** 保持原版强制位置、地形、倍率和截断的优先级。 */
    public static float getCityFactor(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile) {
        DistrictPlanner planner = DistrictPlanner.get(provider, profile);
        return planner == null ? ordinaryFactor(coord, provider, profile) : planner.factor(coord);
    }

    /** 仅计算原版城市合力；特殊区域选址直接调用此入口，避免回到最终规划。 */
    public static float ordinaryFactor(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile) {
        // If we have a predefined building here we force a high city factor

        PredefinedBuilding predefinedBuilding = getPredefinedBuildingAtTopLeft(provider.getWorld(), coord);
        if (predefinedBuilding != null) {
            return 1.0f;
        }
        PredefinedStreet predefinedStreet = getPredefinedStreet(provider.getWorld(), coord);
        if (predefinedStreet != null) {
            return 1.0f;
        }

        predefinedBuilding = getPredefinedBuildingAtTopLeft(provider.getWorld(), coord.west());
        if (predefinedBuilding != null && predefinedBuilding.multi()) {
            return 1.0f;
        }
        predefinedBuilding = getPredefinedBuildingAtTopLeft(provider.getWorld(), coord.northWest());
        if (predefinedBuilding != null && predefinedBuilding.multi()) {
            return 1.0f;
        }
        predefinedBuilding = getPredefinedBuildingAtTopLeft(provider.getWorld(), coord.north());
        if (predefinedBuilding != null && predefinedBuilding.multi()) {
            return 1.0f;
        }

        int chunkX = coord.chunkX();
        int chunkZ = coord.chunkZ();
        float factor = 0;
        if (profile.CITY_CHANCE < 0) {
            CityRarityMap rarityMap = getCityRarityMap(provider.dimension(), provider.getSeed(),
                    profile.CITY_PERLIN_SCALE, profile.CITY_PERLIN_OFFSET, profile.CITY_PERLIN_INNERSCALE);
            factor = rarityMap.getCityFactor(chunkX, chunkZ);
        } else {
            // 重用未截断的几何合力，后续筛选仍按 LC 原逻辑执行。
            DistrictPlanner districts = DistrictPlanner.get(provider, profile);
            factor = districts == null ? collectCenters(coord, provider, profile, null) : districts.sample(coord).sum();
        }

        return applyCityFilters(coord, provider, profile, factor);
    }

    /** 普通中心与独立园区共享地形、群系、出生点距离及截断规则。 */
    public static float applyCityFilters(ChunkCoord coord, IDimensionInfo provider, LostCityProfile profile, float factor) {
        int chunkX = coord.chunkX();
        int chunkZ = coord.chunkZ();
        if (factor > 0.0001 && provider.getWorld() != null) {
            // Check if the terrain is not too low or high for building
            ChunkHeightmap heightmap = provider.getHeightmap(coord);
            if (heightmap == null) {
                return 0;
            }
            if (heightmap.getHeight() < profile.CITY_MINHEIGHT) {
                return 0;
            }
            if (heightmap.getHeight() > profile.CITY_MAXHEIGHT) {
                return 0;
            }
        }

        if (factor > 0.0001 && provider.getWorld() != null) {
            WorldStyle worldStyle = AssetRegistries.WORLDSTYLES.get(provider.getWorld(), profile.getWorldStyle());
            float multiplier = worldStyle.getCityChanceMultiplier(provider, coord);
            factor *= multiplier;
        }

        if (profile.CITY_SPAWN_DISTANCE2 > 0) {
            float dist = (float) Math.sqrt((chunkX << 4) * (chunkX << 4) + (chunkZ << 4) * (chunkZ << 4));
            double factorDist;
            if (dist <= profile.CITY_SPAWN_DISTANCE1) {
                factorDist = profile.CITY_SPAWN_MULTIPLIER1;
            } else if (dist >= profile.CITY_SPAWN_DISTANCE2) {
                factorDist = profile.CITY_SPAWN_MULTIPLIER2;
            } else {
                float f = (dist - profile.CITY_SPAWN_DISTANCE1) / (profile.CITY_SPAWN_DISTANCE2 - profile.CITY_SPAWN_DISTANCE1);
                factorDist = profile.CITY_SPAWN_MULTIPLIER1 + f * (profile.CITY_SPAWN_MULTIPLIER2 - profile.CITY_SPAWN_MULTIPLIER1);
            }
            factor *= (float) factorDist;
        }

        return Math.min(Math.max(factor, 0), 1);
    }
}
