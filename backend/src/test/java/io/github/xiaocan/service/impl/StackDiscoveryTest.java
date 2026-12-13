package io.github.xiaocan.service.impl;

import com.alibaba.fastjson2.JSONObject;
import io.github.xiaocan.adapter.RatioRebatePlatformAdapter;
import io.github.xiaocan.adapter.impl.MtsjRatioAdapter;
import io.github.xiaocan.adapter.impl.XiaoxiaoRatioAdapter;
import io.github.xiaocan.mapper.StorePushedHistoryMapper;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.StoreCompareQueryDTO;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.dto.XcMeituanshangjinDTO;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.StorePushedHistoryEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.StackRebateVO;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import io.github.xiaocan.service.LocationService;
import io.github.xiaocan.service.UserService;
import io.github.xiaocan.service.WmmtService;
import io.github.xiaocan.service.XiaoChanService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.xiaocan.model.enums.StoreTypeEnum.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Exercise the actual stack service with isolated upstream and persistence boundaries. */
class StackDiscoveryTest {
    private static final String CAMPUS = "蔓味轻食Murvey·能量碗（泰州大学城店）";
    private static final String STREET = "鲜有鸡·蔬香炸鸡(泰州五一路店)";
    private final StoreCompareServiceImpl service = new StoreCompareServiceImpl();
    private final XiaoChanService xc = mock(XiaoChanService.class);
    private final WmmtService wm = mock(WmmtService.class);
    private final StorePushedHistoryMapper history = mock(StorePushedHistoryMapper.class);
    private final List<StoreInfo> full = new ArrayList<>();
    private final List<StoreInfo> rewards = new ArrayList<>();
    private final List<StoreInfo> xxRewards = new ArrayList<>();
    private final List<StoreInfo> xxFull = new ArrayList<>();
    private final StoreCompareQueryDTO query = new StoreCompareQueryDTO();

    @AfterEach
    void close() {
        service.shutdownExecutors();
    }

    @BeforeEach
    void setup() {
        LocationEntity location = new LocationEntity();
        location.setId(42L);
        location.setUserId(7);
        location.setCityCode(321200);
        location.setAddress("泰州市海陵区");
        location.setLongitude("119.92");
        location.setLatitude("32.46");
        LocationService locations = mock(LocationService.class);
        when(locations.getById(42L)).thenReturn(location);
        UserEntity user = new UserEntity();
        user.setId(7);
        user.setWaimaiToken("fixture-wm");
        user.setXiaoxiaoToken("fixture-xx");
        UserService users = mock(UserService.class);
        when(users.getByCurrentRequest()).thenReturn(user);
        XiaoxiaoRatioAdapter xx = mock(XiaoxiaoRatioAdapter.class);
        when(xx.resolveToken(any(), any())).thenReturn("fixture-xx");
        when(xx.fetchCombinedStores(any(), any(), any(), any(), any())).thenAnswer(inv ->
                new XiaoxiaoRatioAdapter.XiaoxiaoCombinedResult(xxFull, xxRewards));
        RatioRebatePlatformAdapter mt = mock(RatioRebatePlatformAdapter.class);
        when(mt.getPlatformName()).thenReturn("美团赏金");
        when(mt.fetchRatioStores(any(), any(), isNull())).thenReturn(rewards);
        when(xc.getList(any(), any(), any(), anyInt(), any())).thenReturn(full);
        when(wm.getShopList(anyString(), any())).thenReturn(page(List.of()));
        ReflectionTestUtils.setField(service, "locationService", locations);
        ReflectionTestUtils.setField(service, "userService", users);
        ReflectionTestUtils.setField(service, "xiaoChanService", xc);
        ReflectionTestUtils.setField(service, "wmmtService", wm);
        ReflectionTestUtils.setField(service, "storePushedHistoryMapper", history);
        ReflectionTestUtils.setField(service, "xiaoxiaoRatioAdapter", xx);
        ReflectionTestUtils.setField(service, "ratioAdapters", List.of(mt));
        query.setLocationId(42L);
    }

    @Test
    void latestShopStockImmediatelyReplacesTheCachedListWithoutFetchingOtherChannels() {
        var old = base(STREET, 2000);
        old.setLeftNumber(0);
        full.add(old);
        rewards.add(reward(XC_MTSJ, STREET, 2000, "p", "o", 25, 4));
        query.setAvailabilityFilter("AVAILABLE");
        assertTrue(results().isEmpty());
        long now = System.currentTimeMillis();
        var updated = base(STREET, 2000);
        updated.setLeftNumber(6);
        updated.setObservedAt(now);
        when(xc.snapshot(321200,"119.92","32.46",42L)).thenReturn(
                new io.github.xiaocan.model.vo.XcSnapshot(List.of(updated),"cache",now-45_000,now-47_000,now+60_000,2,false));
        var rows = results();
        assertEquals(1,rows.size());
        assertEquals(6,rows.get(0).getXiaochanStore().getLeftNumber());
        verify(xc,times(1)).getList(any(),any(),any(),anyInt(),any());
        verify(wm,times(1)).getShopList(anyString(),any());
        var status = service.getPoolStatus(null,null,"",42L,321200);
        assertEquals(now-45_000,status.getCachedAt());
    }

    @Test
    void aLocalReadWithColdCachesStartsNoPlatformCalls() {
        var local = JSONObject.parseObject("{\"locationId\":42,\"localOnly\":true}",StoreCompareQueryDTO.class);
        assertTrue(service.findStackRebateOpportunities(local).isEmpty());
        verify(xc,never()).getList(any(),any(),any(),anyInt(),any());
        verify(wm,never()).getShopList(anyString(),any());
    }

    @Test
    void localCampusIsNotAnAdministrativeDistrictAndExactBranchCanHaveARouteDetour() {
        full.add(base(CAMPUS, 2366));
        xxRewards.add(reward(XX_MTSJ, CAMPUS, 3500, "poi-1", "offer", 25, 4));
        assertEquals(List.of(CAMPUS), results().stream().map(StackRebateVO::getStoreName).toList());
    }

    @Test
    void onlyTheMatchingLivePoiCanSupplyAMissingRewardDistance() {
        full.add(base(STREET, 2425));
        var noDistance = reward(XC_MTSJ, STREET, null, "poi-1", "same", 40, 2);
        rewards.add(noDistance);
        xxRewards.add(reward(XX_MTSJ, STREET, 3200, "poi-1", "same", 25, 4));
        var list = results();
        assertEquals(1, list.size(), "the two channels use the same POI and plan IDs");
        var result = list.get(0);
        assertEquals("美团赏金", result.getRatioPlatformName());
        assertEquals(3200, result.getRatioStore().getDistance());
        assertEquals(2, result.getAllRatioCandidates().size(), "different channels may use the same IDs");
        assertNull(noDistance.getDistance(), "inference must never mutate the cached upstream offer");
    }

    @Test
    void aSimilarNameAloneCannotInventDistanceOrCrossBranches() {
        full.add(base(STREET, 2425));
        rewards.add(reward(XC_MTSJ, STREET, null, "unrelated", "a", 60, 3));
        xxRewards.add(reward(XX_MTSJ, "鲜有鸡·蔬香炸鸡(泰州万达店)", 2400, "unrelated", "b", 50, 2));
        xxRewards.add(reward(XX_MTSJ, STREET, 4900, "far", "c", 55, 2));
        xxRewards.add(reward(XX_MTSJ, STREET, 3900, "detour", "d", 45, 2));
        assertTrue(results().isEmpty());
    }

    @Test
    void conflictingBranchesAndForeignStoresStayExcluded() {
        String outer = "江南小馆（惠山万达店）";
        String foreign = "龙记（车陂南店）";
        for (var name : List.of(outer, foreign, "如意馄饨(坡子街商业中心店·干拌面·炸鸡排)")) {
            full.add(base(name, 2000));
        }
        for (var name : List.of(outer, foreign, "如意馄饨(海陵二中店·干拌面·炸鸡排)")) {
            xxRewards.add(reward(XX_MTSJ, name, 2100, name, "offer", 50, 3));
        }
        assertTrue(results().isEmpty());
    }

    @Test
    void zeroAndPaidAlternativesAreFilteredBeforeChoosingOnePerShop() {
        full.add(base(STREET, 1600));
        rewards.add(reward(XC_MTSJ, STREET, 1750, "shop", "sold", 50, 0));
        rewards.add(reward(XC_MTSJ, STREET, 1750, "shop", "available", 30, 4));
        var best = results().get(0);
        assertFalse(best.getIsFreeMeal());
        assertEquals(best.getNetCost(), best.getAllRatioCandidates().get(0).getNetCost());
        query.setAvailabilityFilter("UNAVAILABLE");
        var unavailable = results();
        assertEquals(1, unavailable.size());
        assertTrue(unavailable.get(0).getIsFreeMeal());
        var free = JSONObject.parseObject("{\"locationId\":42,\"onlyFreeMeal\":true}", StoreCompareQueryDTO.class);
        var freeOffer = service.findStackRebateOpportunities(free).get(0);
        assertTrue(freeOffer.getIsFreeMeal());
        assertFalse(freeOffer.getBothAvailable());
        free.setAvailabilityFilter("AVAILABLE");
        assertTrue(service.findStackRebateOpportunities(free).isEmpty());
    }

    @Test
    void allPlansKeepsEveryDistinctPairAtEveryPriceWithoutMultiplyingReminderRows() {
        full.add(base(STREET, 1600));
        var otherTier = base(STREET, 1600);
        otherTier.setPrice(BigDecimal.valueOf(40));
        otherTier.setRebatePrice(BigDecimal.valueOf(5));
        full.add(otherTier);
        full.add(otherTier); // same offer appearing on a second page
        rewards.add(reward(XC_MTSJ, STREET, 1750, "shop", "sold", 50, 0));
        rewards.add(reward(XC_MTSJ, STREET, 1750, "shop", "available", 20, 4));

        var all = JSONObject.parseObject("{\"locationId\":42,\"includeAllPlans\":true}", StoreCompareQueryDTO.class);
        var plans = service.findStackRebateOpportunities(all);
        assertEquals(List.of("6.00", "27.00", "0.00", "15.00"),
                plans.stream().map(vo -> vo.getNetCost().toPlainString()).toList());
        assertEquals(1, service.getPoolStatus(null, null, null, 42L, 321200).getPairedShopCount());
        all.setPreviewOnly(true);
        assertEquals(4, service.findStackRebateOpportunities(all).size());
        all.setPreviewOnly(false);
        all.setOnlyFreeMeal(true);
        assertEquals(1, service.findStackRebateOpportunities(all).size());
        all.setAvailabilityFilter("AVAILABLE");
        assertTrue(service.findStackRebateOpportunities(all).isEmpty());
        all.setOnlyFreeMeal(false);
        assertEquals(2, service.findStackRebateOpportunities(all).size());

        query.setAvailabilityFilter("AVAILABLE");
        var reminders = results();
        assertEquals(1, reminders.size());
        assertEquals(new BigDecimal("6.00"), reminders.get(0).getNetCost());
    }

    @Test
    void matchingCanSearchByBrandAndBranchOrByTheRewardName() {
        full.add(base("小碗家（泰州五一路店）", 2000));
        xxRewards.add(reward(XX_MTSJ, "小碗家·现炒盖饭(泰州五一路店)", 2100, "poi", "a", 25, 1));
        query.setKeyword("小碗家 五一路");
        assertEquals(1, results().size());
        query.setKeyword("现炒盖饭");
        assertEquals(1, results().size());
        query.setKeyword("小碗家 万达");
        assertTrue(results().isEmpty());
    }

    @Test
    void targetedFullRebateSearchOnlyFillsTheRequestedShopAndDoesNotChangeTheAddressPool() {
        String brand = "新街小馆";
        var shop = "新街小馆（海陵二中店）";
        var unrelated = "新街小馆（城西店）";
        full.add(base(unrelated, 1400));
        rewards.add(reward(XC_MTSJ, shop, 1450, "shop", "offer", 50, 3));
        when(xc.searchList(brand, 321200, "119.92", "32.46", 42L))
                .thenReturn(List.of(base(shop, 1400), base("别的店", 1500)));
        assertTrue(results().isEmpty());
        verify(xc, never()).searchList(any(), any(), any(), any(), any());
        query.setKeyword("新街小馆 海陵二中");
        query.setOnlyFreeMeal(true);
        assertEquals(List.of(shop), results().stream().map(StackRebateVO::getStoreName).toList());
        query.setAvailabilityFilter("AVAILABLE");
        assertEquals(1, results().size());
        verify(xc, times(1)).searchList(brand, 321200, "119.92", "32.46", 42L);
        assertEquals(1, JSONObject.from(service.getPoolStatus(null, null, query.getKeyword(), 42L, 321200))
                .getIntValue("pairedShopCount"));
        query.setKeyword("");
        assertTrue(results().isEmpty());
        assertEquals(1, service.getPoolStatus(null, null, null, 42L, 321200).getLocalFullCount());
    }

    @Test
    void locallyMatchedBrandsFromDifferentBranchesAreExplainedAndHistoricalSearchCannotJoin() {
        String brand = "如意馄饨";
        String branch = "如意馄饨(海陵二中店·干拌面·炸鸡排)";
        full.add(base("如意馄饨(坡子街商业中心店·干拌面·炸鸡排)", 1550));
        rewards.add(reward(XC_MTSJ, branch, 1400, "shop", "offer", 50, 3));
        var past = base(branch, 1380);
        past.setHistorical(true);
        when(xc.searchList(eq(brand), any(), any(), any(), any())).thenReturn(List.of(past));
        query.setKeyword(brand);
        assertTrue(results().isEmpty());
        var status = JSONObject.from(service.getPoolStatus(null, null, brand, 42L, 321200));
        assertEquals(1, status.getInteger("matchedFullShopCount"));
        assertEquals(1, status.getInteger("matchedRatioShopCount"));
        assertEquals(0, status.getInteger("pairedShopCount"));
        assertNull(service.getPoolStatus(null, null, "另一家", 42L, 321200));
    }

    @Test
    void filteringAnExistingPairOrSearchingForAnUnknownBrandDoesNotTriggerExternalSearches() {
        full.add(base(STREET, 1600));
        rewards.add(reward(XC_MTSJ, STREET, 1750, "shop", "paid", 30, 1));
        query.setKeyword("鲜有鸡");
        query.setOnlyFreeMeal(true);
        assertTrue(results().isEmpty());
        query.setKeyword("未知小馆");
        assertTrue(results().isEmpty());
        verify(xc, never()).searchList(any(), any(), any(), any(), any());
    }

    @Test
    void successfulWaimaiRecoveryIsNotDiscardedWhenOtherChannelsAreCached() {
        full.add(base(STREET, 2425));
        rewards.add(reward(XC_MTSJ, "另一家小店", 2222, "p", "o", 40, 2));
        when(wm.getShopList(anyString(), any(WmmtShopListDTO.class)))
                .thenThrow(new IllegalStateException("Read timed out"))
                .thenReturn(page(List.of(reward(WM_MTSJ, STREET, 2490, "wm", "wm", 50, 5))));
        assertTrue(results().isEmpty());
        assertEquals(1, results().size());
        verify(xc, times(1)).getList(any(), any(), any(), anyInt(), any());
    }

    @Test
    void timeoutIsVisibleAndCompletedPagesAreKept() {
        full.add(base(STREET, 1800));
        var first = page(List.of(reward(WM_MTSJ, STREET, 1850, "wm", "offer", 25, 3)));
        first.setScrollPageData("more");
        when(wm.getShopList(anyString(), any(WmmtShopListDTO.class)))
                .thenReturn(first).thenThrow(new IllegalStateException("Read timed out"));
        assertEquals(1, results().size());
        var status = JSONObject.from(service.getPoolStatus(null, null, null, 42L, 321200));
        assertNotNull(status.getJSONObject("channelIssues"));
        assertEquals("partial", status.getJSONObject("channelIssues").getString("歪麦"));
    }

    @Test
    void listSnapshotsNeverActAsCurrentStockAndDoNotTriggerExtraSearches() {
        full.add(base(STREET, 2100));
        when(xc.consumeQuerySource()).thenReturn("snapshot");
        rewards.add(reward(XC_MTSJ, STREET, 2100, "p", "o", 50, 4));
        query.setKeyword("鲜有鸡");
        query.setAvailabilityFilter("AVAILABLE");
        assertTrue(results().isEmpty());
        query.setAvailabilityFilter("ALL");
        assertTrue(results().get(0).isHistorical());
        query.setOnlyFreeMeal(true);
        assertTrue(results().isEmpty(), "old coupons cannot count as free meals");
        verify(xc, never()).searchList(any(), any(), any(), any(), any());
    }

    @Test
    void mixedFallbackDoesNotPromoteAHistoryRowToGrabbable() {
        var old = base(STREET, 2000);
        old.setHistorical(true);
        full.add(old);
        full.add(base(CAMPUS, 2000));
        when(xc.consumeQuerySource()).thenReturn("fallback");
        rewards.add(reward(XC_MTSJ, STREET, 2000, "p", "o", 50, 4));
        rewards.add(reward(XC_MTSJ, CAMPUS, 2000, "p2", "o", 50, 4));
        query.setAvailabilityFilter("AVAILABLE");
        assertEquals(List.of(CAMPUS), results().stream().map(StackRebateVO::getStoreName).toList());
        var status = service.getPoolStatus(null, null, null, 42L, 321200);
        assertEquals(1, status.getLocalFullCount());
        assertEquals("fallback", status.getChannelIssues().get("小蚕满减"));
    }

    @Test
    void emptyOrExpiredMeituanSnapshotCannotHideAMissingChannel() {
        MtsjRatioAdapter adapter = new MtsjRatioAdapter();
        ReflectionTestUtils.setField(adapter, "xiaoChanService", xc);
        ReflectionTestUtils.setField(service, "ratioAdapters", List.of(adapter));
        var page = new XcMeituanshangjinPageVO();
        page.setStoreInfos(List.of(reward(XC_MTSJ, STREET, 2100, "p", "o", 50, 4)));
        when(xc.getXcMeituanshangjinPageVO(any())).thenReturn(page);
        when(xc.consumeQuerySource()).thenReturn("snapshot");
        results();
        verify(xc, times(1)).getXcMeituanshangjinPageVO(any());
    }

    @Test
    void localUpdatesRetainTheSameHistoryAsTheManualListAndNeverMarkItAvailable() {
        var stamp = java.time.LocalDateTime.now().withNano(0);
        var past=StorePushedHistoryEntity.builder().name(STREET).uniqId("archived").type(1)
                .storeTypeEnum(XC_MANJIAN).price(BigDecimal.valueOf(20)).rebatePrice(BigDecimal.TEN)
                .createTime(stamp).leftNumber(3).distanceStr("2.4km").locationId(42L).build();
        when(history.selectList(any())).thenReturn(List.of(past));
        rewards.add(reward(XC_MTSJ, STREET, 2400, "p", "o", 50, 4));
        query.setIncludeAllPlans(true);
        var manual = results();
        assertEquals(1,manual.size());
        assertTrue(manual.get(0).isHistorical());
        clearInvocations(history);
        query.setLocalOnly(true);
        var synced = results();
        assertEquals(1,synced.size());
        assertTrue(synced.get(0).isHistorical());
        assertFalse(synced.get(0).getBothAvailable());
        assertEquals(stamp.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
                synced.get(0).getXiaochanStore().getObservedAt());
        query.setOnlyFreeMeal(true);
        assertTrue(results().isEmpty());
        query.setOnlyFreeMeal(false);
        query.setAvailabilityFilter("AVAILABLE");
        assertTrue(results().isEmpty());
        verifyNoInteractions(history);
    }

    @Test
    void aPastNotificationCannotProveThatStockIsStillAvailable() {
        StorePushedHistoryEntity past = new StorePushedHistoryEntity();
        past.setName(STREET);
        past.setUniqId("previous");
        past.setStoreTypeEnum(XC_MANJIAN);
        past.setType(1);
        past.setDistanceStr("2.4km");
        past.setPrice(BigDecimal.valueOf(20));
        past.setRebatePrice(BigDecimal.TEN);
        past.setLeftNumber(3);
        when(history.selectList(any())).thenReturn(List.of(past));
        rewards.add(reward(XC_MTSJ, STREET, 2400, "p", "o", 50, 4));
        query.setAvailabilityFilter("AVAILABLE");
        assertTrue(results().isEmpty());
    }

    @Test
    void meituanPagingCarriesTheSelectedLocationAcrossWorkerThreads() {
        MtsjRatioAdapter adapter = new MtsjRatioAdapter();
        ReflectionTestUtils.setField(adapter, "xiaoChanService", xc);
        ReflectionTestUtils.setField(service, "ratioAdapters", List.of(adapter));
        var first = new XcMeituanshangjinPageVO();
        first.setPagePvId("next");
        first.setStoreInfos(List.of(reward(XC_MTSJ, STREET, 2000, "p", "o", 25, 2)));
        var last = new XcMeituanshangjinPageVO();
        last.setStoreInfos(List.of());
        when(xc.getXcMeituanshangjinPageVO(any())).thenReturn(first, last);
        results();
        var seen = org.mockito.ArgumentCaptor.forClass(XcMeituanshangjinDTO.class);
        verify(xc, times(2)).getXcMeituanshangjinPageVO(seen.capture());
        for (var dto : seen.getAllValues()) {
            assertEquals(42L, dto.getLocationId());
            assertEquals(321200, dto.getCityCode());
        }
    }

    @Test
    void previewReadsOnlyTheCurrentAddressAndNeverStartsAChannelOrOverwritesFinalStatus() {
        var preview = JSONObject.parseObject("{\"locationId\":42,\"previewOnly\":true}", StoreCompareQueryDTO.class);
        assertTrue(service.findStackRebateOpportunities(preview).isEmpty());
        verify(xc, never()).getList(any(), any(), any(), anyInt(), any());
        verifyNoInteractions(history);
        full.add(base(STREET, 1600));
        rewards.add(reward(XC_MTSJ, STREET, 1750, "shop", "paid", 30, 2));
        assertEquals(1, results().size());
        preview.setOnlyFreeMeal(true);
        assertTrue(service.findStackRebateOpportunities(preview).isEmpty());
        preview.setOnlyFreeMeal(false);
        assertEquals(1, service.findStackRebateOpportunities(preview).size());
        preview.setLocationId(43L);
        assertTrue(service.findStackRebateOpportunities(preview).isEmpty());
        assertNull(service.getPoolStatus(null, null, null, 43L, 321200));
        verify(xc, times(1)).getList(any(), any(), any(), anyInt(), any());
        verify(wm, times(1)).getShopList(anyString(), any());
    }

    @Test
    void simultaneousRequestsForTheSamePoolShareOneColdFetch() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(xc.getList(any(), any(), any(), anyInt(), any())).thenAnswer(inv -> {
            calls.incrementAndGet();
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            return List.of(base(STREET, 2000));
        });
        rewards.add(reward(XC_MTSJ, STREET, 2000, "p", "o", 30, 1));
        var first = CompletableFuture.supplyAsync(this::results);
        assertTrue(started.await(5, TimeUnit.SECONDS));
        var second = CompletableFuture.supplyAsync(this::results);
        try {
            // Both callers must have entered the service before releasing the slow response.
            var locations = (LocationService) ReflectionTestUtils.getField(service, "locationService");
            verify(locations, timeout(3000).atLeast(2)).getById(42L);
        } finally {
            release.countDown();
        }
        assertEquals(1, first.get(5, TimeUnit.SECONDS).size());
        assertEquals(1, second.get(5, TimeUnit.SECONDS).size());
        assertEquals(1, calls.get());
    }

    private List<StackRebateVO> results() {
        return service.findStackRebateOpportunities(query);
    }

    private static StoreInfo base(String name, int distance) {
        return StoreInfo.builder().name(name).type(1).storeTypeEnum(XC_MANJIAN)
                .uniqId("base-" + name).promotionId("full").price(BigDecimal.valueOf(20))
                .rebatePrice(BigDecimal.TEN).leftNumber(3).distance(distance).build();
    }

    private static StoreInfo reward(StoreTypeEnum channel, String name, Integer meters,
                                    String shop, String plan, int percent, int stock) {
        return StoreInfo.builder().name(name).type(1).storeTypeEnum(channel)
                .uniqId(shop).promotionId(plan).rebateRatio(BigDecimal.valueOf(percent))
                .leftNumber(stock).distance(meters).build();
    }

    private static WmPageVO page(List<StoreInfo> offers) {
        WmPageVO page = new WmPageVO();
        page.setStoreInfos(offers);
        return page;
    }
}
