package mcjty.lostcities.worldgen.district;

import java.util.Random;

/** 纯几何计算。坐标按区块计，半径与距离按方块计。 */
public final class DistrictRules {
    public enum Zone {
        CORE("core", "商业核心", 0xe54b45),
        DENSE("dense", "高密度城区", 0x9d65d9),
        RESIDENTIAL("residential", "普通城区", 0xffcf54),
        SUBURB("suburb", "郊区", 0x57b378),
        INDUSTRIAL("industrial", "工业仓储区", 0xa66a41);

        public final String key;
        public final String label;
        public final int rgb;

        /** 统一数据包键、调试名称和地图颜色。 */
        Zone(String key, String label, int rgb) {
            this.key = key;
            this.label = label;
            this.rgb = rgb;
        }

        /** 工业楼的整栋占地必须避开内两圈。 */
        public boolean protectedArea() {
            return this == CORE || this == DENSE;
        }
    }

    /** 保存原始合力和主导中心，便于原版建城筛选与调试复用。 */
    public record Sample(int cx, int cz, float radius, float distance, float maximum, float sum,
                         int count, Zone base, Zone zone, boolean suppressed) {
        /** 仅在有主导中心时计算相对半径。 */
        public double ratio() {
            return radius == 0 ? Double.NaN : (double) distance / radius;
        }
    }

    private final long salt;
    private final double core, dense, residential, threshold;
    private final int minCenters;
    private final double chance, inner, outer, minAngle, maxAngle;
    private final double residentialSquared, areaShift;

    // 双角相位按 64 个方向等分。只在类初始化时计算三角函数。
    private static final double[] COS = new double[64];
    static {
        for (int i = 0; i < COS.length; i++) COS[i] = StrictMath.cos(i * Math.PI / 32);
    }

    /** 复制加载时校验过的配置，不保留可变注册表对象。 */
    public DistrictRules(long salt, double core, double dense, double residential, int minCenters,
                         double threshold, double chance, double inner, double outer, double minAngle, double maxAngle) {
        this(salt, core, dense, residential, minCenters, threshold, chance, inner, outer, minAngle, maxAngle, 0);
    }

    public DistrictRules(long salt, double core, double dense, double residential, int minCenters,
                         double threshold, double chance, double inner, double outer, double minAngle, double maxAngle,
                         double suburbRedistribution) {
        this.salt = salt;
        this.core = core;
        this.dense = dense;
        this.residential = residential;
        this.minCenters = minCenters;
        this.threshold = threshold;
        this.chance = chance;
        this.inner = inner;
        this.outer = outer;
        this.minAngle = minAngle;
        this.maxAngle = maxAngle;
        residentialSquared = residential * residential;
        // 对称地增减扇形面积。分界始终在高密度圈和城市半径之间。
        areaShift = suburbRedistribution * Math.min(residentialSquared - dense * dense, 1 - residentialSquared);
    }

    /** 对中心坐标混合种子，确保平局顺序与查询点和遍历方向无关。 */
    private long rank(int x, int z) {
        // 低位以无符号方式拼接，避免负 Z 覆盖 X。
        long value = salt ^ ((long) x << 32) ^ Integer.toUnsignedLong(z);
        // 使用 SplitMix64 的终混步骤，打散相邻坐标。
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    /** 每次查询独占累加器，完成后只发布不可变样本。 */
    public final class Accumulator {
        private int cx, cz, count;
        private float radius, distance, maximum;

        /** 创建一个空的单区块统计对象。 */
        public Accumulator() {
        }

        /** 只接收 LC 已筛选的正贡献，总和由 LC 按原浮点顺序计算。 */
        public void accept(int x, int z, float r, float d, float weight) {
            count++;
            // 等权时才需要计算中心优先级，且不消耗世界生成随机序列。
            if (weight > maximum || (weight == maximum && rank(x, z) < rank(cx, cz))) {
                cx = x;
                cz = z;
                radius = r;
                distance = d;
                maximum = weight;
            }
        }

        /** 从主导中心向外分圈，郊区合力修正后再检查工业扇区。 */
        public Sample finish(int x, int z, float sum) {
            if (count == 0) {
                return new Sample(0, 0, 0, 0, 0, sum, 0, null, null, false);
            }
            // 分界点归入外圈，避免用 1 - maximum 再次舍入。
            double u = (double) distance / radius;
            Zone base = u < core ? Zone.CORE : u < dense ? Zone.DENSE :
                    isSuburb(x, z, u, sum) ? Zone.SUBURB : Zone.RESIDENTIAL;
            // 合力只能提升郊区，不能制造新的核心。
            boolean suppressed = base == Zone.SUBURB && count >= minCenters && sum >= threshold;
            Zone zone = suppressed ? Zone.RESIDENTIAL : base;
            // 只检查主导中心，避免弱中心侵占核心。
            if (!zone.protectedArea() && u >= inner && u < outer && inSector(x - cx, z - cz, rank(cx, cz))) {
                zone = Zone.INDUSTRIAL;
            }
            return new Sample(cx, cz, radius, distance, maximum, sum, count, base, zone, suppressed);
        }

        /** C2 只重分配外两圈。合力和中心归属仍由原始扫描决定。 */
        private boolean isSuburb(int x, int z, double u, float sum) {
            if (areaShift == 0) return u >= residential;
            double delta = u * u - residentialSquared;
            if (Math.abs(delta) > areaShift) return delta > 0;

            // 其他中心的贡献达到原分界处的单中心影响力时，完全沿用原分界。
            double overlap = (sum - maximum) / (1 - residential);
            if (overlap >= 1) return u >= residential;
            int phase = (int) (rank(cx, cz) >>> 58);
            double dx = x - cx, dz = z - cz;
            // cos(2θ - phase) 在正交方向取相反值，单中心完整圆盘上面积变化相抵。
            double direction = ((dx * dx - dz * dz) * COS[phase] + 2 * dx * dz * COS[(16 - phase) & 63])
                    / (dx * dx + dz * dz);
            return delta >= areaShift * (1 - overlap * overlap) * direction;
        }
    }

    /** 中心共享扇区方向，以正 X 为零度，向正 Z 旋转。 */
    private boolean inSector(int dx, int dz, long center) {
        // 使用专用盐，工业扇区变化不影响 LC 建筑抽取。
        Random random = new Random(center ^ 0x66b6285ee6ad41c5L);
        if (random.nextDouble() >= chance) {
            return false;
        }
        double heading = random.nextDouble() * 360;
        double width = minAngle + random.nextDouble() * (maxAngle - minAngle);
        // 跨过零度时仍取最短角差。
        double delta = Math.IEEEremainder(Math.toDegrees(Math.atan2(dz, dx)) - heading, 360);
        return Math.abs(delta) <= width / 2;
    }
}
