package io.github.xiaocan.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.xiaocan.adapter.impl.XiaoxiaoRatioAdapter;
import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.http.XiaoxiaoHttp;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.FavoriteStoreQueryDTO;
import io.github.xiaocan.model.dto.SaveFavoriteDTO;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.dto.XcMeituanshangjinDTO;
import io.github.xiaocan.model.entity.FavoriteStoreEntity;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.StorePushedHistoryVO;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import io.github.xiaocan.service.LocationService;
import io.github.xiaocan.service.UserService;
import io.github.xiaocan.service.WmmtService;
import io.github.xiaocan.service.XiaoChanService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.MockitoAnnotations;
import org.mockito.Spy;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Pure unit tests: persistence and upstream calls are replaced; no Spring context or database is opened. */
class FavoriteStoreServiceImplTest {

    @Spy
    @InjectMocks
    private FavoriteStoreServiceImpl service;
    @Mock
    private UserService userService;
    @Mock
    private LocationService locationService;
    @Mock
    private XiaoChanService xiaoChanService;
    @Mock
    private WmmtService wmmtService;
    @Spy
    private XiaoxiaoRatioAdapter xiaoxiaoRatioAdapter = new XiaoxiaoRatioAdapter();

    private AutoCloseable mocks;
    private UserEntity user;
    private LocationEntity location;

    @BeforeEach
    void setUp() {
        mocks = MockitoAnnotations.openMocks(this);
        user = new UserEntity();
        user.setId(7);
        user.setWaimaiToken("test-user-wm-token");
        user.setXiaoxiaoToken("test-user-xx-token");
        location = new LocationEntity();
        location.setId(42L);
        location.setUserId(user.getId());
        location.setCityCode(440305);
        location.setLongitude("113.930000");
        location.setLatitude("22.530000");
        when(userService.getByCurrentRequest()).thenReturn(user);
        when(locationService.getById(location.getId())).thenReturn(location);
        ReflectionTestUtils.setField(xiaoxiaoRatioAdapter, "userService", userService);
        ReflectionTestUtils.setField(xiaoxiaoRatioAdapter, "fallbackOwnerToken", true);
    }

    @AfterEach
    void tearDown() throws Exception {
        service.shutdownFetchPool();
        ExecutorService executor = (ExecutorService) ReflectionTestUtils.getField(service, "favoriteFetchExecutor");
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS), "favorite workers must stop after each test");
        mocks.close();
    }

    @Test
    void defaultTenItemPageWaitsForCapacityInsteadOfRejectingTheNinthFavorite() throws Exception {
        List<FavoriteStoreEntity> favorites = IntStream.range(0, 10)
                .mapToObj(i -> favorite(i + 1L, "store-" + i, StoreTypeEnum.XC_MANJIAN)).toList();
        stubPage(favorites);
        CountDownLatch eightStarted = new CountDownLatch(8);
        CountDownLatch release = new CountDownLatch(1);
        org.mockito.stubbing.Answer<List<StoreInfo>> fetch = invocation -> {
            eightStarted.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return List.of(store(invocation.getArgument(0), StoreTypeEnum.XC_MANJIAN));
        };
        when(xiaoChanService.searchList(anyString(), anyInt(), anyString(), anyString())).thenAnswer(fetch);
        when(xiaoChanService.searchList(anyString(), anyInt(), anyString(), anyString(), anyLong())).thenAnswer(fetch);
        ExecutorService requestThread = Executors.newSingleThreadExecutor();
        try {
            Future<Page<StoreInfo>> request = requestThread.submit(() -> service.queryFavoriteStores(query()));
            assertTrue(eightStarted.await(5, TimeUnit.SECONDS));
            try {
                assertThrows(TimeoutException.class, () -> request.get(200, TimeUnit.MILLISECONDS),
                        "the request should wait for its queued favorites, not fail on submission");
            } finally {
                release.countDown();
            }
            Page<StoreInfo> result = request.get(5, TimeUnit.SECONDS);
            assertEquals(10, result.getRecords().size());
            assertEquals(10, result.getTotal());
            assertTrue(result.getRecords().stream().allMatch(StoreInfo::getExists));
            assertEquals(favorites.stream().map(FavoriteStoreEntity::getId).toList(),
                    result.getRecords().stream().map(StoreInfo::getFavoriteId).toList());
        } finally {
            release.countDown();
            requestThread.shutdownNow();
        }
    }

    @Test
    void rejectedFetchFallsBackToSavedFavoriteWithoutFailingThePage() {
        FavoriteStoreEntity favorite = favorite(11L, "unavailable-store", StoreTypeEnum.XC_MANJIAN);
        stubPage(List.of(favorite));
        service.shutdownFetchPool();

        Page<StoreInfo> result = assertDoesNotThrow(() -> service.queryFavoriteStores(query()));

        assertEquals(1, result.getTotal());
        assertEquals(11L, result.getRecords().get(0).getFavoriteId());
        assertEquals("unavailable-store", result.getRecords().get(0).getUniqId());
        assertFalse(result.getRecords().get(0).getExists());
        verifyNoInteractions(xiaoChanService);
    }

    @Test
    void saveFavoriteRejectsAnotherUsersLocationBeforeDeletingOrInserting() {
        location.setUserId(8);
        stubWrites();

        BusinessException failure = assertThrows(BusinessException.class, () -> service.saveFavorite(saveDto()));

        assertEquals("无权访问该地址", failure.getMessage());
        verify(service, never()).remove(any(Wrapper.class));
        verify(service, never()).save(any(FavoriteStoreEntity.class));
    }

    @Test
    void saveFavoriteRejectsAMissingLocationBeforeWriting() {
        when(locationService.getById(location.getId())).thenReturn(null);
        stubWrites();

        BusinessException failure = assertThrows(BusinessException.class, () -> service.saveFavorite(saveDto()));

        assertEquals("地址不存在", failure.getMessage());
        verify(service, never()).remove(any(Wrapper.class));
        verify(service, never()).save(any(FavoriteStoreEntity.class));
    }

    @Test
    void saveFavoriteRejectsANullLocationIdBeforeWriting() {
        SaveFavoriteDTO dto = saveDto();
        dto.setLocationId(null);
        stubWrites();

        BusinessException failure = assertThrows(BusinessException.class, () -> service.saveFavorite(dto));

        assertEquals("locationId不能为空", failure.getMessage());
        verify(service, never()).remove(any(Wrapper.class));
        verify(service, never()).save(any(FavoriteStoreEntity.class));
    }

    @Test
    void saveFavoriteStillSavesAnOwnedLocation() {
        stubWrites();
        doAnswer(invocation -> {
            FavoriteStoreEntity favorite = invocation.getArgument(0);
            favorite.setId(91L);
            return true;
        }).when(service).save(any(FavoriteStoreEntity.class));

        assertEquals(91L, service.saveFavorite(saveDto()));

        ArgumentCaptor<FavoriteStoreEntity> saved = ArgumentCaptor.forClass(FavoriteStoreEntity.class);
        verify(service).save(saved.capture());
        assertEquals(user.getId(), saved.getValue().getUserId());
        assertEquals(location.getId(), saved.getValue().getLocationId());
        assertEquals("same-store", saved.getValue().getUniqId());
    }

    @Test
    void aConfirmedFavoriteUsesTheSameStockAsTheListAndDoesNotRepeatTheSearch() {
        var fav = favorite(43L, "same-store", StoreTypeEnum.XC_MANJIAN);
        fav.setType(1);
        stubPage(List.of(fav));
        var fresh = store("same-store",StoreTypeEnum.XC_MANJIAN);
        fresh.setObservedAt(System.currentTimeMillis());
        fresh.setType(1);
        fresh.setLeftNumber(0);
        when(xiaoChanService.confirmedShop(location, "same-store", 1)).thenReturn(List.of(fresh));
        var row = service.queryFavoriteStores(query()).getRecords().get(0);
        assertEquals(0,row.getLeftNumber());
        assertEquals(fresh.getObservedAt(),row.getObservedAt());
        assertTrue(row.getExists());
        assertEquals(fav.getId(),row.getFavoriteId());
        verify(xiaoChanService,never()).searchList(anyString(),anyInt(),anyString(),anyString(),anyLong());
    }

    @Test
    void favoriteSearchCannotReturnADifferentDeliveryPlatformAtTheSameId() {
        var fav = favorite(44L, "same-store", StoreTypeEnum.XC_MANJIAN);
        fav.setType(1);
        stubPage(List.of(fav));
        var foreign = store("same-store",StoreTypeEnum.XC_MANJIAN);
        foreign.setType(2);
        foreign.setLeftNumber(8);
        when(xiaoChanService.searchList(anyString(),anyInt(),anyString(),anyString(),anyLong())).thenReturn(List.of(foreign));
        var row = service.queryFavoriteStores(query()).getRecords().get(0);
        assertFalse(row.getExists());
        assertNull(row.getLeftNumber());
    }

    @Test
    void waimaiFetchCarriesTheRequestUsersTokenAndLocationToTheWorker() {
        FavoriteStoreEntity favorite = favorite(21L, "same-store", StoreTypeEnum.WM_MANJIAN);
        stubPage(List.of(favorite));
        WmPageVO upstream = new WmPageVO();
        upstream.setStoreInfos(List.of(store("same-store", StoreTypeEnum.WM_MANJIAN)));
        when(wmmtService.getShopList(any(WmmtShopListDTO.class))).thenReturn(upstream);
        when(wmmtService.getShopList(anyString(), any(WmmtShopListDTO.class))).thenReturn(upstream);

        Page<StoreInfo> result = service.queryFavoriteStores(query());

        ArgumentCaptor<WmmtShopListDTO> sent = ArgumentCaptor.forClass(WmmtShopListDTO.class);
        verify(wmmtService).getShopList(eq(user.getWaimaiToken()), sent.capture());
        verify(wmmtService, never()).getShopList(any(WmmtShopListDTO.class));
        assertEquals(location.getId(), sent.getValue().getLocationId());
        assertEquals(location.getCityCode(), sent.getValue().getCityCode());
        assertEquals(location.getLatitude(), sent.getValue().getLatitude());
        assertEquals(location.getLongitude(), sent.getValue().getLongitude());
        assertTrue(result.getRecords().get(0).getExists());
        verify(userService, times(1)).getByCurrentRequest();
    }

    @Test
    void waimaiFetchKeepsTheExistingOwnerTokenFallback() {
        user.setWaimaiToken(null);
        UserEntity owner = new UserEntity();
        owner.setWaimaiToken("test-owner-wm-token");
        when(userService.getById(1)).thenReturn(owner);
        stubPage(List.of(favorite(22L, "same-store", StoreTypeEnum.WM_MANJIAN)));
        WmPageVO upstream = new WmPageVO();
        upstream.setStoreInfos(List.of());
        when(wmmtService.getShopList(any(WmmtShopListDTO.class))).thenReturn(upstream);
        when(wmmtService.getShopList(anyString(), any(WmmtShopListDTO.class))).thenReturn(upstream);

        service.queryFavoriteStores(query());

        verify(wmmtService).getShopList(eq(owner.getWaimaiToken()), any(WmmtShopListDTO.class));
    }

    @Test
    void xiaoxiaoFetchCarriesUserTokenAndAddressCityCode() {
        stubPage(List.of(favorite(31L, "same-store", StoreTypeEnum.XX_MANJIAN)));
        AtomicReference<Object[]> sent = mockXiaoxiaoWorker();

        Page<StoreInfo> result = service.queryFavoriteStores(query());

        assertNotNull(sent.get());
        assertEquals(user.getXiaoxiaoToken(), sent.get()[0]);
        assertEquals(location.getLatitude(), sent.get()[1]);
        assertEquals(location.getLongitude(), sent.get()[2]);
        assertEquals(location.getCityCode().toString(), sent.get()[8]);
        assertTrue(result.getRecords().get(0).getExists());
    }

    @Test
    void xiaoxiaoFetchKeepsOwnerTokenFallbackWhenEnabled() {
        user.setXiaoxiaoToken(null);
        UserEntity owner = new UserEntity();
        owner.setXiaoxiaoToken("test-owner-xx-token");
        when(userService.getById(1)).thenReturn(owner);
        stubPage(List.of(favorite(32L, "same-store", StoreTypeEnum.XX_MANJIAN)));
        AtomicReference<Object[]> sent = mockXiaoxiaoWorker();

        service.queryFavoriteStores(query());

        assertNotNull(sent.get());
        assertEquals(owner.getXiaoxiaoToken(), sent.get()[0]);
    }

    @Test
    void xiaoxiaoFetchRespectsDisabledOwnerFallbackAndUsesConfiguredToken() {
        user.setXiaoxiaoToken(null);
        ReflectionTestUtils.setField(xiaoxiaoRatioAdapter, "fallbackOwnerToken", false);
        ReflectionTestUtils.setField(xiaoxiaoRatioAdapter, "xiaoxiaoToken", "test-config-xx-token");
        stubPage(List.of(favorite(33L, "same-store", StoreTypeEnum.XX_MANJIAN)));
        AtomicReference<Object[]> sent = mockXiaoxiaoWorker();

        service.queryFavoriteStores(query());

        assertNotNull(sent.get());
        assertEquals("test-config-xx-token", sent.get()[0]);
        verify(userService, never()).getById(1);
    }

    @Test
    void xiaoxiaoWithoutAnyTokenKeepsSavedDataInsteadOfAnonymousPlaceholderResults() {
        user.setXiaoxiaoToken(null);
        stubPage(List.of(favorite(34L, "same-store", StoreTypeEnum.XX_MANJIAN)));
        AtomicReference<Object[]> sent = mockXiaoxiaoWorker();

        Page<StoreInfo> result = service.queryFavoriteStores(query());

        assertNull(sent.get(), "anonymous Xiaoxiao responses contain placeholder data and must not be fetched");
        assertFalse(result.getRecords().get(0).getExists());
        assertEquals(34L, result.getRecords().get(0).getFavoriteId());
    }

    @Test
    void xiaochanSearchKeepsTheAuthorizedLocationForSnapshotFallback() {
        stubPage(List.of(favorite(41L, "same-store", StoreTypeEnum.XC_MANJIAN)));

        service.queryFavoriteStores(query());

        verify(xiaoChanService).searchList("same-store", location.getCityCode(), location.getLongitude(),
                location.getLatitude(), location.getId());
    }

    @Test
    void xiaochanBountyKeepsTheAuthorizedLocationAndCity() {
        stubPage(List.of(favorite(42L, "same-store", StoreTypeEnum.XC_MTSJ)));
        XcMeituanshangjinPageVO upstream = new XcMeituanshangjinPageVO();
        upstream.setStoreInfos(List.of());
        when(xiaoChanService.getXcMeituanshangjinPageVO(any())).thenReturn(upstream);

        service.queryFavoriteStores(query());

        ArgumentCaptor<XcMeituanshangjinDTO> sent = ArgumentCaptor.forClass(XcMeituanshangjinDTO.class);
        verify(xiaoChanService).getXcMeituanshangjinPageVO(sent.capture());
        assertEquals(location.getId(), sent.getValue().getLocationId());
        assertEquals(location.getCityCode(), sent.getValue().getCityCode());
    }

    @Test
    void fillFavoriteIdsKeepsBothActivitiesForTheSameStore() {
        List<FavoriteStoreEntity> favorites = List.of(favorite(51L, "same-store", StoreTypeEnum.XC_MANJIAN),
                favorite(52L, "same-store", StoreTypeEnum.XC_MTSJ));
        doReturn(favorites).when(service).list(any(Wrapper.class));
        List<StoreInfo> stores = List.of(store("same-store", StoreTypeEnum.XC_MANJIAN),
                store("same-store", StoreTypeEnum.XC_MTSJ), store("same-store", StoreTypeEnum.WM_MANJIAN));

        service.fillFavoriteIds(stores, user.getId(), location.getId());

        assertEquals(51L, stores.get(0).getFavoriteId());
        assertEquals(52L, stores.get(1).getFavoriteId());
        assertNull(stores.get(2).getFavoriteId());
    }

    @Test
    void pushedHistoryKeepsBothActivitiesForTheSameStore() {
        doReturn(List.of(favorite(61L, "same-store", StoreTypeEnum.XC_MANJIAN),
                favorite(62L, "same-store", StoreTypeEnum.XC_MTSJ)))
                .when(service).list(any(Wrapper.class));
        StorePushedHistoryVO manjian = history(StoreTypeEnum.XC_MANJIAN);
        StorePushedHistoryVO bounty = history(StoreTypeEnum.XC_MTSJ);
        StorePushedHistoryVO otherPlatform = history(StoreTypeEnum.WM_MANJIAN);

        service.fillFavoriteIdsForPushedHistory(List.of(manjian, bounty, otherPlatform), user.getId());

        assertEquals(61L, manjian.getFavoriteId());
        assertEquals(62L, bounty.getFavoriteId());
        assertNull(otherPlatform.getFavoriteId());
    }

    @Test
    void reusedStoreDoesNotKeepThePreviousUsersFavoriteId() {
        doReturn(List.of(favorite(81L, "same-store", StoreTypeEnum.XC_MANJIAN)), List.of())
                .when(service).list(any(Wrapper.class));
        StoreInfo shared = store("same-store", StoreTypeEnum.XC_MANJIAN);
        List<StoreInfo> stores = List.of(shared);
        service.fillFavoriteIds(stores, user.getId(), location.getId());
        assertEquals(81L, shared.getFavoriteId());

        service.fillFavoriteIds(stores, 8, 84L);

        assertNull(shared.getFavoriteId(), "a reused store must not expose the previous user's favorite ID");
    }

    @Test
    void cancelledFavoriteClearsTheMarkerOnAReusedStore() {
        doReturn(List.of(favorite(82L, "same-store", StoreTypeEnum.XC_MANJIAN)), List.of())
                .when(service).list(any(Wrapper.class));
        StoreInfo shared = store("same-store", StoreTypeEnum.XC_MANJIAN);
        List<StoreInfo> stores = List.of(shared);
        service.fillFavoriteIds(stores, user.getId(), location.getId());
        assertEquals(82L, shared.getFavoriteId());

        service.fillFavoriteIds(stores, user.getId(), location.getId());

        assertNull(shared.getFavoriteId(), "a removed favorite must not remain marked in reused results");
    }

    @ParameterizedTest
    @CsvSource(value = {"NULL,42,same-store", "7,NULL,same-store", "7,42,NULL"}, nullValues = "NULL")
    void storeWithoutLookupContextClearsItsPreviousMarker(Integer userId, Long locationId, String uniqId) {
        StoreInfo shared = store(uniqId, StoreTypeEnum.XC_MANJIAN);
        shared.setFavoriteId(83L);

        service.fillFavoriteIds(List.of(shared), userId, locationId);

        assertNull(shared.getFavoriteId());
        verify(service, never()).list(any(Wrapper.class));
    }

    @Test
    void reusedPushedHistoryDoesNotKeepThePreviousUsersFavoriteId() {
        doReturn(List.of(favorite(84L, "same-store", StoreTypeEnum.XC_MANJIAN)), List.of())
                .when(service).list(any(Wrapper.class));
        StorePushedHistoryVO shared = history(StoreTypeEnum.XC_MANJIAN);
        List<StorePushedHistoryVO> histories = List.of(shared);
        service.fillFavoriteIdsForPushedHistory(histories, user.getId());
        assertEquals(84L, shared.getFavoriteId());
        shared.setLocationId(84L);

        service.fillFavoriteIdsForPushedHistory(histories, 8);

        assertNull(shared.getFavoriteId(), "reused history must not expose the previous user's favorite ID");
    }

    @Test
    void cancelledFavoriteClearsTheMarkerOnReusedPushedHistory() {
        doReturn(List.of(favorite(85L, "same-store", StoreTypeEnum.XC_MANJIAN)), List.of())
                .when(service).list(any(Wrapper.class));
        StorePushedHistoryVO shared = history(StoreTypeEnum.XC_MANJIAN);
        List<StorePushedHistoryVO> histories = List.of(shared);
        service.fillFavoriteIdsForPushedHistory(histories, user.getId());
        assertEquals(85L, shared.getFavoriteId());

        service.fillFavoriteIdsForPushedHistory(histories, user.getId());

        assertNull(shared.getFavoriteId(), "a removed favorite must not remain marked in pushed history");
    }

    @ParameterizedTest
    @CsvSource(value = {"NULL,42,same-store", "7,NULL,same-store", "7,42,NULL"}, nullValues = "NULL")
    void pushedHistoryWithoutLookupContextClearsItsPreviousMarker(Integer userId, Long locationId, String uniqId) {
        StorePushedHistoryVO shared = history(StoreTypeEnum.XC_MANJIAN);
        shared.setLocationId(locationId);
        shared.setUniqId(uniqId);
        shared.setFavoriteId(86L);

        service.fillFavoriteIdsForPushedHistory(List.of(shared), userId);

        assertNull(shared.getFavoriteId());
        verify(service, never()).list(any(Wrapper.class));
    }

    @Test
    void publicBatchQueryKeepsItsExistingUniqIdKeyContract() {
        FavoriteStoreEntity favorite = favorite(71L, "same-store", StoreTypeEnum.XC_MANJIAN);
        doReturn(List.of(favorite)).when(service).list(any(Wrapper.class));

        Map<String, FavoriteStoreEntity> result = service.batchQueryFavoriteIds(user.getId(), location.getId(), List.of("same-store"));

        assertEquals(favorite, result.get("same-store"));
    }

    private void stubPage(List<FavoriteStoreEntity> favorites) {
        doAnswer(invocation -> {
            Page<FavoriteStoreEntity> page = invocation.getArgument(0);
            page.setRecords(favorites);
            page.setTotal(favorites.size());
            return page;
        }).when(service).page(any(Page.class), any(Wrapper.class));
    }

    private void stubWrites() {
        doReturn(true).when(service).remove(any(Wrapper.class));
        doReturn(true).when(service).save(any(FavoriteStoreEntity.class));
    }

    private FavoriteStoreQueryDTO query() {
        FavoriteStoreQueryDTO dto = new FavoriteStoreQueryDTO();
        dto.setLocationId(location.getId());
        return dto;
    }

    private SaveFavoriteDTO saveDto() {
        SaveFavoriteDTO dto = new SaveFavoriteDTO();
        dto.setLocationId(location.getId());
        dto.setUniqueId("same-store");
        dto.setName("same-store");
        dto.setStoreType(StoreTypeEnum.XC_MANJIAN);
        return dto;
    }

    private FavoriteStoreEntity favorite(long id, String uniqId, StoreTypeEnum storeType) {
        FavoriteStoreEntity favorite = new FavoriteStoreEntity();
        favorite.setId(id);
        favorite.setUniqId(uniqId);
        favorite.setName(uniqId);
        favorite.setStoreType(storeType);
        favorite.setUserId(user.getId());
        favorite.setLocationId(location.getId());
        return favorite;
    }

    private static StoreInfo store(String uniqId, StoreTypeEnum storeType) {
        StoreInfo store = new StoreInfo();
        store.setUniqId(uniqId);
        store.setStoreTypeEnum(storeType);
        return store;
    }

    private StorePushedHistoryVO history(StoreTypeEnum storeType) {
        StorePushedHistoryVO history = new StorePushedHistoryVO();
        history.setUniqId("same-store");
        history.setStoreTypeEnum(storeType);
        history.setLocationId(location.getId());
        return history;
    }

    private AtomicReference<Object[]> mockXiaoxiaoWorker() {
        service.shutdownFetchPool();
        AtomicReference<Object[]> sent = new AtomicReference<>();
        // Static mocks are thread-local: install the HTTP replacement on the actual asynchronous worker.
        ExecutorService executor = Executors.newSingleThreadExecutor(worker -> {
            Thread thread = new Thread(() -> {
                try (MockedStatic<XiaoxiaoHttp> http = mockStatic(XiaoxiaoHttp.class)) {
                    http.when(() -> XiaoxiaoHttp.getTaskList(any(), any(), any(), anyInt(), anyInt(),
                            any(), any(), any(), any())).thenAnswer(invocation -> {
                        sent.set(invocation.getArguments().clone());
                        XiaoxiaoHttp.XiaoxiaoPageVO page = new XiaoxiaoHttp.XiaoxiaoPageVO();
                        page.setStoreInfos(List.of(store("same-store", StoreTypeEnum.XX_MANJIAN)));
                        return page;
                    });
                    worker.run();
                }
            }, "favorite-test-http-worker");
            thread.setDaemon(true);
            return thread;
        });
        ReflectionTestUtils.setField(service, "favoriteFetchExecutor", executor);
        return sent;
    }
}
