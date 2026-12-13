package io.github.xiaocan.tasks;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.MonitorConfigEntity;
import io.github.xiaocan.model.entity.TaskExecHistoryEntity;
import io.github.xiaocan.model.enums.MonitorConfigStatusEnums;
import io.github.xiaocan.model.enums.MonitorTypeEnums;
import io.github.xiaocan.service.IgnoreStoreService;
import io.github.xiaocan.service.LocationService;
import io.github.xiaocan.service.MessageService;
import io.github.xiaocan.service.MonitoryConfigService;
import io.github.xiaocan.service.TaskExecHistoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BaseTaskOwnershipTest {

    @Mock
    private MonitoryConfigService monitoryConfigService;
    @Mock
    private TaskExecHistoryService taskExecHistoryService;
    @Mock
    private LocationService locationService;
    @Mock
    private IgnoreStoreService ignoreStoreService;
    @Mock
    private MessageService messageService;
    @InjectMocks
    private OfflineTask task;

    @BeforeEach
    void setUp() {
        lenient().when(ignoreStoreService.filterIgnored(any(), anyList()))
                .thenAnswer(invocation -> invocation.getArgument(1));
    }

    @ParameterizedTest
    @ValueSource(ints = 22)
    @NullSource
    void disablesCrossUserOrUnownedLocationBeforeFetching(Integer locationOwner) {
        when(locationService.getOptById(17L)).thenReturn(Optional.of(location(locationOwner)));

        task.runSingle(config(11), true);

        assertEquals(0, task.fetchCount, "Invalid ownership must be rejected before upstream work");
        verify(monitoryConfigService).updateConfig(eq(43), eq(MonitorConfigStatusEnums.DISABLE), anyString());
        TaskExecHistoryEntity history = capturedHistory();
        assertFalse(history.getSuccess());
        assertTrue(history.getRemark().contains("位置"));
        verifyNoInteractions(messageService, ignoreStoreService);
    }

    @Test
    void disablesMonitorWithoutOwnerBeforeFetching() {
        when(locationService.getOptById(17L)).thenReturn(Optional.of(location(null)));

        task.runSingle(config(null), true);

        assertEquals(0, task.fetchCount);
        verify(monitoryConfigService).updateConfig(eq(43), eq(MonitorConfigStatusEnums.DISABLE), anyString());
        assertFalse(capturedHistory().getSuccess());
        verifyNoInteractions(messageService, ignoreStoreService);
    }

    @Test
    void stillExecutesForMatchingOwner() {
        when(locationService.getOptById(17L)).thenReturn(Optional.of(location(11)));

        task.runSingle(config(11), true);

        assertEquals(1, task.fetchCount);
        assertTrue(capturedHistory().getSuccess());
        verifyNoInteractions(monitoryConfigService, messageService);
    }

    private TaskExecHistoryEntity capturedHistory() {
        ArgumentCaptor<TaskExecHistoryEntity> history = ArgumentCaptor.forClass(TaskExecHistoryEntity.class);
        verify(taskExecHistoryService).save(history.capture());
        assertNotNull(history.getValue().getEndTime());
        return history.getValue();
    }

    private MonitorConfigEntity config(Integer owner) {
        MonitorConfigEntity config = new MonitorConfigEntity();
        config.setId(43);
        config.setUserId(owner);
        config.setType(MonitorTypeEnums.MINIMUM_PAY);
        config.setLocationId(17L);
        return config;
    }

    private LocationEntity location(Integer owner) {
        LocationEntity location = new LocationEntity();
        location.setId(17L);
        location.setUserId(owner);
        location.setCityCode(321202);
        location.setName("海陵区");
        location.setAddress("江苏省泰州市海陵区");
        return location;
    }

    private static class OfflineTask extends BaseTask {
        int fetchCount;

        @Override
        protected List<StoreInfo> fetchStoreInfos(MonitorConfigEntity config,
                                                   TaskExecHistoryEntity history,
                                                   LocationEntity location) {
            fetchCount++;
            return List.of();
        }

        @Override
        protected List<StoreInfo> filterStoreInfos(MonitorConfigEntity config, List<StoreInfo> stores) {
            return stores;
        }
    }
}
