package mcjty.lostcities.commands;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import mcjty.lostcities.LostCities;
import mcjty.lostcities.setup.Registration;
import mcjty.lostcities.varia.ChunkCoord;
import mcjty.lostcities.worldgen.IDimensionInfo;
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
    private int next;
    private CompletableFuture<Path> writing;

    /** 命令发出时固定原点，后续玩家移动不会使图像错位。 */
    private CommandDistrictMap(ServerPlayer player, IDimensionInfo info, DistrictPlanner planner, int radius) {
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
    public static LiteralArgumentBuilder<CommandSourceStack> register() {
        // 半径限制为 1～128，单次最多采样 66049 个区块。
        return Commands.literal("districtmap").requires(source -> source.hasPermission(2))
                .then(Commands.argument("radius", IntegerArgumentType.integer(1, 128))
                        // 只接收玩家所在维度的任务，不能通过命令传入文件名或其他世界。
                        .executes(ctx -> {
                            var source = ctx.getSource();
                            ServerPlayer player = source.getPlayerOrException();
                            if (active != null) {
                                source.sendFailure(Component.literal("已有城区导出任务，请等待完成。"));
                                return 0;
                            }
                            IDimensionInfo info = Registration.LOSTCITY_FEATURE.get().getDimensionInfo(player.serverLevel());
                            DistrictPlanner planner = info == null ? null : DistrictPlanner.get(info, info.getProfile());
                            if (planner == null) {
                                source.sendFailure(Component.literal("当前维度未启用城区分区。"));
                                return 0;
                            }
                            active = new CommandDistrictMap(player, info, planner, IntegerArgumentType.getInteger(ctx, "radius"));
                            source.sendSystemMessage(Component.literal("正在分批生成城区规划图，北向上，白点表示有效中心。"));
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
                    player.sendSystemMessage(Component.literal("城区图已导出到服务端 " + path));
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
            player.sendSystemMessage(Component.literal("城区图导出失败，详见服务端日志。"));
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
            // 只查中心、地形和群系，不请求区块或实例化建筑与路网。
            var area = planner.area(q);
            Zone zone = area == null ? planner.zone(q) : null;
            if (area != null) {
                image.mark(col, row, area.rgb(), area.center().equals(q));
            } else if (zone != null) {
                boolean center = planner.sample(q).distance() == 0;
                image.mark(col, row, zone, center);
            }
            next++;
        } while (next < stop && System.nanoTime() - start < 2_000_000L);
        if (next == side * side) {
            // 异步函数只捕获已完成的图像与名称，不能持有世界。
            writing = save(image, "district_" + x + "_" + z + "_r" + radius + "_");
        }
    }

    /** 由游戏 IO 线程写入唯一文件名，禁止命令提供任意路径。 */
    private static CompletableFuture<Path> save(DistrictImage pixels, String prefix) {
        // 固定输出到服务端游戏目录，临时文件创建机制避免覆盖历史导出。
        return CompletableFuture.supplyAsync(() -> {
            try {
                return pixels.write(FMLPaths.GAMEDIR.get().resolve("lostcities/districtmaps"), prefix);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }, Util.ioPool());
    }
}
