package io.github.xiaocan.service.impl;

import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.service.StoreInventoryHistoryService;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class XiaoChanRefreshTest {
    private final XiaoChanServiceImpl service = new XiaoChanServiceImpl();
    private final StoreInventoryHistoryService history = mock(StoreInventoryHistoryService.class);
    private static final String NAME = "测试汉堡";
    @BeforeEach void prepare() {
        ReflectionTestUtils.setField(service, "storeInventoryHistoryService", history);
    }
    @AfterEach void clear() { service.consumeQuerySource(); }

    @Test void readOnlyPageNeverFetchesAndKeepsOriginalTimesAndStock() {
        var q=new io.github.xiaocan.model.vo.QueryListVO();
        q.setLocalOnly(true); q.setLocationId(41L); q.setCityCode(321200);
        q.setLongitude("119.92"); q.setLatitude("32.46");
        try (var http=mockStatic(XiaochanHttp.class)) {
            assertTrue(service.query(q).isEmpty());
            http.verifyNoInteractions();
            http.when(() -> XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt()))
                    .thenReturn(List.of(offer("A",0)));
            http.when(() -> XiaochanHttp.searchList(anyString(),anyInt(),anyString(),anyString(),anyInt(),anyInt()))
                    .thenReturn(List.of(offer("A",5)));
            nearby(41);
            var first=search(41).get(0);
            http.clearInvocations();
            assertEquals(5,service.query(q).get(0).getLeftNumber());
            q.setName(NAME);
            assertEquals(first.getObservedAt(),service.query(q).get(0).getObservedAt());
            advance(9);
            assertTrue(service.query(q).get(0).isHistorical());
            q.setAvailabilityFilter("AVAILABLE");
            assertTrue(service.query(q).isEmpty());
            q.setName(null);
            assertTrue(service.query(q).isEmpty());
            http.verifyNoInteractions();
        }
    }

    @Test void repeatedSearchRetainsWhenTheInventoryActuallyChangedAcrossKeywordAndList() {
        var book=new XcOfferBook();
        var address=new XcOfferBook.Scope(321200,"119.92","32.46",41L);
        var first=offer("A",1); first.setObservedAt(100L);
        var next=offer("A",2); next.setObservedAt(200L);
        var same=offer("A",2); same.setObservedAt(300L);
        var later=offer("A",2); later.setObservedAt(400L);
        book.list(address,60000,stamp -> new XcOfferBook.Batch(List.of(first),"live"));
        book.search(address,"汉堡",stamp -> new XcOfferBook.Batch(List.of(next),"search"));
        var recent=book.search(address,NAME,stamp -> new XcOfferBook.Batch(List.of(same),"search"));
        assertEquals(200L,recent.stores().get(0).getChangedAt());
        assertEquals(300L,book.search(address,"汉堡",stamp -> fail("warm")).stores().get(0).getObservedAt());
        book.list(address,0,stamp -> new XcOfferBook.Batch(List.of(later),"live"));
        assertEquals(200L,book.peek(address,60_000).stores().get(0).getChangedAt());
        assertEquals(400L,book.peek(address,60_000).stores().get(0).getObservedAt());
    }

    @Test void missingOnPartialListDoesNotMakeAWholeUnconfirmedTierAvailable() {
        var book=new XcOfferBook();
        var address=new XcOfferBook.Scope(321200,"119.92","32.46",41L);
        var first=offer("A",5); var second=offer("A",2); second.setPrice(BigDecimal.valueOf(31));
        book.list(address,60_000,stamp -> new XcOfferBook.Batch(List.of(first,second),"live"));
        var read=book.list(address,0,stamp -> new XcOfferBook.Batch(List.of(offer("A",0)),"partial"));
        assertEquals("partial",read.source());
        assertEquals(2,read.stores().size());
        assertEquals(0,read.stores().get(0).getLeftNumber());
        assertTrue(read.stores().get(1).isHistorical());
    }

    @Test void partialResultCannotImportUnrelatedSearchRecommendationsIntoTheArea() {
        var book=new XcOfferBook();
        var address=new XcOfferBook.Scope(321200,"119.92","32.46",41L);
        book.list(address,60_000,stamp -> new XcOfferBook.Batch(List.of(offer("A",2)),"live"));
        book.search(address,NAME,stamp -> new XcOfferBook.Batch(List.of(offer("B",7)),"search"));
        var part=book.list(address,0,stamp -> new XcOfferBook.Batch(List.of(offer("A",4)),"partial"));
        assertEquals(List.of("A"),part.stores().stream().map(StoreInfo::getUniqId).toList());
    }

    @Test void aCompleteEmptyAreaDoesNotMultiplyActiveRequests() {
        var book=new XcOfferBook();
        var address=new XcOfferBook.Scope(321200,"119.92","32.46",41L);
        var first=book.list(address,300_000,stamp -> new XcOfferBook.Batch(List.of(),"live"));
        assertEquals(first.confirmedAt()+300_000,first.nextCheckAt());
    }

    @Test void expiredListJoinsTheNewReadAndFailureOnlyReturnsMarkedHistory() {
        try (var http = mockStatic(XiaochanHttp.class)) {
            http.when(() -> XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt()))
                    .thenReturn(List.of(offer("A",0)), List.of(offer("A",8)))
                    .thenThrow(new IllegalStateException("temporary outage"));
            assertEquals(0,nearby(41).get(0).getLeftNumber());
            advance(9);
            assertEquals(8,nearby(41).get(0).getLeftNumber());
            assertEquals("live", service.consumeQuerySource());
            advance(9);
            var historical = nearby(41).get(0);
            assertEquals(8,historical.getLeftNumber());
            assertTrue(historical.isHistorical());
            assertEquals("stale",service.consumeQuerySource());
            assertTrue(nearby(41).get(0).isHistorical());
            http.verify(() -> XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt()),times(3));
        }
    }

    private void advance(int minutes) {

        Object book = ReflectionTestUtils.getField(service, "offers");
        java.time.Clock clock = (java.time.Clock) ReflectionTestUtils.getField(book, "clock");
        ReflectionTestUtils.setField(book, "clock", java.time.Clock.offset(clock,java.time.Duration.ofMinutes(minutes)));
    }

    @Test void confirmedEmptySearchDoesNotLaunchABatchOfUnrelatedQueries() {
        XiaoChanServiceImpl searcher = spy(service);
        ReflectionTestUtils.setField(searcher,"locationMapper",mock(io.github.xiaocan.mapper.LocationMapper.class));
        doReturn(List.of()).when(searcher).fetchFallbackStores(any(),any(),any(),any());
        io.github.xiaocan.model.vo.QueryListVO q = new io.github.xiaocan.model.vo.QueryListVO();
        q.setName(NAME); q.setLocationId(41L);
        try (var http = mockStatic(XiaochanHttp.class)) {
            http.when(() -> XiaochanHttp.searchList(anyString(),anyInt(),anyString(),anyString(),anyInt(),anyInt()))
                    .thenReturn(List.of());
            assertTrue(searcher.query(q).isEmpty());
            assertEquals("search",searcher.consumeQuerySource());
            verify(searcher,never()).fetchFallbackStores(any(),any(),any(),any());
        }
    }

    @Test void anEmptyKeywordResultCannotHideTheMatchingShopInFreshNearbyData() {
        var q = new io.github.xiaocan.model.vo.QueryListVO();
        q.setLocationId(41L); q.setCityCode(321200); q.setLongitude("119.92"); q.setLatitude("32.46"); q.setName(NAME);
        var unrelated=offer("B",3); unrelated.setName("无关门店");
        try (var http=mockStatic(XiaochanHttp.class)) {
            http.when(()->XiaochanHttp.searchList(anyString(),anyInt(),anyString(),anyString(),anyInt(),anyInt()))
                    .thenReturn(List.of());
            http.when(()->XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt()))
                    .thenReturn(List.of(offer("A",4),unrelated));
            assertTrue(service.query(q).isEmpty());
            var list = nearby(41);
            q.setLocalOnly(true);
            var found = service.query(q);
            assertEquals(List.of("A"),found.stream().map(StoreInfo::getUniqId).toList());
            assertEquals(list.get(0).getObservedAt(),found.get(0).getObservedAt());
            q.setLocalOnly(false);
            assertEquals(4,service.query(q).get(0).getLeftNumber());
            assertEquals("cache",service.consumeQuerySource());
            http.verify(()->XiaochanHttp.searchList(anyString(),anyInt(),anyString(),anyString(),anyInt(),anyInt()),times(1));
            http.verify(()->XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt()),times(1));
        }
    }

    @Test void expiryOfASearchCacheEntryCannotRestoreAnEarlierStockCount() {
        try (var http=mockStatic(XiaochanHttp.class)) {
            http.when(()->XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt()))
                    .thenReturn(List.of(offer("A",7)));
            http.when(()->XiaochanHttp.searchList(anyString(),anyInt(),anyString(),anyString(),anyInt(),anyInt()))
                    .thenReturn(List.of(offer("A",0)),List.of());
            nearby(41);
            search(41);
            advance(1);
            search(41);
            assertEquals(0,nearby(41).get(0).getLeftNumber(),"a cached empty search cannot make a sold out shop available");
        }
    }

    @Test void branchKeywordsUseTheSameRulesOnBothTabsWithoutExpandingToOtherBranches() {
        var one=offer("east",5); one.setName("青禾轻食·沙拉（大学城店）");
        var two=offer("west",3); two.setName("青禾轻食·沙拉（西门店）");
        var q=new io.github.xiaocan.model.vo.QueryListVO();
        q.setLocationId(41L); q.setCityCode(321200); q.setName("青禾轻食 大学城");
        try (var http=mockStatic(XiaochanHttp.class)) {
            http.when(() -> XiaochanHttp.searchList(eq("青禾轻食"),anyInt(),anyString(),anyString(),eq(0),eq(20)))
                    .thenReturn(List.of(one,two));
            assertEquals(List.of("east"),service.query(q).stream().map(StoreInfo::getUniqId).toList());
            http.verify(() -> XiaochanHttp.searchList(anyString(),anyInt(),anyString(),anyString(),anyInt(),anyInt()),times(1));
        }
    }

    @Test void invalidTimeNeverMarksAnOfferAvailableInOnlyOneOfTheTwoViews() {
        var invalid=offer("bad",4); invalid.setStartTime("错误时段");
        assertFalse((Boolean)ReflectionTestUtils.invokeMethod(service,"isInActiveTime",invalid));
    }

    private static StoreInfo offer(String id, int left) {
        return StoreInfo.builder().uniqId(id).name(NAME).type(1).promotionId("promo")
                .storeTypeEnum(StoreTypeEnum.XC_MANJIAN).distance(450).price(BigDecimal.valueOf(25))
                .rebatePrice(BigDecimal.TEN).leftNumber(left).startTime("00:00").endTime("23:59").build();
    }
    private List<StoreInfo> nearby(long loc) { return service.getList(321200, "119.92", "32.46", 300, loc); }
    private List<StoreInfo> search(long loc) { return service.searchList(NAME, 321200, "119.92", "32.46", loc); }

    @Test void aConfirmedSearchReplacesTheSameActivityWithoutAddingRecommendationsOrLeakingFavorites() {
        try (var upstream = mockStatic(XiaochanHttp.class)) {
            upstream.when(() -> XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt()))
                    .thenAnswer(call -> List.of(offer("A",0), offer("B",4)));
            upstream.when(() -> XiaochanHttp.searchList(anyString(),anyInt(),anyString(),anyString(),anyInt(),anyInt()))
                    .thenAnswer(call -> List.of(offer("A",5), offer("unrelated",11)));
            nearby(41); nearby(42);
            var result = search(41);
            result.get(0).setFavoriteId(99L);
            result.get(0).setLeftNumber(999);
            var live = nearby(41);
            assertEquals(List.of(5,4),live.stream().map(StoreInfo::getLeftNumber).toList());
            assertNull(live.get(0).getFavoriteId());
            assertEquals(0,nearby(42).get(0).getLeftNumber());
            upstream.verify(() -> XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt()),times(2));
        }
    }

    @Test void fourColdReadersFetchOnlyOneCopy() throws Exception {
        var pool = Executors.newFixedThreadPool(4);
        CountDownLatch ready = new CountDownLatch(4), release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        try {
            List<Future<Integer>> jobs = new ArrayList<>();
            for (int i=0; i<4; i++) jobs.add(pool.submit(() -> {
                try (var upstream = mockStatic(XiaochanHttp.class)) {
                    upstream.when(() -> XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt()))
                            .thenAnswer(call -> { calls.incrementAndGet(); return List.of(offer("A",3)); });
                    ready.countDown(); assertTrue(release.await(6,TimeUnit.SECONDS));
                    return nearby(41).get(0).getLeftNumber();
                }
            }));
            assertTrue(ready.await(5,TimeUnit.SECONDS));
            release.countDown();
            for (Future<Integer> job : jobs) assertEquals(3,job.get(5,TimeUnit.SECONDS));
            assertEquals(1,calls.get());
        } finally { release.countDown(); pool.shutdownNow(); }
    }

    @Test void listAndShopReadsStartedInTheSameMillisecondHaveOneOrderingForDatabaseAndMemory() {
        var book = ReflectionTestUtils.getField(service, "offers");
        long start = 2_000_000_000_000L;
        var fixed = java.time.Clock.fixed(java.time.Instant.ofEpochMilli(start),java.time.ZoneOffset.UTC);
        ReflectionTestUtils.setField(book,"clock",fixed);
        var persisted = new ArrayList<Long>();
        doAnswer(call -> {
            List<StoreInfo> rows = call.getArgument(0);
            persisted.add(rows.get(0).getReadStartedAt());
            return null;
        }).when(history).insertBatch(anyList(),anyInt(),anyLong());
        try (var http=mockStatic(XiaochanHttp.class)) {
            http.when(()->XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt()))
                    .thenReturn(List.of(offer("A",6)));
            http.when(()->XiaochanHttp.searchList(anyString(),anyInt(),anyString(),anyString(),anyInt(),anyInt()))
                    .thenReturn(List.of(offer("A",0)));
            nearby(41);
            search(41);
            assertEquals(2,persisted.size());
            assertEquals(start,persisted.get(0));
            assertTrue(persisted.get(0)<persisted.get(1));
            assertEquals(0,nearby(41).get(0).getLeftNumber());
        }
    }

    @Test void lateListCannotOverwriteTheNewerObservationOfTheSameStock() throws Exception {
        var pool = Executors.newSingleThreadExecutor();
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        try (var upstream = mockStatic(XiaochanHttp.class)) {
            var late = pool.submit(() -> {
                try (var http = mockStatic(XiaochanHttp.class)) {
                    http.when(() -> XiaochanHttp.getList(anyInt(),anyString(),anyString(),anyInt()))
                            .thenAnswer(call -> { started.countDown(); assertTrue(release.await(5,TimeUnit.SECONDS)); return List.of(offer("A",0)); });
                    return nearby(41);
                }
            });
            assertTrue(started.await(5,TimeUnit.SECONDS));
            upstream.when(() -> XiaochanHttp.searchList(anyString(),anyInt(),anyString(),anyString(),anyInt(),anyInt()))
                    .thenAnswer(call -> List.of(offer("A",7)));
            search(41);
            release.countDown();
            assertEquals(7,late.get(5,TimeUnit.SECONDS).get(0).getLeftNumber());
            assertEquals(7,nearby(41).get(0).getLeftNumber());
        } finally { release.countDown(); pool.shutdownNow(); }
    }
}
