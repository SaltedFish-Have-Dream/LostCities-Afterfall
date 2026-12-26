package mcjty.lostcities.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import mcjty.lostcities.setup.Registration;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.ChunkHeightmap;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.highway.*;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.lost.City;
import mcjty.lostcities.worldgen.district.DistrictPlanner;
import mcjty.lostcities.worldgen.district.DistrictRules;
import net.minecraft.network.chat.Component;
import java.util.Locale;
import mcjty.lostcities.worldgen.lost.CitySphere;
import mcjty.lostcities.worldgen.lost.Highway;
import mcjty.lostcities.worldgen.lost.Railway;
import mcjty.lostcities.worldgen.lost.Orientation;
import mcjty.lostcities.worldgen.street.HierarchicalBridgePlanner;
import mcjty.lostcities.worldgen.street.PlannedBridgeInfo;
import mcjty.lostcities.worldgen.street.PlannedRoadType;
import mcjty.lostcities.worldgen.street.PlannedStreetInfo;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.WorldGenLevel;

public class CommandDebug implements Command<CommandSourceStack> {

    private static final CommandDebug CMD = new CommandDebug();

    public static ArgumentBuilder<CommandSourceStack, ?> register(CommandDispatcher<CommandSourceStack> dispatcher) {
        return Commands.literal("debug")
                .requires(cs -> cs.hasPermission(0))
                .executes(CMD);
    }


    /** 输出当前位置的规划结果、朝向和多区块拼装位置，不重新抽签。 */
    @SuppressWarnings("UseOfSystemOutOrSystemErr")
    @Override
    public int run(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        BlockPos position = player.blockPosition();
        IDimensionInfo dimInfo = Registration.LOSTCITY_FEATURE.get().getDimensionInfo((WorldGenLevel) player.level());
        if (dimInfo != null) {
            ChunkCoord coord = new ChunkCoord(dimInfo.getType(), position.getX() >> 4, position.getZ() >> 4);
            BuildingInfo info = BuildingInfo.getBuildingInfo(coord, dimInfo);
            System.out.println("profile = " + info.profile.getName());
//            System.out.println("provider.hasMansion = " + info.provider.hasMansion(info.chunkX, info.chunkZ));
            System.out.println("buildingType = " + info.buildingType.getName());
            System.out.println("multiBuilding = " + (info.multiBuilding == null ? null : info.multiBuilding.getName()));
            System.out.println("floors = " + info.getNumFloors());
            System.out.println("floorsBelowGround = " + info.cellars);
            System.out.println("cityLevel = " + info.cityLevel);
            System.out.println("cityGroundLevel = " + info.getCityGroundLevel());
            System.out.println("isCity = " + info.isCity);
            System.out.println("chunkX = " + info.coord.chunkX());
            System.out.println("chunkZ = " + info.coord.chunkZ());
            System.out.println("getCityStyle() = " + BuildingInfo.getChunkCharacteristics(info.coord, info.provider).cityStyle.getName());
            System.out.println("streetType = " + info.streetType);
            PlannedStreetInfo planned = dimInfo.getStreetPlanner().getStreetInfo(info.coord.chunkX(), info.coord.chunkZ());
            System.out.println("streetGenerationMode = " + dimInfo.getStreetGenerationMode());
            System.out.println("rawPlannedRoadType = " + planned.roadType());
            System.out.println("effectivePlannedRoadType = " + info.plannedRoadType);
            System.out.println("plannedRoadConnections = N:" + planned.north() + " S:" + planned.south()
                    + " W:" + planned.west() + " E:" + planned.east());
            System.out.println("primaryBlock = " + planned.primaryBlockX() + "," + planned.primaryBlockZ());
            System.out.println("primaryBlockBounds = " + planned.primaryWestX() + "," + planned.primaryNorthZ()
                    + " -> " + planned.primaryEastX() + "," + planned.primarySouthZ());
            System.out.println("secondaryRoadsX = " + planned.secondaryRoadsX());
            System.out.println("secondaryRoadsZ = " + planned.secondaryRoadsZ());
            System.out.println("streetDensity = " + planned.density());
            System.out.println("tertiarySegment = " + planned.tertiarySegment());
            // V4.5 原始几何只含主次路，另列当前主路街区实际筛选结果。
            String branches = BuildingInfo.branchDebug(coord, dimInfo);
            if (branches != null) {
                System.out.println("tertiaryPlanning = " + branches);
            }
            System.out.println("multiBuildingStreetConflict = " + info.profile.MULTI_BUILDING_STREET_CONFLICT);
            System.out.println("multiBuildingSuppressedRoad = " + (info.rawPlannedRoadType != info.plannedRoadType
                    && info.multiBuildingPos.isMulti()));
            PlannedBridgeInfo plannedBridgeX = HierarchicalBridgePlanner.getBridgeInfo(info, Orientation.X);
            PlannedBridgeInfo plannedBridgeZ = HierarchicalBridgePlanner.getBridgeInfo(info, Orientation.Z);
            // 区分两种桥，保留主路原有日志字段。
            String bridge = info.rawPlannedRoadType == PlannedRoadType.SECONDARY
                    && dimInfo.getStreetPlanner().settings().secondaryBridgeMaxLength() > 0
                    ? "plannedSecondaryBridge" : "plannedPrimaryBridge";
            System.out.println(bridge + "X = " + plannedBridgeX);
            System.out.println(bridge + "Z = " + plannedBridgeZ);
            String finalContent = plannedBridgeX != null || plannedBridgeZ != null ? "PLANNED_BRIDGE"
                    : !info.isCity ? "NORMAL_TERRAIN"
                    : info.hasBuilding ? (info.multiBuildingPos.isMulti() ? "MULTI_BUILDING" : "BUILDING")
                    : info.isPlannedRoad() ? "PLANNED_ROAD"
                    : info.isPredefinedStreet() ? "PREDEFINED_STREET"
                    : info.isNaturalLot() ? "NATURAL_LOT"
                    : info.isHierarchicalOpen() ? (info.parkType == null ? "OPEN_LOT" : "PARK")
                    : "LEGACY_STREET_OR_PARK";
            System.out.println("finalCityContent = " + finalContent);
            var layout = info.getMultiLayout();
            if (layout != null && info.hasBuilding) {
                var pos = info.multiBuildingPos;
                String message = "多区块 " + layout.getName() + " · " + layout.rotation()
                        + " · 占地 " + pos.w() + "×" + pos.h() + " · 位置 (" + pos.x() + "," + pos.z()
                        + ") → 母版 (" + layout.sourceX(pos.x(), pos.z()) + "," + layout.sourceZ(pos.x(), pos.z())
                        + ") · 地坪 Y=" + info.getCityGroundLevel() + " · 地上 " + info.getNumFloors() + " · 地下 " + info.cellars;
                if (layout.frontage() != null) {
                    var rule = layout.template().placement();
                    var door = rule.entrance();
                    // 将指定入口换成世界区块坐标，便于从同栋任意位置寻找主入口。
                    String entry = door == null ? "整条正面" : "入口区块 ("
                            + (coord.chunkX() - pos.x() + layout.worldX(door.x(), door.z())) + ","
                            + (coord.chunkZ() - pos.z() + layout.worldZ(door.x(), door.z())) + ")";
                    message += "\n" + rule.street() + " ≥ " + rule.minRoadType() + " · " + entry
                            + " · " + rule.front() + " → " + layout.facing() + " · "
                            + (layout.frontage() == PlannedRoadType.NONE ? "未匹配，保留原址" : "临街 " + layout.frontage());
                }
                System.out.println(message);
                context.getSource().sendSystemMessage(Component.literal(message));
            }
            var placement = info.getSinglePlacement();
            if (placement != null) {
                var rule = placement.rule();
                String message;
                if (rule == null) {
                    message = "单栋候选无有效权重，保留空地 · 邻路 " + placement.strongest();
                } else {
                    Direction front = Direction.valueOf(rule.front().name());
                    Direction facing = placement.rotation().getMcRotation().rotate(front);
                    // 只显示选址时记录的道路，无需重新访问相邻区块。
                    String reason = placement.strongest().compareTo(rule.minRoadType()) < 0 ? "无合格道路，随机定向" : "朝向道路";
                    message = "单栋 " + info.buildingType.getName() + " · " + rule.street() + " ≥ " + rule.minRoadType()
                            + " · 邻路 " + placement.strongest() + " · " + front + " → " + facing
                            + " · " + placement.rotation() + " · " + reason;
                }
                System.out.println(message);
                context.getSource().sendSystemMessage(Component.literal(message));
            }
            // 只输出当前区块的归属，不向普通玩家泄露世界种子。
            DistrictPlanner planner = DistrictPlanner.get(dimInfo, info.profile);
            if (planner != null) {
                var s = planner.sample(coord);
                var zone = planner.zone(coord);
                var area = planner.area(coord);
                String details = String.format(Locale.ROOT,
                        "城区 %s · %s [%d,%d] · 普通中心 %s R=%.0f d=%.1f u=%s M=%.3f S=%.3f N=%d F=%.3f%n"
                                + "基础 %s · 郊区抑制 %s · 气候 %s · 规划风格 %s · 实际风格 %s · %s",
                        area != null ? "特殊区域" : zone == null ? "非分区地块" : zone.label, dimInfo.getType().location(), coord.chunkX(), coord.chunkZ(),
                        s.count() == 0 ? "-" : "(" + s.cx() + "," + s.cz() + ")", s.radius(), s.distance(),
                        s.count() == 0 ? "-" : String.format(Locale.ROOT, "%.3f", s.ratio()),
                        s.maximum(), s.sum(), s.count(), City.getCityFactor(coord, dimInfo, info.profile),
                        s.base() == null ? "-" : s.base().label, zone != null && s.suppressed(), planner.climate(coord),
                        City.getCityStyle(coord, dimInfo, info.profile).getName(), info.getCityStyle().getName(), finalContent);
                details += "\n区域 " + planner.zoneId(coord) + " · 特质 " + planner.traits(coord);
                // 调试可直接核对原址、新址及降级前后的用途，不参与选址决策。
                if (s.count() > 0 && planner.centers() != null) {
                    var site = planner.centers().at(new ChunkCoord(coord.dimension(), s.cx(), s.cz()));
                    if (site != null) {
                        details += "\n主导中心原址 (" + site.origin().chunkX() + "," + site.origin().chunkZ()
                                + ") → (" + s.cx() + "," + s.cz() + ")";
                    }
                }
                if (zone != null && zone != s.zone()) {
                    // 区分邻接住宅、孤立郊区与关闭分级时的统一降级。
                    String reason = !planner.suburbanFragments() ? "统一降为住宅"
                            : zone == DistrictRules.Zone.SUBURB ? "未与住宅区共边，仅限单体" : "与住宅区共边";
                    details += "\n小片区不足 16 区块，无有效中心和完整 3×3 地块，" + reason
                            + " · " + s.zone().label + " → " + zone.label;
                }
                if (area != null) {
                    details += " · 园区中心 (" + area.center().chunkX() + "," + area.center().chunkZ()
                            + ") · 基础半径 " + area.radius() + " 格 · 城外独立选址";
                }
                System.out.println(details);
                context.getSource().sendSystemMessage(Component.literal(details));
            }
            System.out.println("ruinHeight = " + info.ruinHeight);
            System.out.println("tunnel0 = " + info.isTunnel(0));
            System.out.println("tunnel1 = " + info.isTunnel(1));
            System.out.println("getHighwayXLevel() = " + info.getHighwayXLevel());
            System.out.println("getHighwayZLevel() = " + info.getHighwayZLevel());
            System.out.println("highwayGenerationMode = " + dimInfo.getHighwayGenerationMode());
            HighwayInfo highwayInfo = Highway.getHighwayInfo(info.coord, dimInfo, info.profile);
            System.out.println("highwayClassification = " + highwayInfo.classification());
            System.out.println("highwayRouteHits = " + highwayInfo.routeHits());
            switch (dimInfo.getHighwayGenerationMode()) {
                case LEGACY -> System.out.println("legacyHighwayResult = X:" + highwayInfo.xLevel() + " Z:" + highwayInfo.zLevel());
                case INTERCITY_NETWORK_V1 -> dumpHighwayNetworkDebug(dimInfo, info, highwayInfo);
            }

            float reldist = CitySphere.getRelativeDistanceToCityCenter(info.coord, dimInfo);
            System.out.println("reldist = " + reldist);

            Railway.RailChunkInfo railInfo = Railway.getRailChunkType(info.coord, info.provider, info.profile);
            System.out.println("railInfo.getType() = " + railInfo.getType());
            System.out.println("railInfo.getLevel() = " + railInfo.getLevel());
            System.out.println("railInfo.getDirection() = " + railInfo.getDirection());
            System.out.println("railInfo.getRails() = " + railInfo.getRails());

            CitySphere sphere = CitySphere.getCitySphere(info.coord, dimInfo);
            System.out.println("sphere.cityCenter = " + sphere.getCenter());
            System.out.println("sphere.isEnabled() = " + sphere.isEnabled());
            System.out.println("sphere.radius = " + sphere.getRadius());

            int explosions = info.getExplosions().size();
            System.out.println("explosions = " + explosions);

            ChunkHeightmap heightmap = dimInfo.getFeature().getHeightmap(info.coord, (WorldGenLevel) player.level());
            System.out.println("Chunk height (heightmap): " + heightmap.getHeight());

            System.out.println("dimInfo.getProfile().BUILDING_MINFLOORS = " + dimInfo.getProfile().BUILDING_MINFLOORS);
            System.out.println("dimInfo.getProfile().BUILDING_MAXFLOORS = " + dimInfo.getProfile().BUILDING_MAXFLOORS);
            System.out.println("dimInfo.getProfile().CITY_CHANCE = " + dimInfo.getProfile().CITY_CHANCE);
            System.out.println("info.isOcean() = " + info.isOcean());
        }
        return 0;
    }

    @SuppressWarnings("UseOfSystemOutOrSystemErr")
    private static void dumpHighwayNetworkDebug(IDimensionInfo dimInfo, BuildingInfo info, HighwayInfo highwayInfo) {
        IntercityHighwayPlanner planner = dimInfo.getHighwayPlanner();
        HubKey cell = planner.getPlanningCell(info.coord.chunkX(), info.coord.chunkZ());
        System.out.println("highwayPlanningCell = " + cell);
        System.out.println("highwayPlannerSettings = " + planner.settings());
        System.out.println("highwayCurrentCellHub = " + planner.getHub(cell).orElse(null));
        System.out.println("highwayNearbyHubs = " + planner.getNearbyHubs(info.coord.chunkX(), info.coord.chunkZ()));
        if (planner.getHub(cell).isPresent()) {
            System.out.println("highwayCandidateConnections = " + planner.getConnectionCandidates(cell));
            System.out.println("highwaySelectedNeighbours = " + planner.getSelectedNeighbours(cell));
            System.out.println("highwayAcceptedConnections = " + planner.getAcceptedConnections(cell));
            System.out.println("highwayMaximumDegree = " + planner.settings().maximumConnectionsPerHub());
            for (var connection : planner.getAcceptedConnections(cell)) {
                HighwayRoute route = planner.getRoute(connection).orElseThrow();
                System.out.println("highwayAcceptedRoute = owner:" + route.key().owner()
                        + " shape:" + route.shape() + " length:" + route.routeLength()
                        + " level:" + route.highwayLevel() + " penalty:" + route.cityPenalty()
                        + " segments:" + route.segments());
            }
        }
        System.out.println("highwayCurrentChunkOnRoute = " + highwayInfo.hasHighway());
        System.out.println("highwayPlannerCacheStats = " + planner.getCacheStats());

        HighwayPlanningService service = dimInfo.getHighwayPlanningService();
        System.out.println("highwayPlannerService = " + service.getParallelismStats());
    }
}
