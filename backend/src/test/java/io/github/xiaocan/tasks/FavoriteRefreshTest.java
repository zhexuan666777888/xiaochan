package io.github.xiaocan.tasks;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.entity.*;
import io.github.xiaocan.model.enums.*;
import io.github.xiaocan.service.*;
import io.github.xiaocan.service.impl.RefreshSettings;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FavoriteRefreshTest {
    private static StoreInfo offer(int left,int pay) {
        return StoreInfo.builder().uniqId("A").name("好友轻食").type(1).storeTypeEnum(StoreTypeEnum.XC_MANJIAN)
                .promotionId("P"+pay).price(BigDecimal.valueOf(25)).rebatePrice(BigDecimal.valueOf(25-pay))
                .distance(580).startTime("09:00").endTime("20:00").leftNumber(left).build();
    }
    @Test void soldOutFreeTierAndOldRowsCannotLowerACurrentPaidTier() {
        var old=offer(9,0); old.setHistorical(true);
        var other=offer(2,2); other.setUniqId("B");
        var expired=offer(1,0); expired.setEndTime("10:01");
        var state=FavoriteGuardTask.currentState("A",1,List.of(offer(0,0),old,expired,other,offer(2,11)),LocalTime.NOON);
        assertEquals(2,state.totalLeft());
        assertEquals(BigDecimal.valueOf(11),state.minNetPay());
        assertNull(FavoriteGuardTask.evaluateKind(null,state));
        assertNull(FavoriteGuardTask.currentState("A",1,List.of(old),LocalTime.NOON));
    }
    @Test void twoProbesAtMostAndNeverUseAnotherOwnersLocationOrProbeOutsideWindow() {
        var task=spy(new FavoriteGuardTask());
        var service=mock(XiaoChanService.class);
        var locations=mock(LocationService.class);
        var settings=mock(RefreshSettings.class);
        var refresh=mock(OfferRefreshTask.class);
        ReflectionTestUtils.setField(task,"xiaoChanService",service);
        ReflectionTestUtils.setField(task,"locationService",locations);
        ReflectionTestUtils.setField(task,"settings",settings);
        ReflectionTestUtils.setField(task,"refresh",refresh);
        var config=new MonitorConfigEntity();
        config.setType(MonitorTypeEnums.STACK_REBATE); config.setStatus(MonitorConfigStatusEnums.ENABLE);
        config.setStartHour(9); config.setEndHour(18); config.setWeeks("7"); config.setUserId(1); config.setLocationId(75L);
        when(refresh.windows()).thenReturn(List.of(config));
        var home=new LocationEntity(); home.setId(75L); home.setCityCode(321200);
        home.setLongitude("119.94"); home.setLatitude("32.41"); home.setUserId(1);
        when(locations.getById(75L)).thenReturn(home);
        when(settings.mode(75L)).thenReturn(RefreshSettings.Mode.ACTIVE);
        var now=LocalDateTime.of(2026,12,13,12,10);
        List<FavoriteStoreEntity> favorites=new ArrayList<>();
        for (String id:List.of("X","A","B","C")) {
            var f=new FavoriteStoreEntity(); f.setLocationId(75L); f.setUserId(id.equals("X")?2:1);
            f.setUniqId(id); f.setStoreType(StoreTypeEnum.XC_MANJIAN); f.setType(1);
            f.setName(id+"轻食"); favorites.add(f);
        }
        task.check(favorites,now.withHour(19));
        verify(service,never()).searchList(any(),any(),any(),any(),any());
        task.check(favorites,now);
        verify(service,times(2)).searchList(anyString(),eq(321200),eq("119.94"),eq("32.41"),eq(75L));
        verify(service,never()).searchList(startsWith("X"),any(),any(),any(),any());
        task.check(favorites,now.plusMinutes(1));
        verify(service).searchList(startsWith("C"),any(),any(),any(),eq(75L));
        verify(task,never()).guardOne(any(),any(),any(),any(),any(),any());
    }
}
