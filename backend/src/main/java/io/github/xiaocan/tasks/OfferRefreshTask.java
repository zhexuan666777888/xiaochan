package io.github.xiaocan.tasks;

import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.dto.StoreCompareQueryDTO;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.MonitorConfigEntity;
import io.github.xiaocan.model.enums.MonitorConfigStatusEnums;
import io.github.xiaocan.model.enums.MonitorTypeEnums;
import io.github.xiaocan.model.vo.XcSnapshot;
import io.github.xiaocan.service.LocationService;
import io.github.xiaocan.service.MonitoryConfigService;
import io.github.xiaocan.service.StoreCompareService;
import io.github.xiaocan.service.XiaoChanService;
import io.github.xiaocan.service.impl.OfferLedger;
import io.github.xiaocan.service.impl.RefreshSettings;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** 预先更新启用的叠加监控地址，和手动查询复用同一套渠道与计算，绝不在这里推送。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OfferRefreshTask {
    private final MonitoryConfigService monitors;
    private final LocationService locations;
    private final StoreCompareService compare;
    private final XiaoChanService xc;
    private final RefreshSettings settings;
    private final OfferLedger ledger;

    private record Scope(Integer owner, Long location, Integer city, String lon, String lat) {
        static Scope of(LocationEntity l) {
            return new Scope(l.getUserId(), l.getId(), l.getCityCode(), l.getLongitude(), l.getLatitude());
        }
    }
    private static final class Progress {
        volatile long lastChannels, lastAttempt, revision, minute;
    }
    private final Map<Scope,Progress> progress = new ConcurrentHashMap<>();

    public List<MonitorConfigEntity> windows() {
        return monitors.listWithoutCron(MonitorTypeEnums.STACK_REBATE, MonitorConfigStatusEnums.ENABLE);
    }

    public Long nextChannels(LocationEntity address, RefreshSettings.Plan plan) {
        var state = progress.get(Scope.of(address));
        return state == null || state.lastChannels == 0 ? null : state.lastChannels + plan.channelMs();
    }

    @Scheduled(fixedDelay = 15_000, initialDelay = 10_000)
    public void start() {
        tick(LocalDateTime.now());
    }

    void tick(LocalDateTime at) {
        Set<Scope> active = new HashSet<>();
        for (var config : windows()) {
            if (!RefreshSettings.inWindow(config,at)) continue;
            try {
                LocationEntity loc = locations.getById(config.getLocationId());
                if (loc == null || !config.getUserId().equals(loc.getUserId()) || loc.getCityCode() == null
                        || loc.getLongitude() == null || loc.getLatitude() == null
                        || loc.getLongitude().isBlank() || loc.getLatitude().isBlank()) continue;
                var scope = Scope.of(loc);
                var mode = settings.mode(loc.getId());
                if (mode == RefreshSettings.Mode.OFF || !active.add(scope)) continue;
                refresh(loc,mode.plan(at.toLocalTime()),at,progress.computeIfAbsent(scope,k -> new Progress()));
            } catch (Exception e) {
                log.warn("地址 {} 更新未完成，稍后重试 ({})",config.getLocationId(),e.getClass().getSimpleName());
            }
        }
        progress.keySet().retainAll(active);
    }

    private XcSnapshot snapshot(LocationEntity loc) {
        return xc.snapshot(loc.getCityCode(),loc.getLongitude(),loc.getLatitude(),loc.getId());
    }

    private void refresh(LocationEntity loc, RefreshSettings.Plan plan, LocalDateTime at, Progress state) {
        long now = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        var before = snapshot(loc);
        boolean channelsDue = state.lastChannels == 0 || now - state.lastChannels >= plan.channelMs();
        boolean listDue = (before == null || !before.refreshing() && before.nextCheckAt() <= now)
                && now - state.lastAttempt >= 60_000 && !XiaochanHttp.isBlocked(XiaochanHttp.METHOD_LIST);
        // 只在新库存到达或进入下一分钟（可抢时段可能变化）时重新计算。
        if (!channelsDue && !listDue && (before == null || before.revision() == state.revision)
                && state.minute == now / 60_000) return;
        if (channelsDue) state.lastChannels = now;
        if (listDue) state.lastAttempt = now;
        String source = channelsDue ? "channels" : "nearby";
        try {
            if (listDue && !channelsDue) {
                try {
                    xc.getList(loc.getCityCode(),loc.getLongitude(),loc.getLatitude(),300,loc.getId());
                } finally {
                    xc.consumeQuerySource();
                }
            }
            var query = new StoreCompareQueryDTO();
            query.setLocationId(loc.getId());
            query.setCityCode(loc.getCityCode());
            query.setLongitude(loc.getLongitude());
            query.setLatitude(loc.getLatitude());
            query.setLocalOnly(!channelsDue);
            query.setIncludeAllPlans(true);
            query.setAvailabilityFilter("AVAILABLE");
            var deals = compare.findStackRebateOpportunities(query);
            var after = snapshot(loc);
            state.revision = after == null ? 0 : after.revision();
            state.minute = now / 60_000;
            ledger.summarize(loc,deals,now);
            if (channelsDue || listDue) {
                var status = compare.getPoolStatus(loc.getLongitude(),loc.getLatitude(),null,loc.getId(),loc.getCityCode());
                var issues = status == null || status.getChannelIssues() == null
                        ? Map.<String,String>of() : status.getChannelIssues();
                if (channelsDue && status != null && status.getConfirmedAt() != null) {
                    // 页面可能已在此前拉过某个渠道。按最早到期的有效确认安排下一轮，
                    // 让内层各渠道自行跳过还没到期的部分。
                    state.lastChannels = status.getConfirmedAt().entrySet().stream()
                            .filter(entry -> !Set.of("小蚕满减","小蚕搜店").contains(entry.getKey()))
                            .filter(entry -> !issues.containsKey(entry.getKey()))
                            .mapToLong(Map.Entry::getValue).filter(t -> t > now - plan.channelMs())
                            .min().orElse(now);
                }
                boolean incomplete = issues.values().stream().anyMatch(v -> !"unbound".equals(v) && !"disabled".equals(v));
                ledger.recordCheck(loc,source,now,incomplete ? "partial" : "ok",deals.size());
            }
        } catch (Exception e) {
            if (channelsDue || listDue) ledger.recordCheck(loc,source,now,"failed",0);
            throw e;
        }
    }
}
