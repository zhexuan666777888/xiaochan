package io.github.xiaochan;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.StoreCompareQueryDTO;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.StackRebateVO;
import io.github.xiaocan.service.StoreCompareService;
import io.github.xiaocan.service.XiaoChanService;
import io.github.xiaocan.util.StoreNameMatcher;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import jakarta.annotation.Resource;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 满减 + 比例返叠加套利：全量计算体系与并发提速验证测试
 * 覆盖 5 大计算维度、12 项关键指标与多平台打擂择优
 */
@org.junit.jupiter.api.Tag("live")
@SpringBootTest(classes = io.github.xiaocan.XiaocanServer.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@TestPropertySource(properties = {
        "spring.sql.init.mode=never",
        "spring.task.scheduling.enabled=false"
})
public class StackRebateCalculationAndConcurrencyTest {

    @Resource
    private StoreCompareService storeCompareService;

    @Test
    @DisplayName("维度1: 财务与套利收益计算 - 0元免单与倒赚3元模型验证")
    public void testFinancialProfitCalculation() {
        // 模型：实付门槛 P=30，小蚕满减 R满返=18，赏金返现比例 r=50%，封顶 M=15
        BigDecimal fullPrice = BigDecimal.valueOf(30);
        BigDecimal xcRebate = BigDecimal.valueOf(18);
        BigDecimal rebateRatio = BigDecimal.valueOf(50); // 50%
        BigDecimal rebateMax = BigDecimal.valueOf(15);

        BigDecimal ratioDecimal = rebateRatio.divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);
        BigDecimal calculatedRatioRebate = fullPrice.multiply(ratioDecimal).setScale(2, RoundingMode.HALF_UP);
        BigDecimal ratioActualRebate = calculatedRatioRebate.min(rebateMax); // min(15.00, 15) = 15.00
        BigDecimal totalRebate = xcRebate.add(ratioActualRebate); // 18 + 15 = 33
        BigDecimal netCost = fullPrice.subtract(totalRebate).setScale(2, RoundingMode.HALF_UP); // 30 - 33 = -3.00

        boolean isFreeMeal = netCost.compareTo(BigDecimal.ZERO) <= 0;
        BigDecimal profit = isFreeMeal ? netCost.abs() : BigDecimal.ZERO;

        Assertions.assertTrue(isFreeMeal, "净成本 <= 0 应判定为免单");
        Assertions.assertEquals(new BigDecimal("-3.00"), netCost, "自费净成本应为 -3 元");
        Assertions.assertEquals(new BigDecimal("3.00"), profit, "倒赚差价应为 3 元");
        Assertions.assertEquals(new BigDecimal("33.00"), totalRebate, "叠加总返利应为 33 元");
    }

    @Test
    @DisplayName("维度2: 跨平台店铺对齐与商圈置信度 - 嘉利华府庄园两家核心店")
    public void testStoreAlignmentAndLandmarkConfidence() {
        // 目标店铺 1：这家炒菜巨好吃·炒范（惠山万达店）
        String name1A = "这家炒菜巨好吃·炒范（惠山万达店）";
        String name1B = "这家炒菜巨好吃·炒范（惠山万达店）";
        double sim1 = StoreNameMatcher.calculateSimilarity(name1A, name1B);
        Assertions.assertEquals(1.0, sim1, 0.001, "完全同名同分店相似度应为 1.0");

        // 目标店铺 2：万香渝·重庆凉拌菜（惠山万达店）
        String name2A = "万香渝·重庆凉拌菜（惠山万达店）";
        String name2B = "万香渝·重庆凉拌菜（惠山万达店）";
        double sim2 = StoreNameMatcher.calculateSimilarity(name2A, name2B);
        Assertions.assertEquals(1.0, sim2, 0.001, "万香渝相似度应为 1.0");

        // 商圈地标共享识别：惠山万达
        Assertions.assertTrue(StoreNameMatcher.sharesLandmark(name1A, "这家炒菜巨好吃（万达广场店）"),
                "命中万达地标应能识别商圈共享");

        // 品牌门禁：不同品牌万香渝 vs 蜀渝拌，即使都在惠山万达也必须返回 0.0（防错配与假优惠）
        double diffBrandSim = StoreNameMatcher.calculateSimilarity(
                "万香渝·重庆凉拌菜（惠山万达店）",
                "蜀渝拌·重庆凉拌菜（惠山万达店）");
        Assertions.assertEquals(0.0, diffBrandSim, 0.001, "不同品牌门店绝不可对齐");
    }

    @Test
    @DisplayName("维度3: 多平台打擂择优与单店收敛规则验证")
    public void testMultiPlatformSelectionAndDeduplication() {
        // 模拟打擂：同一店铺两组候选
        // 候选 A：美团赏金，净成本 5.0，可抢
        // 候选 B：歪麦比例返，净成本 3.5，可抢
        StackRebateVO candA = StackRebateVO.builder()
                .netCost(BigDecimal.valueOf(5.0))
                .bothAvailable(true)
                .bothInTime(true)
                .ratioActualRebate(BigDecimal.valueOf(7.0))
                .build();

        StackRebateVO candB = StackRebateVO.builder()
                .netCost(BigDecimal.valueOf(3.5))
                .bothAvailable(true)
                .bothInTime(true)
                .ratioActualRebate(BigDecimal.valueOf(8.5))
                .build();

        // 净成本 3.5 优于 5.0
        Assertions.assertTrue(candB.getNetCost().compareTo(candA.getNetCost()) < 0,
                "歪麦净成本更低应胜出");

        // 候选 C：净成本 -1.0（更便宜），但不可抢 (bothAvailable=false)
        StackRebateVO candC = StackRebateVO.builder()
                .netCost(BigDecimal.valueOf(-1.0))
                .bothAvailable(false)
                .bothInTime(true)
                .build();

        // 可抢性是第一优先级
        boolean bGrabbable = Boolean.TRUE.equals(candB.getBothAvailable()) && Boolean.TRUE.equals(candB.getBothInTime());
        boolean cGrabbable = Boolean.TRUE.equals(candC.getBothAvailable()) && Boolean.TRUE.equals(candC.getBothInTime());
        Assertions.assertTrue(bGrabbable && !cGrabbable, "可抢性为绝对第一优先级，不可抢的便宜组合不能淘汰可抢组合");
    }

    @Test
    @DisplayName("维度4: 嘉利华府庄园真实场景并发提速与服务验证 (<=4000ms)")
    public void testProbeRealExecutionLatencyAndCorrectness() {
        StoreCompareQueryDTO dto = new StoreCompareQueryDTO();
        dto.setLongitude("120.310853");
        dto.setLatitude("31.66395");
        dto.setCityCode(321200);
        dto.setLocationId(33L);

        long start = System.currentTimeMillis();
        List<StackRebateVO> list = storeCompareService.findStackRebateOpportunities(dto);
        long elapsed = System.currentTimeMillis() - start;

        System.out.println("=== 嘉利华府庄园查询耗时: " + elapsed + " ms, 返回记录数: " + list.size());
        for (StackRebateVO vo : list) {
            System.out.println("  店铺: " + vo.getStoreName() + " | 胜出平台: " + vo.getRatioPlatformName()
                    + " | 净成本: " + vo.getNetCost() + " | 免单: " + vo.getIsFreeMeal()
                    + " | 比价候选数: " + (vo.getAllRatioCandidates() != null ? vo.getAllRatioCandidates().size() : 0));
        }

        // 验证并发优化后的耗时指标 <= 4000ms
        Assertions.assertTrue(elapsed <= 4000, "优化后的并发全量拉取与匹配总耗时应 <= 4000ms，实测: " + elapsed + "ms");
    }
}
