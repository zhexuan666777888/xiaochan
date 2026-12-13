package io.github.xiaocan.tasks;

import com.alibaba.fastjson2.JSON;
import io.github.xiaocan.model.StackRebateExtNotifyConfig;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.entity.MonitorConfigEntity;
import io.github.xiaocan.model.enums.MonitorTypeEnums;
import io.github.xiaocan.service.StorePushedHistoryService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.MockitoAnnotations;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;

public class StackRebateTaskTest {

    @InjectMocks
    private StackRebateTask task;

    @Mock
    private StorePushedHistoryService storePushedHistoryService;

    @BeforeEach
    public void setup() {
        MockitoAnnotations.openMocks(this);
        // 默认未推送过
        Mockito.when(storePushedHistoryService.findByNotifyIdAndUniqIdToday(any(), any())).thenReturn(null);
    }

    private StoreInfo createStore(String name, String uniqId, BigDecimal price, BigDecimal totalRebate, Integer distanceMeters) {
        StoreInfo s = new StoreInfo();
        s.setName(name);
        s.setUniqId(uniqId);
        s.setPrice(price);
        s.setRebatePrice(totalRebate);
        s.setDistance(distanceMeters);
        s.setLeftNumber(10);
        return s;
    }

    @Test
    void staleAt0957IsNotASuccessfulEmptyRunThatLocksOutTheNextInterval() {
        var compare=Mockito.mock(io.github.xiaocan.service.StoreCompareService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(task,"storeCompareService",compare);
        var config=new MonitorConfigEntity();
        var location=new io.github.xiaocan.model.entity.LocationEntity();
        location.setId(41L);location.setCityCode(321200);
        var exec=new io.github.xiaocan.model.entity.TaskExecHistoryEntity();
        exec.setSuccess(true);
        Mockito.when(compare.findStackRebateOpportunities(any())).thenReturn(List.of());
        Mockito.when(compare.getPoolStatus(any(),any(),any(),any(),any()))
                .thenReturn(io.github.xiaocan.model.vo.PoolStatusVO.builder()
                        .channelIssues(java.util.Map.of("小蚕满减","stale")).build());
        Assertions.assertTrue(task.fetchStoreInfos(config,exec,location).isEmpty());
        Assertions.assertEquals(false,exec.getSuccess());
        Assertions.assertTrue(exec.getRemark().contains("未查全"));
    }

    @Test
    void aTemporaryPauseDoesNotStartATwentyMinuteSuccessCooldown() {
        var compare=Mockito.mock(io.github.xiaocan.service.StoreCompareService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(task,"storeCompareService",compare);
        var location=new io.github.xiaocan.model.entity.LocationEntity();
        location.setId(41L);location.setCityCode(321200);
        var exec=new io.github.xiaocan.model.entity.TaskExecHistoryEntity();
        exec.setSuccess(true);
        Mockito.when(compare.findStackRebateOpportunities(any())).thenReturn(List.of());
        Mockito.when(compare.getPoolStatus(any(),any(),any(),any(),any()))
                .thenReturn(io.github.xiaocan.model.vo.PoolStatusVO.builder().xcListUnavailable(true)
                        .channelIssues(java.util.Map.of("小蚕满减","unavailable")).build());
        try (var http=Mockito.mockStatic(io.github.xiaocan.http.XiaochanHttp.class)) {
            http.when(() -> io.github.xiaocan.http.XiaochanHttp.nextAllowedAt(io.github.xiaocan.http.XiaochanHttp.METHOD_LIST))
                    .thenReturn(System.currentTimeMillis()+90000L);
            Assertions.assertTrue(task.fetchStoreInfos(new MonitorConfigEntity(),exec,location).isEmpty());
            Assertions.assertEquals(false,exec.getSuccess());
            Assertions.assertTrue(exec.getRemark().contains("未查全"));
        }
    }

    @Test
    void aHistoricalPlanIsRejectedEvenIfTheConstituentFlagsAreMissing() {
        var item = io.github.xiaocan.model.vo.StackRebateVO.builder()
                .storeName("老记录").historical(true).bothInTime(true).bothAvailable(true)
                .xiaochanStore(createStore("老记录","full",BigDecimal.TEN,BigDecimal.ONE,300))
                .ratioStore(createStore("老记录","ratio",BigDecimal.TEN,BigDecimal.ONE,300)).build();
        Assertions.assertTrue(StackRebateTask.toStoreInfos(List.of(item)).isEmpty());
    }

    @Test
    public void testOnlyFreeMealFilter() {
        MonitorConfigEntity config = new MonitorConfigEntity();
        config.setId(1);
        config.setType(MonitorTypeEnums.STACK_REBATE);
        StackRebateExtNotifyConfig ext = new StackRebateExtNotifyConfig();
        ext.setOnlyFreeMeal(true);
        ext.setLimitDistance(false);
        config.setExtConfig(JSON.toJSONString(ext));

        List<StoreInfo> stores = new ArrayList<>();
        // 倒赚店铺：门槛20，返现21，实付 -1
        stores.add(createStore("倒赚汉堡", "101", BigDecimal.valueOf(20), BigDecimal.valueOf(21), 1000));
        // 正好0元免单：门槛20，返现20，实付 0
        stores.add(createStore("正好免单米线", "102", BigDecimal.valueOf(20), BigDecimal.valueOf(20), 1500));
        // 低价但不免单：门槛20，返现18，实付 2
        stores.add(createStore("低价奶茶", "103", BigDecimal.valueOf(20), BigDecimal.valueOf(18), 800));

        List<StoreInfo> filtered = task.filterStoreInfos(config, stores);
        Assertions.assertEquals(2, filtered.size());
        Assertions.assertEquals("倒赚汉堡", filtered.get(0).getName());
        Assertions.assertEquals("正好免单米线", filtered.get(1).getName());
    }

    @Test
    public void testMaxNetCostFilter() {
        MonitorConfigEntity config = new MonitorConfigEntity();
        config.setId(2);
        config.setType(MonitorTypeEnums.STACK_REBATE);
        StackRebateExtNotifyConfig ext = new StackRebateExtNotifyConfig();
        ext.setOnlyFreeMeal(false);
        ext.setMaxNetCost(BigDecimal.valueOf(3.0));
        ext.setLimitDistance(false);
        config.setExtConfig(JSON.toJSONString(ext));

        List<StoreInfo> stores = new ArrayList<>();
        stores.add(createStore("免单店", "201", BigDecimal.valueOf(20), BigDecimal.valueOf(20), 1000)); // net: 0
        stores.add(createStore("2元店", "202", BigDecimal.valueOf(20), BigDecimal.valueOf(18), 1000)); // net: 2
        stores.add(createStore("3元店", "203", BigDecimal.valueOf(20), BigDecimal.valueOf(17), 1000)); // net: 3
        stores.add(createStore("4元店", "204", BigDecimal.valueOf(20), BigDecimal.valueOf(16), 1000)); // net: 4 (超标)

        List<StoreInfo> filtered = task.filterStoreInfos(config, stores);
        Assertions.assertEquals(3, filtered.size());
        Assertions.assertEquals("免单店", filtered.get(0).getName());
        Assertions.assertEquals("2元店", filtered.get(1).getName());
        Assertions.assertEquals("3元店", filtered.get(2).getName());
    }

    @Test
    void defaultStackReminderIncludesTenYuanAndStillChecksAvailabilityDistanceAndHistory() {
        var config = new MonitorConfigEntity();
        config.setId(27);
        config.setType(MonitorTypeEnums.STACK_REBATE);
        var soldOut = createStore("无名额", "sold", BigDecimal.TEN, BigDecimal.ONE, 900);
        soldOut.setLeftNumber(0);
        var stores = List.of(
                createStore("免单", "free", BigDecimal.TEN, BigDecimal.TEN, 900),
                createStore("炸鸡", "a", BigDecimal.valueOf(25), new BigDecimal("16.56"), 2400),
                createStore("轻食", "b", BigDecimal.valueOf(25), new BigDecimal("15.63"), 2400),
                createStore("正好十元", "edge", BigDecimal.valueOf(20), BigDecimal.TEN, 3500),
                createStore("超一分", "over", BigDecimal.valueOf(20), new BigDecimal("9.99"), 900),
                createStore("超距离", "far", BigDecimal.TEN, BigDecimal.ONE, 3501),
                createStore("已提醒", "sent", BigDecimal.TEN, BigDecimal.ONE, 900),
                soldOut);
        Mockito.when(storePushedHistoryService.findByNotifyIdAndUniqIdToday(27, "sent"))
                .thenReturn(new io.github.xiaocan.model.entity.StorePushedHistoryEntity());
        for (String json : List.of("", "{}", "{\"maxNetCost\":null}", JSON.toJSONString(new StackRebateExtNotifyConfig()))) {
            config.setExtConfig(json);
            Assertions.assertEquals(List.of("free", "a", "b", "edge"), task.filterStoreInfos(config, stores)
                    .stream().map(StoreInfo::getUniqId).toList(), json);
        }
        config.setExtConfig("{\"maxNetCost\":5}");
        Assertions.assertEquals(List.of("free"), task.filterStoreInfos(config, stores)
                .stream().map(StoreInfo::getUniqId).toList());
    }

    @Test
    public void testDistanceAndStoreNameFilter() {
        MonitorConfigEntity config = new MonitorConfigEntity();
        config.setId(3);
        config.setType(MonitorTypeEnums.STACK_REBATE);
        StackRebateExtNotifyConfig ext = new StackRebateExtNotifyConfig();
        ext.setOnlyFreeMeal(false);
        ext.setMaxNetCost(BigDecimal.valueOf(5.0));
        ext.setLimitDistance(true);
        ext.setMaxDistance(3000);
        ext.setTargetStoreNames(List.of("麦当劳", "肯德基"));
        config.setExtConfig(JSON.toJSONString(ext));

        List<StoreInfo> stores = new ArrayList<>();
        // 麦当劳，距离 2000m（符合）
        stores.add(createStore("麦当劳(中关村店)", "301", BigDecimal.valueOf(30), BigDecimal.valueOf(28), 2000));
        // 肯德基，距离 4000m（距离超标）
        stores.add(createStore("肯德基(五道口店)", "302", BigDecimal.valueOf(30), BigDecimal.valueOf(28), 4000));
        // 汉堡王，距离 1500m（非指定店铺）
        stores.add(createStore("汉堡王(学清路店)", "303", BigDecimal.valueOf(30), BigDecimal.valueOf(28), 1500));

        List<StoreInfo> filtered = task.filterStoreInfos(config, stores);
        Assertions.assertEquals(1, filtered.size());
        Assertions.assertEquals("麦当劳(中关村店)", filtered.get(0).getName());
    }
}
