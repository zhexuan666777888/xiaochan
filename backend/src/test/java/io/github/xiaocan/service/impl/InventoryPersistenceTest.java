package io.github.xiaocan.service.impl;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.service.StoreInventoryHistoryService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import java.math.BigDecimal;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.awaitility.Awaitility.await;

@SpringBootTest(properties={
        "spring.task.scheduling.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:observations;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;NON_KEYWORDS=USER",
        "system.auth-local-mode=false", "logging.level.root=WARN"})
class InventoryPersistenceTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private io.github.xiaocan.service.WmmtService wmmtService;
    @Autowired StoreInventoryHistoryService inventory;
    @Autowired JdbcTemplate jdbc;
    @Autowired OfferLedger ledger;
    @Autowired RefreshSettings settings;

    @Test void maintenancePrunesOnlyExpiredRawDataWithAVerifiedLocalBackup() {
        long day=86_400_000L, now=System.currentTimeMillis();
        var old=offer("expired",1); old.setObservedAt(now-191*day);
        var keep=offer("keep",2); keep.setObservedAt(now-55*day);
        inventory.insertBatch(List.of(old,keep),321200,550L);
        barrier("cleanup-barrier");
        var task=context.getBean(io.github.xiaocan.tasks.DataRetentionTask.class);
        var backup=org.mockito.Mockito.mock(io.github.xiaocan.tasks.DatabaseBackupTask.class);
        var real=org.springframework.test.util.ReflectionTestUtils.getField(task,"backup");
        try {
            org.springframework.test.util.ReflectionTestUtils.setField(task,"backup",backup);
            org.mockito.Mockito.when(backup.status()).thenReturn(new io.github.xiaocan.tasks.DatabaseBackupTask.Status(10L,null,true,0));
            task.cleanup();
            assertEquals(1,rows("expired"));
            org.mockito.Mockito.when(backup.status()).thenReturn(new io.github.xiaocan.tasks.DatabaseBackupTask.Status(10L,now,false,1));
            task.cleanup();
            assertEquals(0,rows("expired"));
            assertEquals(1,rows("keep"));
            assertEquals(1,jdbc.queryForObject("select count(*) from offer_price_history where location_id=550",Integer.class));
            assertEquals(1,jdbc.queryForObject("select count(*) from offer_latest where location_id=550",Integer.class));
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(task,"backup",real);
        }
    }
    @Autowired org.springframework.context.ApplicationContext context;

    @Test void profileSurvivesRereadAndAvailableDailyStatsUseOnlyRealObservations() {
        var address = new io.github.xiaocan.model.entity.LocationEntity();
        address.setId(89L); address.setUserId(12);
        assertEquals(RefreshSettings.Mode.STANDARD, settings.mode(89L));
        settings.save(address, RefreshSettings.Mode.ACTIVE);
        assertEquals(RefreshSettings.Mode.ACTIVE, new RefreshSettings(jdbc).mode(89L));
        long at=System.currentTimeMillis();
        var deal=io.github.xiaocan.model.vo.StackRebateVO.builder().storeName("午餐")
                .netCost(BigDecimal.TEN).xiaochanStore(offer("one",5)).ratioStore(offer("ratio",3))
                .bothInTime(true).bothAvailable(true).build();
        ledger.summarize(address,List.of(deal,deal),at);
        deal.setNetCost(BigDecimal.ZERO);
        deal.setHistorical(true);
        ledger.summarize(address,List.of(deal),at+1);
        deal.setHistorical(false); deal.setBothAvailable(false);
        ledger.summarize(address,List.of(deal),at+2);
        assertEquals(1,ledger.totals(address).cheapToday());
        assertEquals(0,ledger.totals(address).freeToday());
        deal.setBothAvailable(true);
        ledger.summarize(address,List.of(deal),at+3);
        assertEquals(1,ledger.totals(address).cheapToday());
        assertEquals(1,ledger.totals(address).freeToday());
        address.setUserId(19);
        assertEquals(0,ledger.totals(address).cheapToday());
    }

    @Test void restartSnapshotRetainsTimeAndIsNeverPresentedAsLive() {
        var s=offer("saved",4);
        long stamp=System.currentTimeMillis()-30000;
        s.setObservedAt(stamp);
        inventory.insertBatch(List.of(s),321200,75L);
        barrier("snapshot-barrier");
        var found=ledger.snapshots(75L,321200,StoreTypeEnum.XC_MANJIAN,stamp-1);
        assertEquals(1,found.size());
        assertTrue(found.get(0).isHistorical());
        assertEquals(stamp,found.get(0).getObservedAt());
        assertEquals(4,found.get(0).getLeftNumber());
        assertTrue(ledger.snapshots(75L,320206,StoreTypeEnum.XC_MANJIAN,stamp-1).isEmpty());
    }
    private StoreInfo offer(String shop,int left) {
        return StoreInfo.builder().uniqId(shop).type(1).name("测试轻食").storeTypeEnum(StoreTypeEnum.XC_MANJIAN)
                .promotionId("coupon").price(BigDecimal.valueOf(25)).rebatePrice(BigDecimal.TEN)
                .leftNumber(left).startTime("09:00").endTime("20:00").build();
    }

    private int rows(String shop) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM store_inventory_history WHERE unique_id=?", Integer.class,shop);
    }
    private void barrier(String shop) {
        inventory.insertBatch(List.of(offer(shop,1)),321200,73L);
        await().until(() -> rows(shop)>0);
    }

    @Test void repeatedAreaScansDoNotAppendUnchangedStockOrPrices() {
        int size = 300;
        long start = java.time.LocalDate.now().minusDays(1).atTime(12,0)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
        for (int i = 0; i < 12; i++) {
            long stamp = start + i*120_000L;
            var page = java.util.stream.IntStream.range(0,size).mapToObj(n -> {
                var item=offer("load-"+n,5);
                item.setObservedAt(stamp);
                return item;
            }).toList();
            inventory.insertBatch(page,321200,580L);
        }
        var next = offer("load-11",2);
        next.setObservedAt(start+12*120_000L);
        inventory.insertBatch(List.of(next),321200,580L);
        var late = offer("load-11",9);
        late.setReadStartedAt(start+5*120_000L);
        late.setObservedAt(start+13*120_000L);
        inventory.insertBatch(List.of(late),321200,580L);
        var sameNextDay = offer("load-12",5);
        sameNextDay.setObservedAt(start+86_400_000L);
        inventory.insertBatch(List.of(sameNextDay),321200,580L);
        barrier("scans-barrier");
        assertEquals(size,jdbc.queryForObject("select count(*) from offer_latest where location_id=580",Integer.class));
        assertEquals(size+2,jdbc.queryForObject("select count(*) from store_inventory_history where location_id=580",Integer.class));
        assertEquals(size,jdbc.queryForObject("select count(*) from offer_price_history where location_id=580",Integer.class));
        assertEquals(2,jdbc.queryForObject("select inventory from offer_latest where unique_id='load-11'",Integer.class));
        assertEquals(start,jdbc.queryForObject("select changed_at from offer_latest where unique_id='load-12'",Long.class));
        assertEquals(start+86_400_000L,jdbc.queryForObject("select confirmed_at from offer_latest where unique_id='load-12'",Long.class));
    }

    @Test void repeatedConfirmationsRecordOnlyTransitionsAndIsolateLocationAndTier() {
        for(int left : List.of(5,5,5,3,3)) inventory.insertBatch(List.of(offer("alpha",left)),321200,71L);
        var second = offer("alpha",3);
        second.setPrice(BigDecimal.valueOf(29));
        inventory.insertBatch(List.of(second),321200,71L);
        inventory.insertBatch(List.of(offer("alpha",3)),321200,72L);
        barrier("barrier1");
        assertEquals(4,rows("alpha"),"only 5→3 plus a second tier and a second address");
        assertEquals(3,jdbc.queryForObject("select count(*) from offer_latest where unique_id='alpha'",Integer.class));
        assertEquals(2,jdbc.queryForObject("select count(*) from offer_latest where unique_id='alpha' and location_id=71",Integer.class));
    }

    @Test void neverPersistsDerivedOrOldObservationsAsNewStock() {
        var past = offer("beta",6); past.setHistorical(true);
        var made = offer("beta",8); made.setStoreTypeEnum(StoreTypeEnum.STACK_REBATE);
        inventory.insertBatch(List.of(past,made),321200,71L);
        barrier("barrier2");
        assertEquals(0,rows("beta"));
    }

    @Test void sameStockWithNewPriceIsAChangeAndLateOlderDataCannotWin() {
        long start=System.currentTimeMillis()-3000;
        var old=offer("gamma",4); old.setObservedAt(start);
        var next=offer("gamma",4); next.setObservedAt(start+1000); next.setRebatePrice(BigDecimal.valueOf(12));
        var late=offer("gamma",0); late.setObservedAt(start-100);
        inventory.insertBatch(List.of(old),321200,71L);
        inventory.insertBatch(List.of(next),321200,71L);
        inventory.insertBatch(List.of(late),321200,71L);
        barrier("barrier3");
        assertEquals(2,rows("gamma"));
        assertEquals("满25返12",jdbc.queryForObject("select sku_name from offer_latest where unique_id='gamma'",String.class));
    }
}
