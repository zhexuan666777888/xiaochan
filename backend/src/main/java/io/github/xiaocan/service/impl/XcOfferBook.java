package io.github.xiaocan.service.impl;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.vo.XcSnapshot;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongFunction;

/**
 * 周边列表和搜店结果共享同一地址内已确认的档位。网络调用不占用锁。
 * 请求序号决定新旧，收到结果的时刻用于展示，两个时间不能互相代替。
 */
final class XcOfferBook {
    static final long SEARCH_TTL_MS = 45_000L;
    record Scope(Integer city, String lon, String lat, Long location) {}
    record Batch(List<StoreInfo> stores, String source) {}
    private record Query(Scope scope, String keyword) {}
    private record Search(Scope scope, long order, long received, Batch result) {}
    private record Id(String shop, Integer platform, String promotion, Object channel) {
        static Id of(StoreInfo s) {
            return new Id(Objects.toString(s.getUniqId(), s.getName()), s.getType(),
                    s.getPromotionId(), s.getStoreTypeEnum());
        }
    }
    private record Slot(Id id, Tier tier) {
        static Slot of(StoreInfo s) { return new Slot(Id.of(s),Tier.of(s)); }
    }
    private static java.math.BigDecimal norm(java.math.BigDecimal amount) {
        return amount == null ? null : amount.stripTrailingZeros();
    }
    private record Tier(Object price, Object rate, String start, String end, String condition) {
        static Tier of(StoreInfo s) {
            return new Tier(norm(s.getPrice()), norm(s.getRebateRatio()), s.getStartTime(), s.getEndTime(), s.getRebateConditionStr());
        }
    }

    private static final class State {
        List<StoreInfo> rows = List.of();
        long confirmed, attempted, retryAt, order, revision;
        String source = "none";
        CompletableFuture<Void> flight;
    }

    private final Map<Scope,State> lists = new LinkedHashMap<>(16,.75f,true);
    private final Map<Query,Search> searches = new LinkedHashMap<>(16,.75f,true);
    // 查询缓存只决定何时允许再查。空结果、失败或缓存淘汰不能撤销已确认过的售罄状态。
    private final NavigableMap<Long,Search> observations = new TreeMap<>();
    private final Map<Query,CompletableFuture<Void>> flights = new HashMap<>();
    private final AtomicLong sequence = new AtomicLong();
    private final Clock clock;
    private long lastReadStamp;

    XcOfferBook() { this(Clock.systemUTC()); }
    XcOfferBook(Clock clock) { this.clock = clock; }

    /** 同一毫秒出发的请求也有先后。内存和数据库共用该顺序，实际确认时间仍取响应到达时刻。 */
    synchronized long nextReadStamp() {
        lastReadStamp = Math.max(clock.millis(),lastReadStamp+1);
        return lastReadStamp;
    }

    synchronized XcSnapshot peek(Scope key, long interval) {
        State current = lists.get(key);
        return current == null ? null : view(key,current,interval,false);
    }

    XcSnapshot list(Scope key, long interval, LongFunction<Batch> load) {
        final State state;
        final CompletableFuture<Void> flight;
        final long order;
        synchronized (this) {
            if (!lists.containsKey(key) && lists.size() >= 100) {
                lists.entrySet().stream().filter(e -> e.getValue().flight == null)
                        .findFirst().ifPresent(e -> lists.remove(e.getKey()));
            }
            state = lists.computeIfAbsent(key, k -> new State());
            if (state.flight == null && clock.millis() < due(state,interval)) return view(key,state,interval,false);
            if (state.flight != null) {
                order = 0;
                flight = state.flight;
            } else {
                state.attempted = clock.millis();
                order = nextReadStamp();
                flight = state.flight = new CompletableFuture<>();
            }
        }
        if (order == 0) {
            flight.join();
            synchronized (this) { return view(key,state,interval,false); }
        }
        try {
            Batch batch = load.apply(order);
            synchronized (this) {
                long now = clock.millis();
                var rows = copies(batch.stores());
                if ("live".equals(batch.source())) {
                    mark(rows,now,previous(key,order));
                    state.confirmed = now;
                    state.source = "live";
                    state.rows = rows;
                    state.order = order;
                    state.retryAt = 0;
                } else {
                    // 上游未完整返回时，只更新本轮确实查到的活动。其余库存不可用于提醒。
                    state.retryAt = now + 60_000;
                    if ("partial".equals(batch.source())) {
                        // 只有先前周边列表实际包含的档位能留作历史，不能把搜店推荐混进来。
                        var old = copies(state.rows);
                        for (var search : related(key,state.order,order)) overlay(old,search.result.stores);
                        mark(rows,now,old);
                        old.forEach(s -> s.setHistorical(true));
                        var ids = new HashSet<Slot>();
                        rows.forEach(r -> ids.add(Slot.of(r)));
                        for (StoreInfo s : old) if (!ids.contains(Slot.of(s))) rows.add(s);
                        state.rows = rows;
                        state.order = order;
                        state.source = "partial";
                    } else if (!state.rows.isEmpty()) {
                        state.source = state.confirmed == 0 ? "snapshot" : "stale";
                    } else {
                        state.rows = rows;
                        state.source = rows.isEmpty() ? "none" : "snapshot";
                    }
                }
                state.revision = sequence.incrementAndGet();
                state.flight = null;
                return view(key,state,interval,true);
            }
        } finally {
            synchronized (this) { if (state.flight == flight) state.flight = null; }
            flight.complete(null);
        }
    }

    Batch search(Scope scope, String keyword, LongFunction<Batch> load) {
        var key = new Query(scope,keyword.trim());
        final CompletableFuture<Void> flight;
        final long order;
        synchronized (this) {
            Search recent = searches.get(key);
            if (recent != null && clock.millis() - recent.received < SEARCH_TTL_MS) {
                return searchView(scope,recent);
            }
            if (flights.containsKey(key)) {
                order = 0;
                flight = flights.get(key);
            } else {
                order = nextReadStamp();
                flight = new CompletableFuture<>();
                flights.put(key,flight);
            }
        }
        if (order == 0) {
            flight.join();
            synchronized (this) {
                var finished = searches.get(key);
                return finished == null ? new Batch(List.of(),"none") : searchView(scope,finished);
            }
        }
        try {
            Batch response = load.apply(order);
            synchronized (this) {
                var state = lists.get(scope);
                long now = clock.millis();
                var rows = copies(response.stores());
                boolean confirmed = "search".equals(response.source());
                if (confirmed) mark(rows,now,previous(scope,order));
                if (searches.size() >= 160) searches.remove(searches.keySet().iterator().next());
                var result = new Search(scope,order,now,new Batch(rows,response.source()));
                searches.put(key,result);
                if (confirmed && !rows.isEmpty()) {
                    observations.put(order,result);
                    while (observations.size() > 160) observations.pollFirstEntry();
                }
                if (confirmed && !rows.isEmpty() && state != null && order > state.order) {
                    state.revision = sequence.incrementAndGet();
                }
                return searchView(scope,result);
            }
        } finally {
            synchronized (this) { flights.remove(key,flight); }
            flight.complete(null);
        }
    }

    private List<Search> related(Scope scope, long after, long before) {
        if (after >= before) return List.of();
        return observations.subMap(after,false,before,false).values().stream()
                .filter(s -> s.scope.equals(scope)).toList();
    }

    /** 用同一地址最后确认的档位推导变动时间，即使上次来自另一条关键词。 */
    private List<StoreInfo> previous(Scope scope, long before) {
        State latest = lists.get(scope);
        long since = latest == null || latest.order >= before ? 0 : latest.order;
        var rows = since == 0 ? new ArrayList<StoreInfo>() : copies(latest.rows);
        for (var search : related(scope,since,before)) {
            overlay(rows,search.result.stores);
            var known = new HashSet<Slot>();
            rows.forEach(r -> known.add(Slot.of(r)));
            for (var s : search.result.stores) if (known.add(Slot.of(s))) rows.add(copies(List.of(s)).get(0));
        }
        return rows;
    }

    private Batch searchView(Scope scope, Search search) {
        var rows = copies(search.result.stores);
        long since = search.order;
        State latest = lists.get(scope);
        if (latest != null && latest.order > since && ("live".equals(latest.source) || "partial".equals(latest.source))) {
            overlay(rows,latest.rows);
            since = latest.order;
        }
        for (var newer : related(scope,since,Long.MAX_VALUE)) overlay(rows,newer.result.stores);
        return new Batch(rows,search.result.source);
    }

    /** 仅在搜店没有匹配到目标时，取同地址仍有效的列表档位，保留其原确认时间。 */
    synchronized Batch withNearby(Scope scope,String keyword,Batch result,long interval) {
        if (result.stores.stream().anyMatch(s -> !s.isHistorical() && StackOfferMatcher.containsKeyword(s,keyword))) {
            return result;
        }
        var nearby = peek(scope,interval);
        if (nearby == null) return result;
        var matches = nearby.stores().stream().filter(s -> !s.isHistorical()
                && StackOfferMatcher.containsKeyword(s,keyword)).toList();
        return matches.isEmpty() ? result : new Batch(matches,"cache");
    }

    synchronized Batch localSearch(Scope scope, String keyword, long interval) {
        var recent = searches.get(new Query(scope,keyword.trim()));
        if (recent == null) {
            XcSnapshot nearby = peek(scope,interval);
            return nearby == null ? new Batch(List.of(),"none") : new Batch(nearby.stores(),nearby.source());
        }
        var result = searchView(scope,recent);
        if (!"search".equals(result.source)) return withNearby(scope,keyword,result,interval);
        long cutoff = clock.millis() - interval;
        result.stores.forEach(s -> {
            if (s.getObservedAt() == null || s.getObservedAt() <= cutoff) s.setHistorical(true);
        });
        boolean expired = recent.received <= cutoff && result.stores.stream().allMatch(StoreInfo::isHistorical);
        return withNearby(scope,keyword,new Batch(result.stores,expired ? "stale" : "cache"),interval);
    }

    /** 收藏按地址、平台和店号读取最新批次。未出现的店不假定为售罄。 */
    synchronized List<StoreInfo> shop(Scope scope, String shopId, Integer platform, long interval) {
        var state = lists.get(scope);
        var current = peek(scope,interval);
        List<StoreInfo> fromList = current == null ? List.of() : current.stores().stream()
                .filter(s -> !s.isHistorical() && shopId.equals(s.getUniqId())
                        && (platform == null || platform.equals(s.getType()))).toList();
        long since = fromList.isEmpty() ? 0 : state.order;
        var rows = copies(fromList);
        for (var recent : related(scope,since,Long.MAX_VALUE)) {
            if (clock.millis()-recent.received >= interval) continue;
            var matched = recent.result.stores.stream().filter(s -> !s.isHistorical() && shopId.equals(s.getUniqId())
                    && (platform == null || platform.equals(s.getType()))).toList();
            if (matched.isEmpty()) continue;
            if (rows.isEmpty()) rows = copies(matched);
            else overlay(rows,matched);
        }
        return rows;
    }

    private long due(State state, long interval) {
        if (state.retryAt > 0) return state.retryAt;
        if (state.confirmed == 0) return 0;
        return state.confirmed + interval;
    }

    private XcSnapshot view(Scope key, State state, long interval, boolean loaded) {
        String source = state.source;
        var rows = copies(state.rows);
        long next = due(state,interval);
        long now = clock.millis();
        if (now >= next && !rows.isEmpty() && ("live".equals(source) || "partial".equals(source))) source = "stale";
        if (Set.of("stale","snapshot").contains(source)) rows.forEach(r -> r.setHistorical(true));
        if ("live".equals(source) || "partial".equals(source)) {
            related(key,state.order,Long.MAX_VALUE).stream()
                    .filter(s -> now - s.received < interval)
                    .forEach(s -> overlay(rows,s.result.stores));
            if (!loaded && "live".equals(source)) source = "cache";
        }
        return new XcSnapshot(rows,source,state.confirmed,state.attempted,next,state.revision,state.flight != null);
    }

    private static void mark(List<StoreInfo> incoming,long now,List<StoreInfo> previous) {
        Map<Id,List<StoreInfo>> known = group(previous);
        for (StoreInfo item : incoming) {
            if (item.isHistorical()) continue;
            if (item.getObservedAt() == null) item.setObservedAt(now);
            item.setChangedAt(item.getObservedAt());
            for (StoreInfo old : known.getOrDefault(Id.of(item),List.of())) {
                if (old.getChangedAt() != null && Tier.of(old).equals(Tier.of(item))
                        && Objects.equals(norm(old.getRebatePrice()),norm(item.getRebatePrice()))
                        && Objects.equals(norm(old.getRebateMax()),norm(item.getRebateMax()))
                        && Objects.equals(old.getLeftNumber(),item.getLeftNumber())) {
                    item.setChangedAt(old.getChangedAt());
                    break;
                }
            }
        }
    }

    private static Map<Id,List<StoreInfo>> group(List<StoreInfo> rows) {
        Map<Id,List<StoreInfo>> byId = new HashMap<>();
        for (var row : rows) byId.computeIfAbsent(Id.of(row), k -> new ArrayList<>()).add(row);
        return byId;
    }

    /** 搜索推荐不能扩大附近范围。一店同活动编号有多个档位时，分别核对门槛和时段。 */
    private static void overlay(List<StoreInfo> target,List<StoreInfo> newer) {
        Map<Id,List<StoreInfo>> replacements = group(newer);
        Map<Id,List<StoreInfo>> existing = group(target);
        for (int i=0;i<target.size();i++) {
            var current = target.get(i);
            var id = Id.of(current);
            var candidates = replacements.get(id);
            if (candidates == null || id.shop == null || id.shop.isBlank()) continue;
            boolean single = candidates.size() == 1 && existing.get(id).size() == 1
                    && id.promotion != null && !id.promotion.isBlank();
            for (var candidate : candidates) {
                if (candidate.isHistorical() || (!single && !Tier.of(candidate).equals(Tier.of(current)))) continue;
                var updated = copies(List.of(candidate)).get(0);
                if (updated.getDistance() == null) updated.setDistance(current.getDistance());
                target.set(i,updated);
                break;
            }
        }
    }

    private static List<StoreInfo> copies(List<StoreInfo> source) {
        return XiaoChanServiceImpl.copyStores(source);
    }
}
