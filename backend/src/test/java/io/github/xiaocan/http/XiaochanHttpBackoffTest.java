package io.github.xiaocan.http;

import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import cn.hutool.http.HttpUtil;
import io.github.xiaocan.config.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class XiaochanHttpBackoffTest {
    @Test
    void temporaryThrottleHonorsRetryAfterAndDoesNotPermanentlyDenyList() throws Exception {
        Map<?, ?> states = (Map<?, ?>) ReflectionTestUtils.getField(XiaochanHttp.class, "WAF_STATES");
        Method execute = XiaochanHttp.class.getDeclaredMethod("executeWithWafBackoff", Map.class, String.class, String.class);
        execute.setAccessible(true);
        for (int code : new int[]{429,503}) {
            states.clear();
            HttpRequest request = mock(HttpRequest.class, RETURNS_SELF);
            when(request.headerMap(anyMap(), anyBoolean())).thenReturn(request);
            when(request.timeout(anyInt())).thenReturn(request);
            when(request.body(anyString())).thenReturn(request);
            HttpResponse response = mock(HttpResponse.class);
            when(response.getStatus()).thenReturn(code);
            String retry = code==429 ? "600" : java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)
                    .plusMinutes(10).format(java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME);
            when(response.header("Retry-After")).thenReturn(retry);
            when(request.execute()).thenReturn(response);
            try (var http = mockStatic(HttpUtil.class)) {
                http.when(() -> HttpUtil.createPost(anyString())).thenReturn(request);
                execute.invoke(null, Map.of(), "{}", XiaochanHttp.METHOD_LIST);
                assertTrue(XiaochanHttp.isBlocked(XiaochanHttp.METHOD_LIST));
                var state=states.get(XiaochanHttp.METHOD_LIST);
                var until=(AtomicLong) ReflectionTestUtils.getField(state,"blockedUntil");
                assertTrue(until.get()-System.currentTimeMillis() > 590_000);
                assertThrows(InvocationTargetException.class,
                        () -> execute.invoke(null, Map.of(), "{}", XiaochanHttp.METHOD_LIST));
                verify(request,times(1)).execute();
                until.set(System.currentTimeMillis()-1);
                assertFalse(XiaochanHttp.isBlocked(XiaochanHttp.METHOD_LIST));
            } finally {
                states.clear();
            }
        }
    }

    @Test
    void forbiddenListStaysPausedAfterTheOldRetryWindowWouldHaveExpired() throws Exception {
        Map<?, ?> states = (Map<?, ?>) ReflectionTestUtils.getField(XiaochanHttp.class, "WAF_STATES");
        states.clear();
        Method execute = XiaochanHttp.class.getDeclaredMethod("executeWithWafBackoff", Map.class, String.class, String.class);
        execute.setAccessible(true);
        HttpRequest request = mock(HttpRequest.class, RETURNS_SELF);
        when(request.headerMap(anyMap(), anyBoolean())).thenReturn(request);
        when(request.timeout(anyInt())).thenReturn(request);
        when(request.body(anyString())).thenReturn(request);
        HttpResponse forbidden = mock(HttpResponse.class);
        when(forbidden.getStatus()).thenReturn(403);
        when(request.execute()).thenReturn(forbidden);

        try (var http = mockStatic(HttpUtil.class)) {
            http.when(() -> HttpUtil.createPost(anyString())).thenReturn(request);
            assertSame(forbidden, execute.invoke(null, Map.of(), "{}", XiaochanHttp.METHOD_LIST));

            Object listState = states.get(XiaochanHttp.METHOD_LIST);
            AtomicLong oldDeadline = (AtomicLong) ReflectionTestUtils.getField(listState, "blockedUntil");
            oldDeadline.set(System.currentTimeMillis() - 1);

            assertTrue(XiaochanHttp.isBlocked(XiaochanHttp.METHOD_LIST), "a list refusal must not schedule another attempt");
            assertFalse(XiaochanHttp.isBlocked(XiaochanHttp.METHOD_SEARCH));
            var error = assertThrows(InvocationTargetException.class,
                    () -> execute.invoke(null, Map.of(), "{}", XiaochanHttp.METHOD_LIST));
            assertInstanceOf(BusinessException.class, error.getCause());
            verify(request, times(1)).execute();
        } finally {
            states.clear();
        }
    }

    @Test
    void queuedRequestsStopWhenTheInFlightRequestIsBlocked() throws Exception {
        Map<?, ?> states = (Map<?, ?>) ReflectionTestUtils.getField(XiaochanHttp.class, "WAF_STATES");
        states.clear();
        Semaphore permits = (Semaphore) ReflectionTestUtils.getField(XiaochanHttp.class, "UPSTREAM_PERMITS");
        Method execute = XiaochanHttp.class.getDeclaredMethod("executeWithWafBackoff", Map.class, String.class, String.class);
        execute.setAccessible(true);
        mock(HttpRequest.class, RETURNS_SELF);
        mock(HttpResponse.class);
        try (var ignored = mockStatic(HttpUtil.class)) { /* Instrument before timing worker coordination. */ }
        ExecutorService workers = Executors.newFixedThreadPool(6);
        CountDownLatch firstSent = new CountDownLatch(1);
        CountDownLatch respondForbidden = new CountDownLatch(1);
        AtomicInteger sent = new AtomicInteger();
        permits.acquire(); // Hold the other slot so later callers must queue behind the first request.
        try {
            Callable<String> call = () -> {
                HttpRequest request = mock(HttpRequest.class, RETURNS_SELF);
                when(request.headerMap(anyMap(), anyBoolean())).thenReturn(request);
                when(request.timeout(anyInt())).thenReturn(request);
                when(request.body(anyString())).thenReturn(request);
                HttpResponse response = mock(HttpResponse.class);
                when(response.getStatus()).thenReturn(403);
                when(request.execute()).thenAnswer(invocation -> {
                    sent.incrementAndGet();
                    firstSent.countDown();
                    assertTrue(respondForbidden.await(3, TimeUnit.SECONDS));
                    return response;
                });
                try (var http = mockStatic(HttpUtil.class)) {
                    http.when(() -> HttpUtil.createPost(anyString())).thenReturn(request);
                    try {
                        execute.invoke(null, Map.of(), "{}", XiaochanHttp.METHOD_DETAIL);
                        return "sent";
                    } catch (InvocationTargetException error) {
                        if (error.getCause() instanceof BusinessException) return "blocked";
                        throw error;
                    }
                }
            };
            Future<String> first = workers.submit(call);
            if (!firstSent.await(5, TimeUnit.SECONDS)) {
                if (first.isDone()) first.get();
                fail("the first request never reached the fake transport");
            }
            var queued = new ArrayList<Future<String>>();
            for (int i = 0; i < 5; i++) queued.add(workers.submit(call));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (permits.getQueueLength() < 5 && System.nanoTime() < deadline) Thread.sleep(10);
            assertEquals(5, permits.getQueueLength(), "all subsequent callers must already be waiting");
            respondForbidden.countDown();
            assertEquals("sent", first.get(3, TimeUnit.SECONDS));
            for (Future<String> pending : queued) assertEquals("blocked", pending.get(3, TimeUnit.SECONDS));
            assertEquals(1, sent.get(), "queued calls must not send after the first 403");
        } finally {
            respondForbidden.countDown();
            permits.release();
            workers.shutdownNow();
            assertTrue(workers.awaitTermination(3, TimeUnit.SECONDS));
            states.clear();
        }
        assertEquals(2, permits.availablePermits(), "all permits must be returned");
    }
}
