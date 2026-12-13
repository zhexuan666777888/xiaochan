package io.github.xiaocan.controller;

import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.vo.PoolStatusVO;
import io.github.xiaocan.service.LocationService;
import io.github.xiaocan.service.StoreCompareService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StoreComparePoolStatusTest {
    @Test
    void statusUsesTheOwnedLocationAndForwardsItsCompleteCacheScope() throws Exception {
        AtomicReference<Object[]> arguments = new AtomicReference<>();
        StoreCompareService service = mock(StoreCompareService.class, call -> {
            if (call.getMethod().getName().equals("getPoolStatus")) {
                arguments.set(call.getArguments());
                return PoolStatusVO.builder().ratioCount(1).build();
            }
            return RETURNS_DEFAULTS.answer(call);
        });
        LocationService locations = mock(LocationService.class);
        LocationEntity location = new LocationEntity();
        location.setId(42L);
        location.setLongitude("113.93");
        location.setLatitude("22.53");
        location.setCityCode(440305);
        when(locations.getOwnedLocation(42L)).thenReturn(location);
        StoreCompareController controller = new StoreCompareController();
        ReflectionTestUtils.setField(controller, "storeCompareService", service);
        ReflectionTestUtils.setField(controller, "locationService", locations);

        MockMvcBuilders.standaloneSetup(controller).build().perform(get("/api/compare/pool-status")
                        .param("longitude", "0").param("latitude", "0").param("keyword", "面")
                        .param("locationId", "42").param("cityCode", "1"))
                .andExpect(status().isOk());

        assertArrayEquals(new Object[]{"113.93", "22.53", "面", 42L, 440305}, arguments.get());
        verify(locations).getOwnedLocation(42L);
    }
}
