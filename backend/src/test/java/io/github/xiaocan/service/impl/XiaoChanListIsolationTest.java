package io.github.xiaocan.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.mapper.LocationMapper;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.service.StoreInventoryHistoryService;
import io.github.xiaocan.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class XiaoChanListIsolationTest {
    private XiaoChanServiceImpl service;
    private LocationMapper locations;

    @BeforeEach
    void setUp() {
        new MybatisConfiguration().addMapper(LocationMapper.class);
        service = new XiaoChanServiceImpl();
        locations = mock(LocationMapper.class);
        UserService users = mock(UserService.class);
        UserEntity user = new UserEntity(); user.setId(1);
        when(users.getByCurrentRequest()).thenReturn(user);
        ReflectionTestUtils.setField(service, "userService", users);
        ReflectionTestUtils.setField(service, "locationMapper", locations);
        ReflectionTestUtils.setField(service, "storeInventoryHistoryService", mock(StoreInventoryHistoryService.class));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
    }

    @AfterEach
    void cleanUp() { RequestContextHolder.resetRequestAttributes(); service.consumeQuerySource(); }

    @Test
    void responseMutationDoesNotChangeTheCachedStore() {
        StoreInfo store = StoreInfo.builder().uniqId("shop").name("测试饭店").build();
        try (var upstream = mockStatic(XiaochanHttp.class)) {
            upstream.when(() -> XiaochanHttp.getList(320206, "120.31", "31.60", 0)).thenReturn(List.of(store));
            var first = service.getList(320206, "120.31", "31.60", 10, 11L);
            first.get(0).setFavoriteId(987L);
            first.get(0).setName("被调用方修改");
            var second = service.getList(320206, "120.31", "31.60", 10, 11L);
            assertNull(second.get(0).getFavoriteId());
            assertEquals("测试饭店", second.get(0).getName());
            assertNotSame(first.get(0), second.get(0));
        }
    }

    @Test
    void differentSavedLocationsDoNotShareTheirLocalFallbackCache() {
        StoreInfo store = StoreInfo.builder().uniqId("shop").name("测试饭店").build();
        try (var upstream = mockStatic(XiaochanHttp.class)) {
            upstream.when(() -> XiaochanHttp.getList(320206, "120.31", "31.60", 0)).thenReturn(List.of(store));
            service.getList(320206, "120.31", "31.60", 10, 11L);
            service.getList(320206, "120.31", "31.60", 10, 22L);
            upstream.verify(() -> XiaochanHttp.getList(320206, "120.31", "31.60", 0), times(2));
        }
    }

    @Test
    void implicitLocationCannotBelongToAnotherAccount() {
        when(locations.selectList(any())).thenReturn(List.of(location(2, "120.31", "31.60")));
        assertNull(service.resolveLocationIdByCoords("120.31", "31.60"));
    }

    @Test
    void backgroundWorkWithoutLocationDoesNotAssumeTheOwnerAccount() {
        RequestContextHolder.resetRequestAttributes();
        when(locations.selectList(any())).thenReturn(List.of(location(1, "120.31", "31.60")));
        assertNull(service.resolveLocationIdByCoords("120.31", "31.60"));
        verifyNoInteractions(locations);
    }

    @Test
    void nearbyCoordinatesMustNotBeRecordedAsTheSavedLocation() {
        when(locations.selectList(any())).thenReturn(List.of(location(1, "120.32", "31.61")));
        assertNull(service.resolveLocationIdByCoords("120.31", "31.60"));
    }

    @Test
    void ownExactCoordinatesRemainCompatibleWithOldClients() {
        when(locations.selectList(any())).thenReturn(List.of(location(1, "120.310000", "31.600000")));
        assertEquals(11L, service.resolveLocationIdByCoords("120.31", "31.60"));
    }

    private LocationEntity location(int userId, String lon, String lat) {
        LocationEntity location = new LocationEntity();
        location.setId(11L); location.setUserId(userId); location.setCityCode(320206);
        location.setLongitude(lon); location.setLatitude(lat);
        return location;
    }
}
