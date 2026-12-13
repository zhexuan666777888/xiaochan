package io.github.xiaocan.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.dto.XcMeituanshangjinDTO;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import io.github.xiaocan.mapper.*;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.entity.*;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.LocalDateTime;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class XiaoChanSnapshotIsolationTest {
    private XiaoChanServiceImpl service;
    private LocationMapper locations;
    private StoreInventoryHistoryMapper snapshots;
    private StorePushedHistoryMapper history;
    private LocationEntity location;

    @BeforeEach
    void setUp() {
        new MybatisConfiguration().addMapper(StoreInventoryHistoryMapper.class);
        new MybatisConfiguration().addMapper(StorePushedHistoryMapper.class);
        new MybatisConfiguration().addMapper(FavoriteStoreMapper.class);
        service = new XiaoChanServiceImpl();
        locations = mock(LocationMapper.class);
        snapshots = mock(StoreInventoryHistoryMapper.class);
        ReflectionTestUtils.setField(service, "locationMapper", locations);
        ReflectionTestUtils.setField(service, "storeInventoryHistoryMapper", snapshots);
        history = mock(StorePushedHistoryMapper.class);
        ReflectionTestUtils.setField(service, "storePushedHistoryMapper", history);
        ReflectionTestUtils.setField(service, "favoriteStoreMapper", mock(FavoriteStoreMapper.class));
        location = new LocationEntity();
        location.setId(11L); location.setUserId(1); location.setCityCode(320206);
        location.setLongitude("120.31"); location.setLatitude("31.60");
        when(locations.selectById(11L)).thenReturn(location);
        StoreInventoryHistoryEntity row = new StoreInventoryHistoryEntity();
        row.setUniqueId("shop"); row.setSkuId("offer"); row.setName("测试饭店");
        row.setSkuName("满20返5"); row.setInventory(2); row.setLocationId(11L);
        row.setCityCode(320206); row.setStoreType(StoreTypeEnum.XC_MANJIAN);
        row.setCreateTime(LocalDateTime.now());
        when(snapshots.selectList(any(Wrapper.class))).thenReturn(List.of(row));
    }

    @Test
    void snapshotQueryRequiresBothLocationAndCity() {
        assertFalse(read().isEmpty());
        ArgumentCaptor<Wrapper> query = ArgumentCaptor.forClass(Wrapper.class);
        verify(snapshots).selectList(query.capture());
        String sql = query.getValue().getSqlSegment();
        assertTrue(sql.contains("city_code"), sql);
        assertTrue(sql.contains("location_id"), sql);
    }

    @Test
    void editingTheLocationDoesNotReuseItsPreviousCityCache() {
        assertFalse(read().isEmpty());
        location.setCityCode(440305);
        location.setLongitude("113.93"); location.setLatitude("22.53");
        when(snapshots.selectList(any(Wrapper.class))).thenReturn(List.of());
        assertTrue(read().isEmpty(), "新地址不得复用旧城市快照缓存");
    }

    @Test
    void deletedLocationCannotReadTheOldCache() {
        assertFalse(read().isEmpty());
        when(locations.selectById(11L)).thenReturn(null);
        assertTrue(read().isEmpty());
    }

    @Test
    void missingCityDoesNotAdoptUnownedHistoricalRows() {
        location.setCityCode(null);
        assertTrue(read().isEmpty());
        verifyNoInteractions(snapshots);
    }

    private List<StoreInfo> read() {
        return ReflectionTestUtils.invokeMethod(service, "fetchLocalSnapshotStores", 11L);
    }

    @Test
    void cachedSnapshotKeepsItsHistoricalSource() {
        try (var upstream = mockStatic(XiaochanHttp.class)) {
            upstream.when(() -> XiaochanHttp.isBlocked(anyString())).thenReturn(true);
            assertTrue(service.getList(320206, "120.31", "31.60", 30, 11L).get(0).isHistorical());
            assertEquals("snapshot", service.consumeQuerySource());
            assertTrue(service.getList(320206, "120.31", "31.60", 30, 11L).get(0).isHistorical());
            assertEquals("snapshot", service.consumeQuerySource());
            assertFalse(service.fetchFallbackStores(320206, "120.31", "31.60", 11L).isEmpty());
            assertEquals("snapshot", service.consumeQuerySource());
        }
    }

    @Test
    void aFailedBountyReadUsesOnlyTheSameAddressesHistoricalXcRows() {
        var ledger = mock(OfferLedger.class);
        ReflectionTestUtils.setField(service,"ledger",ledger);
        var yesterday = System.currentTimeMillis() - 3600_000;
        var old = StoreInfo.builder().name("清风轻食").type(1).uniqId("shop-a").distance(500)
                .storeTypeEnum(StoreTypeEnum.XC_MTSJ).rebateRatio(java.math.BigDecimal.valueOf(20))
                .leftNumber(6).observedAt(yesterday).build();
        old.setHistorical(true);
        when(ledger.snapshots(eq(11L),eq(320206),eq(StoreTypeEnum.XC_MTSJ),anyLong())).thenReturn(List.of(old));
        XcMeituanshangjinDTO query = new XcMeituanshangjinDTO();
        query.setLocationId(11L); query.setCityCode(320206);
        query.setLongitude("120.31"); query.setLatitude("31.60");
        try (var upstream = mockStatic(XiaochanHttp.class)) {
            upstream.when(() -> XiaochanHttp.isBlocked(anyString())).thenReturn(true);
            var result = service.getXcMeituanshangjinPageVO(query).getStoreInfos();
            assertEquals(1,result.size());
            assertTrue(result.get(0).isHistorical());
            assertEquals(yesterday,result.get(0).getObservedAt());
            assertEquals("snapshot",service.consumeQuerySource());
        }
    }

    @Test
    void firstRunCanUseAnOldBountyRecordAtTheSameAddressOnlyAsHistory() {
        var ledger = mock(OfferLedger.class);
        ReflectionTestUtils.setField(service,"ledger",ledger);
        var stamp = LocalDateTime.now().withNano(0);
        var item = new StoreInventoryHistoryEntity();
        item.setLocationId(11L); item.setCityCode(320206); item.setStoreType(StoreTypeEnum.XC_MTSJ);
        item.setName("清风轻食"); item.setUniqueId("oldshop"); item.setSkuId("old-offer");
        item.setSkuName("返23%最高8"); item.setInventory(4); item.setCreateTime(stamp);
        when(snapshots.selectList(any(Wrapper.class))).thenReturn(List.of(item));
        var metadata = StorePushedHistoryEntity.builder().locationId(11L).storeTypeEnum(StoreTypeEnum.XC_MTSJ)
                .uniqId("oldshop").name("清风轻食").distanceStr("750m").leftNumber(22).createTime(stamp).build();
        when(history.selectList(any(Wrapper.class))).thenReturn(List.of(metadata));
        var query = new XcMeituanshangjinDTO();
        query.setLocationId(11L); query.setCityCode(320206);
        query.setLongitude("120.31"); query.setLatitude("31.60");
        try (var upstream = mockStatic(XiaochanHttp.class)) {
            upstream.when(() -> XiaochanHttp.isBlocked(anyString())).thenReturn(true);
            var result = service.getXcMeituanshangjinPageVO(query).getStoreInfos();
            assertEquals(1,result.size());
            var restored = result.get(0);
            assertTrue(restored.isHistorical());
            assertEquals(4,restored.getLeftNumber());
            assertEquals(750,restored.getDistance());
            assertEquals(java.math.BigDecimal.valueOf(23),restored.getRebateRatio());
            assertEquals(java.math.BigDecimal.valueOf(8),restored.getRebateMax());
            assertEquals(stamp.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),restored.getObservedAt());
            assertEquals("snapshot",service.consumeQuerySource());
            ArgumentCaptor<Wrapper> dbQuery = ArgumentCaptor.forClass(Wrapper.class);
            verify(snapshots).selectList(dbQuery.capture());
            String sql=dbQuery.getValue().getSqlSegment();
            assertTrue(sql.contains("city_code") && sql.contains("location_id") && sql.contains("store_type"));
        }
    }

    @Test
    void successfulEmptyBountyResultRemainsLiveInsteadOfFallingBack() {
        XcMeituanshangjinDTO query = new XcMeituanshangjinDTO();
        query.setLocationId(11L); query.setCityCode(320206);
        query.setLongitude("120.31"); query.setLatitude("31.60");
        XcMeituanshangjinPageVO page = new XcMeituanshangjinPageVO();
        page.setStoreInfos(List.of());
        try (var upstream = mockStatic(XiaochanHttp.class)) {
            upstream.when(() -> XiaochanHttp.getMeituanList("120.31", "31.60", null, 320206)).thenReturn(page);
            assertSame(page, service.getXcMeituanshangjinPageVO(query));
            assertEquals("live", service.consumeQuerySource());
            verifyNoInteractions(snapshots, history);
        }
    }

    @Test
    void yesterdayIconDoesNotSupplyOldInventoryOrDistance() {
        LocalDateTime yesterday = LocalDateTime.now().minusDays(1);
        StorePushedHistoryEntity old = StorePushedHistoryEntity.builder()
                .uniqId("shop").storeTypeEnum(StoreTypeEnum.XC_MANJIAN).locationId(11L)
                .icon("https://example.com/verified-store.png").leftNumber(99)
                .distanceStr("99km").createTime(yesterday).build();
        when(history.selectList(any(Wrapper.class))).thenAnswer(invocation -> {
            AbstractWrapper<?, ?, ?> query = invocation.getArgument(0);
            query.getSqlSegment(); // Materialize bound parameters before evaluating the fixture.
            LocalDateTime from = query.getParamNameValuePairs().values().stream()
                    .filter(LocalDateTime.class::isInstance).map(LocalDateTime.class::cast)
                    .min(LocalDateTime::compareTo).orElse(LocalDateTime.MAX);
            return from.isAfter(yesterday) ? List.of() : List.of(old);
        });
        StoreInfo restored = read().get(0);
        assertEquals(old.getIcon(), restored.getIcon());
        assertEquals(2, restored.getLeftNumber());
        assertNull(restored.getDistanceStr());
    }
}
