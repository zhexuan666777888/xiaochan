package io.github.xiaocan.util;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.vo.StackRebateVO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 叠加套利算钱核心的口径锁：{@link StackRebateCalculator} 抽成纯函数后，
 * 这里锁死"错一分钱就白跑"的每一档计算。改任何口径必须先改这里的期望值。
 */
class StackRebateCalculatorTest {

    private static final LocalTime NOON = LocalTime.of(12, 0);

    private StoreInfo manjian(String name, String full, String rebate) {
        StoreInfo s = new StoreInfo();
        s.setName(name);
        s.setUniqId(name);
        s.setType(1);
        s.setPrice(new BigDecimal(full));
        s.setRebatePrice(new BigDecimal(rebate));
        s.setLeftNumber(5);
        s.setStartTime("10:00");
        s.setEndTime("22:00");
        return s;
    }

    private StoreInfo ratio(String name, String percent, String max) {
        StoreInfo s = new StoreInfo();
        s.setName(name);
        s.setUniqId(name);
        s.setType(1);
        s.setStoreCategory("歪麦");
        s.setRebateRatio(new BigDecimal(percent));
        s.setRebateMax(max == null ? null : new BigDecimal(max));
        s.setLeftNumber(3);
        s.setStartTime("09:00");
        s.setEndTime("21:00");
        return s;
    }

    // ---------- 比例口径 ----------

    @Test
    void 展示的比例可以精确复算净付金额() {
        for (String rate : List.of("0.2625", "26.25")) {
            var result = StackRebateCalculator.buildOpportunity(
                    manjian("鲜有鸡", "25", "10"), ratio("鲜有鸡", rate, "15"), NOON);
            assertEquals(new BigDecimal("26.25"), result.getRebateRatio());
            assertEquals(new BigDecimal("6.56"), result.getRatioActualRebate());
            assertEquals(new BigDecimal("8.44"), result.getNetCost());
        }
    }

    @Test
    void 未返回库存时不能保证可抢() {
        var unknown = ratio("新街小馆", "50", "15");
        unknown.setLeftNumber(null);
        var result = StackRebateCalculator.buildOpportunity(manjian("新街小馆", "20", "10"), unknown, NOON);
        assertFalse(result.getBothAvailable());
    }

    @Test
    void 百分数形式的比例_37点5_按百分数换算() {
        StackRebateVO vo = StackRebateCalculator.buildOpportunity(
                manjian("塔斯汀", "20", "10"), ratio("塔斯汀汉堡", "37.5", null), NOON);
        // 20 * 0.375 = 7.50（未触顶）→ 总返 17.50 → 净成本 2.50
        assertEquals(0, new BigDecimal("7.50").compareTo(vo.getRatioActualRebate()));
        assertEquals(0, new BigDecimal("17.50").compareTo(vo.getTotalRebate()));
        assertEquals(0, new BigDecimal("2.50").compareTo(vo.getNetCost()));
        assertFalse(vo.getIsFreeMeal());
    }

    @Test
    void 小数形式的比例_0点375_视为37点5个百分点() {
        StackRebateVO vo = StackRebateCalculator.buildOpportunity(
                manjian("塔斯汀", "20", "10"), ratio("塔斯汀汉堡", "0.375", null), NOON);
        assertEquals(0, new BigDecimal("7.50").compareTo(vo.getRatioActualRebate()));
        // 展示口径统一为百分数
        assertEquals(0, new BigDecimal("37.5").compareTo(vo.getRebateRatio()));
    }

    @Test
    void 比例返封顶_限额生效() {
        // 20 * 0.5 = 10，但最高限 3 → 实际比例返 3；净成本 = 20-(5+3) = 12
        StackRebateVO vo = StackRebateCalculator.buildOpportunity(
                manjian("肯德基", "20", "5"), ratio("肯德基", "50", "3"), NOON);
        assertEquals(0, new BigDecimal("3.00").compareTo(vo.getRatioActualRebate()));
        assertEquals(0, new BigDecimal("12.00").compareTo(vo.getNetCost()));
    }

    @Test
    void 限额为零或负数_视为不封顶() {
        StackRebateVO vo = StackRebateCalculator.buildOpportunity(
                manjian("肯德基", "20", "5"), ratio("肯德基", "50", "0"), NOON);
        // 20 * 0.5 = 10，不封顶
        assertEquals(0, new BigDecimal("10.00").compareTo(vo.getRatioActualRebate()));
    }

    // ---------- 0 元免单与倒赚 ----------

    @Test
    void 恰好免单_净成本为零() {
        // 满20返10 + 比例返 50%（20*0.5=10）→ 总返 20 → 净成本 0
        StackRebateVO vo = StackRebateCalculator.buildOpportunity(
                manjian("麦当劳", "20", "10"), ratio("麦当劳", "50", null), NOON);
        assertTrue(vo.getIsFreeMeal());
        assertEquals(0, BigDecimal.ZERO.compareTo(vo.getProfit()));
        assertEquals("🎉 0元免单吃大餐", vo.getBadgeText());
    }

    @Test
    void 倒赚场景_净成本为负() {
        // 满20返15 + 比例返 50%（10）→ 总返 25 → 净成本 -5 → 倒赚 5
        StackRebateVO vo = StackRebateCalculator.buildOpportunity(
                manjian("必胜客", "20", "15"), ratio("必胜客", "50", null), NOON);
        assertTrue(vo.getIsFreeMeal());
        assertEquals(0, new BigDecimal("5").compareTo(vo.getProfit()));
        assertTrue(vo.getBadgeText().contains("0元免单并倒赚 5 元"), "实际文案: " + vo.getBadgeText());
    }

    @Test
    void 实付场景_文案含净成本与省钱额() {
        StackRebateVO vo = StackRebateCalculator.buildOpportunity(
                manjian("塔斯汀", "20", "10"), ratio("塔斯汀汉堡", "37.5", null), NOON);
        assertTrue(vo.getBadgeText().contains("实付仅需 2.5 元"), "实际文案: " + vo.getBadgeText());
        assertTrue(vo.getBadgeText().contains("省17.5元"), "实际文案: " + vo.getBadgeText());
    }

    // ---------- 非法输入 ----------

    @Test
    void 比例为空或非正_返回null() {
        assertNull(StackRebateCalculator.buildOpportunity(manjian("A", "20", "10"), ratio("A", "0", null), NOON));
        StoreInfo r = ratio("A", "37.5", null);
        r.setRebateRatio(null);
        assertNull(StackRebateCalculator.buildOpportunity(manjian("A", "20", "10"), r, NOON));
    }

    @Test
    void 满减价格为空或非正_返回null() {
        StoreInfo xc = manjian("A", "0", "10");
        assertNull(StackRebateCalculator.buildOpportunity(xc, ratio("A", "37.5", null), NOON));
        StoreInfo xc2 = manjian("A", "20", "10");
        xc2.setRebatePrice(null); // 满返金额缺失
        assertNull(StackRebateCalculator.buildOpportunity(xc2, ratio("A", "37.5", null), NOON));
    }

    // ---------- 时段 ----------

    @Test
    void 公共时段_取交集() {
        assertEquals("10:00-21:00",
                StackRebateCalculator.calculateCommonTimeRange("10:00", "22:00", "09:00", "21:00"));
        assertEquals("时段无重叠",
                StackRebateCalculator.calculateCommonTimeRange("10:00", "12:00", "14:00", "20:00"));
        // 一侧缺时段视为全天，公共时段即另一侧
        assertEquals("09:00-21:00",
                StackRebateCalculator.calculateCommonTimeRange(null, null, "09:00", "21:00"));
    }

    @Test
    void 跨日时段_22点到2点_凌晨1点算在时段内() {
        assertTrue(StackRebateCalculator.isCurrentTimeInRange("22:00", "02:00", LocalTime.of(1, 0)));
        assertFalse(StackRebateCalculator.isCurrentTimeInRange("22:00", "02:00", LocalTime.of(12, 0)));
    }

    @Test
    void 空时段视为全天_非法时段判否() {
        assertTrue(StackRebateCalculator.isCurrentTimeInRange(null, null, NOON));
        // 非法时段不再"容错为 true"：旧口径会让任何时段约束形同虚设，
        // 已过抢单时段的门店照常参与推荐与推送。宁可少推，不可推错。
        assertFalse(StackRebateCalculator.isCurrentTimeInRange("abc", "def", NOON));
        // 24:00 结束
        assertTrue(StackRebateCalculator.isCurrentTimeInRange("00:00", "24:00", NOON));
    }

    @Test
    void 范围串脏数据_拆解后按真实时段判断() {
        // 历史数据：StackRebateTask 曾把 "10:00-23:59" 整个写进 startTime。
        // 修复后应在读取侧拆回单值，23:50 判定为已过时段。
        assertFalse(StackRebateCalculator.isCurrentTimeInRange(
                "10:00-23:59", "00:00-23:29", LocalTime.of(23, 50)));
        // 两侧都是范围串时取交集：10:00-23:59 ∩ 00:00-23:29 = 10:00-23:29
        assertTrue(StackRebateCalculator.isCurrentTimeInRange(
                "10:00-23:59", "00:00-23:29", LocalTime.of(12, 0)));
        assertFalse(StackRebateCalculator.isCurrentTimeInRange(
                "10:00-23:59", "00:00-23:29", LocalTime.of(23, 40)));
    }

    @Test
    void 时段写入侧_范围串被拆成单值() {
        String[] r1 = StackRebateCalculator.splitTimeRange("10:00-23:59");
        assertEquals("10:00", r1[0]);
        assertEquals("23:59", r1[1]);

        String[] r2 = StackRebateCalculator.splitTimeRange("9:00-21:30");
        assertEquals("09:00", r2[0]);
        assertEquals("21:30", r2[1]);

        String[] r3 = StackRebateCalculator.splitTimeRange("全天");
        assertEquals("全天", r3[0]);
        assertEquals("全天", r3[1]);

        String[] r4 = StackRebateCalculator.splitTimeRange(null);
        assertEquals("全天", r4[0]);
    }

    // ---------- 择优与比价合并 ----------

    private StackRebateVO voOf(String netCost, boolean available, boolean inTime, String actualRebate) {
        StoreInfo xc = manjian("门店", "20", "10");
        if (!available) {
            xc.setLeftNumber(0);
        }
        StoreInfo r = ratio("门店比例", "37.5", null);
        r.setRebateRatio(new BigDecimal("37.5"));
        StackRebateVO vo = StackRebateCalculator.buildOpportunity(xc, r,
                inTime ? NOON : LocalTime.of(23, 30));
        vo.setNetCost(new BigDecimal(netCost));
        vo.setRatioActualRebate(actualRebate == null ? null : new BigDecimal(actualRebate));
        return vo;
    }

    @Test
    void 择优_可抢的优先于更便宜但抢不到的() {
        StackRebateVO grabbable = voOf("5.00", true, true, "7.50");
        StackRebateVO cheaperButNot = voOf("1.00", false, true, "7.50");
        assertTrue(StackRebateCalculator.isBetterChoice(grabbable, cheaperButNot));
        assertFalse(StackRebateCalculator.isBetterChoice(cheaperButNot, grabbable));
    }

    @Test
    void 择优_同可抢状态比净成本_再比实际比例返() {
        StackRebateVO cheap = voOf("1.00", true, true, "7.50");
        StackRebateVO expensive = voOf("2.00", true, true, "7.50");
        assertTrue(StackRebateCalculator.isBetterChoice(cheap, expensive));

        StackRebateVO tie1 = voOf("2.00", true, true, "8.00");
        StackRebateVO tie2 = voOf("2.00", true, true, "7.00");
        assertTrue(StackRebateCalculator.isBetterChoice(tie1, tie2));
    }

    @Test
    void 比价合并_每平台保留净成本最低一条并标最优() {
        StackRebateVO best = voOf("1.00", true, true, "9.00");
        best.setRatioPlatformName("歪麦");

        List<StackRebateVO.RatioCandidate> candidates = new ArrayList<>();
        candidates.add(StackRebateVO.RatioCandidate.builder()
                .platformName("歪麦").netCost(new BigDecimal("3.00")).isBest(false).build());
        candidates.add(StackRebateVO.RatioCandidate.builder()
                .platformName("歪麦").netCost(new BigDecimal("2.00")).isBest(false).build());
        candidates.add(StackRebateVO.RatioCandidate.builder()
                .platformName("晓晓返利").netCost(new BigDecimal("2.50")).isBest(false).build());

        List<StackRebateVO.RatioCandidate> merged =
                StackRebateCalculator.mergeCandidatesPerPlatform(candidates, best);

        assertEquals(2, merged.size());
        // 歪麦保留 2.00（该平台最低），晓晓 2.50，整体升序
        assertEquals("歪麦", merged.get(0).getPlatformName());
        assertEquals(0, new BigDecimal("2.00").compareTo(merged.get(0).getNetCost()));
        assertEquals("晓晓返利", merged.get(1).getPlatformName());
        // 最优平台为歪麦且净成本不同（best=1.00，歪麦最低=2.00）→ 兜底标第一条
        assertTrue(merged.get(0).getIsBest());
    }

    // ---------- 闪购互斥与同平台强约束 ----------

    @Test
    void 闪购门店与美团赏金互斥_严禁叠加() {
        // 满减方为淘宝闪购（type=4）
        StoreInfo flashStore = manjian("茶百道（淘宝闪购店）", "20", "10");
        flashStore.setType(4);
        StoreInfo meituanRatio = ratio("茶百道", "37.5", null);
        meituanRatio.setType(1);
        assertNull(StackRebateCalculator.buildOpportunity(flashStore, meituanRatio, NOON));

        // 满减方名称带「闪购」
        StoreInfo flashStoreByName = manjian("茶百道（闪购）", "20", "10");
        assertNull(StackRebateCalculator.buildOpportunity(flashStoreByName, meituanRatio, NOON));

        // 比例返方为闪购
        StoreInfo normalManjian = manjian("茶百道", "20", "10");
        StoreInfo flashRatio = ratio("茶百道（美团闪购）", "37.5", null);
        flashRatio.setType(5);
        assertNull(StackRebateCalculator.buildOpportunity(normalManjian, flashRatio, NOON));
    }

    @Test
    void 跨平台互斥_美团不能与饿了么叠加() {
        StoreInfo meituanManjian = manjian("塔斯汀", "20", "10");
        meituanManjian.setType(1); // 美团
        StoreInfo eleRatio = ratio("塔斯汀", "37.5", null);
        eleRatio.setType(2); // 饿了么
        assertNull(StackRebateCalculator.buildOpportunity(meituanManjian, eleRatio, NOON));

        // 同平台可以叠加
        eleRatio.setType(1); // 美团
        StackRebateVO vo = StackRebateCalculator.buildOpportunity(meituanManjian, eleRatio, NOON);
        assertTrue(vo != null);
    }
}
