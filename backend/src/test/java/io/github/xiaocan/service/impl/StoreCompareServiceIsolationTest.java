package io.github.xiaocan.service.impl;

import io.github.xiaocan.adapter.RatioRebatePlatformAdapter;
import io.github.xiaocan.adapter.impl.XiaoxiaoRatioAdapter;
import io.github.xiaocan.mapper.StorePushedHistoryMapper;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.StoreCompareQueryDTO;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.service.LocationService;
import io.github.xiaocan.service.UserService;
import io.github.xiaocan.service.WmmtService;
import io.github.xiaocan.service.XiaoChanService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** No Spring context: every persistence and upstream boundary is replaced by a local fixture. */
class StoreCompareServiceIsolationTest {
    private StoreCompareServiceImpl service;
    private XiaoChanService xiaoChan;
    private WmmtService waimai;
    private RatioRebatePlatformAdapter ratio;
    private XiaoxiaoRatioAdapter xiaoxiao;
    private StorePushedHistoryMapper history;
    private final AtomicReference<UserEntity> currentUser = new AtomicReference<>();
    private final Map<Integer, UserEntity> users = new ConcurrentHashMap<>();
    private final Map<Long, LocationEntity> locations = new ConcurrentHashMap<>();
    private final List<Object[]> xiaoxiaoCalls = new CopyOnWriteArrayList<>();

    @AfterEach
    void close() {
        service.shutdownExecutors();
    }

    @BeforeEach
    void setUp() {
        service = new StoreCompareServiceImpl();
        xiaoChan = mock(XiaoChanService.class);
        waimai = mock(WmmtService.class);
        ratio = mock(RatioRebatePlatformAdapter.class);
        history = mock(StorePushedHistoryMapper.class);
        UserService userService = mock(UserService.class);
        LocationService locationService = mock(LocationService.class);
        when(userService.getByCurrentRequest()).thenAnswer(call -> currentUser.get());
        when(userService.getById(any())).thenAnswer(call -> users.get(call.getArgument(0)));
        when(locationService.getById(any())).thenAnswer(call -> locations.get(call.getArgument(0)));
        xiaoxiao = mock(XiaoxiaoRatioAdapter.class, call -> {
            if (call.getMethod().getName().equals("resolveToken")) return call.callRealMethod();
            if (call.getMethod().getName().equals("fetchCombinedStores")) {
                xiaoxiaoCalls.add(call.getArguments().clone());
                return new XiaoxiaoRatioAdapter.XiaoxiaoCombinedResult(
                        List.of(store("xx-full", StoreTypeEnum.XX_MANJIAN)),
                        List.of(store("xx-ratio", StoreTypeEnum.XX_MTSJ)));
            }
            return RETURNS_DEFAULTS.answer(call);
        });
        ReflectionTestUtils.setField(xiaoxiao, "userService", userService);
        ReflectionTestUtils.setField(xiaoxiao, "fallbackOwnerToken", false);
        ReflectionTestUtils.setField(service, "xiaoChanService", xiaoChan);
        ReflectionTestUtils.setField(service, "wmmtService", waimai);
        ReflectionTestUtils.setField(service, "userService", userService);
        ReflectionTestUtils.setField(service, "locationService", locationService);
        ReflectionTestUtils.setField(service, "storePushedHistoryMapper", history);
        ReflectionTestUtils.setField(service, "xiaoxiaoRatioAdapter", xiaoxiao);
        ReflectionTestUtils.setField(service, "ratioAdapters", List.of(ratio));

        when(xiaoChan.getList(any(), anyString(), anyString(), anyInt(), nullable(Long.class)))
                .thenAnswer(call -> IntStream.range(0, 30)
                        .mapToObj(i -> store("xc-" + i, StoreTypeEnum.XC_MANJIAN)).toList());
        when(waimai.getShopList(anyString(), any(WmmtShopListDTO.class))).thenAnswer(call -> {
            WmPageVO page = new WmPageVO();
            page.setStoreInfos(List.of(store("wm-full", StoreTypeEnum.WM_MANJIAN), store("wm-ratio", StoreTypeEnum.WM_MTSJ)));
            return page;
        });
        when(ratio.getPlatformName()).thenReturn("test-ratio");
        when(ratio.fetchRatioStores(anyString(), anyString(), nullable(String.class)))
                .thenAnswer(call -> List.of(store("ratio", StoreTypeEnum.XC_MTSJ)));
        signIn(7);
    }

    @Test
    void poolsAndStatusAreIsolatedBetweenAccountsAtTheSameCoordinates() {
        service.findStackRebateOpportunities(query(null, null, null));
        assertNotNull(service.getPoolStatus("113.93", "22.53", null));
        signIn(8);
        assertNull(service.getPoolStatus("113.93", "22.53", null), "another user's warm pool must stay private");
        service.findStackRebateOpportunities(query(null, null, null));
        assertFetchCount(2);
    }

    @Test
    void savedLocationsAtIdenticalCoordinatesHaveSeparatePools() {
        addLocation(42L, 440305);
        addLocation(43L, 440305);
        service.findStackRebateOpportunities(query(42L, 440305, null));
        service.findStackRebateOpportunities(query(43L, 440305, null));
        assertFetchCount(2);
    }

    @Test
    void cityCodeParticipatesInThePoolScope() {
        service.findStackRebateOpportunities(query(null, 440305, null));
        service.findStackRebateOpportunities(query(null, 440306, null));
        assertFetchCount(2);
    }

    @Test
    void rotatingChannelCredentialsDoesNotReuseThePreviousCredentialPool() {
        service.findStackRebateOpportunities(query(null, 440305, null));
        currentUser.get().setWaimaiToken("replacement-wm-token");
        currentUser.get().setXiaoxiaoToken("replacement-xx-token");
        service.findStackRebateOpportunities(query(null, 440305, null));
        assertFetchCount(2);
    }

    @Test
    void keywordFilteringDoesNotSeedTheSharedFullPoolWithSearchResults() {
        addLocation(42L, 440305);
        service.findStackRebateOpportunities(query(42L, 440305, "面"));
        service.findStackRebateOpportunities(query(42L, 440305, null));
        ArgumentCaptor<WmmtShopListDTO> sent = ArgumentCaptor.forClass(WmmtShopListDTO.class);
        verify(waimai).getShopList(anyString(), sent.capture());
        assertNull(sent.getValue().getName(), "a cached full pool must fetch without a search keyword");
        assertEquals(42L, sent.getValue().getLocationId());
        assertEquals(440305, sent.getValue().getCityCode());
        verify(ratio).fetchRatioStores("113.93", "22.53", null);
        assertFetchCount(1);
    }

    @Test
    void missingLocationNeverReadsAllUsersHistoricalPushes() {
        service.findStackRebateOpportunities(query(null, 440305, null));
        verifyNoInteractions(history);
    }

    @Test
    void xiaoxiaoDoesNotBorrowOwnerCredentialsWhenFallbackIsDisabled() {
        currentUser.get().setXiaoxiaoToken(null);
        UserEntity owner = new UserEntity();
        owner.setId(1);
        owner.setXiaoxiaoToken("owner-only-xx-token");
        users.put(1, owner);
        service.findStackRebateOpportunities(query(null, 440305, null));
        assertTrue(xiaoxiaoCalls.isEmpty(), "no effective token means no authenticated Xiaoxiao pool fetch");
        verify(xiaoxiao).resolveToken(null, null);
    }

    @Test
    void scheduledRefreshUsesOnlyTheLocationOwnersAccounts() {
        addLocation(42L, 440305);
        signIn(1); // no HTTP request on a timer can expose the default local account
        service.findStackRebateOpportunities(query(42L, 440305, null));
        verify(waimai).getShopList(eq("test-wm-7"), any(WmmtShopListDTO.class));
        assertEquals("test-xx-7", xiaoxiaoCalls.get(0)[2]);
        signIn(7);
        service.findStackRebateOpportunities(query(42L, 440305, null));
        assertFetchCount(1);
    }

    @Test
    void unboundLocationDoesNotUseAnotherAccountsTokensOrDefaultLogin() {
        addLocation(42L, 440305);
        currentUser.get().setWaimaiToken(null);
        currentUser.get().setXiaoxiaoToken(null);
        signIn(1);
        ReflectionTestUtils.setField(xiaoxiao, "fallbackOwnerToken", true);
        service.findStackRebateOpportunities(query(42L, 440305, null));
        verifyNoInteractions(waimai);
        assertTrue(xiaoxiaoCalls.isEmpty());
        var status = service.getPoolStatus("113.93", "22.53", null, 42L, 440305);
        assertEquals("unbound", status.getChannelIssues().get("歪麦"));
        assertEquals("unbound", status.getChannelIssues().get("晓晓返利"));
    }

    @Test
    void xiaoxiaoCombinedPoolUsesTheRequestedCity() {
        service.findStackRebateOpportunities(query(null, 440305, null));
        assertEquals(1, xiaoxiaoCalls.size());
        assertEquals(440305, xiaoxiaoCalls.get(0)[3]);
        assertEquals(5, xiaoxiaoCalls.get(0).length);
        assertInstanceOf(java.util.function.Consumer.class, xiaoxiaoCalls.get(0)[4],
                "earlier pages must be published even if the final request is still pending");
    }

    private void assertFetchCount(int count) {
        verify(xiaoChan, times(count)).getList(any(), anyString(), anyString(), anyInt(), nullable(Long.class));
        verify(waimai, times(count)).getShopList(anyString(), any(WmmtShopListDTO.class));
        verify(ratio, times(count)).fetchRatioStores(anyString(), anyString(), nullable(String.class));
        assertEquals(count, xiaoxiaoCalls.size());
    }

    private void signIn(int id) {
        UserEntity user = new UserEntity();
        user.setId(id);
        user.setWaimaiToken("test-wm-" + id);
        user.setXiaoxiaoToken("test-xx-" + id);
        users.put(id, user);
        currentUser.set(user);
    }

    private void addLocation(Long id, Integer cityCode) {
        LocationEntity location = new LocationEntity();
        location.setId(id);
        location.setUserId(currentUser.get().getId());
        location.setLongitude("113.93");
        location.setLatitude("22.53");
        location.setCityCode(cityCode);
        locations.put(id, location);
    }

    private StoreCompareQueryDTO query(Long locationId, Integer cityCode, String keyword) {
        StoreCompareQueryDTO dto = new StoreCompareQueryDTO();
        dto.setLocationId(locationId);
        dto.setCityCode(cityCode);
        dto.setLongitude("113.93");
        dto.setLatitude("22.53");
        dto.setKeyword(keyword);
        return dto;
    }

    private StoreInfo store(String id, StoreTypeEnum type) {
        StoreInfo store = new StoreInfo();
        store.setUniqId(id);
        store.setName("隔离测试店" + id);
        store.setStoreTypeEnum(type);
        store.setType(1);
        store.setPrice(BigDecimal.valueOf(20));
        store.setRebatePrice(BigDecimal.TEN);
        store.setRebateRatio(type.name().endsWith("MTSJ") ? BigDecimal.valueOf(50) : null);
        store.setDistance(1000);
        store.setLeftNumber(1);
        return store;
    }
}
