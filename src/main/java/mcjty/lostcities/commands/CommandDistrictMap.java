package mcjty.lostcities.commands;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import mcjty.lostcities.LostCities;
import mcjty.lostcities.setup.Registration;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.lost.BuildingInfo;
import mcjty.lostcities.worldgen.district.DistrictPlanner;
import mcjty.lostcities.worldgen.district.DistrictRules.Zone;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.loading.FMLPaths;

import mcjty.lostcities.worldgen.district.DistrictImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** 服务端单任务导出，采样只读世界生成参数，后台线程只接触封存的像素。 */
public final class CommandDistrictMap {
    private static CommandDistrictMap active;
    private final UUID requester;
    private final IDimensionInfo info;
    private final DistrictPlanner planner;
    private final int x, z, radius, side;
    private final DistrictImage image;
    private final boolean roads;
    private int next;
    private CompletableFuture<Path> writing;

    /** 命令发出时固定原点，后续玩家移动不会使图像错位。 */
    private CommandDistrictMap(ServerPlayer player, IDimensionInfo info, DistrictPlanner planner, int radius, boolean roads) {
        this.roads = roads;
        this.requester = player.getUUID();
        this.info = info;
        this.planner = planner;
        this.radius = radius;
        x = player.chunkPosition().x;
        z = player.chunkPosition().z;
        // 两侧各 radius 个区块并包含中心，每区块用 3×3 像素表示。
        side = 2 * radius + 1;
        image = new DistrictImage(side);
    }

    /** 仅允许具备二级命令权限的玩家写入固定导出目录。 */
    public static LiteralArgumentBuilder<CommandSourceStack> register(boolean roads) {
        // 半径限制为 1～128，单次最多采样 66049 个区块。
        return Commands.literal(roads ? "roadmap" : "districtmap").requires(source -> source.hasPermission(2))
                .then(Commands.argument("radius", IntegerArgumentType.integer(1, 128))
                        // 只接收玩家所在维度的任务，不能通过命令传入文件名或其他世界。
                        .executes(ctx -> {
                            var source = ctx.getSource();
                            ServerPlayer player = source.getPlayerOrException();
                            if (active != null) {
                                source.sendFailure(Component.literal("已有导图任务，请等待完成。"));
                                return 0;
                            }
                            IDimensionInfo info = Registration.LOSTCITY_FEATURE.get().getDimensionInfo(player.serverLevel());
                            DistrictPlanner planner = info == null ? null : DistrictPlanner.get(info, info.getProfile());
                            if (roads && (info == null || !info.getStreetGenerationMode().isPlanned())) {
                                source.sendFailure(Component.literal("当前维度未启用分级路网。"));
                                return 0;
                            }
                            if (!roads && planner == null) {
                                source.sendFailure(Component.literal("当前维度未启用城区分区。"));
                                return 0;
                            }
                            active = new CommandDistrictMap(player, info, planner, IntegerArgumentType.getInteger(ctx, "radius"), roads);
                            source.sendSystemMessage(Component.literal(roads
                                    ? "路网规划图生成中。橙色主干道、蓝色次干道、浅绿色支路。"
                                    : "正在分批生成城区规划图，北向上，白点表示有效中心。"));
                            return 1;
                        }));
    }

    /** 在服务端主线程轮询任务，世界切换、断线和异常均释放任务。 */
    public static void tick(MinecraftServer server) {
        CommandDistrictMap job = active;
        if (job == null) {
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(job.requester);
        if (player == null || player.serverLevel().dimension() != job.info.getType()) {
            cancel();
            return;
        }
        try {
            if (job.writing != null) {
                // 先检查完成状态再读取结果，不阻塞主线程等待磁盘。
                if (job.writing.isDone()) {
                    Path path = job.writing.join();
                    player.sendSystemMessage(Component.literal((job.roads ? "路网图" : "城区图") + "已导出到服务端 " + path));
                    cancel();
                }
            } else if (Registration.LOSTCITY_FEATURE.get().getDimensionInfo(player.serverLevel()) != job.info) {
                player.sendSystemMessage(Component.literal("维度配置已变化，本次导出已取消。"));
                cancel();
            } else {
                job.advance();
            }
        } catch (RuntimeException error) {
            LostCities.LOGGER.error("District export failed", error);
            player.sendSystemMessage(Component.literal("地图导出失败，详见服务端日志。"));
            cancel();
        }
    }

    /** 清除世界引用，已开始的独立磁盘写入可安全结束。 */
    public static void cancel() {
        active = null;
    }

    /** 每 tick 预算约 2 毫秒，单次高度采样不可抢占。 */
    private void advance() {
        long start = System.nanoTime();
        int stop = Math.min(next + 128, side * side);
        do {
            // 西北角起逐行扫描，直接使用区块坐标，负数无需转换。
            int col = next % side;
            int row = next / side;
            ChunkCoord q = new ChunkCoord(info.getType(), x - radius + col, z - radius + row);
            // 两种导图都只读规划数据，禁止请求实际区块。
            if (roads) {
                markRoad(col, row, q);
            } else {
                markDistrict(col, row, q);
            }
            next++;
        } while (next < stop && System.nanoTime() - start < 2_000_000L);
        if (next == side * side) {
            // 异步函数只捕获图像、名称和目录标识，不能持有世界。
            String prefix = (roads ? "road_" : "district_") + x + "_" + z + "_r" + radius + "_";
            writing = save(image, prefix, roads);
        }
    }

    /** 城区和特殊区作底色，普通城市边缘沿用道路生成时的邻接筛选。 */
    private void markRoad(int col, int row, ChunkCoord q) {
        if (!BuildingInfo.isCityRaw(q, info, info.getProfile())) return;
        int color = switch (BuildingInfo.previewRoad(q, info)) {
            case PRIMARY -> 0xffae56;
            case SECONDARY -> 0x4cc7df;
            case TERTIARY -> 0xb9f5cd;
            case NONE -> DistrictPlanner.areaAt(info, q) == null ? 0x415165 : 0x94603c;
        };
        image.mark(col, row, color, false);
    }

    /** 保留 V2.1 的区域配色和中心标记。 */
    private void markDistrict(int col, int row, ChunkCoord q) {
        var area = planner.area(q);
        Zone zone = area == null ? planner.zone(q) : null;
        if (area != null) {
            image.mark(col, row, area.rgb(), area.center().equals(q));
        } else if (zone != null) {
            boolean center = planner.sample(q).distance() == 0;
            image.mark(col, row, zone, center);
        }
    }

    /** 由游戏 IO 线程写入唯一文件名，禁止命令提供任意路径。 */
    private static CompletableFuture<Path> save(DistrictImage pixels, String prefix, boolean roads) {
        // 固定输出到服务端游戏目录，临时文件创建机制避免覆盖历史导出。
        return CompletableFuture.supplyAsync(() -> {
            try {
                return pixels.write(FMLPaths.GAMEDIR.get().resolve(roads ? "lostcities/roadmaps" : "lostcities/districtmaps"), prefix);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }, Util.ioPool());
    }
}
