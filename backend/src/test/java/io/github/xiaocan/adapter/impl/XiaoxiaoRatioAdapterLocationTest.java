package io.github.xiaocan.adapter.impl;

import io.github.xiaocan.http.XiaoxiaoHttp;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Captures every HTTP argument without accessing the network, application context, or database. */
class XiaoxiaoRatioAdapterLocationTest {

    private XiaoxiaoRatioAdapter adapter;
    private UserService userService;
    private LocationEntity location;
    private final List<Object[]> requests = new ArrayList<>();

    @BeforeEach
    void setUp() {
        adapter = new XiaoxiaoRatioAdapter();
        userService = mock(UserService.class);
        ReflectionTestUtils.setField(adapter, "userService", userService);
        ReflectionTestUtils.setField(adapter, "enabled", true);
        ReflectionTestUtils.setField(adapter, "fallbackOwnerToken", true);
        ReflectionTestUtils.setField(adapter, "xiaoxiaoAdCode", "320206");
        location = new LocationEntity();
        location.setId(42L);
        location.setUserId(7);
        location.setCityCode(440305);
        location.setLongitude("113.930000");
        location.setLatitude("22.530000");
        UserEntity owner = new UserEntity();
        owner.setId(7);
        owner.setXiaoxiaoToken("test-location-owner-token");
        when(userService.getById(7)).thenReturn(owner);
    }

    @Test
    void keywordSearchUsesTheLocationsCityInsteadOfTheConfiguredDefault() {
        try (MockedStatic<XiaoxiaoHttp> ignored = mockHttp()) {
            List<StoreInfo> result = adapter.fetchStoreInfos(StoreTypeEnum.XX_MANJIAN, location, "test-store");

            assertEquals(1, result.size());
            assertEquals(StoreTypeEnum.XX_MANJIAN, result.get(0).getStoreTypeEnum());
            assertEquals(1, requests.size());
            assertEquals("440305", requests.get(0)[8]);
            assertEquals("test-location-owner-token", requests.get(0)[0]);
            assertEquals(location.getLatitude(), requests.get(0)[1]);
            assertEquals(location.getLongitude(), requests.get(0)[2]);
            assertEquals("test-store", requests.get(0)[5]);
        }
    }

    @Test
    void everyMonitorPageUsesTheLocationsCity() {
        try (MockedStatic<XiaoxiaoHttp> ignored = mockHttp()) {
            List<StoreInfo> result = adapter.fetchStoreInfos(StoreTypeEnum.XX_MTSJ, location, null);

            assertEquals(1, result.size());
            assertEquals(StoreTypeEnum.XX_MTSJ, result.get(0).getStoreTypeEnum());
            assertEquals(2, requests.size());
            assertTrue(requests.stream().allMatch(request -> "440305".equals(request[8])));
            assertEquals("test-next-page", requests.get(1)[6]);
            assertEquals("test-request", requests.get(1)[7]);
        }
    }

    @Test
    void missingLocationCityKeepsTheConfiguredFallback() {
        location.setCityCode(null);
        try (MockedStatic<XiaoxiaoHttp> ignored = mockHttp()) {
            adapter.fetchStoreInfos(StoreTypeEnum.XX_MANJIAN, location, null);

            assertEquals(2, requests.size());
            assertTrue(requests.stream().allMatch(request -> "320206".equals(request[8])));
        }
    }

    @Test
    void combinedPoolAcceptsACityAndCarriesItAcrossPages() {
        try (MockedStatic<XiaoxiaoHttp> ignored = mockHttp()) {
            XiaoxiaoRatioAdapter.XiaoxiaoCombinedResult result = fetchCombinedWithCity(440305);

            assertEquals(1, result.manjianStores().size());
            assertEquals(1, result.ratioStores().size());
            assertEquals(2, requests.size());
            assertTrue(requests.stream().allMatch(request -> "440305".equals(request[8])));
            assertTrue(requests.stream().allMatch(request -> "test-explicit-token".equals(request[0])));
        }
    }

    @Test
    void aPageWithTwoTiersDoesNotLoseAnAvailableAlternativeWhenIdsAreReused() {
        try (MockedStatic<XiaoxiaoHttp> http = mockStatic(XiaoxiaoHttp.class)) {
            var page = new XiaoxiaoHttp.XiaoxiaoPageVO();
            var sold = store("same", StoreTypeEnum.XX_MTSJ);
            sold.setRebateRatio(BigDecimal.valueOf(50));
            sold.setLeftNumber(0);
            var available = store("same", StoreTypeEnum.XX_MTSJ);
            available.setRebateRatio(BigDecimal.valueOf(35));
            available.setLeftNumber(2);
            page.setStoreInfos(List.of(sold, available, sold));
            var end = new XiaoxiaoHttp.XiaoxiaoPageVO();
            end.setStoreInfos(List.of());
            http.when(() -> XiaoxiaoHttp.getTaskList(any(), any(), any(), anyInt(), anyInt(), any(), any(), any(), any()))
                    .thenReturn(page, end);
            assertEquals(List.of(sold, available), fetchCombinedWithCity(440305).ratioStores());
        }
    }

    @Test
    void combinedPoolPublishesCompletedPagesBeforeRequestingTheNextPage() {
        try (MockedStatic<XiaoxiaoHttp> ignored = mockHttp()) {
            var partials = new ArrayList<XiaoxiaoRatioAdapter.XiaoxiaoCombinedResult>();
            var combined = adapter.fetchCombinedStores(location.getLongitude(), location.getLatitude(),
                    "test-explicit-token", 440305, rows -> {
                        assertEquals(1, requests.size());
                        partials.add(rows);
                    });
            assertEquals(1, partials.size());
            assertEquals("partial", partials.get(0).issue());
            assertEquals(combined.manjianStores(), partials.get(0).manjianStores());
            assertEquals(combined.ratioStores(), partials.get(0).ratioStores());
            assertNull(combined.issue());
        }
    }

    @Test
    void anInterruptedPageAndAnEmptyPageHaveDifferentMeanings() {
        try (MockedStatic<XiaoxiaoHttp> http = mockStatic(XiaoxiaoHttp.class)) {
            var page = new XiaoxiaoHttp.XiaoxiaoPageVO();
            var offer = store("valid", StoreTypeEnum.XX_MTSJ);
            offer.setRebateRatio(BigDecimal.valueOf(25));
            page.setStoreInfos(List.of(offer));
            http.when(() -> XiaoxiaoHttp.getTaskList(any(), any(), any(), anyInt(), anyInt(), any(), any(), any(), any()))
                    .thenReturn(page).thenReturn(null);
            var result = fetchCombinedWithCity(440305);
            assertEquals(1, result.ratioStores().size());
            assertEquals("partial", com.alibaba.fastjson2.JSONObject.from(result).getString("issue"));
        }
    }

    @Test
    void oldCombinedEntryKeepsItsConfiguredDefaultAfterAnotherCityRequest() {
        try (MockedStatic<XiaoxiaoHttp> ignored = mockHttp()) {
            fetchCombinedWithCity(440305);
            requests.clear();

            XiaoxiaoRatioAdapter.XiaoxiaoCombinedResult result = adapter.fetchCombinedStores(
                    location.getLongitude(), location.getLatitude(), "test-legacy-token");

            assertEquals(1, result.manjianStores().size());
            assertEquals(1, result.ratioStores().size());
            assertEquals(2, requests.size());
            assertTrue(requests.stream().allMatch(request -> "320206".equals(request[8])));
            assertTrue(requests.stream().allMatch(request -> "test-legacy-token".equals(request[0])));
        }
    }

    private XiaoxiaoRatioAdapter.XiaoxiaoCombinedResult fetchCombinedWithCity(Integer cityCode) {
        return adapter.fetchCombinedStores(location.getLongitude(), location.getLatitude(), "test-explicit-token", cityCode);
    }

    private MockedStatic<XiaoxiaoHttp> mockHttp() {
        MockedStatic<XiaoxiaoHttp> http = mockStatic(XiaoxiaoHttp.class);
        http.when(() -> XiaoxiaoHttp.getTaskList(any(), any(), any(), anyInt(), anyInt(), any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    requests.add(invocation.getArguments().clone());
                    XiaoxiaoHttp.XiaoxiaoPageVO page = new XiaoxiaoHttp.XiaoxiaoPageVO();
                    page.setPagePvId("test-next-page");
                    page.setRequestId("test-request");
                    if ((int) invocation.getArgument(3) == 1) {
                        StoreInfo manjian = store("manjian", StoreTypeEnum.XX_MANJIAN);
                        StoreInfo ratio = store("ratio", StoreTypeEnum.XX_MTSJ);
                        ratio.setRebateRatio(new BigDecimal("0.20"));
                        page.setStoreInfos(List.of(manjian, ratio));
                    } else {
                        page.setStoreInfos(List.of());
                    }
                    return page;
                });
        return http;
    }

    private static StoreInfo store(String uniqId, StoreTypeEnum storeType) {
        StoreInfo store = new StoreInfo();
        store.setUniqId(uniqId);
        store.setName(uniqId);
        store.setStoreTypeEnum(storeType);
        return store;
    }
}
