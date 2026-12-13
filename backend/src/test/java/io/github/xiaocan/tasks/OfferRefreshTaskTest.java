package io.github.xiaocan.tasks;

import io.github.xiaocan.model.dto.StoreCompareQueryDTO;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.MonitorConfigEntity;
import io.github.xiaocan.model.enums.MonitorConfigStatusEnums;
import io.github.xiaocan.model.enums.MonitorTypeEnums;
import io.github.xiaocan.model.vo.XcSnapshot;
import io.github.xiaocan.service.*;
import io.github.xiaocan.service.impl.OfferLedger;
import io.github.xiaocan.service.impl.RefreshSettings;
import org.junit.jupiter.api.*;
import java.time.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OfferRefreshTaskTest {
    private final MonitoryConfigService monitors = mock(MonitoryConfigService.class);
    private final LocationService locations = mock(LocationService.class);
    private final StoreCompareService compare = mock(StoreCompareService.class);
    private final XiaoChanService xc = mock(XiaoChanService.class);
    private final RefreshSettings settings = mock(RefreshSettings.class);
    private final OfferLedger ledger = mock(OfferLedger.class);
    private final MonitorConfigEntity monitor = new MonitorConfigEntity();
    private final LocationEntity home = new LocationEntity();
    private final LocalDateTime now = LocalDateTime.of(2026,12,13,11,10);
    private final OfferRefreshTask task = new OfferRefreshTask(monitors,locations,compare,xc,settings,ledger);

    @BeforeEach void prepare() {
        monitor.setUserId(5); monitor.setLocationId(87L); monitor.setStartHour(9); monitor.setEndHour(18);
        monitor.setWeeks("1, 7"); monitor.setStatus(MonitorConfigStatusEnums.ENABLE);
        monitor.setType(MonitorTypeEnums.STACK_REBATE); monitor.setIntervalMinutes(20);
        home.setId(87L); home.setUserId(5); home.setCityCode(321200);
        home.setLongitude("119.9"); home.setLatitude("32.4");
        when(locations.getById(87L)).thenReturn(home);
        when(monitors.listWithoutCron(MonitorTypeEnums.STACK_REBATE,MonitorConfigStatusEnums.ENABLE)).thenReturn(List.of(monitor,monitor));
        when(settings.mode(87L)).thenReturn(RefreshSettings.Mode.STANDARD);
        when(compare.findStackRebateOpportunities(any())).thenReturn(List.of());
    }

    @Test void schedulerHonorsOwnershipDaysWindowCronAndOff() {
        task.tick(now.withHour(8)); task.tick(now.withHour(18)); task.tick(now.minusDays(1));
        monitor.setCron("0 0 13 * * ?"); task.tick(now); monitor.setCron(null);
        monitor.setUserId(9); task.tick(now); monitor.setUserId(5);
        when(settings.mode(87L)).thenReturn(RefreshSettings.Mode.OFF);
        task.tick(now);
        verifyNoInteractions(xc,compare,ledger);
    }

    @Test void twoRulesOneAddressDoNotDoubleFetchAndLocalChangesOnlyRecalculate() {
        long t=now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        var view = new XcSnapshot(List.of(),"cache",t,t,t+300_000,1,false);
        when(xc.snapshot(anyInt(),anyString(),anyString(),anyLong())).thenReturn(view);
        task.tick(now);
        task.tick(now.plusSeconds(15));
        verify(compare,times(1)).findStackRebateOpportunities(argThat(q -> !q.isLocalOnly() && q.isIncludeAllPlans()));
        verify(compare,never()).findStackRebateOpportunities(argThat(StoreCompareQueryDTO::isLocalOnly));
        when(xc.snapshot(anyInt(),anyString(),anyString(),anyLong())).thenReturn(
                new XcSnapshot(List.of(),"cache",t,t,t+300_000,2,false));
        task.tick(now.plusSeconds(30));
        verify(compare).findStackRebateOpportunities(argThat(StoreCompareQueryDTO::isLocalOnly));
        task.tick(now.plusMinutes(3).plusSeconds(1));
        verify(compare,times(2)).findStackRebateOpportunities(argThat(q -> !q.isLocalOnly()));
        verify(xc,never()).getList(anyInt(),anyString(),anyString(),anyInt(),anyLong());
        assertEquals(20,monitor.getIntervalMinutes());
    }

    @Test void expiryOfOnlyTheMainListDoesNotReloadTheOtherChannels() {
        long t=now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        var old=new XcSnapshot(List.of(),"cache",t-294_000,t-294_000,t+6000,1,false);
        when(xc.snapshot(anyInt(),anyString(),anyString(),anyLong())).thenReturn(old);
        task.tick(now); task.tick(now.plusSeconds(15)); task.tick(now.plusSeconds(30));
        verify(xc,times(1)).getList(321200,"119.9","32.4",300,87L);
        verify(compare,times(1)).findStackRebateOpportunities(argThat(q -> !q.isLocalOnly()));
    }

    @Test void autoChangesIntensityOnlyAtMealWindows() {
        var mode=RefreshSettings.Mode.AUTO;
        assertEquals(5,mode.plan(LocalTime.of(10,29)).listMinutes());
        assertEquals(2,mode.plan(LocalTime.of(10,30)).listMinutes());
        assertEquals(1,mode.plan(LocalTime.of(13,29)).favoriteMinutes());
        assertEquals(5,mode.plan(LocalTime.of(13,30)).listMinutes());
        assertEquals(2,mode.plan(LocalTime.of(16,30)).channelMinutes());
        assertEquals(5,mode.plan(LocalTime.of(20,0)).listMinutes());
    }

    @Test void firstAutomaticRunDoesNotRestartTheClockOfAnAlreadyWarmChannel() {
        long t=now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        when(xc.snapshot(anyInt(),anyString(),anyString(),anyLong())).thenReturn(
                new XcSnapshot(List.of(),"cache",t,t,t+300_000,1,false));
        when(compare.getPoolStatus(any(),any(),any(),any(),any())).thenReturn(
                io.github.xiaocan.model.vo.PoolStatusVO.builder()
                        .confirmedAt(java.util.Map.of("小蚕满减",t,"歪麦",t-132_000,"美团赏金",t)).build());
        task.tick(now);
        assertEquals(t+48_000,task.nextChannels(home,RefreshSettings.Mode.STANDARD.plan(now.toLocalTime())));
        task.tick(now.plusMinutes(1));
        verify(compare,times(2)).findStackRebateOpportunities(argThat(q -> !q.isLocalOnly()));
    }
}
