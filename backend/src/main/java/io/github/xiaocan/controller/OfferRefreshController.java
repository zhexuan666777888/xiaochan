package io.github.xiaocan.controller;

import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.BaseResult;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.service.LocationService;
import io.github.xiaocan.service.XiaoChanService;
import io.github.xiaocan.service.impl.OfferLedger;
import io.github.xiaocan.service.impl.RefreshSettings;
import io.github.xiaocan.tasks.DatabaseBackupTask;
import io.github.xiaocan.tasks.OfferRefreshTask;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

/** 只读本机的采集状态。修改档位不立即拉取渠道，也不会修改或启用任何提醒。 */
@RestController
@RequestMapping("/api/refresh")
@RequiredArgsConstructor
public class OfferRefreshController {
    private final LocationService locations;
    private final RefreshSettings settings;
    private final OfferRefreshTask task;
    private final XiaoChanService xc;
    private final OfferLedger ledger;
    private final DatabaseBackupTask backup;

    public record Choice(Long locationId, RefreshSettings.Mode mode) {}
    public record Window(String weeks, Integer startHour, Integer endHour, Integer intervalMinutes) {}
    public record Status(Long locationId, RefreshSettings.Mode mode, RefreshSettings.Plan plan, boolean active,
                         List<Window> windows, String source, Long confirmedAt, Long attemptedAt, Long nextCheckAt,
                         Long nextChannelsAt, boolean refreshing, boolean listDenied, Long retryAt,
                         OfferLedger.Totals totals, DatabaseBackupTask.Status storage) {}

    @GetMapping("/status")
    public BaseResult<Status> status(@RequestParam(required=false) Long locationId) {
        return BaseResult.ok(read(owned(locationId)));
    }

    @PostMapping("/mode")
    public BaseResult<Status> update(@RequestBody Choice choice) {
        var location = owned(choice.locationId());
        if (choice.mode()==null) throw new BusinessException("请选择更新频率");
        settings.save(location,choice.mode());
        return BaseResult.ok(read(location));
    }

    private LocationEntity owned(Long id) {
        if (id == null) throw new BusinessException("请选择已保存的地址");
        return locations.getOwnedLocation(id);
    }

    private Status read(LocationEntity loc) {
        var now = LocalDateTime.now();
        var mode = settings.mode(loc.getId());
        var plan = mode.plan(now.toLocalTime());
        var rules = task.windows().stream().filter(c -> loc.getId().equals(c.getLocationId())
                && loc.getUserId().equals(c.getUserId())).toList();
        var windows = rules.stream().map(c -> new Window(c.getWeeks(),c.getStartHour(),c.getEndHour(),
                c.getIntervalMinutes())).distinct().toList();
        boolean active = mode != RefreshSettings.Mode.OFF && rules.stream().anyMatch(c -> RefreshSettings.inWindow(c,now));
        var view = xc.snapshot(loc.getCityCode(),loc.getLongitude(),loc.getLatitude(),loc.getId());
        Long allowed = XiaochanHttp.nextAllowedAt(XiaochanHttp.METHOD_LIST);
        Long due = null;
        if (active && allowed != null) {
            due = Math.max(allowed,view == null ? 0 : view.nextCheckAt());
        }
        return new Status(loc.getId(),mode,plan,active,windows,view==null?"none":view.source(),
                view==null||view.confirmedAt()==0 ? null : view.confirmedAt(),
                view==null||view.attemptedAt()==0 ? null : view.attemptedAt(),
                due, active ? task.nextChannels(loc,plan) : null,view!=null && view.refreshing(),allowed==null,
                allowed==null||allowed==0 ? null : allowed, ledger.totals(loc),
                Integer.valueOf(1).equals(loc.getUserId()) ? backup.status() : null);
    }
}
