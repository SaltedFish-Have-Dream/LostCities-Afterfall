package mcjty.lostcities.worldgen.lost.regassets.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import mcjty.lostcities.worldgen.street.PlannedRoadType;
import mcjty.lostcities.worldgen.street.RoadDirection;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** 自然建筑的模板正面、临街约束和最低道路等级。组合楼可指定母版入口子块。 */
public record BuildingPlacement(RoadDirection front, Street street, PlannedRoadType minRoadType, @Nullable Entrance entrance) {
    public enum Street { NONE, PREFERRED, REQUIRED }

    /** 单栋以及未指定具体入口的多区块建筑沿用整条正面判定。 */
    public BuildingPlacement(RoadDirection front, Street street, PlannedRoadType minRoadType) {
        this(front, street, minRoadType, null);
    }

    /** 入口坐标相对未旋转母版的西北角。拒绝小数和缺失字段，避免误选相邻子块。 */
    public record Entrance(int x, int z) {
        private static final Codec<Entrance> CODEC = Codec.unboundedMap(Codec.STRING, Codec.DOUBLE)
                .comapFlatMap(Entrance::parse, Entrance::fields);

        /** 两个坐标都必须是非负整数。 */
        private static DataResult<Entrance> parse(Map<String, Double> fields) {
            Double x = fields.get("x");
            Double z = fields.get("z");
            if (fields.size() != 2 || x == null || z == null || x < 0 || z < 0 || x != x.intValue() || z != z.intValue()) {
                return DataResult.error(() -> "placement.entrance requires non-negative integer x and z");
            }
            return DataResult.success(new Entrance(x.intValue(), z.intValue()));
        }

        /** 回写母版坐标，避免将已旋转的偏移写入数据包。 */
        private Map<String, Double> fields() {
            return Map.of("x", (double) x, "z", (double) z);
        }
    }

    public static final BuildingPlacement DEFAULT =
            new BuildingPlacement(RoadDirection.NORTH, Street.NONE, PlannedRoadType.TERTIARY);
    private static final Set<String> KEYS = Set.of("front", "street", "minRoadType");
    private static final Codec<Map<String, String>> FIELDS = Codec.unboundedMap(Codec.STRING, Codec.STRING);

    // DFU 6 的普通可选字段会吞掉无效值。显式区分缺少配置和有配置但解析失败。
    public static final MapCodec<BuildingPlacement> FIELD = new PlacementField(false);
    public static final MapCodec<BuildingPlacement> MULTI_FIELD = new PlacementField(true);

    /** 单栋仍拒绝 entrance，多区块先解析入口，再共用原有字段的严格校验。 */
    private static final class PlacementField extends MapCodec<BuildingPlacement> {
        private final boolean multi;

        /** 区分单栋和组合楼资源的字段范围。 */
        private PlacementField(boolean multi) {
            this.multi = multi;
        }

        /** 向注册表声明唯一的外层键。 */
        @Override
        public <T> Stream<T> keys(DynamicOps<T> ops) {
            return Stream.of(ops.createString("placement"));
        }

        /** 缺省时保持旧建筑行为，填写的规则必须完整通过校验。 */
        @Override
        public <T> DataResult<BuildingPlacement> decode(DynamicOps<T> ops, MapLike<T> input) {
            T value = input.get("placement");
            if (value == null) return DataResult.success(DEFAULT);
            if (multi) {
                MapLike<T> fields = ops.getMap(value).result().orElse(null);
                T entrance = fields == null ? null : fields.get("entrance");
                if (entrance != null) {
                    // 入口解析失败必须让整条规则失败，不能悄悄退回整面临街。
                    return Entrance.CODEC.parse(ops, entrance).flatMap(tile ->
                            FIELDS.parse(ops, ops.remove(value, "entrance")).flatMap(BuildingPlacement::parse)
                                    .map(rule -> new BuildingPlacement(rule.front, rule.street, rule.minRoadType, tile)));
                }
            }
            return FIELDS.parse(ops, value).flatMap(BuildingPlacement::parse);
        }

        /** 原有模板回写时无需追加默认字段。 */
        @Override
        public <T> RecordBuilder<T> encode(BuildingPlacement rule, DynamicOps<T> ops, RecordBuilder<T> prefix) {
            if (rule.equals(DEFAULT)) return prefix;
            Map<String, String> values = Map.of("front", rule.front.name().toLowerCase(Locale.ROOT),
                    "street", rule.street.name().toLowerCase(Locale.ROOT),
                    "minRoadType", rule.minRoadType.name().toLowerCase(Locale.ROOT));
            DataResult<T> encoded = FIELDS.encodeStart(ops, values);
            if (multi && rule.entrance != null) {
                // 只有明确设置了入口时才写入子对象。
                encoded = encoded.flatMap(map -> Entrance.CODEC.encodeStart(ops, rule.entrance)
                        .flatMap(tile -> ops.mergeToMap(map, ops.createString("entrance"), tile)));
            }
            return prefix.add("placement", encoded);
        }
    }

    /** 拒绝拼写错误和无道路等级，防止强制临街误降级。 */
    private static DataResult<BuildingPlacement> parse(Map<String, String> values) {
        if (!KEYS.containsAll(values.keySet())) {
            // 仅在构造错误报告时拼接有问题的键，提示资源作者检查大小写。
            return DataResult.error(() -> "Unknown placement field in " + values.keySet());
        }
        try {
            RoadDirection front = RoadDirection.valueOf(values.getOrDefault("front", "north").toUpperCase(Locale.ROOT));
            Street street = Street.valueOf(values.getOrDefault("street", "none").toUpperCase(Locale.ROOT));
            PlannedRoadType min = PlannedRoadType.valueOf(values.getOrDefault("minRoadType", "tertiary").toUpperCase(Locale.ROOT));
            if (min == PlannedRoadType.NONE) {
                // NONE 仅用于内部表示无道路，不能作为临街门槛。
                return DataResult.error(() -> "placement.minRoadType must be primary, secondary or tertiary");
            }
            return DataResult.success(new BuildingPlacement(front, street, min));
        } catch (IllegalArgumentException ex) {
            // 由数据包加载器附加文件路径，并保留具体枚举错误。
            return DataResult.error(() -> "Invalid building placement " + values + " (" + ex.getMessage() + ")");
        }
    }
}
