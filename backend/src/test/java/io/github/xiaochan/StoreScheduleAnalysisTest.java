package io.github.xiaochan;

import io.github.xiaocan.model.entity.StoreInventoryHistoryEntity;
import io.github.xiaocan.model.vo.StoreScheduleProfileVO;
import io.github.xiaocan.service.StoreInventoryHistoryService;
import io.github.xiaocan.service.impl.StoreScheduleAnalysisServiceImpl;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class StoreScheduleAnalysisTest {

    @Test
    public void testScheduleAnalysisAlgorithm() {
        StoreScheduleAnalysisServiceImpl service = new StoreScheduleAnalysisServiceImpl();
        StoreInventoryHistoryService mockHistoryService = Mockito.mock(StoreInventoryHistoryService.class);
        ReflectionTestUtils.setField(service, "storeInventoryHistoryService", mockHistoryService);

        // 构造模拟数据：某店铺在 10:00 补货 10 份，在 10:02:30 被抢完归 0；又在 14:00 补货 5 份，14:04 抢完
        List<StoreInventoryHistoryEntity> mockList = new ArrayList<>();
        LocalDateTime baseTime = LocalDateTime.now().minusDays(1).withHour(10).withMinute(0).withSecond(0);

        // 10:00:00 库存 0 -> 10:00:05 补货变为 10 (放单)
        mockList.add(buildRecord("test_shop_1", 0, baseTime.minusSeconds(10)));
        mockList.add(buildRecord("test_shop_1", 10, baseTime.plusSeconds(5)));
        mockList.add(buildRecord("test_shop_1", 4, baseTime.plusMinutes(1)));
        mockList.add(buildRecord("test_shop_1", 0, baseTime.plusMinutes(2).plusSeconds(30))); // 2.5分钟抢完

        // 14:00:00 补货 5 份，14:04:00 抢完 (4分钟抢完)
        LocalDateTime afternoonTime = baseTime.withHour(14).withMinute(0).withSecond(0);
        mockList.add(buildRecord("test_shop_1", 0, afternoonTime.minusSeconds(5)));
        mockList.add(buildRecord("test_shop_1", 5, afternoonTime));
        // 模拟中途有 1 份退单回流 (3 -> 4)，不应被误判为商家放单
        mockList.add(buildRecord("test_shop_1", 3, afternoonTime.plusMinutes(1)));
        mockList.add(buildRecord("test_shop_1", 4, afternoonTime.plusMinutes(2)));
        mockList.add(buildRecord("test_shop_1", 0, afternoonTime.plusMinutes(4)));

        // 模拟 10:59 放单，就近 15 分钟窗口应归一到 11:00
        LocalDateTime nearEleven = baseTime.withHour(10).withMinute(59).withSecond(0);
        mockList.add(buildRecord("test_shop_1", 0, nearEleven.minusMinutes(1)));
        mockList.add(buildRecord("test_shop_1", 8, nearEleven));

        Mockito.when(mockHistoryService.lambdaQuery()).thenReturn(new MockLambdaQuery(mockList));

        StoreScheduleProfileVO profile = service.analyzeScheduleProfile("test_shop_1", 7,
                new io.github.xiaocan.model.InventoryScope(1L,321200,io.github.xiaocan.model.enums.StoreTypeEnum.XC_MANJIAN));
        System.out.println("profile = " + profile);

        Assertions.assertNotNull(profile);
        Assertions.assertEquals(3, profile.getTotalRestockCount(), "应识别 3 次真实放单跃迁并忽略中途 +1 退单噪声");
        Assertions.assertTrue(profile.getPredictedTimes().contains("10:00"), "应包含 10:00 预测时间点");
        Assertions.assertTrue(profile.getPredictedTimes().contains("11:00"), "10:59 放单应就近归一到 11:00 窗口");
        Assertions.assertTrue(profile.getPredictedTimes().contains("14:00"), "应包含 14:00 预测时间点");
        Assertions.assertNotNull(profile.getAvgStockoutMinutes());
        System.out.println("平均抢光时长: " + profile.getAvgStockoutMinutes() + " 分钟, 难度: " + profile.getDifficultyDesc());
    }

    private StoreInventoryHistoryEntity buildRecord(String uniqueId, int inventory, LocalDateTime time) {
        StoreInventoryHistoryEntity entity = new StoreInventoryHistoryEntity();
        entity.setUniqueId(uniqueId);
        entity.setName("塔斯汀中国汉堡");
        entity.setInventory(inventory);
        entity.setSkuId("sku_001");
        entity.setSkuName("满30返15");
        entity.setCreateTime(time);
        return entity;
    }

    // 简单 Mock MyBatis-Plus lambdaQuery 链式调用
    private static class MockLambdaQuery extends com.baomidou.mybatisplus.extension.conditions.query.LambdaQueryChainWrapper<StoreInventoryHistoryEntity> {
        private final List<StoreInventoryHistoryEntity> data;

        public MockLambdaQuery(List<StoreInventoryHistoryEntity> data) {
            super(Mockito.mock(com.baomidou.mybatisplus.core.mapper.BaseMapper.class));
            this.data = data;
        }

        @Override
        public List<StoreInventoryHistoryEntity> list() {
            return data;
        }
    }
}
