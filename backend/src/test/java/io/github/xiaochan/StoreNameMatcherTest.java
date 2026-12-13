package io.github.xiaochan;

import io.github.xiaocan.util.StoreNameMatcher;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 名称对齐算法的行为契约测试。
 * <p>
 * 这组测试守的是"钱算得对不对"：只要不同品牌的店被误判成同一家，
 * 叠加比价就会把 A 店的返现比例算到 B 店头上，产生凭空的"0元免单"。
 */
public class StoreNameMatcherTest {

    private static final double THRESHOLD = 0.65;

    // ==================== 1. 基础行为 ====================

    @Test
    public void testSameStoreMatching() {
        // 标点符号与前后缀差异
        String name1 = "塔斯汀·中国汉堡(五道口店)";
        String name2 = "塔斯汀中国汉堡（五道口店）";
        double sim1 = StoreNameMatcher.calculateSimilarity(name1, name2);
        Assertions.assertTrue(sim1 >= 0.8, "应高相似度匹配，实际 sim=" + sim1);
        Assertions.assertTrue(StoreNameMatcher.isSameStore(name1, name2, 200.0));

        // 英文品牌与中文品牌混合
        String name3 = "库迪咖啡(保利中环店)";
        String name4 = "COTTI COFFEE 库迪咖啡(保利中环店)";
        double sim2 = StoreNameMatcher.calculateSimilarity(name3, name4);
        Assertions.assertTrue(sim2 >= THRESHOLD, "应包含匹配，实际 sim=" + sim2);
        Assertions.assertTrue(StoreNameMatcher.isSameStore(name3, name4, 300.0));

        // 完全不同的店铺
        Assertions.assertFalse(StoreNameMatcher.isSameStore("蜜雪冰城(学清路店)", "星巴克咖啡(学清路店)", 100.0));
    }

    // ==================== 2. 分店判定（原有契约，必须保持） ====================

    @Test
    @DisplayName("同品牌同商圈不同叫法 → 可对齐")
    public void testSameLandmarkBranchNotConflict() {
        String a = "塔斯汀·中国汉堡(万达广场店)";
        String b = "塔斯汀中国汉堡(海陵万达店)";
        Assertions.assertFalse(StoreNameMatcher.hasConflictingBranch(a, b));
        double sim = StoreNameMatcher.calculateSimilarity(a, b);
        Assertions.assertTrue(sim >= THRESHOLD, "同商圈同品牌应能匹配（sim=" + sim + "）");
    }

    @Test
    @DisplayName("同品牌不同分店 → 必须判为不同店")
    public void testDifferentDistrictBranchConflict() {
        Assertions.assertTrue(StoreNameMatcher.hasConflictingBranch("塔斯汀(海陵店)", "塔斯汀(惠山店)"));
        double sim = StoreNameMatcher.calculateSimilarity("塔斯汀(海陵店)", "塔斯汀(惠山店)");
        Assertions.assertEquals(0.0, sim, "不同区域分店应冲突");
    }

    @Test
    public void testVariousLandmarkBranches() {
        Assertions.assertFalse(StoreNameMatcher.hasConflictingBranch(
                "肯德基(金鹰购物中心店)", "肯德基(金鹰广场店)"));
        Assertions.assertFalse(StoreNameMatcher.hasConflictingBranch(
                "必胜客(吾悦广场店)", "必胜客(海陵吾悦店)"));
        Assertions.assertTrue(StoreNameMatcher.hasConflictingBranch(
                "麦当劳(万达广场店)", "麦当劳(银泰百货店)"));
    }

    // ==================== 3. 假阳性回归（本轮修复的核心） ====================

    /**
     * 旧算法把这两家判成 1.0，直接导致「蜀渝拌」的 31.5% 比例被算到「万香渝」头上，
     * 得出净付 4.81 元的假优惠。
     */
    @Test
    @DisplayName("回归：不同品牌 + 同商圈（同品类后缀）绝不可判为同店")
    public void testDifferentBrandSameMallMustNotMatch() {
        String[][] badPairs = {
                {"万香渝·重庆凉拌菜（惠山万达店）", "蜀渝拌·重庆凉拌菜（惠山万达店）"},
                {"这家炒菜巨好吃·炒范（惠山万达店）", "左撇子十年炒饭·炒面·炒河粉(惠山万达店)"},
                {"主厨轻食·沙拉（惠山万达店）", "嘎嘎香东北老饭盒（惠山万达店）"},
                {"切果NOW!（惠山万达店）", "茉沏(惠山万达店)"},
                {"蜜雪冰城（百大春城店）", "茶百道（无锡华惠路店）"},
                {"张亮麻辣烫（城中城店）", "台北阿公便当（自选便当）"},
        };
        for (String[] pair : badPairs) {
            double sim = StoreNameMatcher.calculateSimilarity(pair[0], pair[1]);
            Assertions.assertTrue(sim < THRESHOLD,
                    "不同品牌不应匹配: [" + pair[0] + "] vs [" + pair[1] + "] sim=" + sim);
        }
    }

    @Test
    @DisplayName("回归：同品牌跨平台同名/近名 → 必须匹配")
    public void testSameBrandCrossPlatformMustMatch() {
        String[][] goodPairs = {
                // 小蚕 与 歪麦 对同一家店的写法完全一致
                {"万香渝·重庆凉拌菜（惠山万达店）", "万香渝·重庆凉拌菜（惠山万达店）"},
                {"这家炒菜巨好吃·炒范（惠山万达店）", "这家炒菜巨好吃·炒范（惠山万达店）"},
                // 半角/全角括号差异
                {"蜀渝拌·重庆凉拌菜（惠山万达店）", "蜀渝拌·重庆凉拌菜(惠山万达店)"},
                // 一方带分店、一方不带
                {"万香渝·重庆凉拌菜（惠山万达店）", "万香渝·重庆凉拌菜"},
                {"汪家大小姐·鲜炖燕窝·滋补炖品(惠山万达店)", "汪家大小姐·鲜炖燕窝·滋补炖品"},
                // 品牌名在主名前后的写法差异
                {"鲜潮果品.橙小狐(惠山区店)", "橙小狐鲜潮果品(惠山区店)"},
                // 分店描述更具体
                {"1点点（惠山万达店）", "1点点（无锡惠山万达店）"},
        };
        for (String[] pair : goodPairs) {
            double sim = StoreNameMatcher.calculateSimilarity(pair[0], pair[1]);
            Assertions.assertTrue(sim >= THRESHOLD,
                    "同品牌应匹配: [" + pair[0] + "] vs [" + pair[1] + "] sim=" + sim);
        }
    }

    @Test
    @DisplayName("回归：同品牌不同分店（跨城市/跨区）必须判为不同店")
    public void testSameBrandDifferentBranchStillConflicts() {
        String[][] conflictPairs = {
                {"这家炒菜巨好吃·炒范（惠山万达店）", "这家炒菜·炒范（无锡店）"},
                {"这家炒菜巨好吃·炒范（惠山万达店）", "这家炒菜巨好吃·炒范（锡山店）"},
                {"塔斯汀·中国汉堡（无锡惠山万达店）", "塔斯汀(海陵店)"},
        };
        for (String[] pair : conflictPairs) {
            double sim = StoreNameMatcher.calculateSimilarity(pair[0], pair[1]);
            Assertions.assertEquals(0.0, sim,
                    "不同分店应为 0: [" + pair[0] + "] vs [" + pair[1] + "] sim=" + sim);
        }
    }

    @Test
    @DisplayName("相似度必须始终落在 [0,1]，且对称")
    public void testScoreBoundsAndSymmetry() {
        String[] names = {
                "万香渝·重庆凉拌菜（惠山万达店）", "蜀渝拌·重庆凉拌菜（惠山万达店）",
                "塔斯汀·中国汉堡(万达广场店)", "塔斯汀(海陵店)", "老香港炸鸡·朴东杰古法炸制(阳光100店)",
                "蜜雪冰城（百大春城店）", "1点点（惠山万达店）", "切果NOW!（惠山万达店）",
        };
        for (String a : names) {
            for (String b : names) {
                double ab = StoreNameMatcher.calculateSimilarity(a, b);
                double ba = StoreNameMatcher.calculateSimilarity(b, a);
                Assertions.assertTrue(ab >= 0.0 && ab <= 1.0, "越界: " + a + " vs " + b + " = " + ab);
                Assertions.assertEquals(ab, ba, 1e-9, "应对称: " + a + " vs " + b);
            }
        }
    }

    @Test
    @DisplayName("空值/纯符号名称不得抛出异常")
    public void testBlankSafety() {
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(null, "万香渝"));
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity("", "万香渝"));
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity("（惠山万达店）", "（惠山万达店）"));
        Assertions.assertFalse(StoreNameMatcher.hasConflictingBranch(null, null));
    }

    // ==================== 4. 噪声词侵蚀与短名巧合（2026-09-26 假阳性回归） ====================

    /**
     * cleanName 旧实现把"汉堡王"侵蚀成"王"，与"王记XX"在包含判定下误配。
     * 修复后噪声词只剥末尾且至少保留 2 字符，品牌主体不再被吃掉。
     */
    @Test
    @DisplayName("回归：品牌名含品类词时不得被噪声词侵蚀（汉堡王≠王记）")
    public void testNoiseWordMustNotErodeBrand() {
        // 品牌主体"汉堡王"不再退化为"王"
        Assertions.assertEquals("汉堡王", StoreNameMatcher.cleanName("汉堡王"));
        Assertions.assertEquals("汉堡王", StoreNameMatcher.cleanName("汉堡王·中国汉堡"));
        // 侵蚀路径整条关闭：两家不同品牌不得配对
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(
                "汉堡王(惠山万达店)", "王记大排档(惠山万达店)"));
        // 品类词作为后缀时仍应正常剥离（剥离功能本身不能丢）
        Assertions.assertEquals("塔斯汀", StoreNameMatcher.cleanName("塔斯汀·中国汉堡"));
        Assertions.assertEquals("库迪", StoreNameMatcher.cleanName("库迪咖啡"));
    }

    /**
     * 短名品牌靠公共前缀/字符集巧合就能凑到阈值以上（旧实现"塔斯汀 vs 塔斯丁堡"
     * 因 lcp=2/3 被判 0.75）。前缀路径已删除、Jaccard 加长度护栏后都必须为 0。
     */
    @Test
    @DisplayName("回归：短名品牌前缀/重排巧合不得判为同店")
    public void testShortBrandPrefixCoincidenceMustNotMatch() {
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(
                "塔斯汀(惠山万达店)", "塔斯丁堡(惠山万达店)"));
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(
                "蜜雪冰城(百大春城店)", "蜜雪冰域(百大春城店)"));
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(
                "王国烧烤(中山路店)", "国王烧烤(中山路店)"));
    }

    /**
     * 单字符品牌被"包含"毫无区分度，不得触发包含路径的 0.85。
     */
    @Test
    @DisplayName("回归：单字符品牌不得走包含判定")
    public void testSingleCharBrandMustNotMatchByContains() {
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity("王", "王记凉皮"));
    }

    /**
     * 线上事故回归（2026-09-26）：「塔斯汀(无锡市惠山区堰桥街店)」的满返被配到
     * 「塔斯汀(无锡惠山万达店)」头上，算出凭空的"0元免单"。根因是行政区划前缀
     * （无锡/惠山）把两个不同分店的核心词 Jaccard 抬到 0.4。剥前缀后必须判为不同分店。
     */
    @Test
    @DisplayName("回归：行政区划前缀不得桥接不同分店（堰桥街店≠万达店）")
    public void testAdminPrefixMustNotBridgeDifferentBranches() {
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(
                "塔斯汀·中国汉堡(无锡市惠山区堰桥街店)", "塔斯汀·中国汉堡（无锡惠山万达店）"));
        Assertions.assertTrue(StoreNameMatcher.hasConflictingBranch(
                "塔斯汀·中国汉堡(无锡市惠山区堰桥街店)", "塔斯汀·中国汉堡（无锡惠山万达店）"));
        // 同一家分店的行政前缀写法差异仍然要能对上（全称 vs 简称）
        double sim = StoreNameMatcher.calculateSimilarity(
                "塔斯汀·中国汉堡(无锡市惠山区堰桥街店)", "塔斯汀·中国汉堡(堰桥街店)");
        Assertions.assertTrue(sim >= THRESHOLD, "同一分店全称/简称应匹配，实际 sim=" + sim);
        // 同城同品牌、分店核心词确实相同时不受影响（"锡山区安镇店" vs "安镇店"）
        double sim2 = StoreNameMatcher.calculateSimilarity(
                "蜜雪冰城(锡山区安镇店)", "蜜雪冰城(安镇店)");
        Assertions.assertTrue(sim2 >= THRESHOLD, "同一分店应匹配，实际 sim=" + sim2);
    }

    // ==================== 5. 跨分店错位与同名商圈跨区隔离（2026-10-20 龙餐厅海陵北路 vs 大学城事故回归） ====================

    @Test
    @DisplayName("回归：龙餐厅海陵北路店 vs 泰州大学城店 无论带否括号绝不可配对")
    public void testLongRestaurantBranchIsolation() {
        // 场景1：双方均带标准圆括号
        String a1 = "龙餐厅·徐福烩饭（海陵北路店）";
        String b1 = "龙餐馆·徐福烩饭(泰州大学城店)";
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(a1, b1), "海陵北路店 vs 泰州大学城店 相似度应为 0");
        Assertions.assertTrue(StoreNameMatcher.hasConflictingBranch(a1, b1), "应判定为明确分店冲突");

        // 场景2：一方末尾无括号直接附带大学城店
        String b2 = "龙餐馆·徐福烩饭泰州大学城店";
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(a1, b2), "末尾无括号分店也必须隔离");
        Assertions.assertTrue(StoreNameMatcher.hasConflictingBranch(a1, b2));

        // 场景3：双方使用不同括号（【】 vs []）或连字符（-）
        String a3 = "龙餐厅·徐福烩饭【海陵北路店】";
        String b3 = "龙餐厅·徐福烩饭[泰州大学城店]";
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(a3, b3));
        Assertions.assertTrue(StoreNameMatcher.hasConflictingBranch(a3, b3));

        String a4 = "龙餐厅·徐福烩饭 - 海陵北路店";
        String b4 = "龙餐厅·徐福烩饭 - 泰州大学城店";
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(a4, b4));
        Assertions.assertTrue(StoreNameMatcher.hasConflictingBranch(a4, b4));
    }

    @Test
    @DisplayName("回归：同名商圈跨区/跨市（海陵万达 vs 惠山万达、泰州万达 vs 无锡万达）必须判为冲突")
    public void testSameLandmarkDifferentCityConflict() {
        // 跨区商圈：泰州海陵万达 vs 无锡惠山万达
        String a = "这家炒菜巨好吃·炒范（海陵万达店）";
        String b = "这家炒菜巨好吃·炒范（惠山万达店）";
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(a, b), "不同区域同名商圈绝不可对齐");
        Assertions.assertTrue(StoreNameMatcher.hasConflictingBranch(a, b));

        // 跨市商圈：泰州万达 vs 无锡万达
        String c = "肯德基（泰州万达店）";
        String d = "肯德基（无锡万达店）";
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(c, d), "不同城市同名商圈绝不可对齐");
        Assertions.assertTrue(StoreNameMatcher.hasConflictingBranch(c, d));

        // 缺省商圈 vs 异地商圈：万达店 vs 惠山万达店
        String e = "这家炒菜巨好吃·炒范（万达店）";
        String f = "这家炒菜巨好吃·炒范（惠山万达店）";
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(e, f), "无前缀万达店 vs 异地惠山万达店 严禁对齐");
        Assertions.assertTrue(StoreNameMatcher.hasConflictingBranch(e, f));
    }

    @Test
    @DisplayName("回归：单侧分店识别检测")
    public void testOneSidedBranchDetection() {
        Assertions.assertTrue(StoreNameMatcher.hasOneSidedBranch("龙餐厅·徐福烩饭", "龙餐厅·徐福烩饭（泰州大学城店）"));
        Assertions.assertTrue(StoreNameMatcher.hasOneSidedBranch("龙餐厅·徐福烩饭（海陵北路店）", "龙餐厅·徐福烩饭"));
        Assertions.assertFalse(StoreNameMatcher.hasOneSidedBranch("龙餐厅·徐福烩饭", "龙餐厅·徐福烩饭"));
        Assertions.assertFalse(StoreNameMatcher.hasOneSidedBranch("龙餐厅·徐福烩饭（海陵北路店）", "龙餐厅·徐福烩饭（泰州大学城店）"));
    }

    // ==================== 6. 搜索词拆解与动态上下文行政区能力测试 ====================

    @Test
    @DisplayName("新增：搜索词结构化拆解（括号/连字符分店提取）")
    public void testNormalizeSearchQuery() {
        StoreNameMatcher.NormalizedSearchQuery q1 = StoreNameMatcher.normalizeSearchQuery("霸王茶姬（海岸城店）");
        Assertions.assertEquals("霸王茶姬", q1.brandKeyword);
        Assertions.assertEquals("海岸城", q1.branchKeyword);
        Assertions.assertTrue(q1.hasBranch());

        StoreNameMatcher.NormalizedSearchQuery q2 = StoreNameMatcher.normalizeSearchQuery("塔斯汀·中国汉堡(海陵万达店)");
        Assertions.assertEquals("塔斯汀·中国汉堡", q2.brandKeyword);
        Assertions.assertEquals("海陵万达", q2.branchKeyword);

        StoreNameMatcher.NormalizedSearchQuery q3 = StoreNameMatcher.normalizeSearchQuery("肯德基");
        Assertions.assertEquals("肯德基", q3.brandKeyword);
        Assertions.assertFalse(q3.hasBranch());

        StoreNameMatcher.NormalizedSearchQuery q4 = StoreNameMatcher.normalizeSearchQuery("麦当劳 - 人民路店");
        Assertions.assertEquals("麦当劳", q4.brandKeyword);
        Assertions.assertEquals("人民路", q4.branchKeyword);
    }

    @Test
    @DisplayName("新增：动态本地行政区上下文生效测试（异地同城切换）")
    public void testDynamicLocalDistrictsContext() {
        String general = "这家炒菜巨好吃·炒范（万达店）";
        String huishan = "这家炒菜巨好吃·炒范（惠山万达店）";
        String hailing = "这家炒菜巨好吃·炒范（海陵万达店）";

        // 无上下文时，默认本地是泰州/海陵，万达店 vs 惠山万达店冲突
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(general, huishan));

        try {
            // 设置当前线程上下文为无锡惠山
            StoreNameMatcher.setCurrentLocalDistricts(java.util.Set.of("惠山", "无锡"));
            // 此时万达店 vs 惠山万达店应视为本地同商圈可对齐！
            double sim = StoreNameMatcher.calculateSimilarity(general, huishan);
            Assertions.assertTrue(sim >= THRESHOLD, "无锡惠山上下文中，惠山万达与万达应可对齐，实际 sim=" + sim);

            // 但海陵万达店在此上下文中判定为异地区域冲突
            Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(huishan, hailing));
            Assertions.assertTrue(StoreNameMatcher.hasConflictingBranch(huishan, hailing));
        } finally {
            StoreNameMatcher.clearCurrentLocalDistricts();
        }

        // 清理后恢复默认
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(general, huishan));
    }

    @Test
    @DisplayName("回归：分店名共享品类后缀不得被误判为同一家（如意馄饨真实案例）")
    public void testSharedCategorySuffixMustNotBridgeBranches() {
        // 2026-10-27 线上真实数据：210 条满减 × 52 条比例返，名称维度只配上 6 组，
        // 而这 6 组 100% 都是下面这种误配 —— 把 A 分店的满减和 B 分店的返利叠在一起，
        // 算出的"0 元免单"根本领不到。
        // 根因：分店核心词把「·干拌面·炸鸡排」这类品类后缀也算进去，
        // 不同分店共享这段品类字符后 Jaccard 被抬到 0.4 以上。
        String poshan = "如意馄饨(坡子街商业中心店·干拌面·炸鸡排)";
        String hailing = "如意馄饨(海陵二中店·干拌面·炸鸡排)";
        String wuxiang = "如意馄饨(万象城店·干拌面·炸鸡排)";

        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(poshan, hailing),
                "坡子街店与海陵二中店是不同分店，不得判为同一家");
        Assertions.assertEquals(0.0, StoreNameMatcher.calculateSimilarity(wuxiang, hailing),
                "万象城店与海陵二中店是不同分店，不得判为同一家");
        Assertions.assertTrue(StoreNameMatcher.hasConflictingBranch(poshan, hailing),
                "不同分店应被判为冲突");

        // 同名分店（品类后缀一致）仍必须能匹配上，不能为了防误配把正常匹配也杀掉
        String same1 = "如意馄饨(海陵二中店·干拌面·炸鸡排)";
        String same2 = "如意馄饨（海陵二中店）";
        Assertions.assertTrue(StoreNameMatcher.calculateSimilarity(same1, same2) >= THRESHOLD,
                "同一分店只是品类后缀有无，应能匹配，实际 sim="
                        + StoreNameMatcher.calculateSimilarity(same1, same2));
    }
}
