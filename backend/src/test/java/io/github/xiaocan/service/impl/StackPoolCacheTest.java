package io.github.xiaocan.service.impl;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.service.impl.StackPoolCache.Data;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;

class StackPoolCacheTest {
    private final StackPoolCache<String> cache = new StackPoolCache<>();

    @AfterEach
    void close() {
        cache.close();
    }

    @Test
    void aDeadlineYieldsCompletedPagesAndTheLateResultBecomesReusable() throws Exception {
        CountDownLatch firstPage = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        var one = StoreInfo.builder().name("第一家").build();
        var two = StoreInfo.builder().name("第二家").build();
        var slow = cache.fetch("address", "reward", progress -> {
            progress.accept(new Data(List.of(), List.of(one), "partial"));
            firstPage.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return new Data(List.of(), List.of(one, two), null);
        });
        try {
            assertTrue(firstPage.await(3, TimeUnit.SECONDS));
            StackPoolCache.await(List.of(slow), 1);
            assertEquals("partial", slow.read().issue());
            assertEquals(List.of(one), slow.read().ratio());
            assertSame(slow, cache.fetch("address", "reward", ignored -> Data.missing("unexpected")));
        } finally {
            release.countDown();
        }
        StackPoolCache.await(List.of(slow), 3000);
        var finalRead = cache.fetch("address", "reward", ignored -> Data.missing("unexpected"));
        assertSame(slow, finalRead);
        assertNull(finalRead.read().issue());
        assertEquals(List.of(one, two), finalRead.read().ratio());
    }

    @Test
    void aChannelAlreadyReturningPagesCanFinishWithoutWaitingOnAnUnresponsiveChannel() throws Exception {
        var started = new CountDownLatch(1);
        var lastPage = new CompletableFuture<Data>();
        var silent = new CompletableFuture<Data>();
        var first = StoreInfo.builder().name("第一页").build();
        var second = StoreInfo.builder().name("后续页").build();
        var paged = cache.fetch("nearby", "paged", progress -> {
            progress.accept(new Data(List.of(), List.of(first), "partial"));
            started.countDown();
            return lastPage.join();
        });
        var stalled = cache.fetch("nearby", "stalled", progress -> silent.join());
        try {
            assertTrue(started.await(3, TimeUnit.SECONDS));
            var waiting = CompletableFuture.runAsync(() -> StackPoolCache.await(List.of(paged, stalled), 1, 4000));
            assertThrows(TimeoutException.class, () -> waiting.get(150, TimeUnit.MILLISECONDS));
            assertSame(paged, cache.peek("nearby", "paged"));
            assertEquals(List.of(first), paged.read().ratio());
            lastPage.complete(new Data(List.of(), List.of(first, second), null));
            waiting.get(2, TimeUnit.SECONDS);
            assertEquals(List.of(first, second), paged.read().ratio());
            assertEquals("timeout", stalled.read().issue());
            assertTimeoutPreemptively(Duration.ofSeconds(1),
                    () -> StackPoolCache.await(List.of(stalled), 1, 4000));
        } finally {
            lastPage.complete(Data.missing("timeout"));
            silent.complete(Data.missing("timeout"));
        }
    }

    @Test
    void failedReplacementKeepsPreviousRowsOnlyAsHistoryWithOriginalObservationTime() {
        var s=StoreInfo.builder().name("旧店").leftNumber(6).build();
        var first=cache.fetch("address","platform",progress ->
                new Data(List.of(),List.of(s),null,System.currentTimeMillis()-130_000));
        StackPoolCache.await(List.of(first),3000);
        var retry=cache.fetch("address","platform",progress -> Data.missing("timeout"));
        StackPoolCache.await(List.of(retry),3000);
        assertEquals("timeout",retry.read().issue());
        assertEquals(1,retry.read().ratio().size());
        assertTrue(retry.read().ratio().get(0).isHistorical());
        assertFalse(s.isHistorical());
        assertEquals(first.read().timestamp(),retry.read().timestamp());
    }

    @Test
    void validEmptyChannelStaysHealthyAcrossBackgroundReadsUntilItsOwnDeadline() {
        long confirmed = System.currentTimeMillis() - 17_000;
        var empty = cache.fetch("address","ratio",120_000,ignored -> new Data(List.of(),List.of(),null,confirmed));
        StackPoolCache.await(List.of(empty),3000);
        var read=cache.local("address","ratio",120_000);
        assertNull(read.issue(),"no rows is not an outage");
        assertEquals(confirmed,read.timestamp());
        assertSame(empty,cache.fetch("address","ratio",120_000,ignored -> Data.missing("unexpected")));
    }

    @Test
    void aFailedChannelCanRetryWithoutRefetchingAHealthyEmptyChannel() {
        var empty = cache.fetch("address", "empty", ignored -> new Data(List.of(), List.of(), null));
        var failure = cache.fetch("address", "failure", ignored -> Data.missing("timeout"));
        StackPoolCache.await(List.of(empty, failure), 3000);
        assertSame(empty, cache.fetch("address", "empty", ignored -> Data.missing("unexpected")));
        assertNotSame(failure, cache.fetch("address", "failure", ignored -> Data.missing("timeout")));
    }
}
