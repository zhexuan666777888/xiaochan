package io.github.xiaocan.controller;

import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.mapper.LocationMapper;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.service.*;
import io.github.xiaocan.service.impl.LocationServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StoreQueryLocationTest {
    @Test
    void cannotQueryUsingAnotherUsersLocation() {
        try (var context = new AnnotationConfigApplicationContext(TestConfig.class)) {
            var dto = request(22L);
            assertThrows(BusinessException.class, () -> context.getBean(WmmtController.class).getShopList(dto));
            verifyNoInteractions(context.getBean(WmmtService.class));
        }
    }

    @Test
    void suppliedLocationDeterminesCoordinatesAndCity() {
        try (var context = new AnnotationConfigApplicationContext(TestConfig.class)) {
            var dto = request(11L);
            context.getBean(WmmtController.class).getShopList(dto);
            assertEquals("120.31", dto.getLongitude());
            assertEquals("31.60", dto.getLatitude());
            assertEquals(320206, dto.getCityCode());
        }
    }

    @Test
    void missingLocationIsRejectedBeforeUpstreamRequest() {
        try (var context = new AnnotationConfigApplicationContext(TestConfig.class)) {
            assertThrows(BusinessException.class,
                    () -> context.getBean(WmmtController.class).getShopList(request(999L)));
            verifyNoInteractions(context.getBean(WmmtService.class));
        }
    }

    private WmmtShopListDTO request(Long id) {
        WmmtShopListDTO dto = new WmmtShopListDTO();
        dto.setLocationId(id);
        dto.setLongitude("113.26");
        dto.setLatitude("23.13");
        dto.setCityCode(440100);
        return dto;
    }

    @org.springframework.boot.test.context.TestConfiguration
    @Import(WmmtController.class)
    static class TestConfig {
        @Bean UserService userService() {
            UserService service = mock(UserService.class);
            UserEntity user = new UserEntity(); user.setId(1);
            when(service.getByCurrentRequest()).thenReturn(user);
            return service;
        }
        @Bean LocationMapper locationMapper() {
            LocationMapper mapper = mock(LocationMapper.class);
            LocationEntity own = new LocationEntity();
            own.setId(11L); own.setUserId(1); own.setLongitude("120.31");
            own.setLatitude("31.60"); own.setCityCode(320206);
            LocationEntity other = new LocationEntity(); other.setId(22L); other.setUserId(2);
            when(mapper.selectById(11L)).thenReturn(own);
            when(mapper.selectById(22L)).thenReturn(other);
            return mapper;
        }
        @Bean LocationService locationService(UserService users, LocationMapper mapper) {
            LocationServiceImpl service = new LocationServiceImpl();
            ReflectionTestUtils.setField(service, "baseMapper", mapper);
            ReflectionTestUtils.setField(service, "userService", users);
            return service;
        }
        @Bean MonitoryConfigService monitoryConfigService() { return mock(MonitoryConfigService.class); }
        @Bean WmmtService wmmtService() {
            WmmtService service = mock(WmmtService.class);
            WmPageVO page = new WmPageVO(); page.setStoreInfos(Collections.emptyList());
            when(service.getShopList(any(WmmtShopListDTO.class))).thenReturn(page);
            return service;
        }
        @Bean IgnoreStoreService ignoreStoreService() { return mock(IgnoreStoreService.class); }
    }
}
