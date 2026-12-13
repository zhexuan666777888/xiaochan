package io.github.xiaocan.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.extension.conditions.update.LambdaUpdateChainWrapper;
import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.mapper.LocationMapper;
import io.github.xiaocan.model.MinimumPayExtNotifyConfig;
import io.github.xiaocan.model.SimpleStoreInfo;
import io.github.xiaocan.model.StackRebateExtNotifyConfig;
import io.github.xiaocan.model.StoreExtNotifyConfig;
import io.github.xiaocan.model.StoreKeywordExtNotifyConfig;
import io.github.xiaocan.model.dto.monitorConfigDTO;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.MonitorConfigEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.enums.MonitorTypeEnums;
import io.github.xiaocan.service.UserService;
import io.github.xiaocan.tasks.MonitorCronScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MonitoryConfigServiceSecurityTest {

    @Mock
    private UserService userService;
    @Mock
    private LocationMapper locationMapper;
    @Mock
    private MonitorCronScheduler monitorCronScheduler;
    @Mock
    private LambdaUpdateChainWrapper<MonitorConfigEntity> updateChain;
    @Spy
    @InjectMocks
    private MonitoryConfigServiceImpl service;

    @BeforeEach
    void setUp() {
        UserEntity currentUser = new UserEntity();
        currentUser.setId(11);
        lenient().when(userService.getByCurrentRequest()).thenReturn(currentUser);
        lenient().when(locationMapper.selectById(17L)).thenReturn(location(11));
        // Keep persistence and scheduling fully offline while exercising the actual service rules.
        lenient().doAnswer(invocation -> {
            MonitorConfigEntity entity = invocation.getArgument(0);
            if (entity.getId() == null) {
                entity.setId(43);
            }
            return true;
        }).when(service).saveOrUpdate(any(MonitorConfigEntity.class));
    }

    @Test
    void rejectsNewMonitorForAnotherUsersLocation() {
        when(locationMapper.selectById(17L)).thenReturn(location(22));

        assertRejected(validConfig(MonitorTypeEnums.MINIMUM_PAY));
    }

    @Test
    void rejectsRetargetingOwnMonitorToAnotherUsersLocation() {
        monitorConfigDTO dto = validConfig(MonitorTypeEnums.MINIMUM_PAY);
        dto.setId(43);
        doReturn(monitor(11)).when(service).getById(43);
        when(locationMapper.selectById(17L)).thenReturn(location(22));

        assertRejected(dto);
    }

    @Test
    void rejectsMissingLocation() {
        when(locationMapper.selectById(17L)).thenReturn(null);

        assertRejected(validConfig(MonitorTypeEnums.MINIMUM_PAY));
    }

    @Test
    void rejectsLocationWithoutOwner() {
        when(locationMapper.selectById(17L)).thenReturn(location(null));

        assertRejected(validConfig(MonitorTypeEnums.MINIMUM_PAY));
    }

    @Test
    void rejectsEditingAnotherUsersMonitor() {
        monitorConfigDTO dto = validConfig(MonitorTypeEnums.MINIMUM_PAY);
        dto.setId(43);
        doReturn(monitor(22)).when(service).getById(43);

        assertRejected(dto);
    }

    @ParameterizedTest
    @EnumSource(MonitorTypeEnums.class)
    void savesValidMonitorForOwnedLocation(MonitorTypeEnums type) {
        monitorConfigDTO dto = validConfig(type);

        service.addUpdateConfig(dto);

        ArgumentCaptor<MonitorConfigEntity> saved = ArgumentCaptor.forClass(MonitorConfigEntity.class);
        verify(service).saveOrUpdate(saved.capture());
        assertEquals(11, saved.getValue().getUserId());
        assertEquals(17L, saved.getValue().getLocationId());
        assertEquals(type, saved.getValue().getType());
        assertNotNull(JSONObject.parseObject(saved.getValue().getExtConfig()));
        verify(monitorCronScheduler).refresh(43);
    }

    @Test
    void doesNotCancelCronWhenOwnedDeleteMatchesNoRecord() {
        doReturn(updateChain).when(service).lambdaUpdate();
        doReturn(updateChain).when(updateChain).eq(any(), any());
        when(updateChain.remove()).thenReturn(false);

        service.deleteById(43);

        verify(updateChain).remove();
        verify(updateChain).eq(any(), eq(11));
        verifyNoInteractions(monitorCronScheduler);
    }

    @Test
    void cancelsCronAfterOwnedDeleteSucceeds() {
        doReturn(updateChain).when(service).lambdaUpdate();
        doReturn(updateChain).when(updateChain).eq(any(), any());
        when(updateChain.remove()).thenReturn(true);

        service.deleteById(43);

        verify(monitorCronScheduler).cancel(43);
    }

    @Test
    void rejectsEditingMonitorWithoutOwner() {
        monitorConfigDTO dto = validConfig(MonitorTypeEnums.MINIMUM_PAY);
        dto.setId(43);
        doReturn(monitor(null)).when(service).getById(43);

        assertRejected(dto);
    }

    @ParameterizedTest
    @EnumSource(MonitorTypeEnums.class)
    void rejectsMissingExtensionForSelectedMonitorType(MonitorTypeEnums type) {
        monitorConfigDTO dto = validConfig(type);
        dto.setStoreExtNotifyConfig(null);
        dto.setMinimumPayExtNotifyConfig(null);
        dto.setStoreKeywordExtNotifyConfig(null);
        dto.setStackRebateExtNotifyConfig(null);

        assertRejected(dto);
    }

    @Test
    void rejectsStoreMonitorWithoutStoreInfo() {
        monitorConfigDTO dto = validConfig(MonitorTypeEnums.STORE_ACTIVITY);
        dto.getStoreExtNotifyConfig().setStoreInfo(null);

        assertRejected(dto);
    }

    @Test
    void rejectsStoreMonitorWithoutUniqueId() {
        monitorConfigDTO dto = validConfig(MonitorTypeEnums.STORE_ACTIVITY);
        dto.getStoreExtNotifyConfig().getStoreInfo().setUniqId(null);

        assertRejected(dto);
    }

    @Test
    void rejectsStoreMonitorWithoutStoreName() {
        monitorConfigDTO dto = validConfig(MonitorTypeEnums.STORE_ACTIVITY);
        dto.getStoreExtNotifyConfig().getStoreInfo().setName(" ");

        assertRejected(dto);
    }

    @Test
    void rejectsMinimumPayWithoutThreshold() {
        monitorConfigDTO dto = validConfig(MonitorTypeEnums.MINIMUM_PAY);
        dto.getMinimumPayExtNotifyConfig().setMinimumPay(null);

        assertRejected(dto);
    }

    @Test
    void rejectsBlankKeyword() {
        monitorConfigDTO dto = validConfig(MonitorTypeEnums.STORE_KEYWORD);
        dto.getStoreKeywordExtNotifyConfig().setKeyword("  ");

        assertRejected(dto);
    }

    @ParameterizedTest
    @CsvSource({"-1, 22", "0, 25", "22, 8", "8, 8"})
    void rejectsInvalidTimeWindow(int startHour, int endHour) {
        monitorConfigDTO dto = validConfig(MonitorTypeEnums.MINIMUM_PAY);
        dto.setCron(null);
        dto.setStartHour(startHour);
        dto.setEndHour(endHour);
        dto.setWeeks("1,2,3");

        assertRejected(dto);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "8", "1,x", "1,,2", "1,"})
    void rejectsInvalidWeekList(String weeks) {
        monitorConfigDTO dto = validConfig(MonitorTypeEnums.MINIMUM_PAY);
        dto.setCron(null);
        dto.setStartHour(8);
        dto.setEndHour(22);
        dto.setWeeks(weeks);

        assertRejected(dto);
    }

    @Test
    void allowsMidnightStartAndExclusiveEndOfDay() {
        monitorConfigDTO dto = validConfig(MonitorTypeEnums.MINIMUM_PAY);
        dto.setCron(null);
        dto.setStartHour(0);
        dto.setEndHour(24);
        dto.setWeeks("1, 2,3,4,5,6,7");

        service.addUpdateConfig(dto);

        verify(service).saveOrUpdate(any(MonitorConfigEntity.class));
        verify(monitorCronScheduler).refresh(43);
    }

    private void assertRejected(monitorConfigDTO dto) {
        assertThrows(BusinessException.class, () -> service.addUpdateConfig(dto));
        verify(service, never()).saveOrUpdate(any(MonitorConfigEntity.class));
        verifyNoInteractions(monitorCronScheduler);
    }

    private monitorConfigDTO validConfig(MonitorTypeEnums type) {
        monitorConfigDTO dto = new monitorConfigDTO();
        dto.setLocationId(17L);
        dto.setType(type);
        dto.setCron("0 0 12 * * ?");
        switch (type) {
            case STORE_ACTIVITY -> {
                StoreExtNotifyConfig ext = new StoreExtNotifyConfig();
                ext.setStoreInfo(SimpleStoreInfo.builder().name("测试门店").uniqId("store-1").build());
                dto.setStoreExtNotifyConfig(ext);
            }
            case MINIMUM_PAY -> {
                MinimumPayExtNotifyConfig ext = new MinimumPayExtNotifyConfig();
                ext.setMinimumPay(BigDecimal.ONE);
                dto.setMinimumPayExtNotifyConfig(ext);
            }
            case STORE_KEYWORD -> {
                StoreKeywordExtNotifyConfig ext = new StoreKeywordExtNotifyConfig();
                ext.setKeyword("测试门店");
                dto.setStoreKeywordExtNotifyConfig(ext);
            }
            case STACK_REBATE -> dto.setStackRebateExtNotifyConfig(new StackRebateExtNotifyConfig());
        }
        return dto;
    }

    private LocationEntity location(Integer userId) {
        LocationEntity location = new LocationEntity();
        location.setId(17L);
        location.setUserId(userId);
        return location;
    }

    private MonitorConfigEntity monitor(Integer userId) {
        MonitorConfigEntity monitor = new MonitorConfigEntity();
        monitor.setId(43);
        monitor.setUserId(userId);
        return monitor;
    }
}
