package io.github.xiaocan.service.impl;

import io.github.xiaocan.model.StoreInfo;
import lombok.extern.slf4j.Slf4j;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 一个账号、地址和渠道凭据范围内，各渠道独立刷新。相同范围的页面和监控共用进行中的请求；
 * 等待到期后可读已完成的页，迟到的渠道仍能完成并供下一次读取。
 */
@Slf4j
final class StackPoolCache<K> {
    private static final long TTL_MS = 120_000;
    private static final long SHORT_TTL_MS = 15_000;
    private static final int MAX_ENTRIES = 800; // 约 200 个地址 × 4 路
    private final ConcurrentMap<Key<K>, Fetch> entries = new ConcurrentHashMap<>();
    private final ExecutorService workers = Executors.newFixedThreadPool(16, runnable -> {
        Thread t = new Thread(runnable, "store-compare-fetcher");
        t.setDaemon(true);
        return t;
    });

    private record Key<K>(K scope, String channel) {}

    record Data(List<StoreInfo> full, List<StoreInfo> ratio, String issue, long timestamp) {
        Data(List<StoreInfo> full, List<StoreInfo> ratio, String issue) {
            this(List.copyOf(full), List.copyOf(ratio), issue, System.currentTimeMillis());
        }

        Data {
            if (!"stale".equals(issue) && !"snapshot".equals(issue)) {
                for (List<StoreInfo> rows : List.of(full,ratio)) {
                    for (var s : rows) {
                        if (s.getObservedAt()==null && !s.isHistorical()) s.setObservedAt(timestamp);
                    }
                }
            }
        }

        Data history(String reason) {
            var f = XiaoChanServiceImpl.copyStores(full);
            var r = XiaoChanServiceImpl.copyStores(ratio);
            f.forEach(s -> s.setHistorical(true));
            r.forEach(s -> s.setHistorical(true));
            return new Data(f,r,reason,timestamp);
        }

        static Data missing(String reason) {
            return new Data(List.of(), List.of(), reason);
        }

        boolean historical() {
            return "snapshot".equals(issue) || "stale".equals(issue);
        }
    }

    static final class Fetch {
        private final CompletableFuture<Data> result = new CompletableFuture<>();
        private volatile Data progress;
        private volatile Data previous;
        private volatile long completedAt;

        private boolean reusable() {
            return reusable(TTL_MS);
        }

        private boolean reusable(long normalTtl) {
            Data data = result.getNow(null);
            if (data == null) return true;
            if (normalTtl <= 0) return false;
            // 正常空页和有活动的页同样有效，失败的渠道允许单独重试。
            boolean empty = data.full.isEmpty() && data.ratio.isEmpty();
            if (empty && data.issue != null) return false;
            if (data.issue != null) return System.currentTimeMillis() - completedAt < SHORT_TTL_MS;
            return System.currentTimeMillis() - data.timestamp < normalTtl;
        }

        Data read() {
            Data data = result.getNow(null);
            if (data != null) return data;
            if (progress != null) return progress;
            return previous != null ? previous.history("timeout") : Data.missing("timeout");
        }

        private void complete(Data data) {
            if (data.issue != null && data.full.isEmpty() && data.ratio.isEmpty()) {
                if (progress != null) data = progress;
                else if (previous != null) data = previous.history(data.issue);
            }
            completedAt = System.currentTimeMillis();
            result.complete(data);
            previous = null;
            progress = null;
        }
    }

    Fetch peek(K scope, String channel) {
        Fetch current = entries.get(new Key<>(scope, channel));
        return current != null && current.reusable() ? current : null;
    }

    Fetch fetch(K scope, String channel, Function<Consumer<Data>, Data> load) {
        return fetch(scope,channel,TTL_MS,load);
    }

    /** 读取副本，不发起任何新请求。过期库存只供历史展示。 */
    Data local(K scope,String channel,long ttl) {
        var found = entries.get(new Key<>(scope,channel));
        if (found == null) return Data.missing("unavailable");
        var data = found.read();
        if (System.currentTimeMillis()-data.timestamp > TimeUnit.DAYS.toMillis(1)) return Data.missing("unavailable");
        return found.reusable(ttl) ? data : data.history(data.issue != null ? data.issue : "stale");
    }

    Fetch fetch(K scope,String channel,long ttl,Function<Consumer<Data>,Data> load) {
        if (entries.size() >= MAX_ENTRIES) {
            entries.entrySet().removeIf(e -> !e.getValue().reusable());
            if (entries.size() >= MAX_ENTRIES) {
                entries.entrySet().stream().filter(e -> e.getValue().result.isDone())
                        .min(Comparator.comparingLong(e -> e.getValue().read().timestamp()))
                        .ifPresent(e -> entries.remove(e.getKey(), e.getValue()));
            }
        }
        return entries.compute(new Key<>(scope, channel), (key, existing) -> {
            if (existing != null && existing.reusable(ttl)) return existing;
            Fetch next = new Fetch();
            if (existing != null) {
                Data old = existing.read();
                if ((!old.ratio.isEmpty() || !old.full.isEmpty())
                        && System.currentTimeMillis()-old.timestamp < TimeUnit.DAYS.toMillis(1)) next.previous = old;
            }
            workers.execute(() -> {
                try {
                    Data data = load.apply(partial -> next.progress = partial);
                    Objects.requireNonNull(data);
                    next.complete(data);
                } catch (Exception e) {
                    log.warn("叠加查询渠道 {} 未完成: {}", channel, e.getClass().getSimpleName());
                    next.complete(Data.missing("unavailable"));
                }
            });
            return next;
        });
    }

    static void await(Collection<Fetch> requests, long timeoutMillis) {
        await(requests, timeoutMillis, 0);
    }

    static void await(Collection<Fetch> requests, long timeoutMillis, long pageGraceMillis) {
        try {
            if (waitFor(requests, timeoutMillis)) return;
            // 仅等已有分页返回的进行中请求。复用同一批 future，不重试，不逐渠道累加等待时间。
            if (pageGraceMillis > 0) {
                var paging = requests.stream().filter(r -> r.progress != null && !r.result.isDone()).toList();
                if (!paging.isEmpty()) {
                    log.debug("叠加查询继续等候 {} 个渠道的后续页", paging.size());
                    waitFor(paging, pageGraceMillis);
                }
            }
            if (requests.stream().anyMatch(r -> !r.result.isDone())) {
                log.warn("叠加查询等待到期，使用各渠道已经返回的页");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            log.warn("叠加查询部分渠道失败", e);
        }
    }

    private static boolean waitFor(Collection<Fetch> requests, long millis) throws InterruptedException, ExecutionException {
        try {
            CompletableFuture.allOf(requests.stream().map(r -> r.result).toArray(CompletableFuture[]::new))
                    .get(millis, TimeUnit.MILLISECONDS);
            return true;
        } catch (TimeoutException e) {
            return false;
        }
    }

    void close() {
        workers.shutdownNow();
    }
}
